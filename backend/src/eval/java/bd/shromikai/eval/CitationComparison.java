package bd.shromikai.eval;

import bd.shromikai.eval.EvalResults.CitationCase;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * The verifier results of two systems side by side (ADR-0031): M-05 and M-31 with counts, a
 * breakdown per class of case, the answers that were {@code UNCERTAIN} only because the verifier
 * failed, the pinned model and the latency per call. A run that stopped early reports what it
 * finished and says so; the cases it did not reach are never scored.
 */
public final class CitationComparison {

  private static final List<String> CLASSES =
      List.of("VALID_CONTROL", "UNRELATED_CLAIM", "CONTRADICTED_CLAIM", "MISQUOTE");

  private CitationComparison() {}

  /** One verifier and what it answered. */
  public record Side(String label, String modelId, List<CitationCase> cases) {}

  /** Milliseconds per answered call, without pacing waits. */
  public record Latency(int calls, double meanMs, long medianMs, long maxMs) {}

  /** A run that stopped before the last case. */
  public record Incomplete(int evaluated, int total, String reason, String resumeNotBefore) {}

  public static String markdown(
      Side baseline, Side candidate, @Nullable Latency latency, @Nullable Incomplete incomplete) {
    StringBuilder md = new StringBuilder();
    md.append("# Citation verifier: ")
        .append(baseline.label())
        .append(" and ")
        .append(candidate.label())
        .append("\n\n");
    if (incomplete != null) {
      md.append(
              String.format(
                  Locale.ROOT,
                  "**INCOMPLETE: %d of %d cases scored for %s.** The run stopped (%s). The other"
                      + " cases are not scored, neither correct nor wrong. It may resume after %s"
                      + " (the free tier's daily quota resets at midnight Pacific time).\n\n",
                  incomplete.evaluated(),
                  incomplete.total(),
                  candidate.label(),
                  incomplete.reason(),
                  incomplete.resumeNotBefore()))
          .append("The numbers below cover the scored cases only.\n\n");
    }
    md.append("Models: ")
        .append(baseline.label())
        .append(" `")
        .append(baseline.modelId())
        .append("`; ")
        .append(candidate.label())
        .append(" `")
        .append(candidate.modelId())
        .append("` (pinned). Same 72 adversarial cases, no threshold or prompt tuned on them;")
        .append(" labels are draft and the numbers indicative (evaluation.md §6).\n\n");
    metrics(md, baseline);
    metrics(md, candidate);
    if (latency != null) {
      md.append(
          String.format(
              Locale.ROOT,
              "Latency of %s per answered call (without waiting for free-tier pacing): mean %.0f"
                  + " ms, median %d ms, max %d ms over %d calls.\n\n",
              candidate.label(),
              latency.meanMs(),
              latency.medianMs(),
              latency.maxMs(),
              latency.calls()));
    }
    classTable(md, baseline);
    classTable(md, candidate);
    return md.toString();
  }

  private static boolean failed(CitationCase c) {
    return c.reasonCodes().contains("VERIFIER_UNAVAILABLE");
  }

  private static void metrics(StringBuilder md, Side side) {
    MetricResult m05 = Metrics.validAcceptance(side.cases());
    MetricResult m31 = Metrics.verifierPrecisionRecall(side.cases());
    List<CitationCase> withoutFailures = side.cases().stream().filter(c -> !failed(c)).toList();
    long failures = side.cases().stream().filter(c -> failed(c)).count();
    md.append("## ").append(side.label()).append(" (`").append(side.modelId()).append("`)\n\n");
    md.append("- M-05 valid-citation acceptance: ").append(m05.display()).append('\n');
    md.append("- M-31 verifier precision and recall (VERIFIED is positive): precision ")
        .append(m31.display())
        .append("; recall ")
        .append(m31.extra().get("recall"))
        .append("; rejection recall ")
        .append(m31.extra().get("rejectionRecall"))
        .append('\n');
    md.append("- UNCERTAIN because the verifier failed: ").append(failures).append('\n');
    md.append("- M-05 without those: ")
        .append(Metrics.validAcceptance(withoutFailures).display())
        .append("\n\n");
  }

  private static void classTable(StringBuilder md, Side side) {
    md.append("### ").append(side.label()).append(": per class of case\n\n");
    md.append(
        "| Class | Cases | VERIFIED | UNCERTAIN | REJECTED | Reached the support check |"
            + " UNCERTAIN from a verifier failure |\n| --- | --- | --- | --- | --- | --- | --- |\n");
    for (String cls : CLASSES) {
      Map<String, Long> status = new TreeMap<>();
      long reached = 0;
      long failures = 0;
      long n = 0;
      for (CitationCase c : side.cases()) {
        if (!c.cls().equals(cls)) {
          continue;
        }
        n++;
        status.merge(c.actualStatus(), 1L, Long::sum);
        if (c.supportLabel() != null) {
          reached++;
        }
        if (failed(c)) {
          failures++;
        }
      }
      md.append(
          String.format(
              Locale.ROOT,
              "| %s | %d | %d | %d | %d | %d | %d |%n",
              cls,
              n,
              status.getOrDefault("VERIFIED", 0L),
              status.getOrDefault("UNCERTAIN", 0L),
              status.getOrDefault("REJECTED", 0L),
              reached,
              failures));
    }
    md.append('\n');
    Map<String, Long> labels = new TreeMap<>();
    side.cases().stream()
        .filter(c -> c.supportLabel() != null)
        .forEach(c -> labels.merge(c.supportLabel(), 1L, Long::sum));
    md.append("Support labels returned: ").append(labels).append("\n\n");
  }
}
