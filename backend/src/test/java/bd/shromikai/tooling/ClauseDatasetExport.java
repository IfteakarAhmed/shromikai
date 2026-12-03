package bd.shromikai.tooling;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.ByteArrayOutputStream;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The CSV export of the synthetic clause dataset (ADR-0029): {@code ./gradlew datasetExport} writes
 * {@code export/clauses.csv} (UTF-8 with a byte order mark, RFC 4180 quoting, CRLF) and {@code
 * export/README.md} from {@code clauses/clauses.jsonl}, one row per accepted clause text. No model
 * call, no spend, the same output every time. Development tooling, not product code.
 */
public final class ClauseDatasetExport {

  private ClauseDatasetExport() {}

  static final List<String> COLUMNS =
      List.of(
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

  private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {};
  private static final byte[] BOM = {(byte) 0xEF, (byte) 0xBB, (byte) 0xBF};

  /** What a row needs besides itself: splits, section keys of the planting rows, sidecars. */
  record Context(
      Map<String, String> splitByPair,
      Map<String, String> sectionKeyByPlantingRow,
      Map<String, Map<String, Object>> metaByContract) {}

  // ---------------------------------------------------------------- CSV, RFC 4180

  static boolean hasBom(byte[] bytes) {
    return bytes.length >= 3 && bytes[0] == BOM[0] && bytes[1] == BOM[1] && bytes[2] == BOM[2];
  }

  static byte[] toCsvBytes(List<String> header, List<List<String>> rows) {
    StringBuilder out = new StringBuilder();
    append(out, header);
    rows.forEach(r -> append(out, r));
    ByteArrayOutputStream bytes = new ByteArrayOutputStream();
    bytes.writeBytes(BOM);
    bytes.writeBytes(out.toString().getBytes(StandardCharsets.UTF_8));
    return bytes.toByteArray();
  }

  private static void append(StringBuilder out, List<String> cells) {
    for (int i = 0; i < cells.size(); i++) {
      if (i > 0) {
        out.append(',');
      }
      String c = cells.get(i);
      if (c.indexOf(',') >= 0
          || c.indexOf('"') >= 0
          || c.indexOf('\n') >= 0
          || c.indexOf('\r') >= 0) {
        out.append('"').append(c.replace("\"", "\"\"")).append('"');
      } else {
        out.append(c);
      }
    }
    out.append("\r\n");
  }

  /**
   * Header and records of a CSV (BOM optional); an IllegalArgumentException for a malformed one.
   */
  static List<List<String>> parseCsv(byte[] bytes) {
    String text = new String(bytes, StandardCharsets.UTF_8);
    if (text.startsWith("﻿")) {
      text = text.substring(1);
    }
    List<List<String>> rows = new ArrayList<>();
    List<String> row = new ArrayList<>();
    StringBuilder field = new StringBuilder();
    boolean inQuotes = false;
    boolean closed = false;
    boolean any = false;
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (inQuotes) {
        if (c == '"') {
          if (i + 1 < text.length() && text.charAt(i + 1) == '"') {
            field.append('"');
            i++;
          } else {
            inQuotes = false;
            closed = true;
          }
        } else {
          field.append(c);
        }
        continue;
      }
      if (c == ',' || c == '\r' || c == '\n') {
        row.add(field.toString());
        field.setLength(0);
        closed = false;
        any = true;
        if (c != ',') {
          if (c == '\r' && i + 1 < text.length() && text.charAt(i + 1) == '\n') {
            i++;
          }
          if (!(row.size() == 1 && row.get(0).isEmpty())) {
            rows.add(row);
          }
          row = new ArrayList<>();
          any = false;
        }
      } else if (c == '"') {
        if (field.length() != 0 || closed) {
          throw new IllegalArgumentException("a quote inside an unquoted field at " + i);
        }
        inQuotes = true;
      } else if (closed) {
        throw new IllegalArgumentException("text after a closing quote at " + i);
      } else {
        field.append(c);
      }
    }
    if (inQuotes) {
      throw new IllegalArgumentException("a quoted field is not closed");
    }
    if (field.length() > 0 || closed || any) {
      row.add(field.toString());
      rows.add(row);
    }
    return rows;
  }

  // ---------------------------------------------------------------- the rows

  private static String str(Object value) {
    if (value == null) {
      return "";
    }
    if (value instanceof Date d) {
      return d.toInstant().atZone(ZoneOffset.UTC).toLocalDate().toString();
    }
    return String.valueOf(value);
  }

  private static String number(Object value) {
    return value == null
        ? ""
        : new BigDecimal(value.toString()).stripTrailingZeros().toPlainString();
  }

  @SuppressWarnings("unchecked")
  static List<String> toRow(Map<String, Object> row, Context ctx) {
    Map<String, Object> gold = (Map<String, Object>) row.get("gold");
    List<Map<String, Object>> facts =
        row.get("facts") == null ? List.of() : (List<Map<String, Object>>) row.get("facts");
    String pair = (String) row.get("pairId");
    String split = ctx.splitByPair().get(pair);
    if (split == null) {
      throw new IllegalStateException("pair " + pair + " has no split in splits.yaml");
    }
    Map<String, Object> meta =
        ctx.metaByContract().getOrDefault((String) row.get("contractId"), Map.of());
    boolean hasLimit = gold.get("limitValue") != null;
    String plantingRow = (String) gold.get("plantingRow");
    Map<String, String> cells = new LinkedHashMap<>();
    cells.put("clause_id", str(row.get("clauseId")));
    cells.put("contract_id", str(row.get("contractId")));
    cells.put("pair_id", pair);
    cells.put("language", str(row.get("language")));
    cells.put("split", split);
    cells.put("clause_type", str(row.get("clauseType")));
    cells.put("text", str(row.get("text")));
    cells.put("has_planted_risk", String.valueOf(Boolean.TRUE.equals(gold.get("planted"))));
    cells.put("risk_kind", str(gold.get("riskKind")));
    cells.put("parameter", facts.isEmpty() ? "" : str(facts.get(0).get("parameter")));
    cells.put("limit_value", number(gold.get("limitValue")));
    cells.put("limit_unit", hasLimit && !facts.isEmpty() ? str(facts.get(0).get("unit")) : "");
    cells.put("limit_kind", str(gold.get("limitKind")));
    cells.put("direction_basis", str(row.get("directionBasis")));
    cells.put(
        "section_key",
        plantingRow == null ? "" : str(ctx.sectionKeyByPlantingRow().get(plantingRow)));
    cells.put(
        "requires_citation", String.valueOf(Boolean.TRUE.equals(gold.get("requiresCitation"))));
    cells.put("sector", str(meta.get("sector")));
    cells.put("style_register", str(meta.get("register")));
    cells.put("provenance", str(meta.get("provenance")));
    cells.put("generator_model", str(meta.get("generator")));
    cells.put("generation_date", str(meta.get("generatedAt")));
    List<String> out = new ArrayList<>();
    COLUMNS.forEach(c -> out.add(cells.get(c)));
    return out;
  }

  /** One row per accepted clause text, in file order; a finally rejected row is left out. */
  static List<List<String>> acceptedRows(List<Map<String, Object>> jsonl, Context ctx) {
    List<List<String>> out = new ArrayList<>();
    for (Map<String, Object> row : jsonl) {
      if ("ACCEPTED".equals(row.get("status"))) {
        out.add(toRow(row, ctx));
      }
    }
    return out;
  }

  // ---------------------------------------------------------------- the files

  /** Writes {@code export/clauses.csv} and {@code export/README.md}; returns the row count. */
  static int export(Path ds) throws Exception {
    ObjectMapper json = new ObjectMapper();
    List<Map<String, Object>> jsonl = new ArrayList<>();
    for (String line :
        Files.readAllLines(ds.resolve("clauses/clauses.jsonl"), StandardCharsets.UTF_8)) {
      if (!line.isBlank()) {
        jsonl.add(json.readValue(line, MAP));
      }
    }
    List<ClauseDatasetSpecs.Row> planting =
        ClauseDatasetPilot.loadRows(ds.resolve("planting-table.yaml"));
    Map<String, String> sectionKeys = new HashMap<>();
    List<String> interpretive = new ArrayList<>();
    for (ClauseDatasetSpecs.Row r : planting) {
      sectionKeys.put(r.id(), r.sectionKey());
      if ("interpretive".equals(r.directionBasis())) {
        interpretive.add(r.id());
      }
    }
    Map<String, String> splits =
        ClauseDatasetSplits.parse(
            Files.readString(ds.resolve("splits.yaml"), StandardCharsets.UTF_8));
    Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
    Map<String, Map<String, Object>> meta = new HashMap<>();
    for (Map<String, Object> row : jsonl) {
      String contract = (String) row.get("contractId");
      if (!meta.containsKey(contract)) {
        Path file =
            ds.resolve("contracts")
                .resolve((String) row.get("language"))
                .resolve(contract + ".meta.yml");
        meta.put(contract, yaml.load(Files.readString(file, StandardCharsets.UTF_8)));
      }
    }
    List<List<String>> rows = acceptedRows(jsonl, new Context(splits, sectionKeys, meta));

    Map<String, Integer> bySplit = new TreeMap<>();
    Map<String, Integer> byLanguage = new TreeMap<>();
    for (List<String> r : rows) {
      bySplit.merge(r.get(COLUMNS.indexOf("split")), 1, Integer::sum);
      byLanguage.merge(r.get(COLUMNS.indexOf("language")), 1, Integer::sum);
    }
    Files.createDirectories(ds.resolve("export"));
    Files.write(ds.resolve("export/clauses.csv"), toCsvBytes(COLUMNS, rows));
    Files.writeString(
        ds.resolve("export/README.md"),
        readmeText(rows.size(), bySplit, byLanguage, interpretive),
        StandardCharsets.UTF_8);
    return rows.size();
  }

  private static String fmt(int n) {
    return String.format(Locale.US, "%,d", n);
  }

  static String readmeText(
      int texts,
      Map<String, Integer> rowsBySplit,
      Map<String, Integer> rowsByLanguage,
      List<String> interpretiveRows) {
    String headline = fmt(texts) + " clause texts (" + fmt(texts / 2) + " translation pairs)";
    StringBuilder md = new StringBuilder();
    md.append("# Synthetic clause dataset: CSV export\n\n");
    md.append(
            "**This dataset is synthetic. It is not real-world data.** Every clause was written by a model from a ")
        .append(
            "specification made by the team; no clause comes from a real contract, person or company. ")
        .append("Nothing in it is legal advice (`এটা আইনি পরামর্শ নয়`).\n\n");
    md.append("## What this file is\n\n`clauses.csv` has one row per accepted clause text: **")
        .append(headline)
        .append("**. ")
        .append(
            "A Bangla clause and its English translation are one pair (`pair_id`); count a pair once, not twice. ")
        .append("Clauses the generator rejected after regeneration are not in this file. ")
        .append(
            "The file is made from `../clauses/clauses.jsonl` by `./gradlew datasetExport` (no model call) and is the same ")
        .append(
            "every time. Rows are in file order: by specification, by clause, Bangla before English.\n\n");
    md.append("Rows by language: ")
        .append(rowsByLanguage)
        .append(". Rows by split: ")
        .append(rowsBySplit)
        .append(".\n\n");
    md.append(
            "## Opening it in Excel\n\nThe file is UTF-8 with a byte order mark, so Excel shows Bangla correctly when you open it. ")
        .append(
            "Fields with commas, quotes or line breaks are quoted (RFC 4180); records end with CRLF. ")
        .append("Fields that do not apply are empty, never the word `null`.\n\n");
    md.append("## Columns\n\n| Column | Meaning |\n| --- | --- |\n");
    String[][] doc = {
      {
        "clause_id",
        "ID of this clause text: `{pair_id}-{language}-{clause}`, for example `scl-0001-bn-c01`."
      },
      {"contract_id", "The contract it belongs to: `{pair_id}-bn` or `{pair_id}-en`."},
      {
        "pair_id",
        "The specification both languages were made from. The Bangla and English text of one clause share it."
      },
      {
        "language",
        "`bn` (written from the specification) or `en` (a model translation of the Bangla clause, made in the same call)."
      },
      {
        "split",
        "`train`, `dev` or `test`, from `../splits.yaml`. The split is by `pair_id`, so a clause and its translation, and all clauses of a contract, are in the same split."
      },
      {
        "clause_type",
        "One of the 22 `ClauseType` values, from the specification (not re-read from the text)."
      },
      {"text", "The clause text."},
      {
        "has_planted_risk",
        "`true` when the specification planted a risk in this clause (a value that conflicts with the law, an ambiguous qualified value, or a deliberately vague clause)."
      },
      {"risk_kind", "`CONFLICT` or `AMBIGUITY` for a planted risk; empty otherwise."},
      {
        "parameter",
        "The legal parameter the clause states, for example `DAILY_HOURS`; empty when the clause has no limit."
      },
      {
        "limit_value",
        "The limit in the corpus for that parameter (not the value written in the clause); empty when there is no limit."
      },
      {
        "limit_unit",
        "Unit of the limit, for example `HOURS` or `DAYS`; empty when there is no limit."
      },
      {
        "limit_kind",
        "`MAX` (a larger value conflicts) or `MIN` (a smaller value conflicts); empty when there is no limit."
      },
      {
        "direction_basis",
        "`textual` or `interpretive` (see limitations); empty when there is no limit."
      },
      {
        "section_key",
        "The statute section the limit comes from, in the form `{act}:{section}@{version}`, also for a compliant clause; empty when there is no limit."
      },
      {
        "requires_citation",
        "`true` when a correct analysis must cite that section (a planted risk with a supporting section)."
      },
      {"sector", "Sector of the contract."},
      {"style_register", "Style register of the contract (for example formal legal drafting)."},
      {"provenance", "Always `synthetic`."},
      {"generator_model", "The model that wrote the text."},
      {
        "generation_date",
        "Date of the first generation of the contract; a repaired clause keeps the contract's date (the sidecar records the repair)."
      },
    };
    for (String[] d : doc) {
      md.append("| `").append(d[0]).append("` | ").append(d[1]).append(" |\n");
    }
    md.append("\n## Limitations\n\n");
    md.append(
        "- **Synthetic, not real-world.** Model-written text from a specification; it is not a sample of real contracts and results on it say little about real documents.\n");
    md.append(
        "- **Not human-reviewed** (the data is not human-reviewed: no person has read these clauses or labels). Labels come from construction. No human spot-check has been done; the checks are automatic. The English text is a model translation and may drift from the Bangla.\n");
    md.append(
        "- **Legal links are unreviewed.** `section_key`, `limit_value` and the planted conflicts have not been checked as law by a person; some planted values may be lawful under other provisions (see `../planting-table.yaml`).\n");
    md.append("- **`direction_basis` = `interpretive`.** For the planting rows ")
        .append(interpretiveRows)
        .append(
            " the quote has no direction word (it states a fixed term), so `limit_kind` is our reading, legal review pending. ")
        .append(
            "`textual` means the quote has a direction word or states a plain entitlement we read as a minimum.\n");
    md.append(
        "- **Pairs are not independent.** A Bangla and an English clause of one pair carry the same content and the same label.\n");
    md.append(
        "- **Wording from one model.** Near-duplicate rejection limits repetition but does not prove diversity.\n\n");
    md.append("Full figures, checks and costs: `../reports/dataset-report.md`.\n");
    return md.toString();
  }

  public static void main(String[] args) throws Exception {
    Path ds =
        Path.of(args[0]).toAbsolutePath().normalize().resolve("eval/datasets/synthetic-clauses-v1");
    int rows = export(ds);
    // The headline must agree with the report written by the generator (R-07).
    Path report = ds.resolve("reports/dataset-report.json");
    if (Files.isRegularFile(report)) {
      JsonNode summary = new ObjectMapper().readTree(report.toFile()).path("summary");
      String expected = rows + " clause texts (" + rows / 2 + " translation pairs)";
      if (!summary.path("headline").asText().equals(expected)) {
        throw new IllegalStateException(
            "export has " + expected + " but the report says " + summary.path("headline").asText());
      }
    }
    ClauseDatasetPilot.writeManifest(ds);
    System.out.println("export/clauses.csv: " + rows + " rows, " + COLUMNS.size() + " columns");
  }
}
