package bd.shromikai.tooling;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The train, dev and test split of the synthetic clause dataset (ADR-0029): by specification, so a
 * Bangla and an English clause of one pair, and every clause of one contract, share a split. 80 %,
 * 10 % and 10 % of the specifications, in the order of the SHA-256 of seed and ID, which makes the
 * split reproducible. {@code ./gradlew datasetSplits} writes {@code splits.yaml} once and refuses
 * to overwrite it. No model call, no spend. Development tooling, not product code.
 */
public final class ClauseDatasetSplits {

  private ClauseDatasetSplits() {}

  static final List<String> NAMES = List.of("train", "dev", "test");

  /** Every pair ID mapped to its split. */
  static Map<String, String> assign(List<String> pairIds, long seed) {
    List<String> ordered = new ArrayList<>(pairIds);
    ordered.sort(
        Comparator.comparing((String id) -> hash(seed + ":" + id))
            .thenComparing(Comparator.naturalOrder()));
    int n = ordered.size();
    int dev = n >= 3 ? Math.max(1, (int) Math.round(0.1 * n)) : (int) Math.round(0.1 * n);
    int train =
        n >= 3 ? Math.min((int) Math.round(0.8 * n), n - dev - 1) : (int) Math.round(0.8 * n);
    Map<String, String> out = new TreeMap<>();
    for (int i = 0; i < n; i++) {
      out.put(ordered.get(i), i < train ? "train" : i < train + dev ? "dev" : "test");
    }
    return out;
  }

  private static String hash(String text) {
    try {
      return java.util.HexFormat.of()
          .formatHex(
              java.security.MessageDigest.getInstance("SHA-256")
                  .digest(text.getBytes(StandardCharsets.UTF_8)));
    } catch (java.security.NoSuchAlgorithmException e) {
      throw new IllegalStateException(e);
    }
  }

  static String yaml(Map<String, String> split, long seed) {
    Map<String, List<String>> ids = new LinkedHashMap<>();
    NAMES.forEach(name -> ids.put(name, new ArrayList<>()));
    new TreeMap<>(split).forEach((id, name) -> ids.get(name).add(id));
    Map<String, Object> counts = new LinkedHashMap<>();
    ids.forEach(
        (name, list) -> {
          Map<String, Object> c = new LinkedHashMap<>();
          c.put("pairs", list.size());
          c.put("contracts", list.size() * 2);
          counts.put(name, c);
        });
    Map<String, Object> out = new LinkedHashMap<>();
    out.put("status", "proposed: assigned by the generator, not reviewed");
    out.put(
        "rule",
        "By specification (pair): the Bangla and the English contract of a pair and all their clauses"
            + " share one split. Pairs ordered by SHA-256 of seed:pairId; the first 80 % are train,"
            + " the next 10 % dev, the rest test.");
    out.put("seed", seed);
    out.put("unit", "pairId (contract IDs are pairId-bn and pairId-en)");
    out.put("counts", counts);
    out.put("splits", ids);
    return ClauseDatasetPilot.dumpYaml(out);
  }

  /** The pair-to-split map of a {@code splits.yaml}. */
  @SuppressWarnings("unchecked")
  static Map<String, String> parse(String yaml) {
    Map<String, Object> root = new Yaml(new SafeConstructor(new LoaderOptions())).load(yaml);
    Map<String, List<String>> splits = (Map<String, List<String>>) root.get("splits");
    Map<String, String> out = new TreeMap<>();
    splits.forEach((name, ids) -> ids.forEach(id -> out.put(id, name)));
    return out;
  }

  public static void main(String[] args) throws Exception {
    Path ds = Path.of(args[0]).resolve("eval/datasets/synthetic-clauses-v1");
    Path file = ds.resolve("splits.yaml");
    if (Files.exists(file)) {
      throw new IllegalStateException("splits.yaml exists and is not overwritten");
    }
    List<String> ids;
    try (Stream<Path> list = Files.list(ds.resolve("specs"))) {
      ids = list.map(p -> p.getFileName().toString().replace(".spec.yaml", "")).sorted().toList();
    }
    Map<String, String> split = assign(ids, ClauseDatasetPilot.SEED);
    Files.writeString(file, yaml(split, ClauseDatasetPilot.SEED), StandardCharsets.UTF_8);
    System.out.println("splits.yaml: " + ids.size() + " pairs " + new TreeMap<>(count(split)));
  }

  private static Map<String, Long> count(Map<String, String> split) {
    Map<String, Long> out = new LinkedHashMap<>();
    split.values().forEach(s -> out.merge(s, 1L, Long::sum));
    return out;
  }
}
