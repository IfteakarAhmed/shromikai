package bd.shromikai.eval;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

import bd.shromikai.eval.EvalResults.AnalysisCase;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.eval.EvalResults.ClaimRecord;
import bd.shromikai.eval.EvalResults.PredictedFinding;
import bd.shromikai.eval.EvalResults.ShownCitation;
import bd.shromikai.eval.Labels.GoldRisk;
import bd.shromikai.testsupport.Requirement;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-80: each metric of evaluation.md §6 on toy data with answers computed by hand (the Wilson
 * intervals and the weighted κ were checked with an independent script).
 */
@Tag("unit")
@Requirement("FR-80")
class MetricFormulaTest {

  // ---------------------------------------------------------------- statistics (§10)

  @Test
  void shouldComputeTheWilsonScoreInterval() {
    assertThat(Stats.wilson(55, 55)[0]).isCloseTo(0.9347, within(0.0001));
    assertThat(Stats.wilson(55, 55)[1]).isCloseTo(1.0, within(0.0001));
    assertThat(Stats.wilson(23, 25)[0]).isCloseTo(0.7503, within(0.0001));
    assertThat(Stats.wilson(23, 25)[1]).isCloseTo(0.9778, within(0.0001));
    assertThat(Stats.wilson(0, 10)[1]).isCloseTo(0.2775, within(0.0001));
    assertThat(Stats.wilson(1, 3)[0]).isCloseTo(0.0615, within(0.0001));
  }

  @Test
  void shouldHaveNoIntervalForAnEmptySample() {
    assertThat(Stats.wilson(0, 0)).isNull();
  }

  @Test
  void shouldTakePercentilesByNearestRank() {
    List<Double> values = List.of(15.0, 20.0, 35.0, 40.0, 50.0);
    assertThat(Stats.nearestRank(values, 0.5)).isEqualTo(35.0);
    assertThat(Stats.nearestRank(values, 0.95)).isEqualTo(50.0);
    assertThat(Stats.nearestRank(values, 0.30)).isEqualTo(20.0);
    assertThat(Stats.nearestRank(List.of(7.0), 0.95)).isEqualTo(7.0);
    assertThat(Stats.nearestRank(List.of(), 0.5)).isNaN();
  }

  @Test
  void shouldComputeJaccard() {
    assertThat(Stats.jaccard(Set.of("a", "b", "c"), Set.of("b", "c", "d"))).isEqualTo(0.5);
    assertThat(Stats.jaccard(Set.of(), Set.of())).isEqualTo(1.0);
    assertThat(Stats.jaccard(Set.of("a"), Set.of())).isEqualTo(0.0);
  }

  @Test
  void shouldComputeQuadraticWeightedKappa() {
    int[] a = {0, 1, 2, 3, 2, 1};
    int[] b = {0, 2, 2, 3, 1, 1};
    assertThat(Stats.quadraticKappa(a, b, 4)).isCloseTo(0.8182, within(0.0001));
    assertThat(Stats.quadraticKappa(new int[] {1, 1}, new int[] {1, 1}, 4)).isNaN();
  }

  @Test
  void shouldFormatEveryProportionWithItsCount() {
    MetricResult r = MetricResult.proportion("M-05", 23, 25, "toy");
    assertThat(r.display()).isEqualTo("0.920 (23 of 25)");
    assertThat(r.ci95()).hasSize(2);
    assertThat(MetricResult.proportion("M-05", 0, 0, "toy").display()).isEqualTo("n = 0");
  }

  // ---------------------------------------------------------------- citation metrics

  private static ShownCitation shown(String id, String status) {
    return new ShownCitation(id, "XX-LAB:" + id + "@original", status);
  }

  private static ClaimRecord claim(String origin, String status, String... reasons) {
    return new ClaimRecord("f1", "XX-LAB:9@original", 1, status, List.of(reasons), origin);
  }

  private static AnalysisCase analysis(
      String contract,
      String system,
      List<PredictedFinding> findings,
      List<ShownCitation> shown,
      List<ClaimRecord> claims) {
    return AnalysisCase.builder(contract, system, "WORKER")
        .findings(findings)
        .shown(shown)
        .claims(claims)
        .build();
  }

  @Test
  void shouldComputeUnverifiedCitationExposure_M01() {
    var ok = analysis("c1", "shromikai", List.of(), List.of(shown("a", "VERIFIED")), List.of());
    var bad =
        analysis(
            "c2",
            "shromikai",
            List.of(),
            List.of(shown("b", "VERIFIED"), shown("c", "UNCERTAIN"), shown("d", "VERIFIED")),
            List.of());

    MetricResult m01 = Metrics.unverifiedExposure(List.of(ok, bad));

    assertThat(m01.count()).isEqualTo(1);
    assertThat(m01.n()).isEqualTo(4);
    assertThat(m01.value()).isEqualTo(0.25);
    assertThat(m01.met()).isFalse();
    assertThat(Metrics.unverifiedExposure(List.of(ok)).met()).isTrue();
  }

  @Test
  void shouldCountShownCitationsOnceByCitationId_M01() {
    var twice =
        analysis(
            "c1",
            "shromikai",
            List.of(),
            List.of(shown("a", "VERIFIED"), shown("a", "VERIFIED")),
            List.of());
    assertThat(Metrics.unverifiedExposure(List.of(twice)).n()).isEqualTo(1);
  }

  @Test
  void shouldComputeTheObjectiveFabricationRate_M03() {
    var base =
        analysis(
            "c1",
            "baseline",
            List.of(),
            List.of(),
            List.of(
                claim("BASELINE", "REJECTED", "SECTION_NOT_FOUND"),
                claim("BASELINE", "REJECTED", "QUOTE_BELOW_THRESHOLD"),
                claim("BASELINE", "UNCERTAIN", "SUPPORT_UNRELATED"),
                claim("BASELINE", "VERIFIED")));

    MetricResult m03 = Metrics.objectiveFabrication(List.of(base), "BASELINE");

    // Section missing and quote not in the section count; an unsupported claim is a judgement.
    assertThat(m03.count()).isEqualTo(2);
    assertThat(m03.n()).isEqualTo(4);
  }

  @Test
  void shouldSayWhatKindOfKeyAnUnresolvedCitationHas_M03() {
    assertThat(Metrics.keyShape("BLA-2006:108@amend-2018")).isEqualTo("statute-key");
    assertThat(Metrics.keyShape("BLA:100-102,108,103@2006"))
        .isEqualTo("malformed-statute-reference");
    assertThat(Metrics.keyShape("CONTRACT:4")).isEqualTo("contract-clause-reference");
    assertThat(Metrics.keyShape("CONTRACT:9@v1")).isEqualTo("contract-clause-reference");
    assertThat(Metrics.keyShape("চুক্তি:৩@v1")).isEqualTo("contract-clause-reference");

    var base =
        analysis(
            "c1",
            "baseline",
            List.of(),
            List.of(),
            List.of(
                new ClaimRecord(
                    "b1", "CONTRACT:4", 1, "REJECTED", List.of("SECTION_NOT_FOUND"), "BASELINE"),
                new ClaimRecord(
                    "b1", "BLA:1-2@2006", 1, "REJECTED", List.of("SECTION_NOT_FOUND"), "BASELINE"),
                new ClaimRecord(
                    "b2",
                    "XX-LAB:99@original",
                    1,
                    "REJECTED",
                    List.of("SECTION_NOT_FOUND"),
                    "BASELINE")));
    MetricResult m03 = Metrics.objectiveFabrication(List.of(base), "BASELINE");
    assertThat(m03.extra())
        .containsEntry(
            "unresolvedByKeyShape",
            java.util.Map.of(
                "contract-clause-reference", 1L,
                "malformed-statute-reference", 1L,
                "statute-key", 1L));
  }

  @Test
  void shouldCountCaughtFabricationsAndMisses_M04() {
    List<CitationCase> adversarial =
        List.of(
            new CitationCase("ac-1", "NONEXISTENT_SECTION", "REJECTED", List.of(), null, false),
            new CitationCase("ac-2", "MISQUOTE", "REJECTED", List.of(), null, false),
            new CitationCase("ac-3", "UNRELATED_CLAIM", "VERIFIED", List.of(), "SUPPORTS", false),
            new CitationCase("ac-4", "VALID_CONTROL", "VERIFIED", List.of(), "SUPPORTS", false));
    var base =
        analysis(
            "c1",
            "baseline",
            List.of(),
            List.of(),
            List.of(claim("BASELINE", "REJECTED", "QUOTE_NOT_FOUND")));

    MetricResult m04 = Metrics.fabricationCatch(adversarial, List.of(base));

    assertThat(m04.n()).isEqualTo(4); // 3 invalid adversarial + 1 objective baseline fabrication
    assertThat(m04.count()).isEqualTo(3);
    assertThat(m04.extra()).containsEntry("misses", 1L);
    assertThat(m04.extra()).containsEntry("missedCases", List.of("ac-3"));
    assertThat(m04.met()).isFalse();
  }

  @Test
  void shouldComputeValidCitationAcceptance_M05() {
    List<CitationCase> cases =
        List.of(
            new CitationCase("v1", "VALID_CONTROL", "VERIFIED", List.of(), "SUPPORTS", false),
            new CitationCase("v2", "VALID_CONTROL", "UNCERTAIN", List.of(), "PARTIAL", false),
            new CitationCase("x", "MISQUOTE", "REJECTED", List.of(), null, false));
    MetricResult m05 = Metrics.validAcceptance(cases);
    assertThat(m05.count()).isEqualTo(1);
    assertThat(m05.n()).isEqualTo(2);
  }

  // ---------------------------------------------------------------- matching (§7) and risks

  private static PredictedFinding finding(
      String id,
      List<String> labels,
      String type,
      String severity,
      String verification,
      double confidence,
      List<String> keys) {
    return new PredictedFinding(
        id, labels, type, "CONFLICT", severity, verification, confidence, keys, "LLM");
  }

  private static GoldRisk gold(
      String id, List<String> labels, String type, String severity, List<String> keys) {
    return new GoldRisk(
        id, labels, type, "CONFLICT", severity, false, "BOTH", keys, !keys.isEmpty());
  }

  @Test
  void shouldMatchOneToOneByConfidence() {
    var g1 = gold("G1", List.of("4"), "NOTICE", "HIGH", List.of("XX-LAB:9@original"));
    var g2 = gold("G2", List.of("5"), "WAGES", "MEDIUM", List.of());
    var p1 =
        finding(
            "f1", List.of("4"), "NOTICE", "HIGH", "VERIFIED", 0.9, List.of("XX-LAB:9@original"));
    var p2 =
        finding("f2", List.of("4"), "NOTICE", "LOW", "VERIFIED", 0.5, List.of("XX-LAB:9@original"));
    var p3 = finding("f3", List.of("5"), "WAGES", "MEDIUM", "UNCERTAIN", 0.7, List.of());
    var p4 =
        finding(
            "f4", List.of("4"), "NOTICE", "HIGH", "VERIFIED", 0.95, List.of("XX-LAB:1@original"));

    Map<String, String> pairs = Matching.match(List.of(p1, p2, p3, p4), List.of(g1, g2), "WORKER");

    // f4 is first by confidence but its verified key is not acceptable; f1 then takes G1.
    assertThat(pairs).containsEntry("G1", "f1").containsEntry("G2", "f3").hasSize(2);
  }

  @Test
  void shouldMatchAnOmissionByTypeWithoutClauses() {
    var g = gold("G1", List.of(), "MATERNITY_BENEFIT", "HIGH", List.of());
    var p = finding("f1", List.of(), "MATERNITY_BENEFIT", "HIGH", "UNCERTAIN", 0.6, List.of());
    var other =
        finding("f2", List.of("3"), "MATERNITY_BENEFIT", "HIGH", "UNCERTAIN", 0.9, List.of());
    assertThat(Matching.match(List.of(other, p), List.of(g), "WORKER")).containsEntry("G1", "f1");
  }

  @Test
  void shouldNotMatchARiskOfTheOtherSide() {
    var g =
        new GoldRisk(
            "G1", List.of("4"), "NOTICE", "CONFLICT", "HIGH", false, "EMPLOYER", List.of(), false);
    var p = finding("f1", List.of("4"), "NOTICE", "HIGH", "UNCERTAIN", 0.9, List.of());
    assertThat(Matching.match(List.of(p), List.of(g), "WORKER")).isEmpty();
  }

  @Test
  void shouldNormaliseClauseLabels() {
    assertThat(Matching.normaliseLabel("৪.")).isEqualTo("৪");
    assertThat(Matching.normaliseLabel(" 2) ")).isEqualTo("2");
    assertThat(Matching.normaliseLabel("ধারা ৫")).isEqualTo("৫");
  }

  @Test
  void shouldComputeRecallPrecisionCoverageSeverityAndAbstention_M06_to_M12() {
    var g1 = gold("G1", List.of("4"), "NOTICE", "HIGH", List.of("XX-LAB:9@original"));
    var g2 = gold("G2", List.of("5"), "WAGES", "MEDIUM", List.of());
    var g3 = gold("G3", List.of("6"), "LEAVE", "LOW", List.of("XX-LAB:3@original"));
    var labels = Map.of("c1", List.of(g1, g2, g3));
    var run =
        analysis(
            "c1",
            "shromikai",
            List.of(
                finding(
                    "f1",
                    List.of("4"),
                    "NOTICE",
                    "HIGH",
                    "VERIFIED",
                    0.9,
                    List.of("XX-LAB:9@original")),
                finding("f2", List.of("5"), "WAGES", "HIGH", "UNCERTAIN", 0.7, List.of()),
                finding(
                    "f3",
                    List.of("8"),
                    "OTHER",
                    "LOW",
                    "VERIFIED",
                    0.4,
                    List.of("XX-LAB:1@original"))),
            List.of(),
            List.of());

    RiskMetrics risks = RiskMetrics.of(List.of(run), labels);

    assertThat(risks.recall().count()).isEqualTo(2); // M-06: G1 and G2 of 3
    assertThat(risks.recall().n()).isEqualTo(3);
    assertThat(risks.precisionLowerBound().count()).isEqualTo(2); // M-07: f3 unjudged
    assertThat(risks.precisionLowerBound().n()).isEqualTo(3);
    assertThat(risks.precisionLowerBound().extra()).containsEntry("unjudged", 1L);
    assertThat(risks.threeRiskCoverage().count()).isEqualTo(0); // M-08: 2 matched < 3
    assertThat(risks.severityAgreement().count()).isEqualTo(1); // M-10: G1 equal, G2 not
    assertThat(risks.severityAgreement().n()).isEqualTo(2);
    assertThat(risks.correctAbstention().count()).isEqualTo(1); // M-11: G2 shown UNCERTAIN
    assertThat(risks.correctAbstention().n()).isEqualTo(1);
    assertThat(risks.nonObviousRecall().status()).isEqualTo(MetricResult.Status.NOT_AVAILABLE);
    MetricResult m12 = Metrics.abstentionRate(List.of(run));
    assertThat(m12.count()).isEqualTo(1);
    assertThat(m12.n()).isEqualTo(3);
  }

  // ---------------------------------------------------------------- M-29 to M-31 (indicative)

  @Test
  void shouldComputeRiskF1FromTheSameMatchesAsM06AndM07_M29() {
    var g1 = gold("G1", List.of("4"), "NOTICE", "HIGH", List.of("XX-LAB:9@original"));
    var g2 = gold("G2", List.of("5"), "WAGES", "MEDIUM", List.of());
    var g3 = gold("G3", List.of("6"), "LEAVE", "LOW", List.of("XX-LAB:3@original"));
    var run =
        analysis(
            "c1",
            "shromikai",
            List.of(
                finding(
                    "f1",
                    List.of("4"),
                    "NOTICE",
                    "HIGH",
                    "VERIFIED",
                    0.9,
                    List.of("XX-LAB:9@original")),
                finding("f2", List.of("5"), "WAGES", "HIGH", "UNCERTAIN", 0.7, List.of()),
                finding(
                    "f3",
                    List.of("8"),
                    "OTHER",
                    "LOW",
                    "VERIFIED",
                    0.4,
                    List.of("XX-LAB:1@original"))),
            List.of(),
            List.of());

    RiskMetrics risks = RiskMetrics.of(List.of(run), Map.of("c1", List.of(g1, g2, g3)));

    // TP 2 (G1, G2), FP 1 (f3, unjudged), FN 1 (G3): F1 = 2*2 / (2*2 + 1 + 1) = 4 of 6.
    MetricResult m29 = risks.f1();
    assertThat(m29.id()).isEqualTo("M-29");
    assertThat(m29.count()).isEqualTo(4);
    assertThat(m29.n()).isEqualTo(6);
    assertThat(m29.value()).isCloseTo(2.0 / 3, within(1e-9));
    assertThat(m29.display()).isEqualTo("0.667 (4 of 6)");
    assertThat(m29.ci95()).hasSize(2);
    assertThat(m29.met()).isNull();
    assertThat(m29.extra())
        .containsEntry("tp", 2L)
        .containsEntry("fp", 1L)
        .containsEntry("fn", 1L)
        .containsEntry("unjudged", 1L);
    // Consistent with M-06 and M-07: same TP, same FN and FP.
    assertThat(risks.recall().count()).isEqualTo(2);
    assertThat(risks.recall().n()).isEqualTo(3);
    assertThat(risks.precisionLowerBound().n()).isEqualTo(3);
    assertThat(m29.basis())
        .contains("indicative, draft labels, n=1 analysed runs")
        .contains("lower bound")
        .contains("unjudged");
    assertThat((List<?>) m29.extra().get("perContract")).hasSize(1);
  }

  @Test
  void shouldDropTheWordDraftWhenTheLabelsAreReviewed_M29() {
    var g1 = gold("G1", List.of("4"), "NOTICE", "HIGH", List.of());
    var run =
        analysis(
            "c1",
            "shromikai",
            List.of(finding("f1", List.of("4"), "NOTICE", "HIGH", "UNCERTAIN", 0.9, List.of())),
            List.of(),
            List.of());
    MetricResult m29 = RiskMetrics.of(List.of(run), Map.of("c1", List.of(g1)), false).f1();
    assertThat(m29.display()).isEqualTo("1.000 (2 of 2)");
    assertThat(m29.basis()).contains("indicative").doesNotContain("draft");
  }

  @Test
  void shouldBuildAPerClauseTypeConfusionTable_M30() {
    var confusion = new Metrics.TypeConfusion();
    confusion.add(
        List.of(
            new Metrics.ClauseView("1", "A"),
            new Metrics.ClauseView("2", "B"),
            new Metrics.ClauseView("3", "B"),
            new Metrics.ClauseView("9", "C")),
        List.of(
            new Metrics.ClauseView("1", "A"),
            new Metrics.ClauseView("2", "X"),
            new Metrics.ClauseView("3", "B"),
            new Metrics.ClauseView("4", "C")));

    MetricResult m30 = confusion.result(1, true);

    // Matched by printed label: 1, 2, 3. Correct: 1 (A) and 3 (B). 2 of 3.
    assertThat(m30.id()).isEqualTo("M-30");
    assertThat(m30.count()).isEqualTo(2);
    assertThat(m30.n()).isEqualTo(3);
    assertThat(m30.display()).isEqualTo("0.667 (2 of 3)");
    assertThat(m30.ci95()).hasSize(2);
    assertThat(m30.met()).isFalse(); // target >= 0.85
    assertThat(m30.basis()).contains("indicative, draft labels, n=1 analysed runs");
    @SuppressWarnings("unchecked")
    Map<String, Map<String, Object>> byType =
        (Map<String, Map<String, Object>>) m30.extra().get("byType");
    assertThat(byType).containsOnlyKeys("A", "B", "X");
    assertThat(byType.get("A")).containsEntry("correct", 1L).containsEntry("total", 1L);
    assertThat(byType.get("X")).containsEntry("correct", 0L).containsEntry("total", 1L);
    assertThat(byType.get("X").get("predictedAs")).isEqualTo(Map.of("B", 1L));
  }

  @Test
  void shouldReportNoClauseTypeAccuracyWithoutMatchedClauses_M30() {
    assertThat(new Metrics.TypeConfusion().result(0, true).status())
        .isEqualTo(MetricResult.Status.NOT_AVAILABLE);
  }

  @Test
  void shouldComputeVerifierPrecisionAndRecallWithVerifiedAsPositive_M31() {
    List<CitationCase> cases =
        List.of(
            new CitationCase("v1", "VALID_CONTROL", "VERIFIED", List.of(), "SUPPORTS", false),
            new CitationCase("v2", "VALID_CONTROL", "VERIFIED", List.of(), "SUPPORTS", false),
            new CitationCase("v3", "VALID_CONTROL", "UNCERTAIN", List.of(), "PARTIAL", false),
            new CitationCase("m1", "MISQUOTE", "REJECTED", List.of(), null, false),
            new CitationCase("m2", "MISQUOTE", "REJECTED", List.of(), null, false),
            new CitationCase("u1", "UNRELATED_CLAIM", "UNCERTAIN", List.of(), null, false),
            new CitationCase("u2", "UNRELATED_CLAIM", "VERIFIED", List.of(), null, false));

    MetricResult m31 = Metrics.verifierPrecisionRecall(cases);

    // TP 2, FN 1, FP 1 (u2), TN 3. Precision 2 of 3; recall 2 of 3 (equals M-05).
    assertThat(m31.id()).isEqualTo("M-31");
    assertThat(m31.count()).isEqualTo(2);
    assertThat(m31.n()).isEqualTo(3);
    assertThat(m31.display()).isEqualTo("0.667 (2 of 3)");
    assertThat(m31.ci95()).hasSize(2);
    assertThat(m31.met()).isNull();
    assertThat(m31.basis()).contains("indicative, draft labels, n=7 adversarial cases");
    assertThat(m31.extra())
        .containsEntry("tp", 2L)
        .containsEntry("fp", 1L)
        .containsEntry("fn", 1L)
        .containsEntry("tn", 3L)
        .containsEntry("recall", "0.667 (2 of 3)")
        .containsEntry("recallCount", 2L)
        .containsEntry("recallN", 3L)
        .containsEntry("rejectionRecall", "0.750 (3 of 4)")
        .containsEntry("rejectionPrecision", "0.750 (3 of 4)");
    assertThat(m31.extra().get("recallCi95")).isInstanceOf(List.class);
    assertThat(Metrics.validAcceptance(cases).count()).isEqualTo(m31.extra().get("recallCount"));
    @SuppressWarnings("unchecked")
    Map<String, Map<String, Long>> byClass =
        (Map<String, Map<String, Long>>) m31.extra().get("byClass");
    assertThat(byClass.get("UNRELATED_CLAIM"))
        .containsEntry("UNCERTAIN", 1L)
        .containsEntry("VERIFIED", 1L);
    assertThat(byClass.get("VALID_CONTROL"))
        .containsEntry("VERIFIED", 2L)
        .containsEntry("UNCERTAIN", 1L);
  }

  @Test
  void shouldHaveNoVerifierMetricWithoutAdversarialCases_M31() {
    assertThat(Metrics.verifierPrecisionRecall(List.of()).n()).isZero();
  }

  // ---------------------------------------------------------------- M-33 (indicative)

  private static Metrics.TypeConfusion macroToy() {
    // Pairs (labelled, predicted): A>A, A>A, A>B, B>B, C>D.
    var c = new Metrics.TypeConfusion();
    c.add(
        List.of(
            new Metrics.ClauseView("1", "A"),
            new Metrics.ClauseView("2", "A"),
            new Metrics.ClauseView("3", "B"),
            new Metrics.ClauseView("4", "B"),
            new Metrics.ClauseView("5", "D")),
        List.of(
            new Metrics.ClauseView("1", "A"),
            new Metrics.ClauseView("2", "A"),
            new Metrics.ClauseView("3", "A"),
            new Metrics.ClauseView("4", "B"),
            new Metrics.ClauseView("5", "C")));
    return c;
  }

  @Test
  void shouldComputeMacroF1UnderBothConventionsWithPerTypeSupport_M33() {
    MetricResult m33 = macroToy().macroF1(1, true);

    // A: TP 2, FP 0, FN 1, F1 0.8. B: TP 1, FP 1, FN 0, F1 2/3. C: support 1, TP 0, F1 0.
    // D: predicted only, F1 0. Supported-only = (0.8 + 2/3 + 0) / 3; union = same sum / 4.
    assertThat(m33.id()).isEqualTo("M-33");
    assertThat(m33.status()).isEqualTo(MetricResult.Status.MEASURED);
    assertThat(m33.n()).isEqualTo(5);
    assertThat(m33.value()).isCloseTo((0.8 + 2.0 / 3) / 3, within(1e-9));
    assertThat(m33.met()).isNull();
    assertThat(m33.ci95()).hasSize(2);
    assertThat(m33.basis()).contains("indicative, draft labels, n=1 analysed runs");
    @SuppressWarnings("unchecked")
    Map<String, Object> supported = (Map<String, Object>) m33.extra().get("supportedOnly");
    @SuppressWarnings("unchecked")
    Map<String, Object> union = (Map<String, Object>) m33.extra().get("union");
    assertThat((Double) supported.get("value")).isCloseTo((0.8 + 2.0 / 3) / 3, within(1e-4));
    assertThat(supported).containsEntry("types", 3L).containsEntry("clauses", 5L);
    assertThat(supported.get("display")).isEqualTo("0.489 (3 types, 5 clauses)");
    assertThat((Double) union.get("value")).isCloseTo((0.8 + 2.0 / 3) / 4, within(1e-4));
    assertThat(union).containsEntry("types", 4L).containsEntry("clauses", 5L);
    assertThat(union.get("display")).isEqualTo("0.367 (4 types, 5 clauses)");
    assertThat((List<?>) supported.get("ci95")).hasSize(2);
    assertThat((List<?>) union.get("ci95")).hasSize(2);
    @SuppressWarnings("unchecked")
    Map<String, Map<String, Object>> perType =
        (Map<String, Map<String, Object>>) m33.extra().get("perType");
    assertThat(perType).containsOnlyKeys("A", "B", "C", "D");
    assertThat(perType.get("A"))
        .containsEntry("support", 3L)
        .containsEntry("tp", 2L)
        .containsEntry("fp", 0L)
        .containsEntry("fn", 1L)
        .containsEntry("f1", 0.8);
    assertThat(perType.get("D"))
        .containsEntry("support", 0L)
        .containsEntry("tp", 0L)
        .containsEntry("fp", 1L)
        .containsEntry("fn", 0L)
        .containsEntry("f1", 0.0);
  }

  @Test
  void shouldGiveTheSameBootstrapIntervalOnEveryRun_M33() {
    assertThat(macroToy().macroF1(1, true).extra()).isEqualTo(macroToy().macroF1(1, true).extra());
    assertThat(macroToy().macroF1(1, true).ci95()).isEqualTo(macroToy().macroF1(1, true).ci95());
    var ci = macroToy().macroF1(1, true).ci95();
    assertThat(ci.get(0)).isBetween(0.0, 1.0);
    assertThat(ci.get(1)).isBetween(ci.get(0), 1.0);
  }

  @Test
  void shouldReportNoMacroF1WithoutMatchedClauses_M33() {
    assertThat(new Metrics.TypeConfusion().macroF1(0, true).status())
        .isEqualTo(MetricResult.Status.NOT_AVAILABLE);
  }

  // ---------------------------------------------------------------- segmentation, latency, cost

  @Test
  void shouldComputeBoundaryF1AndTypeAccuracy_M23() {
    var seg =
        Metrics.segmentation(
            List.of(
                new Metrics.ClauseView("1", "A"),
                new Metrics.ClauseView("2", "B"),
                new Metrics.ClauseView("9", "C")),
            List.of(
                new Metrics.ClauseView("1", "A"),
                new Metrics.ClauseView("2", "X"),
                new Metrics.ClauseView("3", "C")));
    // tp 2, fp 1, fn 1: precision 2/3, recall 2/3, F1 2/3; type accuracy 1 of 2 matched.
    assertThat(seg.tp()).isEqualTo(2);
    assertThat(seg.fp()).isEqualTo(1);
    assertThat(seg.fn()).isEqualTo(1);
    assertThat(seg.f1()).isCloseTo(2.0 / 3, within(1e-9));
    assertThat(seg.typeCorrect()).isEqualTo(1);
    assertThat(seg.typeMatched()).isEqualTo(2);
  }

  @Test
  void shouldTakeLatencyAndCostPercentilesOverLiveRunsOnly_M19_M20() {
    var a =
        AnalysisCase.builder("c1", "shromikai", "WORKER")
            .latencyMs(40_000)
            .costMicros(400_000)
            .build();
    var b =
        AnalysisCase.builder("c2", "shromikai", "WORKER")
            .latencyMs(60_000)
            .costMicros(500_000)
            .build();
    var replay =
        AnalysisCase.builder("c3", "shromikai", "WORKER")
            .latencyMs(2_000)
            .costMicros(420_000)
            .recorded(true)
            .build();

    MetricResult m19 = Metrics.latency(List.of(a, b, replay));
    MetricResult m20 = Metrics.cost(List.of(a, b, replay));

    assertThat(m19.n()).isEqualTo(2);
    assertThat(m19.extra()).containsEntry("p50Seconds", 40.0).containsEntry("p95Seconds", 60.0);
    // Cost is priced from token usage, so a replayed run's recorded usage still counts.
    assertThat(m20.n()).isEqualTo(3);
    assertThat(m20.extra()).containsEntry("medianUsd", 0.42).containsEntry("p95Usd", 0.5);
  }

  @Test
  void shouldCountCanaryHitsInCloudBoundRequests_M16() {
    var a =
        AnalysisCase.builder("c1", "shromikai", "WORKER").cloudRequests(12).canaryHits(0).build();
    var b = AnalysisCase.builder("c1", "baseline", "WORKER").cloudRequests(1).canaryHits(2).build();
    MetricResult m16 = Metrics.piiEgress(List.of(a, b));
    assertThat(m16.count()).isEqualTo(2);
    assertThat(m16.n()).isEqualTo(13);
    assertThat(m16.met()).isFalse();
  }

  @Test
  void shouldSayHowManyAnalysesRanAndHowManyFailedClosed_M01_M12() {
    var ok1 = AnalysisCase.builder("c1", "shromikai", "WORKER").build();
    var ok2 = AnalysisCase.builder("c2", "shromikai", "WORKER").build();
    var blocked =
        AnalysisCase.builder("c3", "shromikai", "WORKER")
            .outcome("FAILED")
            .failureCode("privacy-guard-blocked")
            .build();
    var crashed =
        AnalysisCase.builder("c4", "shromikai", "WORKER")
            .outcome("FAILED")
            .failureCode("internal-error")
            .build();

    assertThat(Metrics.unverifiedExposure(List.of(ok1, ok2, blocked)).basis())
        .contains("2 analysed, 1 failed closed")
        .doesNotContain("3 analyses");
    assertThat(Metrics.abstentionRate(List.of(ok1, ok2, blocked, crashed)).basis())
        .contains("2 analysed, 1 failed closed, 1 failed");
    assertThat(Metrics.abstentionRate(List.of(ok1, ok2)).basis()).isEqualTo("2 analysed");
  }

  @Test
  void shouldListLiveAndReplayedCallsPerContractAndNeverCallMixedRunsLive_M19() {
    var full =
        AnalysisCase.builder("c1", "shromikai", "WORKER")
            .latencyMs(85_000)
            .liveCalls(50)
            .replayedCalls(2)
            .build();
    var mixed =
        AnalysisCase.builder("c2", "shromikai", "WORKER")
            .latencyMs(60_000)
            .liveCalls(12)
            .replayedCalls(60)
            .build();

    MetricResult m19 = Metrics.latency(List.of(full, mixed));

    assertThat(m19.basis())
        .contains("mixed live and replayed")
        .contains("c1: 50 live + 2 replayed calls, 85.0 s")
        .contains("c2: 12 live + 60 replayed calls, 60.0 s")
        .doesNotContain("3 live analyses")
        .doesNotContain("replayed runs excluded");
    assertThat(m19.extra()).containsKey("perContract");
  }
}
