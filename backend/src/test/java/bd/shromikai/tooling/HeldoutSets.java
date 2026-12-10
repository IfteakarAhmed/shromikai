package bd.shromikai.tooling;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.dataformat.yaml.YAMLFactory;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import org.jspecify.annotations.Nullable;

/**
 * The dev and held-out sets of the clause-aware support check (ADR-0033). Items come from the
 * synthetic clause dataset (planting specification, not Claude's reading, gives the label; the
 * clause text is model-generated) plus a small team-authored subset of the opposite kind. Selection
 * is deterministic: pairs are ordered by SHA-256 of {@code seed:key} and types are taken round
 * robin, so a larger set contains the smaller one. A frozen set carries a SHA-256 manifest and
 * {@link #verifyFrozen} refuses a changed file. Dev tooling; no model call.
 */
public final class HeldoutSets {

  public static final String VERSION = "clause-aware-v1";
  public static final long SEED = 20261210L;

  /** Clause types the pipeline never searches for (CandidateRetriever skips them). */
  static final Set<String> NO_SEARCH = Set.of("GENERAL_PROVISIONS", "OTHER");

  private static final ObjectMapper JSON =
      new ObjectMapper()
          .setSerializationInclusion(JsonInclude.Include.ALWAYS)
          .configure(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS, true);
  private static final ObjectMapper YAML = new ObjectMapper(new YAMLFactory());

  private HeldoutSets() {}

  /** A typed clause fact as the verifier would see it (no clause text). */
  public record Fact(String parameter, @Nullable Double value, String unit) {}

  /**
   * One evaluation item. {@code expected} is {@code VERIFIED} for a section that governs the
   * clause's subject and {@code NOT_VERIFIED} for one that does not. {@code sectionKey} and {@code
   * quote} of an abstain item are filled by the local search step ({@code sectionBasis}).
   */
  public record Item(
      String id,
      String set,
      String kind,
      boolean handBuilt,
      String clauseId,
      String pairId,
      String language,
      String clauseType,
      String clauseText,
      List<Fact> clauseFacts,
      String plantedRisk,
      @Nullable String plantingRow,
      String expected,
      String labelBasis,
      @Nullable String claim,
      @Nullable String quote,
      @Nullable String sectionKey,
      String sectionBasis) {

    public Item withSection(String key, String newQuote, String newClaim) {
      return new Item(
          id,
          set,
          kind,
          handBuilt,
          clauseId,
          pairId,
          language,
          clauseType,
          clauseText,
          clauseFacts,
          plantedRisk,
          plantingRow,
          expected,
          labelBasis,
          newClaim,
          newQuote,
          key,
          sectionBasis);
    }
  }

  /** A row of planting-table.yaml. */
  public record PlantingRow(
      String id,
      String clauseType,
      String parameter,
      double value,
      String unit,
      String limitKind,
      String directionBasis,
      String sectionKey,
      String quote,
      String sourceUrl,
      List<String> mayBeLawfulUnder,
      String caveat) {}

  // ------------------------------------------------------------------ selection

  /** The claim of a verify item: the planted limit, restated (deterministic, no model). */
  public static String limitClaim(PlantingRow row) {
    String number =
        row.value() % 1 == 0 ? String.valueOf((long) row.value()) : String.valueOf(row.value());
    String kind = row.limitKind().equals("MAX") ? "maximum" : "minimum";
    return "For "
        + row.parameter().toLowerCase(Locale.ROOT).replace('_', ' ')
        + ", the cited section sets a "
        + kind
        + " of "
        + number
        + " "
        + row.unit().toLowerCase(Locale.ROOT)
        + ".";
  }

  /**
   * Selects {@code perClass} abstain and {@code perClass} verify items of a split, stratified by
   * clause type, one language per clause pair, languages alternating. Abstain items have no section
   * yet.
   */
  public static List<Item> select(Path dataset, String split, int perClass, long seed)
      throws IOException {
    Set<String> pairs = splitPairs(dataset, split);
    Map<String, PlantingRow> planting = plantingTable(dataset);
    List<JsonNode> rows = new ArrayList<>();
    for (String line : Files.readAllLines(dataset.resolve("clauses/clauses.jsonl"))) {
      if (line.isBlank()) {
        continue;
      }
      JsonNode r = JSON.readTree(line);
      if ("ACCEPTED".equals(r.path("status").asText())
          && pairs.contains(r.path("pairId").asText())
          && r.path("gold").path("planted").asBoolean()) {
        rows.add(r);
      }
    }
    List<Item> out = new ArrayList<>();
    out.addAll(pick(rows, planting, split, "ABSTAIN", perClass, seed));
    out.addAll(pick(rows, planting, split, "VERIFY", perClass, seed));
    return out;
  }

  private static List<Item> pick(
      List<JsonNode> rows,
      Map<String, PlantingRow> planting,
      String split,
      String kind,
      int perClass,
      long seed) {
    boolean verify = kind.equals("VERIFY");
    // One entry per clause pair: key -> language -> row.
    Map<String, Map<String, JsonNode>> pairs = new TreeMap<>();
    for (JsonNode r : rows) {
      JsonNode gold = r.path("gold");
      boolean requires = gold.path("requiresCitation").asBoolean();
      String type = r.path("clauseType").asText();
      if (verify) {
        if (!requires || gold.path("plantingRow").isNull()) {
          continue;
        }
      } else if (requires
          || !"AMBIGUITY".equals(gold.path("riskKind").asText())
          || NO_SEARCH.contains(type)) {
        continue;
      }
      String key = r.path("pairId").asText() + ":" + r.path("label").asInt();
      pairs.computeIfAbsent(key, k -> new HashMap<>()).put(r.path("language").asText(), r);
    }
    Map<String, List<String>> byType = new TreeMap<>();
    for (Map.Entry<String, Map<String, JsonNode>> e : pairs.entrySet()) {
      if (e.getValue().size() < 2) {
        continue; // a clause pair needs both languages
      }
      String type = e.getValue().values().iterator().next().path("clauseType").asText();
      byType.computeIfAbsent(type, t -> new ArrayList<>()).add(e.getKey());
    }
    byType.values().forEach(l -> l.sort(Comparator.comparing(k -> sha(seed + ":" + k))));
    List<String> types = new ArrayList<>(byType.keySet());
    types.sort(Comparator.comparing(t -> sha(seed + ":type:" + t)));
    List<Item> out = new ArrayList<>();
    int[] cursor = new int[types.size()];
    int n = 0;
    boolean progress = true;
    while (out.size() < perClass && progress) {
      progress = false;
      for (int i = 0; i < types.size() && out.size() < perClass; i++) {
        List<String> keys = byType.get(types.get(i));
        if (cursor[i] >= keys.size()) {
          continue;
        }
        String key = keys.get(cursor[i]++);
        progress = true;
        String language = n % 2 == 0 ? "bn" : "en";
        JsonNode r = pairs.get(key).get(language);
        out.add(item(r, split, kind, ++n, planting));
      }
    }
    return out;
  }

  private static Item item(
      JsonNode r, String split, String kind, int n, Map<String, PlantingRow> planting) {
    boolean verify = kind.equals("VERIFY");
    List<Fact> facts = new ArrayList<>();
    for (JsonNode f : r.path("facts")) {
      facts.add(
          new Fact(
              f.path("parameter").asText(),
              f.path("value").isNumber() ? f.path("value").asDouble() : null,
              f.path("unit").asText()));
    }
    String rowId = r.path("gold").path("plantingRow").asText(null);
    PlantingRow row = rowId == null ? null : planting.get(rowId);
    if (verify && row == null) {
      throw new IllegalStateException("No planting row " + rowId + " for " + r.path("clauseId"));
    }
    return new Item(
        "ho-" + split + "-" + (verify ? "v" : "a") + "-" + String.format("%03d", n),
        split,
        kind,
        false,
        r.path("clauseId").asText(),
        r.path("pairId").asText(),
        r.path("language").asText(),
        r.path("clauseType").asText(),
        r.path("text").asText(),
        facts,
        r.path("gold").path("riskKind").asText() + "/" + r.path("mode").asText(),
        rowId,
        verify ? "VERIFIED" : "NOT_VERIFIED",
        "planting specification (dataset gold), not reviewed by a person",
        verify ? limitClaim(row) : null,
        verify ? row.quote() : null,
        verify ? row.sectionKey() : null,
        verify ? "planting-table" : "local-search-top1");
  }

  /** Items drafted by the team in {@code hand-built.yaml}; claims and quotes come from the rows. */
  public static List<Item> handBuilt(Path file, Path dataset, String split) throws IOException {
    JsonNode root = YAML.readTree(Files.readString(file));
    Map<String, PlantingRow> planting = plantingTable(dataset);
    List<Item> out = new ArrayList<>();
    for (JsonNode n : root.path("items")) {
      boolean verify = n.path("kind").asText().equals("VERIFY");
      PlantingRow row = verify ? planting.get(n.path("plantingRow").asText()) : null;
      if (verify && row == null) {
        throw new IllegalStateException("Unknown planting row in " + n.path("id").asText());
      }
      List<Fact> facts = new ArrayList<>();
      for (JsonNode f : n.path("facts")) {
        facts.add(
            new Fact(
                f.path("parameter").asText(),
                f.path("value").isNumber() ? f.path("value").asDouble() : null,
                f.path("unit").asText()));
      }
      out.add(
          new Item(
              n.path("id").asText(),
              split,
              n.path("kind").asText(),
              true,
              n.path("id").asText(),
              "hand-built",
              "en",
              n.path("clauseType").asText(),
              n.path("clauseText").asText(),
              facts,
              n.path("plantedRisk").asText(),
              verify ? row.id() : null,
              verify ? "VERIFIED" : "NOT_VERIFIED",
              "hand-built draft by Claude, unreviewed; a person must confirm before it counts",
              verify ? limitClaim(row) : null,
              verify ? row.quote() : null,
              verify ? row.sectionKey() : null,
              verify ? "planting-table" : "local-search-top1"));
    }
    return out;
  }

  // ------------------------------------------------------------------ inputs

  static Set<String> splitPairs(Path dataset, String split) throws IOException {
    JsonNode root = YAML.readTree(Files.readString(dataset.resolve("splits.yaml")));
    Set<String> out = new java.util.HashSet<>();
    root.path("splits").path(split).forEach(n -> out.add(n.asText()));
    if (out.isEmpty()) {
      throw new IllegalStateException("No pairs in split " + split);
    }
    return out;
  }

  public static Map<String, PlantingRow> plantingTable(Path dataset) throws IOException {
    JsonNode root = YAML.readTree(Files.readString(dataset.resolve("planting-table.yaml")));
    Map<String, PlantingRow> out = new LinkedHashMap<>();
    for (JsonNode n : root.path("rows")) {
      List<String> lawful = new ArrayList<>();
      n.path("mayBeLawfulUnder").forEach(x -> lawful.add(x.asText()));
      out.put(
          n.path("id").asText(),
          new PlantingRow(
              n.path("id").asText(),
              n.path("clauseType").asText(),
              n.path("parameter").asText(),
              n.path("value").asDouble(),
              n.path("unit").asText(),
              n.path("limitKind").asText(),
              n.path("directionBasis").asText(),
              n.path("sectionKey").asText(),
              n.path("quote").asText(),
              n.path("sourceUrl").asText(),
              lawful,
              n.path("caveat").asText("")));
    }
    return out;
  }

  // ------------------------------------------------------------------ freezing

  public static String toJsonl(List<Item> items) throws IOException {
    StringBuilder sb = new StringBuilder();
    for (Item i : items) {
      sb.append(JSON.writeValueAsString(i)).append('\n');
    }
    return sb.toString();
  }

  public static List<Item> readJsonl(Path file) throws IOException {
    List<Item> out = new ArrayList<>();
    for (String l : Files.readAllLines(file)) {
      if (!l.isBlank()) {
        out.add(JSON.readValue(l, Item.class));
      }
    }
    return out;
  }

  /** Files covered by the manifest, relative to the frozen directory. */
  static final List<String> FROZEN_FILES =
      List.of("dev.jsonl", "test.jsonl", "sections.json", "hand-built.yaml", "freeze.json");

  /** Writes {@code MANIFEST.sha256} over the frozen files. */
  public static void freeze(Path dir) throws IOException {
    StringBuilder sb = new StringBuilder();
    for (String f : FROZEN_FILES) {
      sb.append(sha(Files.readAllBytes(dir.resolve(f)))).append("  ").append(f).append('\n');
    }
    Files.writeString(dir.resolve("MANIFEST.sha256"), sb.toString(), StandardCharsets.UTF_8);
  }

  /** Throws when a frozen file changed, is missing, or the manifest is absent. */
  public static void verifyFrozen(Path dir) throws IOException {
    Path manifest = dir.resolve("MANIFEST.sha256");
    if (!Files.isRegularFile(manifest)) {
      throw new IllegalStateException("Not frozen: " + manifest + " is missing");
    }
    Map<String, String> expected = new LinkedHashMap<>();
    for (String l : Files.readAllLines(manifest)) {
      if (!l.isBlank()) {
        String[] p = l.split("  ", 2);
        expected.put(p[1], p[0]);
      }
    }
    if (!expected.keySet().equals(Set.copyOf(FROZEN_FILES))) {
      throw new IllegalStateException("The manifest does not list exactly " + FROZEN_FILES);
    }
    for (Map.Entry<String, String> e : expected.entrySet()) {
      String actual = sha(Files.readAllBytes(dir.resolve(e.getKey())));
      if (!actual.equals(e.getValue())) {
        throw new IllegalStateException(
            "Frozen file changed: " + e.getKey() + " (create a new version, do not edit)");
      }
    }
  }

  static String sha(String s) {
    return sha(s.getBytes(StandardCharsets.UTF_8));
  }

  static String sha(byte[] bytes) {
    try {
      return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }
}
