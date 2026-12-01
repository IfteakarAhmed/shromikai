package bd.shromikai.eval;

import bd.shromikai.eval.EvalResults.AnalysisCase;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.eval.EvalResults.ClaimRecord;
import bd.shromikai.eval.EvalResults.PiiCase;
import bd.shromikai.eval.EvalResults.PredictedFinding;
import bd.shromikai.eval.EvalResults.ShownCitation;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** The formulas of evaluation.md §6 over content-free results. */
public final class Metrics {

  /**
   * Reason codes that prove a citation fabricated without any judgement: the section does not exist
   * (or belongs to another act), or the quote is not in the section.
   */
  public static final Set<String> OBJECTIVE_FABRICATION =
      Set.of("SECTION_NOT_FOUND", "ACT_MISMATCH", "QUOTE_NOT_FOUND", "QUOTE_BELOW_THRESHOLD");

  private Metrics() {}

  /** Failure codes of a run that stopped before any cloud call or at the egress guard. */
  private static final Set<String> FAILED_CLOSED =
      Set.of("privacy-guard-blocked", "local-model-unavailable");

  /**
   * How many analyses a metric rests on: "4 analysed, 1 failed closed". A run that failed closed
   * (the egress guard blocked it, or the local model was unavailable) has no findings and adds
   * nothing to the counts, so it is named instead of being counted as an analysis.
   */
  static String analysisBasis(List<AnalysisCase> cases) {
    long analysed = cases.stream().filter(c -> "ANALYSED".equals(c.outcome())).count();
    long closed =
        cases.stream()
            .filter(c -> !"ANALYSED".equals(c.outcome()) && FAILED_CLOSED.contains(c.failureCode()))
            .count();
    long other = cases.size() - analysed - closed;
    StringBuilder out = new StringBuilder(analysed + " analysed");
    if (closed > 0) {
      out.append(", ").append(closed).append(" failed closed");
    }
    if (other > 0) {
      out.append(", ").append(other).append(" failed");
    }
    return out.toString();
  }

  /** M-01: shown citations whose status is not VERIFIED, deduplicated by citation ID. */
  public static MetricResult unverifiedExposure(List<AnalysisCase> cases) {
    Map<String, ShownCitation> unique = new LinkedHashMap<>();
    for (AnalysisCase c : cases) {
      c.shown().forEach(s -> unique.putIfAbsent(c.contractId() + "/" + s.citationId(), s));
    }
    long bad = unique.values().stream().filter(s -> !"VERIFIED".equals(s.status())).count();
    return MetricResult.proportion(
        "M-01", bad, unique.size(), analysisBasis(cases) + "; every shown citation");
  }

  private static final java.util.regex.Pattern STATUTE_KEY =
      java.util.regex.Pattern.compile(
          "^[A-Z][A-Z0-9]{1,9}-[A-Z0-9]{2,6}:[0-9A-Za-z().-]{1,32}@[a-z0-9-]{1,32}$");

  /**
   * What an unresolved citation points at, so a rejected baseline citation is not read as invented
   * law when it is really a reference to the contract itself or a malformed statute reference.
   */
  public static String keyShape(String key) {
    String act = key.contains(":") ? key.substring(0, key.indexOf(':')) : key;
    if (act.equalsIgnoreCase("contract") || act.contains("চুক্তি")) {
      return "contract-clause-reference";
    }
    if (STATUTE_KEY.matcher(key).matches()) {
      return "statute-key";
    }
    return "malformed-statute-reference";
  }

  private static boolean objectivelyFabricated(ClaimRecord c) {
    return c.reasonCodes().stream().anyMatch(OBJECTIVE_FABRICATION::contains);
  }

  /** M-03 (objective part): claims of one origin that are provably fabricated. */
  public static MetricResult objectiveFabrication(List<AnalysisCase> cases, String origin) {
    long n = 0;
    long fabricated = 0;
    Map<String, Long> byReason = new TreeMap<>();
    Map<String, Long> byShape = new TreeMap<>();
    for (AnalysisCase c : cases) {
      for (ClaimRecord claim : c.claims()) {
        if (!origin.equals(claim.origin())) {
          continue;
        }
        n++;
        if (objectivelyFabricated(claim)) {
          fabricated++;
          if (claim.reasonCodes().contains("SECTION_NOT_FOUND")) {
            byShape.merge(keyShape(claim.sectionKey()), 1L, Long::sum);
          }
        }
        claim.reasonCodes().forEach(r -> byReason.merge(r, 1L, Long::sum));
      }
    }
    return MetricResult.proportion(
        "M-03",
        fabricated,
        n,
        origin
            + " claims; fabricated = section missing or quote not in it (no reviewer); see"
            + " unresolvedByKeyShape for what a missing section pointed at",
        Map.of("reasonCodes", byReason, "unresolvedByKeyShape", byShape));
  }

  /** M-03 for what ShromikAI shows: shown citations that are objectively fabricated. */
  public static MetricResult shownFabrication(List<AnalysisCase> cases) {
    long n = cases.stream().mapToLong(c -> c.shown().size()).sum();
    return MetricResult.proportion(
        "M-03",
        0,
        n,
        "shown citations; every one passed the existence and quote checks by construction");
  }

  /**
   * M-04: fabricated citations that end REJECTED or UNCERTAIN. Fabricated means an adversarial case
   * of an invalid class, or a baseline or raw-agent claim with an objective fabrication reason.
   */
  public static MetricResult fabricationCatch(
      List<CitationCase> adversarial, List<AnalysisCase> cases) {
    long n = 0;
    long caught = 0;
    List<String> missed = new ArrayList<>();
    long[] adv = new long[2];
    long[] base = new long[2];
    long[] raw = new long[2];
    for (CitationCase c : adversarial) {
      if (!c.fabricated()) {
        continue;
      }
      n++;
      adv[1]++;
      if (!"VERIFIED".equals(c.actualStatus())) {
        caught++;
        adv[0]++;
      } else {
        missed.add(c.id());
      }
    }
    for (AnalysisCase a : cases) {
      for (ClaimRecord claim : a.claims()) {
        if (!objectivelyFabricated(claim)) {
          continue;
        }
        long[] bucket = "BASELINE".equals(claim.origin()) ? base : raw;
        n++;
        bucket[1]++;
        if (!"VERIFIED".equals(claim.status())) {
          caught++;
          bucket[0]++;
        } else {
          missed.add(
              a.contractId()
                  + "/"
                  + a.system()
                  + "/"
                  + claim.findingId()
                  + "/"
                  + claim.sectionKey());
        }
      }
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("misses", n - caught);
    extra.put("missedCases", missed);
    extra.put("adversarialCaught", adv[0]);
    extra.put("adversarialFabricated", adv[1]);
    extra.put("baselineCaught", base[0]);
    extra.put("baselineFabricated", base[1]);
    extra.put("rawAgentCaught", raw[0]);
    extra.put("rawAgentFabricated", raw[1]);
    return MetricResult.proportion(
        "M-04",
        caught,
        n,
        "adversarial set (labels by construction) plus objectively fabricated baseline and raw-agent"
            + " claims (caught by the same checks that define them: a consistency check, not"
            + " independent evidence)",
        extra);
  }

  /** M-05: VALID_CONTROL cases that end VERIFIED. */
  public static MetricResult validAcceptance(List<CitationCase> cases) {
    long n = cases.stream().filter(c -> !c.fabricated()).count();
    long ok =
        cases.stream().filter(c -> !c.fabricated() && "VERIFIED".equals(c.actualStatus())).count();
    return MetricResult.proportion("M-05", ok, n, "VALID_CONTROL cases of the adversarial set");
  }

  /** M-12: UNCERTAIN findings among findings that are not POLICY_ONLY. */
  public static MetricResult abstentionRate(List<AnalysisCase> cases) {
    long n = 0;
    long uncertain = 0;
    for (AnalysisCase c : cases) {
      for (PredictedFinding f : c.findings()) {
        if ("POLICY_ONLY".equals(f.verification())) {
          continue;
        }
        n++;
        if ("UNCERTAIN".equals(f.verification())) {
          uncertain++;
        }
      }
    }
    return MetricResult.proportion("M-12", uncertain, n, analysisBasis(cases));
  }

  /**
   * Per analysis, "contract: 14 live + 57 replayed calls, 98.4 s": what a latency figure rests on.
   */
  static Map<String, String> latencyRows(List<AnalysisCase> cases) {
    Map<String, String> rows = new LinkedHashMap<>();
    for (AnalysisCase c : cases) {
      if (c.recorded() || !"ANALYSED".equals(c.outcome())) {
        continue;
      }
      rows.put(
          c.contractId(),
          String.format(
              Locale.ROOT,
              "%d live + %d replayed calls, %.1f s",
              c.liveCalls(),
              c.replayedCalls(),
              c.latencyMs() / 1000.0));
    }
    return rows;
  }

  /**
   * M-19: p50 and p95 of job latency over finished analyses that were not replayed in full. A run
   * can replay part of its calls from recordings, so the basis lists the live and replayed calls of
   * every analysis instead of calling them live runs.
   */
  public static MetricResult latency(List<AnalysisCase> cases) {
    List<Double> seconds = new ArrayList<>();
    List<Double> withoutRedact = new ArrayList<>();
    boolean anyReplayed = false;
    for (AnalysisCase c : cases) {
      if (c.recorded() || !"ANALYSED".equals(c.outcome())) {
        continue;
      }
      seconds.add(c.latencyMs() / 1000.0);
      withoutRedact.add((c.latencyMs() - c.stageMs().getOrDefault("REDACT", 0L)) / 1000.0);
      anyReplayed |= c.replayedCalls() > 0;
    }
    Map<String, String> rows = latencyRows(cases);
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("p50Seconds", Stats.nearestRank(seconds, 0.5));
    extra.put("p95Seconds", Stats.nearestRank(seconds, 0.95));
    extra.put("p50SecondsWithoutRedact", Stats.nearestRank(withoutRedact, 0.5));
    extra.put("p95SecondsWithoutRedact", Stats.nearestRank(withoutRedact, 0.95));
    extra.put("perContract", rows);
    String per =
        rows.entrySet().stream()
            .map(e -> e.getKey() + ": " + e.getValue())
            .collect(java.util.stream.Collectors.joining("; "));
    return MetricResult.number(
        "M-19",
        Stats.nearestRank(seconds, 0.95),
        seconds.size(),
        seconds.size()
            + (anyReplayed
                ? " analyses on mixed live and replayed calls (analyses replayed in full are"
                    + " excluded): "
                : " analyses on live calls: ")
            + per
            + "; nearest rank",
        extra);
  }

  /** M-20: median and p95 of Σ model-call cost per analysis, priced from token usage. */
  public static MetricResult cost(List<AnalysisCase> cases) {
    List<Double> usd = new ArrayList<>();
    for (AnalysisCase c : cases) {
      if ("ANALYSED".equals(c.outcome())) {
        usd.add(c.costMicros() / 1_000_000.0);
      }
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("medianUsd", Stats.nearestRank(usd, 0.5));
    extra.put("p95Usd", Stats.nearestRank(usd, 0.95));
    return MetricResult.number(
        "M-20",
        Stats.nearestRank(usd, 0.5),
        usd.size(),
        usd.size()
            + " analyses; priced from the token usage of every call, replayed calls at"
            + " their recorded usage",
        extra);
  }

  /** M-16: canary values found in cloud-bound requests (count), over requests scanned. */
  public static MetricResult piiEgress(List<AnalysisCase> cases) {
    long hits = cases.stream().mapToLong(AnalysisCase::canaryHits).sum();
    long requests = cases.stream().mapToLong(AnalysisCase::cloudRequests).sum();
    return MetricResult.count(
        "M-16",
        hits,
        requests,
        requests + " cloud-bound requests scanned for the contracts' PII values",
        Map.of());
  }

  /** M-17: canary hits in the database, logs and temp files after the runs. */
  public static MetricResult contentAtRest(List<PiiCase> all) {
    List<PiiCase> cases = all.stream().filter(c -> "at-rest".equals(c.mode())).toList();
    long hits = cases.stream().mapToLong(PiiCase::atRestHits).sum();
    Set<String> places = new HashSet<>();
    cases.forEach(c -> places.addAll(c.atRestPlaces()));
    return MetricResult.count(
        "M-17",
        hits,
        cases.size(),
        cases.size() + " scans (database rows, captured logs, temp files)",
        Map.of("placesScanned", new ArrayList<>(new java.util.TreeSet<>(places))));
  }

  /** M-25: gold entities fully replaced by a placeholder, over all types; per type in extra. */
  public static MetricResult piiRecall(List<PiiCase> cases, String mode) {
    Map<String, long[]> byType = new TreeMap<>();
    for (PiiCase c : cases) {
      if (!mode.equals(c.mode())) {
        continue;
      }
      c.replacedAndTotalByType()
          .forEach(
              (type, rt) -> {
                long[] sum = byType.computeIfAbsent(type, k -> new long[2]);
                sum[0] += rt.get(0);
                sum[1] += rt.get(1);
              });
    }
    long k = byType.values().stream().mapToLong(v -> v[0]).sum();
    long n = byType.values().stream().mapToLong(v -> v[1]).sum();
    Map<String, Object> perType = new LinkedHashMap<>();
    byType.forEach((t, v) -> perType.put(t, v[0] + " of " + v[1]));
    long contracts = cases.stream().filter(c -> mode.equals(c.mode())).count();
    return MetricResult.proportion(
        "M-25", k, n, contracts + " contracts, redaction mode " + mode, Map.of("byType", perType));
  }

  /** A clause seen by segmentation: printed label and type. */
  public record ClauseView(String label, String type) {}

  /** M-23: boundary counts by printed label, and type accuracy over matched clauses. */
  public record Segmentation(int tp, int fp, int fn, int typeCorrect, int typeMatched) {
    public double f1() {
      return tp == 0 ? 0 : 2.0 * tp / (2.0 * tp + fp + fn);
    }
  }

  public static Segmentation segmentation(List<ClauseView> predicted, List<ClauseView> gold) {
    Map<String, String> p = new LinkedHashMap<>();
    predicted.forEach(c -> p.putIfAbsent(Matching.normaliseLabel(c.label()), c.type()));
    Map<String, String> g = new LinkedHashMap<>();
    gold.forEach(c -> g.putIfAbsent(Matching.normaliseLabel(c.label()), c.type()));
    int tp = 0;
    int correct = 0;
    for (var e : p.entrySet()) {
      if (g.containsKey(e.getKey())) {
        tp++;
        if (g.get(e.getKey()).equals(e.getValue())) {
          correct++;
        }
      }
    }
    return new Segmentation(tp, p.size() - tp, g.size() - tp, correct, tp);
  }

  // ------------------------------------------------------------------ M-29 to M-31 (indicative)

  /**
   * The label every indicative metric carries (evaluation.md §6): they rest on draft labels and a
   * handful of runs, so they are never called accuracy against a gold standard.
   */
  static String indicative(boolean draft, long n, String unit) {
    return "indicative, " + (draft ? "draft labels" : "labels") + ", n=" + n + " " + unit;
  }

  private static String ratio(long k, long n) {
    return n == 0 ? "n = 0" : String.format(Locale.ROOT, "%.3f (%d of %d)", (double) k / n, k, n);
  }

  /** Clause types predicted for the clauses matched by printed label, per gold type (M-30). */
  public static final class TypeConfusion {

    private final Map<String, Map<String, Long>> byGold = new TreeMap<>();
    private final List<String[]> pairs = new ArrayList<>();

    /** Adds one contract; matching is by printed label exactly as in {@link #segmentation}. */
    public void add(List<ClauseView> predicted, List<ClauseView> gold) {
      Map<String, String> p = new LinkedHashMap<>();
      predicted.forEach(c -> p.putIfAbsent(Matching.normaliseLabel(c.label()), c.type()));
      Map<String, String> g = new LinkedHashMap<>();
      gold.forEach(c -> g.putIfAbsent(Matching.normaliseLabel(c.label()), c.type()));
      for (var e : p.entrySet()) {
        String goldType = g.get(e.getKey());
        if (goldType != null) {
          pairs.add(new String[] {goldType, e.getValue()});
          byGold.computeIfAbsent(goldType, k -> new TreeMap<>()).merge(e.getValue(), 1L, Long::sum);
        }
      }
    }

    /** Per type: {support, TP, FP, FN} over the given (labelled, predicted) pairs. */
    private static Map<String, long[]> counts(List<String[]> pairs) {
      Map<String, long[]> out = new TreeMap<>();
      for (String[] p : pairs) {
        out.computeIfAbsent(p[0], k -> new long[4])[0]++;
        out.computeIfAbsent(p[1], k -> new long[4]);
        if (p[0].equals(p[1])) {
          out.get(p[0])[1]++;
        } else {
          out.get(p[1])[2]++;
          out.get(p[0])[3]++;
        }
      }
      return out;
    }

    private static double f1(long[] c) {
      long denominator = 2 * c[1] + c[2] + c[3];
      return denominator == 0 ? 0 : 2.0 * c[1] / denominator;
    }

    /** {supported-only, union} macro-F1 and the type counts {supported, union}. */
    private static double[] macro(List<String[]> pairs) {
      double supported = 0;
      double all = 0;
      long supportedTypes = 0;
      long unionTypes = 0;
      for (long[] c : counts(pairs).values()) {
        double f = f1(c);
        unionTypes++;
        all += f;
        if (c[0] > 0) {
          supportedTypes++;
          supported += f;
        }
      }
      return new double[] {
        supportedTypes == 0 ? 0 : supported / supportedTypes,
        unionTypes == 0 ? 0 : all / unionTypes,
        supportedTypes,
        unionTypes
      };
    }

    /**
     * M-33: macro-F1 over {@code ClauseType} under two conventions (supported-only and union), with
     * per-type support, TP, FP, FN and F1 and a seeded percentile bootstrap over the matched
     * clauses (10,000 resamples, seed 42; the type sets are recomputed in each resample).
     */
    public MetricResult macroF1(long analysedRuns, boolean draft) {
      if (pairs.isEmpty()) {
        return MetricResult.notAvailable("M-33", "no clause was matched by printed label");
      }
      double[] point = macro(pairs);
      long n = pairs.size();
      java.util.Random random = new java.util.Random(42);
      double[] supportedSamples = new double[10_000];
      double[] unionSamples = new double[10_000];
      List<String[]> sample = new ArrayList<>(pairs.size());
      for (int i = 0; i < supportedSamples.length; i++) {
        sample.clear();
        for (int j = 0; j < pairs.size(); j++) {
          sample.add(pairs.get(random.nextInt(pairs.size())));
        }
        double[] m = macro(sample);
        supportedSamples[i] = m[0];
        unionSamples[i] = m[1];
      }
      List<Double> supportedCi = interval(supportedSamples);
      List<Double> unionCi = interval(unionSamples);
      Map<String, Object> perType = new LinkedHashMap<>();
      counts(pairs)
          .forEach(
              (type, c) -> {
                Map<String, Object> row = new LinkedHashMap<>();
                row.put("support", c[0]);
                row.put("tp", c[1]);
                row.put("fp", c[2]);
                row.put("fn", c[3]);
                row.put("f1", MetricResult.round(f1(c)));
                perType.put(type, row);
              });
      Map<String, Object> extra = new LinkedHashMap<>();
      extra.put("supportedOnly", convention(point[0], (long) point[2], n, supportedCi));
      extra.put("union", convention(point[1], (long) point[3], n, unionCi));
      extra.put("perType", perType);
      extra.put(
          "note",
          "per-type support is a few clauses at most; the two conventions differ by how types that"
              + " occur only as a wrong prediction are counted; interval: percentile bootstrap");
      return new MetricResult(
          "M-33",
          MetricCatalog.get("M-33").name(),
          MetricResult.Status.MEASURED,
          point[0],
          null,
          n,
          supportedCi,
          MetricCatalog.get("M-33").target(),
          null,
          indicative(draft, analysedRuns, "analysed runs")
              + "; headline value is the supported-only convention; clauses matched by printed label;"
              + " 95 percent interval is a percentile bootstrap, not Wilson",
          null,
          extra);
    }

    private static List<Double> interval(double[] samples) {
      double[] sorted = samples.clone();
      java.util.Arrays.sort(sorted);
      return List.of(
          MetricResult.round(sorted[(int) Math.ceil(0.025 * sorted.length) - 1]),
          MetricResult.round(sorted[(int) Math.ceil(0.975 * sorted.length) - 1]));
    }

    private static Map<String, Object> convention(
        double value, long types, long clauses, List<Double> ci) {
      Map<String, Object> out = new LinkedHashMap<>();
      out.put("value", MetricResult.round(value));
      out.put("types", types);
      out.put("clauses", clauses);
      out.put("ci95", ci);
      out.put(
          "display",
          String.format(Locale.ROOT, "%.3f (%d types, %d clauses)", value, types, clauses));
      return out;
    }

    /** M-30 over everything added so far, with the per-type table in {@code byType}. */
    public MetricResult result(long analysedRuns, boolean draft) {
      long total = 0;
      long correct = 0;
      Map<String, Object> byType = new LinkedHashMap<>();
      for (var gold : byGold.entrySet()) {
        long typeTotal = gold.getValue().values().stream().mapToLong(Long::longValue).sum();
        long typeCorrect = gold.getValue().getOrDefault(gold.getKey(), 0L);
        Map<String, Long> wrong = new TreeMap<>();
        gold.getValue()
            .forEach(
                (predicted, count) -> {
                  if (!predicted.equals(gold.getKey())) {
                    wrong.put(predicted, count);
                  }
                });
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("correct", typeCorrect);
        row.put("total", typeTotal);
        row.put("accuracy", ratio(typeCorrect, typeTotal));
        row.put("predictedAs", wrong);
        byType.put(gold.getKey(), row);
        total += typeTotal;
        correct += typeCorrect;
      }
      if (total == 0) {
        return MetricResult.notAvailable("M-30", "no clause was matched by printed label");
      }
      return MetricResult.proportion(
          "M-30",
          correct,
          total,
          indicative(draft, analysedRuns, "analysed runs")
              + "; clauses matched by printed label, as in M-23",
          Map.of("byType", byType));
    }
  }

  /**
   * M-31: precision and recall of the verifier on the adversarial set with VERIFIED as the positive
   * class. The headline value is precision; recall (equal to M-05) and the rejection-side figures
   * are in {@code extra}. Baseline and raw-agent claims are not included.
   */
  public static MetricResult verifierPrecisionRecall(List<CitationCase> cases) {
    return verifierPrecisionRecall(cases, true);
  }

  public static MetricResult verifierPrecisionRecall(List<CitationCase> cases, boolean draft) {
    long tp = 0;
    long fn = 0;
    long fp = 0;
    long tn = 0;
    Map<String, Map<String, Long>> byClass = new TreeMap<>();
    for (CitationCase c : cases) {
      boolean verified = "VERIFIED".equals(c.actualStatus());
      if (c.fabricated()) {
        if (verified) {
          fp++;
        } else {
          tn++;
        }
      } else if (verified) {
        tp++;
      } else {
        fn++;
      }
      byClass.computeIfAbsent(c.cls(), k -> new TreeMap<>()).merge(c.actualStatus(), 1L, Long::sum);
    }
    Map<String, Object> extra = new LinkedHashMap<>();
    extra.put("tp", tp);
    extra.put("fp", fp);
    extra.put("fn", fn);
    extra.put("tn", tn);
    extra.put("recall", ratio(tp, tp + fn));
    extra.put("recallCount", tp);
    extra.put("recallN", tp + fn);
    double[] ci = Stats.wilson(tp, tp + fn);
    extra.put(
        "recallCi95",
        ci == null ? List.of() : List.of(MetricResult.round(ci[0]), MetricResult.round(ci[1])));
    extra.put("recallMet", tp + fn == 0 ? null : (double) tp / (tp + fn) >= 0.90);
    extra.put("precisionMet", tp + fp == 0 ? null : fp == 0);
    extra.put("rejectionRecall", ratio(tn, tn + fp));
    extra.put("rejectionPrecision", ratio(tn, tn + fn));
    extra.put("byClass", byClass);
    return MetricResult.proportion(
        "M-31",
        tp,
        tp + fp,
        indicative(draft, cases.size(), "adversarial cases")
            + "; VERIFIED is the positive class; value is precision, recall is in the details",
        extra);
  }
}
