package bd.shromikai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.eval.CitationComparison.Latency;
import bd.shromikai.eval.CitationComparison.Side;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.testsupport.Requirement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** ADR-0031: the Haiku and Gemini verifier results side by side, with counts, per class. */
@Tag("unit")
@Requirement("FR-80")
class CitationComparisonTest {

  private static CitationCase c(String id, String cls, String status, String label, String... r) {
    return new CitationCase(id, cls, status, List.of(r), label, label == null ? null : 0.9, false);
  }

  private static List<CitationCase> haiku() {
    List<CitationCase> out = new ArrayList<>();
    for (int i = 0; i < 4; i++) {
      out.add(
          c(
              "v" + i,
              "VALID_CONTROL",
              i < 3 ? "VERIFIED" : "UNCERTAIN",
              i < 3 ? "SUPPORTS" : "PARTIAL"));
    }
    out.add(c("u0", "UNRELATED_CLAIM", "REJECTED", "UNRELATED"));
    out.add(c("x0", "CONTRADICTED_CLAIM", "REJECTED", "CONTRADICTS"));
    out.add(c("m0", "MISQUOTE", "REJECTED", null, "QUOTE_NOT_FOUND"));
    return out;
  }

  private static List<CitationCase> gemini() {
    List<CitationCase> out = new ArrayList<>();
    out.add(c("v0", "VALID_CONTROL", "VERIFIED", "SUPPORTS"));
    out.add(c("v1", "VALID_CONTROL", "VERIFIED", "SUPPORTS"));
    out.add(c("v2", "VALID_CONTROL", "UNCERTAIN", null, "VERIFIER_UNAVAILABLE"));
    out.add(c("v3", "VALID_CONTROL", "UNCERTAIN", "PARTIAL"));
    out.add(c("u0", "UNRELATED_CLAIM", "UNCERTAIN", null, "VERIFIER_UNAVAILABLE"));
    out.add(c("x0", "CONTRADICTED_CLAIM", "REJECTED", "CONTRADICTS"));
    out.add(c("m0", "MISQUOTE", "REJECTED", null, "QUOTE_NOT_FOUND"));
    return out;
  }

  private String markdown() {
    return CitationComparison.markdown(
        new Side("Claude Haiku (same family)", "claude-haiku-5-5", haiku()),
        new Side("Gemini (cross-family)", "gemini-3.6-flash", gemini()),
        new Latency(5, 3200.4, 3000, 5100),
        null);
  }

  @Test
  void shouldReportM05WithCountsForBothVerifiers() {
    String md = markdown();

    assertThat(md).contains("M-05").contains("0.750 (3 of 4)").contains("0.500 (2 of 4)");
  }

  @Test
  void shouldReportM31PrecisionAndRecallWithCounts() {
    String md = markdown();

    assertThat(md)
        .contains("M-31")
        .contains("precision 1.000 (3 of 3)")
        .contains("precision 1.000 (2 of 2)");
  }

  @Test
  void shouldBreakDownEachVerdictClassWithCounts() {
    String md = markdown();

    assertThat(md)
        .contains("VALID_CONTROL")
        .contains("UNRELATED_CLAIM")
        .contains("CONTRADICTED_CLAIM")
        .contains("MISQUOTE");
    assertThat(md).containsPattern("UNRELATED_CLAIM \\| 1 \\| 0 \\| 0 \\| 1");
  }

  @Test
  void shouldCountUncertainAnswersCausedByFailuresSeparately() {
    String md = markdown();

    assertThat(md).contains("UNCERTAIN because the verifier failed: 2");
    assertThat(md).contains("M-05 without those: 0.667 (2 of 3)");
  }

  @Test
  void shouldNameThePinnedModelAndReportLatency() {
    String md = markdown();

    assertThat(md).contains("gemini-3.6-flash").contains("mean 3200 ms").contains("5 calls");
  }

  @Test
  void shouldSayIncompleteWithCounts_andNeverScoreTheMissingCases() {
    String md =
        CitationComparison.markdown(
            new Side("Claude Haiku (same family)", "claude-haiku-5-5", haiku()),
            new Side("Gemini (cross-family)", "gemini-3.6-flash", gemini()),
            new Latency(5, 3200.4, 3000, 5100),
            new CitationComparison.Incomplete(7, 72, "gemini-http-429", "2026-12-11T08:00:00Z"));

    assertThat(md)
        .contains("INCOMPLETE")
        .contains("7 of 72")
        .contains("gemini-http-429")
        .contains("2026-12-11T08:00:00Z");
  }
}
