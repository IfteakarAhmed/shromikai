package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The fixture scanner also covers the synthetic clause dataset folder (ADR-0029, R-02): a README
 * that says synthetic and not real-world, a source record per contract, spec and manifest hashes, a
 * complete planting table and no PII outside {@code canaries.yml}.
 */
@Tag("unit")
@Requirement("NFR-05")
class FixtureScannerDatasetTest {

  @TempDir Path root;
  Path dataset;

  @BeforeEach
  void validDataset() throws IOException {
    Path fixtures = Files.createDirectories(root.resolve("fixtures"));
    Files.writeString(fixtures.resolve("canaries.yml"), "values:\n  phones: ['01399999999']\n");
    dataset = Files.createDirectories(root.resolve("ds"));
    write(
        "README.md",
        "This dataset is synthetic. It is not real-world data. Legal links are unreviewed.\n");
    write(
        "planting-table.yaml",
        """
        rows:
          - id: PT1
            clauseType: WORKING_HOURS
            parameter: DAILY_HOURS
            value: 8
            unit: HOURS
            sectionKey: "XX-1:1@original"
            legalStatus: unreviewed
            directionBasis: textual
            quote: "invented quote"
            sourceUrl: "https://example.invalid/xx"
        """);
    write("specs/s1.spec.yaml", "id: s1\nclauses: []\n");
    for (String lang : List.of("bn", "en")) {
      write("contracts/" + lang + "/s1-" + lang + ".md", "A synthetic contract.\n");
      write(
          "contracts/" + lang + "/s1-" + lang + ".meta.yml",
          meta(lang, "synthetic", sha("specs/s1.spec.yaml")));
    }
    writeManifest();
  }

  private FixtureScanner scanner() {
    return new FixtureScanner(root, Path.of("src/main/resources"));
  }

  private void write(String relative, String text) throws IOException {
    Path file = dataset.resolve(relative);
    Files.createDirectories(file.getParent());
    Files.writeString(file, text, StandardCharsets.UTF_8);
  }

  private String sha(String relative) throws IOException {
    return hex(Files.readAllBytes(dataset.resolve(relative)));
  }

  private static String hex(byte[] bytes) throws IOException {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IOException(e);
    }
  }

  private static String meta(String lang, String provenance, String specSha) {
    return """
        id: s1-%s
        provenance: %s
        source: team spec plus model
        licence: CC0 (team-authored)
        language: %s
        pairId: s1
        specId: s1
        specSha256: %s
        generator: model-x
        promptId: clause-gen
        promptVersion: 1
        seed: 42
        corpusRelease: 2026.11.13-1
        gitSha: abc1234
        generatedAt: 2026-12-02
        legallyReviewed: false
        """
        .formatted(lang, provenance, lang, specSha);
  }

  private void writeManifest() throws IOException {
    StringBuilder lines = new StringBuilder();
    try (Stream<Path> walk = Files.walk(dataset)) {
      for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
        String relative = dataset.relativize(file).toString().replace('\\', '/');
        if (!relative.equals("MANIFEST.sha256") && !relative.endsWith(".DS_Store")) {
          lines.append(hex(Files.readAllBytes(file))).append("  ").append(relative).append('\n');
        }
      }
    }
    Files.writeString(dataset.resolve("MANIFEST.sha256"), lines.toString());
  }

  @Test
  void shouldPassAValidDataset_andAMissingFolder() throws IOException {
    assertThat(scanner().scanDataset(dataset)).isEmpty();
    assertThat(scanner().scanDataset(root.resolve("absent"))).isEmpty();
  }

  @Test
  void shouldRequireTheReadmeToSaySyntheticAndNotRealWorld() throws IOException {
    write("README.md", "Contracts for training.\n");
    writeManifest();

    assertThat(scanner().scanDataset(dataset))
        .containsExactly(
            "README.md: must state that the data is synthetic, not real-world, and that legal links are unreviewed");
  }

  @Test
  void shouldRequireASourceRecordPerContract() throws IOException {
    Files.delete(dataset.resolve("contracts/bn/s1-bn.meta.yml"));
    writeManifest();

    assertThat(scanner().scanDataset(dataset))
        .containsExactly("contracts/bn/s1-bn.md: missing source record s1-bn.meta.yml");
  }

  @Test
  void shouldRejectNonSyntheticProvenance_andMissingKeys() throws IOException {
    write("contracts/en/s1-en.meta.yml", "provenance: real\nlanguage: en\n");
    writeManifest();

    assertThat(scanner().scanDataset(dataset))
        .contains(
            "contracts/en/s1-en.md: provenance must be synthetic",
            "contracts/en/s1-en.md: source record needs specSha256");
  }

  @Test
  void shouldRejectASpecThatDoesNotMatchItsRecordedHash() throws IOException {
    write("specs/s1.spec.yaml", "id: s1\nclauses: [changed]\n");
    writeManifest();

    assertThat(scanner().scanDataset(dataset))
        .contains(
            "contracts/bn/s1-bn.md: specSha256 does not match specs/s1.spec.yaml",
            "contracts/en/s1-en.md: specSha256 does not match specs/s1.spec.yaml");
  }

  @Test
  void shouldRejectAManifestThatDoesNotMatchTheFiles() throws IOException {
    write("contracts/bn/s1-bn.md", "Edited after the manifest.\n");
    write("extra.txt", "unlisted\n");

    assertThat(scanner().scanDataset(dataset))
        .contains(
            "MANIFEST.sha256: hash differs for contracts/bn/s1-bn.md",
            "MANIFEST.sha256: does not list extra.txt");
  }

  @Test
  void shouldIgnoreFinderMetadataFiles_whetherOrNotTheManifestHashesMatch() throws IOException {
    write(".DS_Store", "finder metadata, not a fixture\n");
    write("contracts/.DS_Store", "changed by the Finder later\n");

    assertThat(scanner().scanDataset(dataset)).isEmpty();
  }

  @Test
  void shouldNotListFinderMetadataInAFreshManifest() throws IOException {
    write(".DS_Store", "finder metadata\n");
    writeManifest();

    assertThat(Files.readString(dataset.resolve("MANIFEST.sha256"))).doesNotContain(".DS_Store");
    assertThat(scanner().scanDataset(dataset)).isEmpty();
  }

  @Test
  void shouldRejectPiiOutsideTheCanaryPool() throws IOException {
    write("contracts/bn/s1-bn.md", "Call 01712345678 or 01399999999.\n");
    writeManifest();

    assertThat(scanner().scanDataset(dataset))
        .containsExactly("contracts/bn/s1-bn.md: PII-like value not listed in canaries.yml");
  }

  @Test
  void shouldRequireEachPlantingRowToCarryASectionKeyQuoteAndSource() throws IOException {
    write(
        "planting-table.yaml",
        "rows:\n  - id: PT1\n    clauseType: WORKING_HOURS\n    sectionKey: \"bad key\"\n");
    writeManifest();

    assertThat(scanner().scanDataset(dataset))
        .contains(
            "planting-table.yaml: row PT1 has an invalid sectionKey",
            "planting-table.yaml: row PT1 needs quote",
            "planting-table.yaml: row PT1 needs sourceUrl",
            "planting-table.yaml: row PT1 needs legalStatus",
            "planting-table.yaml: row PT1 directionBasis must be textual or interpretive");
  }

  @Test
  void shouldRequireADirectionBasis_textualOrInterpretive() throws IOException {
    String row =
        "rows:\n  - id: PT1\n    sectionKey: \"XX-1:1@original\"\n    quote: q\n"
            + "    sourceUrl: u\n    legalStatus: unreviewed\n";
    write("planting-table.yaml", row + "    directionBasis: guess\n");
    writeManifest();
    assertThat(scanner().scanDataset(dataset))
        .containsExactly(
            "planting-table.yaml: row PT1 directionBasis must be textual or interpretive");

    write("planting-table.yaml", row + "    directionBasis: interpretive\n");
    writeManifest();
    assertThat(scanner().scanDataset(dataset)).isEmpty();
  }

  @Test
  void shouldRequireALegalStatus_andAReviewerForAReviewedRow() throws IOException {
    String row =
        "rows:\n  - id: PT1\n    sectionKey: \"XX-1:1@original\"\n    quote: q\n"
            + "    sourceUrl: u\n    directionBasis: textual\n";
    write("planting-table.yaml", row + "    legalStatus: checked\n");
    writeManifest();
    assertThat(scanner().scanDataset(dataset))
        .containsExactly("planting-table.yaml: row PT1 legalStatus must be unreviewed or reviewed");

    write("planting-table.yaml", row + "    legalStatus: reviewed\n    reviewer: null\n");
    writeManifest();
    assertThat(scanner().scanDataset(dataset))
        .containsExactly("planting-table.yaml: row PT1 is marked reviewed without a reviewer");

    write("planting-table.yaml", row + "    legalStatus: reviewed\n    reviewer: A Person\n");
    writeManifest();
    assertThat(scanner().scanDataset(dataset)).isEmpty();
  }

  @Test
  void shouldNotTreatASha256HashAsPii_butStillRejectALooseLongNumber() throws IOException {
    String hash = "6a224dc041952ce2ee51389508d6d2531161435e26143243b4b515261c2eae86";
    write("notes.txt", "hash " + hash + "\n");
    writeManifest();
    assertThat(scanner().scanDataset(dataset)).isEmpty();

    write("notes.txt", "id 1234567890123 and hash " + hash + "\n");
    writeManifest();
    assertThat(scanner().scanDataset(dataset))
        .containsExactly("notes.txt: PII-like value not listed in canaries.yml");
  }

  // ---------------------------------------------------------------- the CSV export

  private static List<String> exportRow(String clauseId, String lang, String pair, String split) {
    List<String> cells =
        new java.util.ArrayList<>(
            java.util.Collections.nCopies(ClauseDatasetExport.COLUMNS.size(), ""));
    cells.set(0, clauseId);
    cells.set(1, pair + "-" + lang);
    cells.set(2, pair);
    cells.set(3, lang);
    cells.set(4, split);
    cells.set(5, "GOVERNING_LAW");
    cells.set(6, "Laws apply, \"always\".");
    cells.set(7, "false");
    cells.set(15, "false");
    return cells;
  }

  private void writeExport(List<List<String>> rows, boolean bom) throws IOException {
    write(
        "clauses/clauses.jsonl",
        "{\"clauseId\":\"s1-bn-c01\",\"status\":\"ACCEPTED\"}\n"
            + "{\"clauseId\":\"s1-en-c01\",\"status\":\"ACCEPTED\"}\n"
            + "{\"clauseId\":\"s1-bn-c02\",\"status\":\"REJECTED_X\"}\n");
    byte[] csv = ClauseDatasetExport.toCsvBytes(ClauseDatasetExport.COLUMNS, rows);
    if (!bom) {
      csv = java.util.Arrays.copyOfRange(csv, 3, csv.length);
    }
    Files.createDirectories(dataset.resolve("export"));
    Files.write(dataset.resolve("export/clauses.csv"), csv);
    writeManifest();
  }

  @Test
  void shouldPassAnExportWhoseRowsAreTheAcceptedClauses() throws IOException {
    writeExport(
        List.of(
            exportRow("s1-bn-c01", "bn", "s1", "dev"), exportRow("s1-en-c01", "en", "s1", "dev")),
        true);

    assertThat(scanner().scanDataset(dataset)).isEmpty();
  }

  @Test
  void shouldRequireTheByteOrderMark_andTheDocumentedHeader() throws IOException {
    writeExport(
        List.of(
            exportRow("s1-bn-c01", "bn", "s1", "dev"), exportRow("s1-en-c01", "en", "s1", "dev")),
        false);

    assertThat(scanner().scanDataset(dataset))
        .containsExactly("export/clauses.csv: must start with a UTF-8 byte order mark");
  }

  @Test
  void shouldRequireTheRowCountToEqualTheAcceptedRows() throws IOException {
    writeExport(List.of(exportRow("s1-bn-c01", "bn", "s1", "dev")), true);

    assertThat(scanner().scanDataset(dataset))
        .contains(
            "export/clauses.csv: has 1 rows but clauses/clauses.jsonl has 2 accepted clause texts",
            "export/clauses.csv: clause s1-en-c01 is missing");
  }

  @Test
  void shouldRejectTheWordNullAndASplitThatIsNotKnown() throws IOException {
    List<String> bad = exportRow("s1-bn-c01", "bn", "s1", "dev");
    bad.set(8, "null");
    List<String> en = exportRow("s1-en-c01", "en", "s1", "dev");
    en.set(4, "validation");
    writeExport(List.of(bad, en), true);

    assertThat(scanner().scanDataset(dataset))
        .contains(
            "export/clauses.csv: row 2 column risk_kind is the string null",
            "export/clauses.csv: row 3 has an unknown split validation");
  }

  @Test
  void shouldRequireThePairOfATextToStayInOneSplit() throws IOException {
    writeExport(
        List.of(
            exportRow("s1-bn-c01", "bn", "s1", "train"),
            exportRow("s1-en-c01", "en", "s1", "test")),
        true);

    assertThat(scanner().scanDataset(dataset))
        .contains("export/clauses.csv: pair s1 is in more than one split");
  }

  @Test
  void shouldFindPiiInTheExportToo() throws IOException {
    List<String> bn = exportRow("s1-bn-c01", "bn", "s1", "dev");
    bn.set(6, "Call 01712345678 today");
    writeExport(List.of(bn, exportRow("s1-en-c01", "en", "s1", "dev")), true);

    assertThat(scanner().scanDataset(dataset))
        .contains("export/clauses.csv: PII-like value not listed in canaries.yml");
  }
}
