package bd.shromikai.eval;

import bd.shromikai.eval.EvalResults.AnalysisCase;
import bd.shromikai.eval.EvalResults.PredictedFinding;
import bd.shromikai.eval.Labels.GoldRisk;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * M-06 to M-11 from the matches of §7. Without a reviewer, predictions that match no gold risk stay
 * unjudged: M-07 and M-08 are therefore lower bounds (an unjudged prediction counts as not valid),
 * and the report says so.
 */
public record RiskMetrics(
    MetricResult recall,
    MetricResult precisionLowerBound,
    MetricResult threeRiskCoverage,
    MetricResult nonObviousRecall,
    MetricResult severityAgreement,
    MetricResult correctAbstention,
    MetricResult f1) {

  private static final List<String> SEVERITY = List.of("LOW", "MEDIUM", "HIGH", "CRITICAL");

  /** Over the runs of one system whose contract has labels. */
  public static RiskMetrics of(List<AnalysisCase> runs, Map<String, List<GoldRisk>> labels) {
    return of(runs, labels, true);
  }

  /** As above; {@code draft} says whether the labels are unreviewed (the indicative label). */
  public static RiskMetrics of(
      List<AnalysisCase> runs, Map<String, List<GoldRisk>> labels, boolean draft) {
    List<Map<String, Object>> perContract = new ArrayList<>();
    long gold = 0;
    long matched = 0;
    long predicted = 0;
    long nonObvious = 0;
    long nonObviousMatched = 0;
    long coveredRuns = 0;
    long labelledRuns = 0;
    long abstainGold = 0;
    long abstained = 0;
    List<int[]> severityPairs = new ArrayList<>();
    for (AnalysisCase run : runs) {
      List<GoldRisk> risks = labels.get(run.contractId());
      if (risks == null || !"ANALYSED".equals(run.outcome())) {
        continue;
      }
      labelledRuns++;
      List<GoldRisk> relevant =
          risks.stream()
              .filter(g -> g.side().equals("BOTH") || g.side().equals(run.side()))
              .toList();
      Map<String, String> pairs = Matching.match(run.findings(), relevant, run.side());
      Map<String, PredictedFinding> byId = new HashMap<>();
      run.findings().forEach(f -> byId.put(f.id(), f));
      gold += relevant.size();
      matched += pairs.size();
      long countable =
          run.findings().stream().filter(f -> !"POLICY_ONLY".equals(f.verification())).count();
      predicted += countable;
      Map<String, Object> row = new java.util.LinkedHashMap<>();
      row.put("contract", run.contractId());
      row.put("side", run.side());
      row.put("tp", (long) pairs.size());
      row.put("fp", countable - pairs.size());
      row.put("fn", (long) (relevant.size() - pairs.size()));
      perContract.add(row);
      if (pairs.size() >= 3) {
        coveredRuns++;
      }
      for (GoldRisk g : relevant) {
        String p = pairs.get(g.id());
        if (g.nonObvious()) {
          nonObvious++;
          if (p != null) {
            nonObviousMatched++;
          }
        }
        if (p == null) {
          continue;
        }
        PredictedFinding f = byId.get(p);
        severityPairs.add(
            new int[] {SEVERITY.indexOf(g.severity()), SEVERITY.indexOf(f.severity())});
        if (g.acceptableSectionKeys().isEmpty()) {
          abstainGold++;
          if ("UNCERTAIN".equals(f.verification())) {
            abstained++;
          }
        }
      }
    }
    String basis = labelledRuns + " contract-side runs against draft labels";
    long agree = severityPairs.stream().filter(p -> p[0] == p[1]).count();
    int[] a = severityPairs.stream().mapToInt(p -> p[0]).toArray();
    int[] b = severityPairs.stream().mapToInt(p -> p[1]).toArray();
    double kappa = Stats.quadraticKappa(a, b, SEVERITY.size());
    MetricResult nonObviousResult =
        nonObvious == 0
            ? MetricResult.notAvailable(
                "M-09",
                "no gold risk marked non-obvious belongs to a contract that was analysed in this run")
            : MetricResult.proportion("M-09", nonObviousMatched, nonObvious, basis);
    long fp = predicted - matched;
    long fn = gold - matched;
    Map<String, Object> f1Extra = new java.util.LinkedHashMap<>();
    f1Extra.put("tp", matched);
    f1Extra.put("fp", fp);
    f1Extra.put("fn", fn);
    f1Extra.put("unjudged", fp);
    f1Extra.put("precisionLowerBound", ratio(matched, matched + fp));
    f1Extra.put("recall", ratio(matched, matched + fn));
    f1Extra.put("perContract", perContract);
    f1Extra.put(
        "intervalNote",
        "Wilson interval of 2*TP over 2*TP + FP + FN treated as a proportion; approximate");
    MetricResult f1 =
        MetricResult.proportion(
            "M-29",
            2 * matched,
            2 * matched + fp + fn,
            Metrics.indicative(draft, labelledRuns, "analysed runs")
                + "; lower bound as M-07: "
                + fp
                + " unjudged predictions count as false positives",
            f1Extra);
    return new RiskMetrics(
        MetricResult.proportion("M-06", matched, gold, basis),
        MetricResult.proportion(
            "M-07",
            matched,
            predicted,
            basis + "; unmatched predictions unjudged (no reviewer)",
            Map.of("unjudged", predicted - matched)),
        MetricResult.proportion("M-08", coveredRuns, labelledRuns, basis + "; matched only"),
        nonObviousResult,
        MetricResult.proportion(
            "M-10",
            agree,
            severityPairs.size(),
            basis,
            Double.isNaN(kappa) ? Map.of() : Map.of("quadraticKappa", MetricResult.round(kappa))),
        abstainGold == 0
            ? MetricResult.notAvailable(
                "M-11", "no matched gold risk without an acceptable section in these runs")
            : MetricResult.proportion("M-11", abstained, abstainGold, basis),
        f1);
  }

  private static String ratio(long k, long n) {
    return n == 0
        ? "n = 0"
        : String.format(java.util.Locale.ROOT, "%.3f (%d of %d)", (double) k / n, k, n);
  }
}
