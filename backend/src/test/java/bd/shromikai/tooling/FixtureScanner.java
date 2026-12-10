package bd.shromikai.tooling;

import bd.shromikai.shared.ai.fake.FakeChatPort;
import bd.shromikai.shared.json.JsonSchemas;
import bd.shromikai.shared.logging.LogRedactor;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.io.IOException;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * {@code ./gradlew checkFixtures} ({@code scripts/check-fixtures}): R-02 and test-strategy.md §13
 * for everything under {@code src/test/resources/fixtures/}.
 *
 * <ul>
 *   <li>Recorded model responses ({@code llm/{promptId}/v{n}/{case}.json}) pass the structural and
 *       schema checks of {@link FakeChatPort} and contain no canary value outside placeholder form.
 *   <li>Documents ({@code documents/**}) have a {@code *.meta.yml} sidecar with {@code provenance}
 *       ({@code synthetic} or {@code public-template}), {@code source} and {@code licence}.
 *   <li>No text file contains an e-mail, Bangladeshi mobile or NID match that is not listed in
 *       {@code fixtures/canaries.yml}. P5 extends this with the full {@code PiiDetector}.
 * </ul>
 *
 * <p>With a third argument it also scans the synthetic clause dataset folder ({@link #scanDataset},
 * ADR-0029).
 */
public final class FixtureScanner {

  static final Set<String> PROVENANCES = Set.of("synthetic", "public-template");
  static final Set<String> TEXT_EXTENSIONS =
      Set.of(".json", ".yml", ".yaml", ".txt", ".md", ".html", ".csv", ".jsonl", ".xml");
  private static final Pattern LLM_PATH =
      Pattern.compile(
          "llm(?:-eval(?:-gemini)?)?/([a-z0-9-]+)/v([1-9][0-9]*)/(?:([A-Za-z0-9._-]+)/([0-9a-f]{16})|([A-Za-z0-9._-]+))\\.json");

  private final Path testResources;
  private final Path mainResources;
  private final ObjectMapper mapper = new ObjectMapper();

  public FixtureScanner(Path testResources, Path mainResources) {
    this.testResources = testResources;
    this.mainResources = mainResources;
  }

  public static void main(String[] args) throws IOException {
    FixtureScanner scanner = new FixtureScanner(Path.of(args[0]), Path.of(args[1]));
    List<String> violations = scanner.scan();
    for (int i = 2; i < args.length; i++) {
      violations.addAll(scanner.scanDataset(Path.of(args[i])));
    }
    if (!violations.isEmpty()) {
      violations.forEach(violation -> System.err.println("checkFixtures: " + violation));
      System.exit(1);
    }
    System.out.println("checkFixtures: OK");
  }

  public List<String> scan() throws IOException {
    Path fixtures = testResources.resolve("fixtures");
    List<String> violations = new ArrayList<>();
    if (!Files.isDirectory(fixtures)) {
      return violations;
    }
    Set<String> canaries = canaries(fixtures.resolve("canaries.yml"), violations);
    List<Path> files;
    try (Stream<Path> walk = Files.walk(fixtures)) {
      files = walk.filter(FixtureScanner::isFixtureFile).sorted().toList();
    }
    try (URLClassLoader loader =
        new URLClassLoader(
            new URL[] {testResources.toUri().toURL(), mainResources.toUri().toURL()}, null)) {
      JsonSchemas schemas = new JsonSchemas(loader);
      for (Path file : files) {
        String relative = fixtures.relativize(file).toString().replace('\\', '/');
        if (relative.equals("canaries.yml")
            || relative.equals(".gitkeep")
            || relative.endsWith("/.gitkeep")) {
          continue;
        }
        boolean model =
            relative.startsWith("llm/")
                || relative.startsWith("llm-eval/")
                || relative.startsWith("llm-eval-gemini/");
        if (model) {
          checkLlmFixture(relative, file, schemas, canaries, violations);
        } else if (relative.startsWith("documents/") && !relative.endsWith(".meta.yml")) {
          checkDocument(relative, file, violations);
        }
        if (isText(file) && !model) {
          checkPii(relative, Files.readString(file, StandardCharsets.UTF_8), canaries, violations);
        }
      }
    }
    return violations;
  }

  private static final Pattern README_CLAIM =
      Pattern.compile(
          "(?is)(?=.*\\bsynthetic\\b)(?=.*\\bnot (a )?real-world\\b)(?=.*\\bunreviewed\\b).*");
  private static final Pattern SECTION_KEY = Pattern.compile("[^:\\s]+:[^@\\s]+@[^\\s]+");
  private static final List<String> META_KEYS =
      List.of(
          "source",
          "licence",
          "language",
          "pairId",
          "specId",
          "specSha256",
          "generator",
          "promptId",
          "promptVersion",
          "seed",
          "corpusRelease",
          "gitSha",
          "generatedAt",
          "legallyReviewed");

  /**
   * The synthetic clause dataset folder ({@code eval/datasets/synthetic-clauses-v1}, ADR-0029): a
   * README that says synthetic and not real-world; a source record beside every contract with the
   * hash of its spec; a manifest that matches the files; a planting table whose rows carry a
   * section key, quote and source; and no PII-like value outside {@code canaries.yml}. A folder
   * that does not exist yields no violation. Quotes are checked against the corpus by the generator
   * tool, which needs the database; this scan needs none.
   */
  public List<String> scanDataset(Path dataset) throws IOException {
    List<String> violations = new ArrayList<>();
    if (!Files.isDirectory(dataset)) {
      return violations;
    }
    Set<String> canaries =
        canaries(testResources.resolve("fixtures").resolve("canaries.yml"), violations);
    List<Path> files;
    try (Stream<Path> walk = Files.walk(dataset)) {
      files = walk.filter(FixtureScanner::isFixtureFile).sorted().toList();
    }
    Path readme = dataset.resolve("README.md");
    if (!Files.isRegularFile(readme)
        || !README_CLAIM.matcher(Files.readString(readme, StandardCharsets.UTF_8)).matches()) {
      violations.add(
          "README.md: must state that the data is synthetic, not real-world, and that legal links are unreviewed");
    }
    for (Path file : files) {
      String relative = dataset.relativize(file).toString().replace('\\', '/');
      if (relative.equals("MANIFEST.sha256")) {
        continue;
      }
      if (isText(file)) {
        // A SHA-256 (the spec hash of a source record) can hold a run of digits that looks like an
        // identity number; it is not PII, so hashes are taken out before the PII check.
        String text =
            Files.readString(file, StandardCharsets.UTF_8).replaceAll("\\b[0-9a-f]{64}\\b", "");
        checkPii(relative, text, canaries, violations);
      }
      if (relative.startsWith("contracts/") && relative.endsWith(".md")) {
        checkContractRecord(dataset, relative, file, violations);
      }
    }
    checkManifest(dataset, files, violations);
    checkPlantingTable(dataset.resolve("planting-table.yaml"), violations);
    checkExport(dataset, violations);
    return violations;
  }

  /**
   * The CSV export ({@code export/clauses.csv}): a byte order mark, the documented header, one row
   * per accepted clause text of {@code clauses/clauses.jsonl}, no cell that is the string null, a
   * known split, and one split per pair. The PII scan covers the file as any other text file.
   */
  private static void checkExport(Path dataset, List<String> violations) throws IOException {
    Path csv = dataset.resolve("export/clauses.csv");
    if (!Files.isRegularFile(csv)) {
      return;
    }
    byte[] bytes = Files.readAllBytes(csv);
    if (!ClauseDatasetExport.hasBom(bytes)) {
      violations.add("export/clauses.csv: must start with a UTF-8 byte order mark");
    }
    List<List<String>> rows;
    try {
      rows = ClauseDatasetExport.parseCsv(bytes);
    } catch (IllegalArgumentException e) {
      violations.add("export/clauses.csv: is not valid CSV (" + e.getMessage() + ")");
      return;
    }
    if (rows.isEmpty() || !rows.get(0).equals(ClauseDatasetExport.COLUMNS)) {
      violations.add("export/clauses.csv: header does not match the documented columns");
      return;
    }
    List<List<String>> data = rows.subList(1, rows.size());
    int splitColumn = ClauseDatasetExport.COLUMNS.indexOf("split");
    int pairColumn = ClauseDatasetExport.COLUMNS.indexOf("pair_id");
    Map<String, Set<String>> splitsOfPair = new java.util.TreeMap<>();
    for (int i = 0; i < data.size(); i++) {
      List<String> row = data.get(i);
      int number = i + 2;
      if (row.size() != ClauseDatasetExport.COLUMNS.size()) {
        violations.add("export/clauses.csv: row " + number + " has " + row.size() + " fields");
        continue;
      }
      for (int c = 0; c < row.size(); c++) {
        if (row.get(c).equals("null")) {
          violations.add(
              "export/clauses.csv: row "
                  + number
                  + " column "
                  + ClauseDatasetExport.COLUMNS.get(c)
                  + " is the string null");
        }
      }
      if (!Set.of("train", "dev", "test").contains(row.get(splitColumn))) {
        violations.add(
            "export/clauses.csv: row " + number + " has an unknown split " + row.get(splitColumn));
      }
      splitsOfPair
          .computeIfAbsent(row.get(pairColumn), k -> new java.util.TreeSet<>())
          .add(row.get(splitColumn));
    }
    splitsOfPair.forEach(
        (pair, splits) -> {
          if (splits.size() > 1) {
            violations.add("export/clauses.csv: pair " + pair + " is in more than one split");
          }
        });
    Path jsonl = dataset.resolve("clauses/clauses.jsonl");
    if (Files.isRegularFile(jsonl)) {
      ObjectMapper json = new ObjectMapper();
      Set<String> accepted = new java.util.TreeSet<>();
      for (String line : Files.readAllLines(jsonl, StandardCharsets.UTF_8)) {
        if (!line.isBlank()) {
          JsonNode row = json.readTree(line);
          if ("ACCEPTED".equals(row.path("status").asText())) {
            accepted.add(row.path("clauseId").asText());
          }
        }
      }
      Set<String> exported = new java.util.TreeSet<>();
      data.stream().filter(r -> !r.isEmpty()).forEach(r -> exported.add(r.get(0)));
      if (data.size() != accepted.size()) {
        violations.add(
            "export/clauses.csv: has "
                + data.size()
                + " rows but clauses/clauses.jsonl has "
                + accepted.size()
                + " accepted clause texts");
      }
      for (String id : accepted) {
        if (!exported.contains(id)) {
          violations.add("export/clauses.csv: clause " + id + " is missing");
        }
      }
      for (String id : exported) {
        if (!accepted.contains(id)) {
          violations.add("export/clauses.csv: clause " + id + " is not an accepted clause text");
        }
      }
    }
  }

  private static void checkContractRecord(
      Path dataset, String relative, Path file, List<String> violations) throws IOException {
    String name = file.getFileName().toString();
    Path sidecar = file.resolveSibling(name.substring(0, name.length() - 3) + ".meta.yml");
    if (!Files.isRegularFile(sidecar)) {
      violations.add(relative + ": missing source record " + sidecar.getFileName());
      return;
    }
    Object loaded =
        new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(sidecar));
    if (!(loaded instanceof Map<?, ?> meta)) {
      violations.add(relative + ": source record must be a mapping");
      return;
    }
    if (!"synthetic".equals(String.valueOf(meta.get("provenance")))) {
      violations.add(relative + ": provenance must be synthetic");
    }
    for (String key : META_KEYS) {
      if (meta.get(key) == null || String.valueOf(meta.get(key)).isBlank()) {
        violations.add(relative + ": source record needs " + key);
      }
    }
    String lang = file.getParent().getFileName().toString();
    if (meta.get("language") != null && !lang.equals(String.valueOf(meta.get("language")))) {
      violations.add(relative + ": language does not match its folder");
    }
    Object specId = meta.get("specId");
    Object recorded = meta.get("specSha256");
    if (specId != null && recorded != null) {
      Path spec = dataset.resolve("specs").resolve(specId + ".spec.yaml");
      if (!Files.isRegularFile(spec)) {
        violations.add(relative + ": spec specs/" + specId + ".spec.yaml is missing");
      } else if (!sha256(spec).equals(String.valueOf(recorded))) {
        violations.add(relative + ": specSha256 does not match specs/" + specId + ".spec.yaml");
      }
    }
  }

  /**
   * A regular file the scanner checks. Finder metadata ({@code .DS_Store}) is not a fixture: it
   * changes whenever a folder is opened, is git-ignored and is never listed in a manifest.
   */
  static boolean isFixtureFile(Path file) {
    return Files.isRegularFile(file) && !file.getFileName().toString().equals(".DS_Store");
  }

  private static void checkManifest(Path dataset, List<Path> files, List<String> violations)
      throws IOException {
    Path manifest = dataset.resolve("MANIFEST.sha256");
    Map<String, String> listed = new java.util.LinkedHashMap<>();
    if (Files.isRegularFile(manifest)) {
      for (String line : Files.readAllLines(manifest, StandardCharsets.UTF_8)) {
        if (!line.isBlank()) {
          int gap = line.indexOf("  ");
          if (gap != 64) {
            violations.add("MANIFEST.sha256: malformed line");
          } else {
            listed.put(line.substring(gap + 2), line.substring(0, gap));
          }
        }
      }
    } else if (files.stream().anyMatch(f -> f.toString().contains("/contracts/"))) {
      violations.add("MANIFEST.sha256 is missing");
      return;
    }
    for (Path file : files) {
      String relative = dataset.relativize(file).toString().replace('\\', '/');
      if (relative.equals("MANIFEST.sha256") || !Files.isRegularFile(manifest)) {
        continue;
      }
      String expected = listed.remove(relative);
      if (expected == null) {
        violations.add("MANIFEST.sha256: does not list " + relative);
      } else if (!expected.equals(sha256(file))) {
        violations.add("MANIFEST.sha256: hash differs for " + relative);
      }
    }
    listed
        .keySet()
        .forEach(missing -> violations.add("MANIFEST.sha256: lists missing file " + missing));
  }

  private static void checkPlantingTable(Path table, List<String> violations) throws IOException {
    if (!Files.isRegularFile(table)) {
      return;
    }
    Object loaded =
        new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(table));
    if (!(loaded instanceof Map<?, ?> map) || !(map.get("rows") instanceof List<?> rows)) {
      violations.add("planting-table.yaml: needs a rows list");
      return;
    }
    for (Object row : rows) {
      if (!(row instanceof Map<?, ?> r)) {
        violations.add("planting-table.yaml: a row must be a mapping");
        continue;
      }
      String id = String.valueOf(r.get("id"));
      Object key = r.get("sectionKey");
      if (key == null || !SECTION_KEY.matcher(String.valueOf(key)).matches()) {
        violations.add("planting-table.yaml: row " + id + " has an invalid sectionKey");
      }
      for (String needed : List.of("quote", "sourceUrl", "legalStatus")) {
        if (r.get(needed) == null || String.valueOf(r.get(needed)).isBlank()) {
          violations.add("planting-table.yaml: row " + id + " needs " + needed);
        }
      }
      if (!Set.of("textual", "interpretive").contains(String.valueOf(r.get("directionBasis")))) {
        violations.add(
            "planting-table.yaml: row " + id + " directionBasis must be textual or interpretive");
      }
      String status = String.valueOf(r.get("legalStatus"));
      if (r.get("legalStatus") != null && !Set.of("unreviewed", "reviewed").contains(status)) {
        violations.add(
            "planting-table.yaml: row " + id + " legalStatus must be unreviewed or reviewed");
      } else if (status.equals("reviewed") && r.get("reviewer") == null) {
        violations.add("planting-table.yaml: row " + id + " is marked reviewed without a reviewer");
      }
    }
  }

  private static String sha256(Path file) throws IOException {
    try {
      return java.util.HexFormat.of()
          .formatHex(
              java.security.MessageDigest.getInstance("SHA-256").digest(Files.readAllBytes(file)));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IOException(e);
    }
  }

  private void checkLlmFixture(
      String relative,
      Path file,
      JsonSchemas schemas,
      Set<String> canaries,
      List<String> violations)
      throws IOException {
    Matcher path = LLM_PATH.matcher(relative);
    if (!path.matches()) {
      violations.add(
          relative
              + ": model fixtures must be llm/{promptId}/v{n}/{caseId}.json or"
              + " llm/{promptId}/v{n}/{caseId}/{requestSha16}.json");
      return;
    }
    JsonNode fixture;
    try {
      fixture = mapper.readTree(file.toFile());
    } catch (IOException e) {
      violations.add(relative + ": not valid JSON");
      return;
    }
    FakeChatPort.checkFixture(fixture, path.group(1), Integer.parseInt(path.group(2)), schemas)
        .forEach(problem -> violations.add(relative + ": " + problem));
    if (fixture.path("schemaInvalidAsRecorded").asBoolean(false)) {
      // FakeChatPort skips the schema check for a marked fixture, so the scanner makes sure the
      // mark is earned: the answer must really fail its schema, or the mark hides a valid fixture.
      String schema = FakeChatPort.schemaLocation(path.group(1), Integer.parseInt(path.group(2)));
      if (schemas.exists(schema)
          && fixture.hasNonNull("response")
          && schemas.validate(schema, fixture.get("response")).isEmpty()) {
        violations.add(
            relative + ": marked schemaInvalidAsRecorded but the response is valid for its schema");
      }
    }
    String caseId = path.group(3) != null ? path.group(3) : path.group(5);
    if (!caseId.equals(fixture.path("caseId").asText())) {
      violations.add(relative + ": caseId does not match the file name");
    }
    if (path.group(4) != null
        && !fixture.path("requestSha256").asText().startsWith(path.group(4))) {
      violations.add(relative + ": file name is not the start of requestSha256");
    }
    StringBuilder text = new StringBuilder();
    collectStrings(fixture, text);
    String response = fixture.path("response").toString();
    for (String canary : canaries) {
      if (response.contains(canary)) {
        violations.add(relative + ": response contains a canary value outside placeholder form");
      }
    }
    checkPii(relative, text.toString(), canaries, violations);
  }

  /** String values of a fixture, without the request hash (hex digits look like numbers). */
  private static void collectStrings(JsonNode node, StringBuilder out) {
    if (node.isObject()) {
      node.properties()
          .forEach(
              entry -> {
                if (!entry.getKey().equals("requestSha256")) {
                  collectStrings(entry.getValue(), out);
                }
              });
    } else if (node.isArray()) {
      node.forEach(child -> collectStrings(child, out));
    } else if (node.isTextual()) {
      out.append(node.asText()).append('\n');
    }
  }

  private static void checkDocument(String relative, Path file, List<String> violations)
      throws IOException {
    Path sidecar = file.resolveSibling(file.getFileName() + ".meta.yml");
    if (!Files.isRegularFile(sidecar)) {
      violations.add(relative + ": missing sidecar " + sidecar.getFileName());
      return;
    }
    Object loaded =
        new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(sidecar));
    if (!(loaded instanceof Map<?, ?> meta)) {
      violations.add(relative + ": sidecar must be a mapping");
      return;
    }
    if (!PROVENANCES.contains(String.valueOf(meta.get("provenance")))) {
      violations.add(relative + ": provenance must be synthetic or public-template");
    }
    for (String key : List.of("source", "licence")) {
      if (!(meta.get(key) instanceof String value) || value.isBlank()) {
        violations.add(relative + ": sidecar needs " + key);
      }
    }
  }

  private static void checkPii(
      String relative, String text, Set<String> canaries, List<String> violations) {
    for (String match : LogRedactor.piiMatches(text)) {
      if (!canaries.contains(match)) {
        violations.add(relative + ": PII-like value not listed in canaries.yml");
      }
    }
  }

  private static Set<String> canaries(Path file, List<String> violations) throws IOException {
    Set<String> values = new LinkedHashSet<>();
    if (!Files.isRegularFile(file)) {
      violations.add("fixtures/canaries.yml is missing");
      return values;
    }
    Object loaded = new Yaml(new SafeConstructor(new LoaderOptions())).load(Files.readString(file));
    if (loaded instanceof Map<?, ?> map && map.get("values") instanceof Map<?, ?> groups) {
      groups.values().forEach(group -> collect(group, values));
    } else {
      violations.add("fixtures/canaries.yml needs a values mapping");
    }
    return values;
  }

  private static void collect(Object node, Set<String> values) {
    if (node instanceof List<?> list) {
      list.forEach(item -> collect(item, values));
    } else if (node instanceof Map<?, ?> map) {
      map.values().forEach(item -> collect(item, values));
    } else if (node != null) {
      values.add(String.valueOf(node));
    }
  }

  private static boolean isText(Path file) {
    String name = file.getFileName().toString();
    int dot = name.lastIndexOf('.');
    return dot >= 0 && TEXT_EXTENSIONS.contains(name.substring(dot));
  }
}
