package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The CSV export of the synthetic clause dataset (ADR-0029): deterministic, no model call. */
@Tag("unit")
@Requirement("NFR-05")
class ClauseDatasetExportTest {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final String TRICKY_EN =
      "Pay \"double\", i.e. 2 times,\nnot less;\r\nsee clause 3.";
  private static final String TRICKY_BN = "মজুরি, \"দ্বিগুণ\" হারে\nপ্রদেয়।";

  @TempDir Path ds;

  // ---------------------------------------------------------------- the CSV format

  @Test
  void shouldRoundTripCommasQuotesAndNewlinesInAField() {
    List<List<String>> rows =
        List.of(
            List.of("a,b", "say \"hi\"", "line1\nline2", "line1\r\nline2"),
            List.of("", " leading and trailing ", TRICKY_BN, "plain"));

    byte[] csv = ClauseDatasetExport.toCsvBytes(List.of("c1", "c2", "c3", "c4"), rows);
    List<List<String>> back = ClauseDatasetExport.parseCsv(csv);

    assertThat(back.get(0)).containsExactly("c1", "c2", "c3", "c4");
    assertThat(back.subList(1, 3)).isEqualTo(rows);
  }

  @Test
  void shouldStartWithAUtf8ByteOrderMark_andSeparateRecordsWithCrlf() {
    byte[] csv = ClauseDatasetExport.toCsvBytes(List.of("a", "b"), List.of(List.of("1", "2")));

    assertThat(csv[0]).isEqualTo((byte) 0xEF);
    assertThat(csv[1]).isEqualTo((byte) 0xBB);
    assertThat(csv[2]).isEqualTo((byte) 0xBF);
    assertThat(new String(csv, 3, csv.length - 3, StandardCharsets.UTF_8))
        .isEqualTo("a,b\r\n1,2\r\n");
    assertThat(ClauseDatasetExport.hasBom(csv)).isTrue();
    assertThat(ClauseDatasetExport.hasBom("a,b\r\n".getBytes(StandardCharsets.UTF_8))).isFalse();
  }

  @Test
  void shouldQuoteOnlyWhereNeeded() {
    byte[] csv =
        ClauseDatasetExport.toCsvBytes(List.of("a"), List.of(List.of("plain"), List.of("x,y")));

    assertThat(new String(csv, 3, csv.length - 3, StandardCharsets.UTF_8))
        .isEqualTo("a\r\nplain\r\n\"x,y\"\r\n");
  }

  @Test
  void shouldRefuseMalformedCsv() {
    assertThatThrownBy(
            () ->
                ClauseDatasetExport.parseCsv(
                    "a,b\r\n\"open,2\r\n".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(IllegalArgumentException.class);
    assertThatThrownBy(
            () ->
                ClauseDatasetExport.parseCsv(
                    "a,b\r\n\"x\"y,2\r\n".getBytes(StandardCharsets.UTF_8)))
        .isInstanceOf(IllegalArgumentException.class);
  }

  // ---------------------------------------------------------------- the rows

  private static Map<String, Object> row(
      String clauseId, String lang, String status, String text, boolean limit, boolean planted) {
    Map<String, Object> gold = new LinkedHashMap<>();
    gold.put("planted", planted);
    gold.put("riskKind", planted ? "CONFLICT" : null);
    gold.put("plantingRow", limit ? "PT1" : null);
    if (limit) {
      gold.put("limitKind", "MAX");
      gold.put("limitValue", 8.0);
    }
    gold.put("requiresCitation", planted && limit);
    gold.put("acceptableSectionKeys", planted && limit ? List.of("XX-1:1@original") : List.of());
    gold.put("legalStatus", limit ? "unreviewed" : null);
    gold.put("directionBasis", limit ? "interpretive" : null);
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("clauseId", clauseId);
    row.put("contractId", clauseId.substring(0, clauseId.lastIndexOf('-')));
    row.put("pairId", "s1");
    row.put("language", lang);
    row.put("label", 1);
    row.put("clauseType", limit ? "WORKING_HOURS" : "GOVERNING_LAW");
    row.put("status", status);
    row.put("attempts", 1);
    row.put("mode", limit ? "STATE_FACTS" : "NEUTRAL");
    row.put("valueClass", limit ? "VIOLATING_NEAR" : null);
    row.put("numberStyle", limit ? "DIGITS" : null);
    row.put("gold", gold);
    row.put(
        "facts",
        limit
            ? List.of(Map.of("parameter", "DAILY_HOURS", "what", "w", "value", 9, "unit", "HOURS"))
            : List.of());
    row.put("directionBasis", limit ? "interpretive" : null);
    row.put("text", text);
    return row;
  }

  private static ClauseDatasetExport.Context context() {
    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put("sector", "ready-made garments");
    meta.put("register", "plain");
    meta.put("provenance", "synthetic");
    meta.put("generator", "model-x");
    meta.put("generatedAt", "2026-12-02");
    return new ClauseDatasetExport.Context(
        Map.of("s1", "dev"),
        Map.of("PT1", "XX-1:1@original"),
        Map.of("s1-bn", meta, "s1-en", meta));
  }

  private static Map<String, String> byColumn(List<String> cells) {
    Map<String, String> out = new LinkedHashMap<>();
    for (int i = 0; i < ClauseDatasetExport.COLUMNS.size(); i++) {
      out.put(ClauseDatasetExport.COLUMNS.get(i), cells.get(i));
    }
    return out;
  }

  @Test
  void shouldHaveTheDocumentedColumns() {
    assertThat(ClauseDatasetExport.COLUMNS)
        .containsExactly(
            "clause_id",
            "contract_id",
            "pair_id",
            "language",
            "split",
            "clause_type",
            "text",
            "has_planted_risk",
            "risk_kind",
            "parameter",
            "limit_value",
            "limit_unit",
            "limit_kind",
            "direction_basis",
            "section_key",
            "requires_citation",
            "sector",
            "style_register",
            "provenance",
            "generator_model",
            "generation_date");
  }

  @Test
  void shouldWriteOneRowPerAcceptedText_andNeverARejectedOne() {
    List<Map<String, Object>> rows =
        List.of(
            row("s1-bn-c01", "bn", "ACCEPTED", "ক", true, true),
            row("s1-en-c01", "en", "ACCEPTED", "a", true, true),
            row("s1-bn-c02", "bn", "REJECTED_STYLE_MISMATCH", "খ", true, false),
            row("s1-en-c02", "en", "REJECTED_STYLE_MISMATCH", "b", true, false));

    List<List<String>> out = ClauseDatasetExport.acceptedRows(rows, context());

    assertThat(out).hasSize(2);
    assertThat(out.stream().map(r -> r.get(0))).containsExactly("s1-bn-c01", "s1-en-c01");
  }

  @Test
  void shouldFillEachColumnFromTheRow_theSplitAndTheSidecar() {
    Map<String, String> c =
        byColumn(
            ClauseDatasetExport.toRow(
                row("s1-bn-c01", "bn", "ACCEPTED", TRICKY_BN, true, true), context()));

    assertThat(c)
        .containsEntry("clause_id", "s1-bn-c01")
        .containsEntry("contract_id", "s1-bn")
        .containsEntry("pair_id", "s1")
        .containsEntry("language", "bn")
        .containsEntry("split", "dev")
        .containsEntry("clause_type", "WORKING_HOURS")
        .containsEntry("text", TRICKY_BN)
        .containsEntry("has_planted_risk", "true")
        .containsEntry("risk_kind", "CONFLICT")
        .containsEntry("parameter", "DAILY_HOURS")
        .containsEntry("limit_value", "8")
        .containsEntry("limit_unit", "HOURS")
        .containsEntry("limit_kind", "MAX")
        .containsEntry("direction_basis", "interpretive")
        .containsEntry("section_key", "XX-1:1@original")
        .containsEntry("requires_citation", "true")
        .containsEntry("sector", "ready-made garments")
        .containsEntry("style_register", "plain")
        .containsEntry("provenance", "synthetic")
        .containsEntry("generator_model", "model-x")
        .containsEntry("generation_date", "2026-12-02");
  }

  @Test
  void shouldLeaveFieldsThatDoNotApplyEmpty_neverTheWordNull() {
    List<String> cells =
        ClauseDatasetExport.toRow(
            row("s1-en-c05", "en", "ACCEPTED", "Laws of Bangladesh apply.", false, false),
            context());
    Map<String, String> c = byColumn(cells);

    assertThat(cells).doesNotContain("null");
    for (String column :
        List.of(
            "risk_kind",
            "parameter",
            "limit_value",
            "limit_unit",
            "limit_kind",
            "direction_basis",
            "section_key")) {
      assertThat(c.get(column)).as(column).isEmpty();
    }
    assertThat(c)
        .containsEntry("has_planted_risk", "false")
        .containsEntry("requires_citation", "false");
  }

  @Test
  void shouldGiveACompliantLimitClauseItsSectionKeyToo_andKeepFractionsInTheLimit() {
    Map<String, Object> compliant = row("s1-bn-c03", "bn", "ACCEPTED", "ক", true, false);
    @SuppressWarnings("unchecked")
    Map<String, Object> gold = (Map<String, Object>) compliant.get("gold");
    gold.put("limitValue", 1.5);

    Map<String, String> c = byColumn(ClauseDatasetExport.toRow(compliant, context()));

    assertThat(c)
        .containsEntry("section_key", "XX-1:1@original")
        .containsEntry("limit_value", "1.5");
    assertThat(c)
        .containsEntry("has_planted_risk", "false")
        .containsEntry("requires_citation", "false");
  }

  @Test
  void shouldFailForAPairWithoutASplit() {
    Map<String, Object> orphan = row("s1-bn-c01", "bn", "ACCEPTED", "ক", true, true);
    orphan.put("pairId", "zz");

    assertThatThrownBy(() -> ClauseDatasetExport.toRow(orphan, context()))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("zz");
  }

  // ---------------------------------------------------------------- read back and compare

  private void writeDataset(List<Map<String, Object>> rows) throws IOException {
    Files.createDirectories(ds.resolve("clauses"));
    StringBuilder jsonl = new StringBuilder();
    for (Map<String, Object> r : rows) {
      jsonl.append(JSON.writeValueAsString(r)).append('\n');
    }
    Files.writeString(
        ds.resolve("clauses/clauses.jsonl"), jsonl.toString(), StandardCharsets.UTF_8);
    Files.writeString(
        ds.resolve("planting-table.yaml"),
        """
        rows:
          - id: PT1
            clauseType: WORKING_HOURS
            parameter: DAILY_HOURS
            value: 8
            unit: HOURS
            limitKind: MAX
            directionBasis: interpretive
            sectionKey: "XX-1:1@original"
            quote: "invented quote"
            sourceUrl: "https://example.invalid/xx"
            legalStatus: unreviewed
            caveat: "invented"
        """,
        StandardCharsets.UTF_8);
    Files.writeString(
        ds.resolve("splits.yaml"),
        ClauseDatasetSplits.yaml(Map.of("s1", "dev"), 7L),
        StandardCharsets.UTF_8);
    for (String lang : List.of("bn", "en")) {
      Files.createDirectories(ds.resolve("contracts").resolve(lang));
      Files.writeString(
          ds.resolve("contracts").resolve(lang).resolve("s1-" + lang + ".meta.yml"),
          "id: s1-"
              + lang
              + "\nprovenance: synthetic\nsector: ready-made garments\nregister: plain\n"
              + "generator: model-x\ngeneratedAt: 2026-12-02\n",
          StandardCharsets.UTF_8);
    }
  }

  /** Every CSV row against its JSONL row, field by field, written without the export's own code. */
  @SuppressWarnings("unchecked")
  private static void assertMatchesJsonl(List<List<String>> csv, List<JsonNode> jsonl) {
    List<JsonNode> accepted =
        jsonl.stream().filter(n -> "ACCEPTED".equals(n.path("status").asText())).toList();
    assertThat(csv.get(0)).isEqualTo(ClauseDatasetExport.COLUMNS);
    assertThat(csv.size() - 1).isEqualTo(accepted.size());
    for (int i = 0; i < accepted.size(); i++) {
      JsonNode j = accepted.get(i);
      Map<String, String> c = byColumn(csv.get(i + 1));
      assertThat(c.get("clause_id")).isEqualTo(j.path("clauseId").asText());
      assertThat(c.get("contract_id")).isEqualTo(j.path("contractId").asText());
      assertThat(c.get("pair_id")).isEqualTo(j.path("pairId").asText());
      assertThat(c.get("language")).isEqualTo(j.path("language").asText());
      assertThat(c.get("clause_type")).isEqualTo(j.path("clauseType").asText());
      assertThat(c.get("text")).isEqualTo(j.path("text").asText());
      JsonNode g = j.path("gold");
      assertThat(c.get("has_planted_risk"))
          .isEqualTo(String.valueOf(g.path("planted").asBoolean()));
      assertThat(c.get("requires_citation"))
          .isEqualTo(String.valueOf(g.path("requiresCitation").asBoolean()));
      assertThat(c.get("risk_kind"))
          .isEqualTo(g.path("riskKind").isNull() ? "" : g.path("riskKind").asText());
      assertThat(c.get("limit_kind"))
          .isEqualTo(
              g.path("limitKind").isMissingNode() || g.path("limitKind").isNull()
                  ? ""
                  : g.path("limitKind").asText());
      assertThat(c.get("direction_basis"))
          .isEqualTo(j.path("directionBasis").isNull() ? "" : j.path("directionBasis").asText());
      boolean hasLimit = g.hasNonNull("limitValue");
      assertThat(c.get("limit_value").isEmpty()).isEqualTo(!hasLimit);
      if (hasLimit) {
        assertThat(Double.parseDouble(c.get("limit_value")))
            .isEqualTo(g.path("limitValue").asDouble());
        assertThat(c.get("limit_unit")).isEqualTo(j.path("facts").path(0).path("unit").asText());
        assertThat(c.get("parameter"))
            .isEqualTo(j.path("facts").path(0).path("parameter").asText());
      } else {
        assertThat(c.get("limit_unit")).isEmpty();
      }
      assertThat(csv.get(i + 1)).doesNotContain("null");
    }
  }

  @Test
  void shouldReadTheCsvBackAndMatchEveryJsonlRow() throws Exception {
    List<Map<String, Object>> rows =
        List.of(
            row("s1-bn-c01", "bn", "ACCEPTED", TRICKY_BN, true, true),
            row("s1-en-c01", "en", "ACCEPTED", TRICKY_EN, true, true),
            row("s1-bn-c02", "bn", "REJECTED_OLD_BANGLA", "বাদ", true, false),
            row("s1-en-c02", "en", "REJECTED_OLD_BANGLA", "dropped", true, false),
            row("s1-bn-c03", "bn", "ACCEPTED", "আইন প্রযোজ্য।", false, false),
            row("s1-en-c03", "en", "ACCEPTED", "Law applies.", false, false));
    writeDataset(rows);

    int written = ClauseDatasetExport.export(ds);
    byte[] csv = Files.readAllBytes(ds.resolve("export/clauses.csv"));
    List<JsonNode> jsonl = new ArrayList<>();
    for (String line :
        Files.readAllLines(ds.resolve("clauses/clauses.jsonl"), StandardCharsets.UTF_8)) {
      jsonl.add(JSON.readTree(line));
    }

    assertThat(written).isEqualTo(4);
    assertThat(ClauseDatasetExport.hasBom(csv)).isTrue();
    assertMatchesJsonl(ClauseDatasetExport.parseCsv(csv), jsonl);
    assertThat(Files.readString(ds.resolve("export/README.md"), StandardCharsets.UTF_8))
        .contains("4 clause texts (2 translation pairs)");
  }

  /** The real export, when it has been made: every row against clauses.jsonl. */
  @Test
  void shouldMatchTheRealJsonl_whenTheRealExportExists() throws Exception {
    Path real = Path.of("..", "eval", "datasets", "synthetic-clauses-v1");
    assumeTrue(Files.isRegularFile(real.resolve("export/clauses.csv")));
    List<JsonNode> jsonl = new ArrayList<>();
    for (String line :
        Files.readAllLines(real.resolve("clauses/clauses.jsonl"), StandardCharsets.UTF_8)) {
      jsonl.add(JSON.readTree(line));
    }

    assertMatchesJsonl(
        ClauseDatasetExport.parseCsv(Files.readAllBytes(real.resolve("export/clauses.csv"))),
        jsonl);
  }

  // ---------------------------------------------------------------- the README

  @Test
  void shouldDescribeEveryColumn_theHeadlineAndTheLimitations() {
    String readme =
        ClauseDatasetExport.readmeText(
            10044,
            Map.of("train", 8000, "dev", 1000, "test", 1044),
            Map.of("bn", 5022, "en", 5022),
            List.of("PT08", "PT10", "PT11"));

    assertThat(readme).contains("10,044 clause texts (5,022 translation pairs)");
    ClauseDatasetExport.COLUMNS.forEach(column -> assertThat(readme).contains("`" + column + "`"));
    assertThat(readme)
        .contains(
            "synthetic",
            "not real-world",
            "not human-reviewed",
            "unreviewed",
            "interpretive",
            "PT08",
            "PT10",
            "PT11",
            "Excel");
  }
}
