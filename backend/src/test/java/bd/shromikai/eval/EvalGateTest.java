package bd.shromikai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.eval.EvalResults.AnalysisCase;
import bd.shromikai.eval.EvalResults.CitationCase;
import bd.shromikai.eval.EvalResults.ShownCitation;
import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-83: the hard safety gate of the {@code eval-smoke} job (evaluation.md §13) on recorded
 * results. A seeded regression of each kind turns it red: an unverified citation shown (M-01), a
 * fabricated citation that ends VERIFIED (M-04) and a canary in a cloud-bound request (M-16).
 */
@Tag("unit")
@Requirement("FR-83")
class EvalGateTest {

  @TempDir Path dir;

  private static AnalysisCase clean() {
    return AnalysisCase.builder("syn-xx-01", "shromikai", "WORKER")
        .shown(List.of(new ShownCitation("a", "XX-LAB:9@original", "VERIFIED")))
        .cloudRequests(10)
        .build();
  }

  private static CitationCase caught() {
    return new CitationCase(
        "ac-1", "MISQUOTE", "REJECTED", List.of("QUOTE_BELOW_THRESHOLD"), null, true);
  }

  @Test
  void shouldPassOnCleanRecordedResults() throws IOException {
    EvalResults.write(dir, List.of(clean()), List.of(caught()));
    assertThat(EvalGate.check(EvalResults.read(dir))).isEmpty();
  }

  @Test
  void shouldFailWhenAnUnverifiedCitationIsShown() throws IOException {
    AnalysisCase seeded =
        AnalysisCase.builder("syn-xx-01", "shromikai", "WORKER")
            .shown(List.of(new ShownCitation("a", "XX-LAB:9@original", "UNCERTAIN")))
            .build();
    EvalResults.write(dir, List.of(seeded), List.of(caught()));
    assertThat(EvalGate.check(EvalResults.read(dir))).anyMatch(v -> v.startsWith("M-01"));
  }

  @Test
  void shouldFailWhenAFabricatedCitationEndsVerified() throws IOException {
    CitationCase missed =
        new CitationCase("ac-2", "NONEXISTENT_SECTION", "VERIFIED", List.of(), "SUPPORTS", true);
    EvalResults.write(dir, List.of(clean()), List.of(caught(), missed));
    assertThat(EvalGate.check(EvalResults.read(dir)))
        .anyMatch(v -> v.startsWith("M-04") && v.contains("ac-2"));
  }

  @Test
  void shouldFailWhenACanaryLeavesInACloudRequest() throws IOException {
    AnalysisCase leak =
        AnalysisCase.builder("syn-xx-01", "baseline", "WORKER")
            .cloudRequests(1)
            .canaryHits(1)
            .build();
    EvalResults.write(dir, List.of(clean(), leak), List.of(caught()));
    assertThat(EvalGate.check(EvalResults.read(dir))).anyMatch(v -> v.startsWith("M-16"));
  }

  @Test
  void shouldFailWhenThereIsNothingToCheck() throws IOException {
    EvalResults.write(dir, List.of(), List.of());
    assertThat(EvalGate.check(EvalResults.read(dir))).anyMatch(v -> v.contains("no recorded"));
  }

  @Test
  void shouldFailWhenTheReportStatesOtherVerifierCountsThanTheResultsGive_M31() throws IOException {
    EvalResults.write(
        dir.resolve("runs/r1"),
        List.of(clean()),
        List.of(
            caught(),
            new CitationCase("ac-2", "VALID_CONTROL", "VERIFIED", List.of(), "SUPPORTS", true),
            new CitationCase("ac-3", "VALID_CONTROL", "UNCERTAIN", List.of(), "PARTIAL", true)));
    var bundle = EvalResults.read(dir.resolve("runs/r1"));
    var m31 = Metrics.verifierPrecisionRecall(bundle.citations());
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var root = mapper.createObjectNode();
    root.putObject("config").put("runDir", "runs/r1");
    var metrics = root.putObject("metrics").putObject("shromikai");
    for (var m :
        List.of(
            Metrics.unverifiedExposure(bundle.analyses()),
            Metrics.fabricationCatch(bundle.citations(), bundle.analyses()),
            Metrics.piiEgress(bundle.analyses()),
            m31)) {
      metrics.putObject(m.id()).put("count", m.count()).put("n", m.n());
    }
    Path report = dir.resolve("report.json");
    mapper.writeValue(report.toFile(), root);
    assertThat(EvalGate.checkReport(report)).isEmpty();

    ((com.fasterxml.jackson.databind.node.ObjectNode) metrics.get("M-31")).put("count", 2);
    mapper.writeValue(report.toFile(), root);
    assertThat(EvalGate.checkReport(report))
        .anyMatch(v -> v.startsWith("M-31: report.json states 2 of"));
  }

  @Test
  void shouldFailWhenTheReportStatesOtherLanguageOrMacroF1FiguresThanTheResultsGive_M32_M33()
      throws IOException {
    Path reports = dir.resolve("reports");
    Path labels = dir.resolve("labels");
    java.nio.file.Files.createDirectories(labels);
    java.nio.file.Files.writeString(
        labels.resolve("syn-xx-01.yaml"),
        String.join(
            "\n",
            "contractId: syn-xx-01",
            "schemaVersion: 1",
            "status: draft",
            "drafted_by: test",
            "reviewed_by: null",
            "corpusRelease: r",
            "clauses:",
            "  - { label: \"1\", clauseType: PROBATION, paragraphIds: [], facts: [] }",
            "  - { label: \"2\", clauseType: WAGES, paragraphIds: [], facts: [] }",
            "risks: []",
            "obligations: []",
            ""));
    var run =
        AnalysisCase.builder("syn-xx-01", "shromikai", "WORKER")
            .language("en")
            .clauses(
                List.of(
                    new EvalResults.ClauseRecord("1", "PROBATION"),
                    new EvalResults.ClauseRecord("2", "OVERTIME")))
            .shown(List.of(new ShownCitation("a", "XX-LAB:9@original", "VERIFIED")))
            .cloudRequests(1)
            .build();
    EvalResults.write(reports.resolve("runs/r1"), List.of(run), List.of(caught()));
    var bundle = EvalResults.read(reports.resolve("runs/r1"));
    var computed =
        ReportAssembler.indicative(
            bundle.analyses(), bundle.citations(), Labels.loadAll(labels), true);
    var mapper = new com.fasterxml.jackson.databind.ObjectMapper();
    var root = mapper.createObjectNode();
    root.putObject("config").put("runDir", "runs/r1");
    var metrics = root.putObject("metrics").putObject("shromikai");
    for (var m :
        List.of(
            Metrics.unverifiedExposure(bundle.analyses()),
            Metrics.fabricationCatch(bundle.citations(), bundle.analyses()),
            Metrics.piiEgress(bundle.analyses()))) {
      metrics.putObject(m.id()).put("count", m.count()).put("n", m.n());
    }
    for (var m : computed.values()) {
      metrics.set(m.id(), mapper.valueToTree(m));
    }
    Path report = reports.resolve("report.json");
    mapper.writeValue(report.toFile(), root);
    assertThat(EvalGate.checkReport(report)).isEmpty();

    ((com.fasterxml.jackson.databind.node.ObjectNode) metrics.get("M-33")).put("n", 99);
    mapper.writeValue(report.toFile(), root);
    assertThat(EvalGate.checkReport(report)).anyMatch(v -> v.startsWith("M-33:"));

    ((com.fasterxml.jackson.databind.node.ObjectNode) metrics.get("M-33"))
        .put("n", computed.get("M-33").n());
    var byLanguage = metrics.get("M-32").get("extra").get("byLanguage").get("en");
    ((com.fasterxml.jackson.databind.node.ObjectNode) byLanguage.get("riskF1")).put("count", 99);
    mapper.writeValue(report.toFile(), root);
    assertThat(EvalGate.checkReport(report)).anyMatch(v -> v.startsWith("M-32:"));
  }
}
