package bd.shromikai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.eval.EvalResults.AnalysisCase;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.eval.EvalResults.ClauseRecord;
import bd.shromikai.eval.EvalResults.PredictedFinding;
import bd.shromikai.eval.EvalResults.ShownCitation;
import bd.shromikai.eval.Labels.GoldClause;
import bd.shromikai.eval.Labels.GoldRisk;
import bd.shromikai.eval.Labels.LabelFile;
import bd.shromikai.testsupport.Requirement;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-80, R-07: results are append-only, so a case that was run again (for example after a harness
 * failure) appears twice. The report counts the latest run of each contract, system and side, and
 * lists the superseded run under failures instead of dropping it silently.
 */
@Tag("unit")
@Requirement("FR-80")
class ReportAssemblerTest {

  @Test
  void shouldCountTheLatestRunAndListTheSupersededOne() {
    AnalysisCase failed =
        AnalysisCase.builder("syn-xx-01", "shromikai", "WORKER")
            .outcome("FAILED")
            .failureCode("internal-error")
            .build();
    AnalysisCase rerun =
        AnalysisCase.builder("syn-xx-01", "shromikai", "WORKER")
            .shown(List.of(new ShownCitation("a", "XX-LAB:9@original", "VERIFIED")))
            .build();
    EvalResults.Bundle results =
        new EvalResults.Bundle(List.of(failed, rerun), List.of(), List.of());

    EvalReport report =
        ReportAssembler.assemble(ReportAssembler.Inputs.forSmoke(results, "r", "toy"));

    MetricResult m01 = report.metricsBySystem().get("shromikai").get("M-01");
    assertThat(m01.n()).isEqualTo(1);
    assertThat(report.failures())
        .anyMatch(
            f ->
                f.contains("superseded")
                    && f.contains("syn-xx-01")
                    && f.contains("internal-error"));
    assertThat(report.failures()).noneMatch(f -> f.startsWith("syn-xx-01 / shromikai: FAILED"));
  }

  @Test
  void shouldSayInTheLimitationsWhenLatencyRestsOnMixedLiveAndReplayedCalls() {
    AnalysisCase mixed =
        AnalysisCase.builder("syn-xx-01", "shromikai", "WORKER")
            .latencyMs(60_000)
            .liveCalls(12)
            .replayedCalls(60)
            .build();
    EvalResults.Bundle results = new EvalResults.Bundle(List.of(mixed), List.of(), List.of());

    EvalReport report =
        ReportAssembler.assemble(ReportAssembler.Inputs.forSmoke(results, "r", "toy"));

    assertThat(report.limitations())
        .anyMatch(
            l ->
                l.contains("Latency (M-19)")
                    && l.contains("mixed live and replayed")
                    && l.contains("syn-xx-01: 12 live + 60 replayed calls"));
  }

  private static LabelFile labels() {
    return new LabelFile(
        "syn-xx-01",
        "draft",
        "test",
        List.of(),
        "r",
        List.of(new GoldClause("1", "PROBATION"), new GoldClause("2", "WAGES")),
        List.of(
            new GoldRisk(
                "G1",
                List.of("1"),
                "PROBATION",
                "CONFLICT",
                "HIGH",
                false,
                "BOTH",
                List.of(),
                false)),
        0);
  }

  private static EvalReport assembleIndicative(List<LabelFile> labels) {
    AnalysisCase run =
        AnalysisCase.builder("syn-xx-01", "shromikai", "WORKER")
            .clauses(List.of(new ClauseRecord("1", "PROBATION"), new ClauseRecord("2", "OVERTIME")))
            .findings(
                List.of(
                    new PredictedFinding(
                        "f1",
                        List.of("1"),
                        "PROBATION",
                        "CONFLICT",
                        "HIGH",
                        "UNCERTAIN",
                        0.9,
                        List.of(),
                        "LLM"),
                    new PredictedFinding(
                        "f2",
                        List.of("2"),
                        "LEAVE",
                        "CONFLICT",
                        "LOW",
                        "UNCERTAIN",
                        0.5,
                        List.of(),
                        "LLM")))
            .build();
    List<CitationCase> citations =
        List.of(
            new CitationCase("v1", "VALID_CONTROL", "VERIFIED", List.of(), "SUPPORTS", true),
            new CitationCase("m1", "MISQUOTE", "REJECTED", List.of(), null, true));
    var results = new EvalResults.Bundle(List.of(run), citations, List.of());
    var base = ReportAssembler.Inputs.forSmoke(results, "r", "toy");
    return ReportAssembler.assemble(
        new ReportAssembler.Inputs(
            results, base.config(), labels, null, List.of(), List.of(), List.of()));
  }

  @Test
  void shouldReportRiskF1ClauseAccuracyAndVerifierPrecisionRecallFromRecordedResults_M29_to_M31() {
    var m = assembleIndicative(List.of(labels())).metricsBySystem().get("shromikai");

    // TP 1 (G1 matched), FP 1 (f2), FN 0: F1 = 2 of 3.
    assertThat(m.get("M-29").display()).isEqualTo("0.667 (2 of 3)");
    assertThat(m.get("M-29").basis()).contains("indicative, draft labels, n=1 analysed runs");
    // Matched clauses 1 and 2; only clause 1 has the right type; same pair as M-23.
    assertThat(m.get("M-30").display()).isEqualTo("0.500 (1 of 2)");
    assertThat(m.get("M-23").extra()).containsEntry("typeAccuracy", "0.500 (1 of 2)");
    assertThat(m.get("M-31").display()).isEqualTo("1.000 (1 of 1)");
    assertThat(m.get("M-31").basis()).contains("n=2 adversarial cases");
  }

  @Test
  void shouldSayWhyM29AndM30AreMissingWithoutLabels_M29_M30() {
    var m = assembleIndicative(List.of()).metricsBySystem().get("shromikai");
    assertThat(m.get("M-29").status()).isEqualTo(MetricResult.Status.NOT_AVAILABLE);
    assertThat(m.get("M-30").status()).isEqualTo(MetricResult.Status.NOT_AVAILABLE);
    assertThat(m.get("M-31").status()).isEqualTo(MetricResult.Status.MEASURED);
  }

  @Test
  void shouldStateTheIndicativeCaveatInTheLimitations_M29_to_M31() {
    assertThat(assembleIndicative(List.of(labels())).limitations())
        .anyMatch(
            l ->
                l.contains("M-29")
                    && l.contains("M-30")
                    && l.contains("M-31")
                    && l.contains("indicative")
                    && l.contains("not accuracy against a gold standard"));
  }

  private static LabelFile labelsFor(String id) {
    return new LabelFile(
        id,
        "draft",
        "test",
        List.of(),
        "r",
        List.of(new GoldClause("1", "PROBATION"), new GoldClause("2", "WAGES")),
        List.of(
            new GoldRisk(
                "G1",
                List.of("1"),
                "PROBATION",
                "CONFLICT",
                "HIGH",
                false,
                "BOTH",
                List.of(),
                false)),
        0);
  }

  private static AnalysisCase languageRun(
      String id, String language, String secondType, boolean extraFinding) {
    var findings = new java.util.ArrayList<PredictedFinding>();
    findings.add(
        new PredictedFinding(
            "f1",
            List.of("1"),
            "PROBATION",
            "CONFLICT",
            "HIGH",
            "UNCERTAIN",
            0.9,
            List.of(),
            "LLM"));
    if (extraFinding) {
      findings.add(
          new PredictedFinding(
              "f2", List.of("2"), "LEAVE", "CONFLICT", "LOW", "UNCERTAIN", 0.5, List.of(), "LLM"));
    }
    return AnalysisCase.builder(id, "shromikai", "WORKER")
        .language(language)
        .clauses(List.of(new ClauseRecord("1", "PROBATION"), new ClauseRecord("2", secondType)))
        .findings(findings)
        .build();
  }

  private static Map<String, MetricResult> assembleTwoLanguages() {
    var results =
        new EvalResults.Bundle(
            List.of(
                languageRun("syn-xx-01", "en", "OVERTIME", true),
                languageRun("syn-xx-02", "bn", "WAGES", false)),
            List.of(),
            List.of());
    var base = ReportAssembler.Inputs.forSmoke(results, "r", "toy");
    return ReportAssembler.assemble(
            new ReportAssembler.Inputs(
                results,
                base.config(),
                List.of(labelsFor("syn-xx-01"), labelsFor("syn-xx-02")),
                null,
                List.of(),
                List.of(),
                List.of()))
        .metricsBySystem()
        .get("shromikai");
  }

  @Test
  @SuppressWarnings("unchecked")
  void shouldSplitRiskF1AndClauseAccuracyByLanguage_M32() {
    var m = assembleTwoLanguages();

    // en: TP 1, FP 1, FN 0 -> 2 of 3; clauses 1 of 2. bn: TP 1, FP 0, FN 0 -> 2 of 2; clauses 2 of
    // 2.
    MetricResult m32 = m.get("M-32");
    assertThat(m32.status()).isEqualTo(MetricResult.Status.MEASURED);
    assertThat(m32.n()).isEqualTo(2);
    assertThat(m32.basis()).contains("indicative, draft labels, n=2 analysed runs");
    var by = (Map<String, Map<String, Object>>) m32.extra().get("byLanguage");
    assertThat(by).containsOnlyKeys("bn", "en");
    assertThat(by.get("en")).containsEntry("analysedRuns", 1L);
    var enRisk = (Map<String, Object>) by.get("en").get("riskF1");
    assertThat(enRisk)
        .containsEntry("display", "0.667 (2 of 3)")
        .containsEntry("count", 2L)
        .containsEntry("n", 3L)
        .containsEntry("tp", 1L)
        .containsEntry("fp", 1L)
        .containsEntry("fn", 0L);
    assertThat((List<?>) enRisk.get("ci95")).hasSize(2);
    var bnRisk = (Map<String, Object>) by.get("bn").get("riskF1");
    assertThat(bnRisk).containsEntry("display", "1.000 (2 of 2)");
    var enClauses = (Map<String, Object>) by.get("en").get("clauseAccuracy");
    assertThat(enClauses).containsEntry("display", "0.500 (1 of 2)");
    assertThat((List<?>) enClauses.get("ci95")).hasSize(2);
    assertThat(((Map<String, Object>) by.get("bn").get("clauseAccuracy")).get("display"))
        .isEqualTo("1.000 (2 of 2)");
    assertThat(m32.extra().get("caveat").toString())
        .contains("confounded")
        .contains("per-language counts")
        .contains("pairId");
    // The two languages together are the overall M-29 and M-30.
    assertThat(m.get("M-29").display()).isEqualTo("0.800 (4 of 5)");
    assertThat(m.get("M-30").display()).isEqualTo("0.750 (3 of 4)");
  }

  @Test
  void shouldComputeMacroF1FromTheSameMatchedClausesAsM30_M33() {
    var m = assembleTwoLanguages();

    // Matched 4 clauses: PROBATION x2 correct, WAGES>WAGES, WAGES>OVERTIME. PROBATION F1 1;
    // WAGES TP 1, FN 1, F1 2/3; OVERTIME predicted only. Supported-only 5/6; union 5/9.
    MetricResult m33 = m.get("M-33");
    assertThat(m33.n()).isEqualTo(m.get("M-30").n());
    assertThat(m33.value()).isCloseTo(5.0 / 6, org.assertj.core.api.Assertions.within(1e-3));
    @SuppressWarnings("unchecked")
    var union = (Map<String, Object>) m33.extra().get("union");
    assertThat((Double) union.get("value"))
        .isCloseTo(5.0 / 9, org.assertj.core.api.Assertions.within(1e-3));
  }

  @Test
  void shouldSayWhyM32AndM33AreMissingWithoutLabels_M32_M33() {
    var results =
        new EvalResults.Bundle(
            List.of(languageRun("syn-xx-01", "en", "WAGES", false)), List.of(), List.of());
    var base = ReportAssembler.Inputs.forSmoke(results, "r", "toy");
    var m =
        ReportAssembler.assemble(
                new ReportAssembler.Inputs(
                    results, base.config(), List.of(), null, List.of(), List.of(), List.of()))
            .metricsBySystem()
            .get("shromikai");
    assertThat(m.get("M-32").status()).isEqualTo(MetricResult.Status.NOT_AVAILABLE);
    assertThat(m.get("M-33").status()).isEqualTo(MetricResult.Status.NOT_AVAILABLE);
  }

  @Test
  void shouldStateTheConfoundedLanguageComparisonInTheLimitations_M32() {
    var results = new EvalResults.Bundle(List.of(), List.of(), List.of());
    var report = ReportAssembler.assemble(ReportAssembler.Inputs.forSmoke(results, "r", "toy"));
    assertThat(report.limitations())
        .anyMatch(
            l ->
                l.contains("M-32")
                    && l.contains("confounded")
                    && l.contains("different contracts")
                    && l.contains("per-language counts"));
    assertThat(report.limitations())
        .anyMatch(
            l -> l.contains("M-33") && l.contains("support") && l.contains("two conventions"));
  }
}
