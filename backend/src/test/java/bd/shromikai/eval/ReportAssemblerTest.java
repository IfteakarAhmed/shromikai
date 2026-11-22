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
}
