package bd.shromikai.testsupport.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.ModelRole;
import bd.shromikai.shared.ai.TokenUsage;
import bd.shromikai.shared.ai.UpstreamUnavailableException;
import bd.shromikai.testsupport.Requirement;
import bd.shromikai.testsupport.TestGateways;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** ADR-0031: the free-tier ledger counts requests at cost zero and is separate from US$ spend. */
@Tag("unit")
@Requirement("NFR-06")
class GeminiFreeLedgerTest {

  @TempDir Path dir;

  private final Clock clock = Clock.fixed(Instant.parse("2026-12-10T10:00:00Z"), ZoneOffset.UTC);

  private static ChatRequest request() {
    return new ChatRequest(
        "verify-support",
        2,
        ModelRole.VERIFIER,
        "gemini-test",
        "s",
        SensitiveText.of("u"),
        TestGateways.MAPPER.createObjectNode(),
        10,
        Duration.ofSeconds(2),
        null,
        null);
  }

  @Test
  void shouldRecordEachCallAtZeroCost_andCountRequestsOfTheDay() throws Exception {
    Path file = dir.resolve("gemini-free-ledger.json");
    GeminiFreeLedger ledger = new GeminiFreeLedger(file, 100, clock);
    AtomicInteger requests = new AtomicInteger();
    ChatPort delegate =
        new ChatPort() {
          public String provider() {
            return "gemini";
          }

          public ChatResponse call(ChatRequest r) {
            requests.addAndGet(2); // one retry inside the adapter
            return new ChatResponse(
                TestGateways.json("{}"), "gemini-test-001", new TokenUsage(7, 3, 0), false);
          }
        };
    GeminiFreeTierPort port = new GeminiFreeTierPort(delegate, ledger, "smoke", 3, requests::get);

    port.call(request());

    assertThat(ledger.requestsToday()).isEqualTo(2);
    assertThat(ledger.callCount()).isEqualTo(1);
    String json = Files.readString(file);
    assertThat(json)
        .contains("\"costMicros\" : 0")
        .contains("gemini-test-001")
        .contains("2026-12-10");
    assertThat(json).doesNotContain("AIza").doesNotContain("apiKey");
  }

  @Test
  void shouldRefuseTheCallAfterTheRunLimit() {
    GeminiFreeLedger ledger = new GeminiFreeLedger(dir.resolve("l.json"), 100, clock);
    ChatPort ok = okPort();
    GeminiFreeTierPort port = new GeminiFreeTierPort(ok, ledger, "smoke", 1, () -> 1);
    port.call(request());

    assertThatThrownBy(() -> port.call(request()))
        .isInstanceOf(GeminiFreeLedger.DailyLimitException.class);
    assertThat(ledger.callCount()).isEqualTo(1);
  }

  @Test
  void shouldRefuseWhenTheDailyLimitIsUsed_acrossRuns() {
    Path file = dir.resolve("l.json");
    GeminiFreeLedger first = new GeminiFreeLedger(file, 2, clock);
    GeminiFreeTierPort one = new GeminiFreeTierPort(okPort(), first, "a", 5, counting());
    one.call(request());
    one.call(request());

    GeminiFreeLedger second = new GeminiFreeLedger(file, 2, clock);
    GeminiFreeTierPort two = new GeminiFreeTierPort(okPort(), second, "b", 5, () -> 0);

    assertThatThrownBy(() -> two.call(request()))
        .isInstanceOf(GeminiFreeLedger.DailyLimitException.class)
        .hasMessageContaining("daily limit");
  }

  @Test
  void shouldRecordAFailedCall_withItsReason() {
    GeminiFreeLedger ledger = new GeminiFreeLedger(dir.resolve("l.json"), 100, clock);
    ChatPort failing =
        new ChatPort() {
          public String provider() {
            return "gemini";
          }

          public ChatResponse call(ChatRequest r) {
            throw new UpstreamUnavailableException("gemini-http-429", 429, null);
          }
        };
    GeminiFreeTierPort port = new GeminiFreeTierPort(failing, ledger, "smoke", 3, () -> 3);

    assertThatThrownBy(() -> port.call(request())).isInstanceOf(UpstreamUnavailableException.class);

    assertThat(ledger.callCount()).isEqualTo(1);
  }

  private static java.util.function.IntSupplier counting() {
    AtomicInteger n = new AtomicInteger();
    return n::incrementAndGet;
  }

  private static ChatPort okPort() {
    return new ChatPort() {
      public String provider() {
        return "gemini";
      }

      public ChatResponse call(ChatRequest r) {
        return new ChatResponse(TestGateways.json("{}"), "gemini-test", TokenUsage.NONE, false);
      }
    };
  }

  @Test
  void shouldKeepTheQuotaDiagnosticOfAFailedCall_withoutAnyFreeText() throws Exception {
    Path file = dir.resolve("l.json");
    GeminiFreeLedger ledger = new GeminiFreeLedger(file, 100, clock);
    var diagnostic =
        new bd.shromikai.shared.ai.UpstreamDiagnostic(
            429,
            "RESOURCE_EXHAUSTED",
            34,
            java.util.List.of(
                new bd.shromikai.shared.ai.UpstreamDiagnostic.Violation(
                    "generativelanguage.googleapis.com/generate_content_free_tier_requests",
                    "GenerateRequestsPerMinutePerProjectPerModel-FreeTier",
                    "3",
                    "gemini-test")));
    ChatPort failing =
        new ChatPort() {
          public String provider() {
            return "gemini";
          }

          public ChatResponse call(ChatRequest r) {
            throw new UpstreamUnavailableException("gemini-http-429", 429, 34, diagnostic);
          }
        };
    GeminiFreeTierPort port = new GeminiFreeTierPort(failing, ledger, "eval", 3, () -> 3);

    assertThatThrownBy(() -> port.call(request())).isInstanceOf(UpstreamUnavailableException.class);

    String json = Files.readString(file);
    assertThat(json)
        .contains("RESOURCE_EXHAUSTED")
        .contains("GenerateRequestsPerMinutePerProjectPerModel-FreeTier")
        .contains("\"quotaValue\" : \"3\"")
        .contains("\"retryDelaySeconds\" : 34");
  }

  @Test
  void shouldFingerprintAKeyWithoutKeepingIt() {
    String one = GeminiFreeLedger.fingerprint("AIzaSyAAAAAAAAAAAAAAAAAAAAAA-one");
    String two = GeminiFreeLedger.fingerprint("AIzaSyAAAAAAAAAAAAAAAAAAAAAA-two");

    assertThat(one).hasSize(8).matches("[0-9a-f]{8}").isNotEqualTo(two);
    assertThat(one).isEqualTo(GeminiFreeLedger.fingerprint("AIzaSyAAAAAAAAAAAAAAAAAAAAAA-one"));
    assertThat(one).doesNotContain("AIza");
  }

  @Test
  void shouldStartAFreshDailyCounter_whenTheKeyChanges() throws Exception {
    Path file = dir.resolve("l.json");
    GeminiFreeLedger oldKey = new GeminiFreeLedger(file, 100, clock, "aaaa1111");
    oldKey.record("eval", "gemini-test", "OK", 28, 1, 1, 0);

    GeminiFreeLedger newKey = new GeminiFreeLedger(file, 100, clock, "bbbb2222");

    assertThat(oldKey.requestsToday()).isEqualTo(28);
    assertThat(newKey.requestsToday()).isZero();
    newKey.record("eval", "gemini-test", "OK", 3, 1, 1, 0);
    assertThat(newKey.requestsToday()).isEqualTo(3);
    assertThat(oldKey.requestsToday()).isEqualTo(28);
    assertThat(Files.readString(file)).contains("aaaa1111").contains("bbbb2222");
  }

  @Test
  void shouldTreatAnEntryWithoutAFingerprintAsAnotherKey() {
    Path file = dir.resolve("l.json");
    GeminiFreeLedger legacy = new GeminiFreeLedger(file, 100, clock);
    legacy.record("eval", "gemini-test", "OK", 26, 1, 1, 0);

    assertThat(new GeminiFreeLedger(file, 100, clock, "bbbb2222").requestsToday()).isZero();
  }
}
