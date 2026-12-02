package bd.shromikai.tooling;

import com.fasterxml.jackson.core.type.TypeReference;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Adds {@code directionBasis} ({@code textual} or {@code interpretive}, from the planting table) to
 * an existing synthetic clause dataset (ADR-0029): to the spec files, to every row of {@code
 * clauses.jsonl} (top level and gold label), to the sidecar of each contract (the new spec hash)
 * and to the reports. {@code ./gradlew datasetAnnotate}. No model call, no spend, no clause text is
 * touched or regenerated. Development tooling, not product code.
 */
public final class ClauseDatasetAnnotate {

  private ClauseDatasetAnnotate() {}

  private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {};

  /** A copy of the row with the basis of its planting row, or null where it has no limit. */
  @SuppressWarnings("unchecked")
  static Map<String, Object> annotateRow(Map<String, Object> row, Map<String, String> basisByRow) {
    Map<String, Object> out = new LinkedHashMap<>(row);
    Map<String, Object> gold = new LinkedHashMap<>((Map<String, Object>) row.get("gold"));
    String plantingRow = (String) gold.get("plantingRow");
    String basis = null;
    if (plantingRow != null) {
      basis = basisByRow.get(plantingRow);
      if (basis == null) {
        throw new IllegalStateException("no planting row " + plantingRow);
      }
    }
    gold.put("directionBasis", basis);
    out.put("gold", gold);
    out.put("directionBasis", basis);
    return out;
  }

  /** Accepted rows and accepted pairs (Bangla rows) by basis; {@code none} has no limit. */
  static Map<String, Map<String, Integer>> countByBasis(List<Map<String, Object>> rows) {
    Map<String, Map<String, Integer>> out = new LinkedHashMap<>();
    for (String key : List.of("textual", "interpretive", "none")) {
      out.put(key, new LinkedHashMap<>(Map.of("rows", 0, "pairs", 0)));
    }
    for (Map<String, Object> row : rows) {
      if (!"ACCEPTED".equals(row.get("status"))) {
        continue;
      }
      Map<String, Integer> c =
          out.get(row.get("directionBasis") == null ? "none" : (String) row.get("directionBasis"));
      c.merge("rows", 1, Integer::sum);
      if ("bn".equals(row.get("language"))) {
        c.merge("pairs", 1, Integer::sum);
      }
    }
    return out;
  }

  public static void main(String[] args) throws Exception {
    Path ds =
        Path.of(args[0]).toAbsolutePath().normalize().resolve("eval/datasets/synthetic-clauses-v1");
    List<ClauseDatasetSpecs.Row> planting =
        ClauseDatasetPilot.loadRows(ds.resolve("planting-table.yaml"));
    Map<String, String> basis = new LinkedHashMap<>();
    planting.forEach(r -> basis.put(r.id(), r.directionBasis()));
    Map<String, List<String>> idsByBasis = new LinkedHashMap<>();
    idsByBasis.put("textual", new ArrayList<>());
    idsByBasis.put("interpretive", new ArrayList<>());
    basis.forEach((id, b) -> idsByBasis.get(b).add(id));

    // 1. clauses.jsonl: same rows, same text, one more field.
    Path clausesFile = ds.resolve("clauses/clauses.jsonl");
    List<Map<String, Object>> rows = new ArrayList<>();
    StringBuilder jsonl = new StringBuilder();
    for (String line : Files.readAllLines(clausesFile, StandardCharsets.UTF_8)) {
      if (!line.isBlank()) {
        Map<String, Object> row =
            annotateRow(ClauseDatasetPilot.COMPACT.readValue(line, MAP), basis);
        rows.add(row);
        jsonl.append(ClauseDatasetPilot.COMPACT.writeValueAsString(row)).append('\n');
      }
    }
    Files.writeString(clausesFile, jsonl.toString(), StandardCharsets.UTF_8);

    // 2. Specs: rebuilt from the seed; they must equal the files except for the new field.
    List<Path> specFiles;
    try (Stream<Path> list = Files.list(ds.resolve("specs"))) {
      specFiles = list.sorted().toList();
    }
    List<Map<String, Object>> specs =
        ClauseDatasetSpecs.build(planting, specFiles.size(), ClauseDatasetPilot.SEED);
    Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
    for (Map<String, Object> spec : specs) {
      String id = (String) spec.get("id");
      Path file = ds.resolve("specs").resolve(id + ".spec.yaml");
      String rebuilt = ClauseDatasetPilot.dumpYaml(spec);
      Map<String, Object> expected = yaml.load(rebuilt);
      stripBasis(expected);
      if (!Objects.equals(yaml.load(Files.readString(file, StandardCharsets.UTF_8)), expected)) {
        throw new IllegalStateException("spec " + id + " differs from the file on disk");
      }
      Files.writeString(file, rebuilt, StandardCharsets.UTF_8);
      String sha = ClauseDatasetPilot.sha256(Files.readAllBytes(file));
      for (String lang : List.of("bn", "en")) {
        Path meta = ds.resolve("contracts").resolve(lang).resolve(id + "-" + lang + ".meta.yml");
        Map<String, Object> m = yaml.load(Files.readString(meta, StandardCharsets.UTF_8));
        m.put("specSha256", sha);
        m.put(
            "specMetadataUpdated",
            "2026-12-03: gold.directionBasis added to the spec; no clause text regenerated");
        Files.writeString(meta, ClauseDatasetPilot.dumpYaml(m), StandardCharsets.UTF_8);
      }
    }

    // 3. Report: counts by basis, then the markdown from the same data.
    Path reportFile = ds.resolve("reports/dataset-report.json");
    Map<String, Object> report =
        ClauseDatasetPilot.COMPACT.readValue(
            Files.readString(reportFile, StandardCharsets.UTF_8), MAP);
    @SuppressWarnings("unchecked")
    Map<String, Object> summary = (Map<String, Object>) report.get("summary");
    summary.put("directionBasis", countByBasis(rows));
    summary.put("plantingRowsByDirectionBasis", idsByBasis);
    Files.writeString(
        reportFile,
        ClauseDatasetPilot.JSON.writeValueAsString(report) + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        ds.resolve("reports/dataset-report.md"),
        ClauseDatasetPilot.markdown(report),
        StandardCharsets.UTF_8);
    ClauseDatasetPilot.writeManifest(ds);
    System.out.println("direction basis (accepted rows and pairs): " + countByBasis(rows));
    System.out.println("planting rows by basis: " + idsByBasis);
  }

  @SuppressWarnings("unchecked")
  private static void stripBasis(Map<String, Object> spec) {
    for (Map<String, Object> clause : (List<Map<String, Object>>) spec.get("clauses")) {
      ((Map<String, Object>) clause.get("gold")).remove("directionBasis");
    }
  }
}
