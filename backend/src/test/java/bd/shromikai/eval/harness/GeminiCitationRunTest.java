package bd.shromikai.eval.harness;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.eval.AdversarialCase;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.testsupport.Requirement;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * ADR-0031: the Gemini citation run keeps what it finished, never scores the case a stop
 * interrupted or the cases behind it, and says when the free tier allows a resume.
 */
@Tag("unit")
@Requirement("FR-80")
class GeminiCitationRunTest {

  @TempDir Path dir;

  private static List<AdversarialCase> cases(int n) {
    List<AdversarialCase> out = new ArrayList<>();
    for (int i = 1; i <= n; i++) {
      out.add(
          new AdversarialCase(
              "adv-" + i, "VALID_CONTROL", "XX:1@original", "q", "c", "VERIFIED", "x", null));
    }
    return out;
  }

  private static CitationCase verified(AdversarialCase c) {
    return new CitationCase(c.id(), c.cls(), "VERIFIED", List.of(), "SUPPORTS", 0.9, false);
  }

  @Test
  void shouldFinishEveryCase_whenNothingStopsTheRun() {
    GeminiEvalState state = new GeminiEvalState();
    List<CitationCase> sink = new ArrayList<>();

    var result =
        GeminiCitationRun.run(
            cases(3), Set.of(), state, GeminiCitationRunTest::verified, sink::add);

    assertThat(result.complete()).isTrue();
    assertThat(sink).extracting(CitationCase::id).containsExactly("adv-1", "adv-2", "adv-3");
    assertThat(result.pendingIds()).isEmpty();
  }

  @Test
  void shouldSkipCasesAlreadyDone_onAResume() {
    GeminiEvalState state = new GeminiEvalState();
    List<CitationCase> sink = new ArrayList<>();

    var result =
        GeminiCitationRun.run(
            cases(3), Set.of("adv-1", "adv-2"), state, GeminiCitationRunTest::verified, sink::add);

    assertThat(sink).extracting(CitationCase::id).containsExactly("adv-3");
    assertThat(result.complete()).isTrue();
  }

  @Test
  void shouldKeepFinishedCases_andLeaveTheInterruptedAndLaterOnesUnscored() {
    GeminiEvalState state = new GeminiEvalState();
    List<CitationCase> sink = new ArrayList<>();

    var result =
        GeminiCitationRun.run(
            cases(5),
            Set.of(),
            state,
            c -> {
              if (c.id().equals("adv-3")) {
                state.haltReason = "gemini-http-429"; // the stop happens during this case
              }
              return verified(c);
            },
            sink::add);

    assertThat(result.complete()).isFalse();
    assertThat(result.haltReason()).isEqualTo("gemini-http-429");
    assertThat(sink).extracting(CitationCase::id).containsExactly("adv-1", "adv-2");
    assertThat(result.pendingIds()).containsExactly("adv-3", "adv-4", "adv-5");
  }

  @Test
  void shouldWriteAnIncompleteRecordWithCountsAndTheResumeTime() throws Exception {
    Instant now = Instant.parse("2026-12-10T11:00:00Z");
    var result = new GeminiCitationRun.Result(List.of("adv-3", "adv-4"), 2, "gemini-http-429");

    GeminiCitationRun.writeIncomplete(dir, result, 72, now);

    String json = Files.readString(dir.resolve("incomplete.json"));
    assertThat(json)
        .contains("\"evaluated\" : 2")
        .contains("\"total\" : 72")
        .contains("\"pending\" : 2")
        .contains("gemini-http-429")
        // Pacific midnight after 2026-12-10 11:00Z (03:00 Pacific) is 2026-12-11T08:00:00Z.
        .contains("2026-12-11T08:00:00Z");
    assertThat(GeminiCitationRun.resumeNotBefore(now))
        .isEqualTo(Instant.parse("2026-12-11T08:00:00Z"));
    assertThat(ZoneId.of("America/Los_Angeles")).isNotNull();
  }

  @Test
  void shouldRefuseToRunAgainTheSameDay_butAllowItAfterTheResumeTime() throws Exception {
    Instant halted = Instant.parse("2026-12-10T11:00:00Z");
    GeminiCitationRun.writeIncomplete(
        dir, new GeminiCitationRun.Result(List.of("adv-9"), 8, "gemini-http-429"), 72, halted);

    assertThat(GeminiCitationRun.blockedUntil(dir, Instant.parse("2026-12-10T20:00:00Z")))
        .contains(Instant.parse("2026-12-11T08:00:00Z"));
    assertThat(GeminiCitationRun.blockedUntil(dir, Instant.parse("2026-12-11T08:00:01Z")))
        .isEmpty();
  }

  @Test
  void shouldWriteTheQuotaDiagnosticAndKeyFingerprintIntoTheIncompleteRecord() throws Exception {
    Instant now = Instant.parse("2026-12-10T11:00:00Z");
    var diagnostic =
        new bd.shromikai.shared.ai.UpstreamDiagnostic(
            429,
            "RESOURCE_EXHAUSTED",
            12,
            List.of(
                new bd.shromikai.shared.ai.UpstreamDiagnostic.Violation(
                    "generate_content_free_tier_requests",
                    "GenerateRequestsPerMinutePerProjectPerModel-FreeTier",
                    "3",
                    "gemini-3.6-flash")));
    var result = new GeminiCitationRun.Result(List.of("adv-9"), 8, "gemini-http-429", diagnostic);

    GeminiCitationRun.writeIncomplete(dir, result, 72, now, "bbbb2222");

    String json = Files.readString(dir.resolve("incomplete.json"));
    assertThat(json)
        .contains("\"keyFingerprint\" : \"bbbb2222\"")
        .contains("RESOURCE_EXHAUSTED")
        .contains("GenerateRequestsPerMinutePerProjectPerModel-FreeTier")
        .contains("\"quotaValue\" : \"3\"");
  }

  @Test
  void shouldAllowAResumeWithAnotherKey_butNotWithTheSameKey() throws Exception {
    Instant halted = Instant.parse("2026-12-10T11:00:00Z");
    GeminiCitationRun.writeIncomplete(
        dir,
        new GeminiCitationRun.Result(List.of("adv-9"), 8, "gemini-http-429"),
        72,
        halted,
        "aaaa1111");
    Instant soon = Instant.parse("2026-12-10T12:00:00Z");

    assertThat(GeminiCitationRun.blockedUntil(dir, soon, "aaaa1111")).isPresent();
    assertThat(GeminiCitationRun.blockedUntil(dir, soon, "bbbb2222")).isEmpty();
  }

  @Test
  void shouldTreatARecordWithoutAFingerprintAsTheOldKey() throws Exception {
    Instant halted = Instant.parse("2026-12-10T11:00:00Z");
    GeminiCitationRun.writeIncomplete(
        dir, new GeminiCitationRun.Result(List.of("adv-9"), 8, "gemini-http-429"), 72, halted);
    Instant soon = Instant.parse("2026-12-10T12:00:00Z");

    assertThat(GeminiCitationRun.blockedUntil(dir, soon, "bbbb2222")).isEmpty();
  }
}
