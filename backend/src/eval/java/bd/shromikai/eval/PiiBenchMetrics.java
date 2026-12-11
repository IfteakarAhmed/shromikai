package bd.shromikai.eval;

import bd.shromikai.privacy.LocalEntities;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Pattern;

/**
 * Recall and precision of the local PII model (M-25) for the model benchmark, from the model's raw
 * answers and the redacted text. Pure functions; every number the benchmark report prints comes
 * from here (R-07).
 *
 * <ul>
 *   <li><b>End-to-end recall</b>, every PII type: a gold value counts as recalled if it no longer
 *       occurs in the redacted text (NFC, case-insensitive). This is what protects the user.
 *   <li><b>Extraction recall</b>, the four kinds only the model finds: a gold value counts if the
 *       model returned exactly that string (after NFC, edge punctuation and case) as the same kind.
 *   <li><b>Precision</b>, the four model kinds: a distinct returned string per contract and kind
 *       counts as correct if it equals a gold value of that kind or is a whole-word part of one.
 *       Role words and strings not in the gold list are wrong.
 * </ul>
 */
public final class PiiBenchMetrics {

  /** Gold types the local model is responsible for, with the kind it files them under. */
  static final Map<String, String> MODEL_KINDS =
      Map.of(
          "PERSON", "persons",
          "ORG", "organisations",
          "ADDRESS", "addresses",
          "EMPLOYEE_ID", "employee_ids");

  private static final Pattern EDGE = Pattern.compile("^[\\p{P}\\p{S}\\s]+|[\\p{P}\\p{S}\\s]+$");

  private PiiBenchMetrics() {}

  public record Gold(String type, String value) {}

  /** One contract: its gold list, what the model returned (raw) and the redacted text. */
  public record Contract(String id, List<Gold> gold, LocalEntities raw, String redactedText) {}

  /** k of n, with its Wilson 95 % interval. */
  public record Counts(long k, long n) {
    public double rate() {
      return n == 0 ? Double.NaN : (double) k / n;
    }

    public double[] wilson() {
      return Stats.wilson(k, n);
    }

    public Counts plus(Counts other) {
      return new Counts(k + other.k, n + other.n);
    }

    /** {@code 92.0% (23/25) [75.0, 97.8]}: the count always stands beside the percentage. */
    public String format() {
      double[] w = wilson();
      if (w == null) {
        return "n/a (0)";
      }
      return String.format(
          Locale.ROOT, "%.1f%% (%d/%d) [%.1f, %.1f]", rate() * 100, k, n, w[0] * 100, w[1] * 100);
    }
  }

  /** Whether the two Wilson intervals are disjoint, the only separation the sample supports. */
  public static boolean separable(Counts a, Counts b) {
    double[] x = a.wilson();
    double[] y = b.wilson();
    if (x == null || y == null) {
      return false;
    }
    return x[1] < y[0] || y[1] < x[0];
  }

  /** The scores of one model run over all contracts. */
  public static final class Scores {
    private final Map<String, long[]> endToEnd = new LinkedHashMap<>();
    private final Map<String, long[]> extraction = new LinkedHashMap<>();
    private final Map<String, long[]> precision = new LinkedHashMap<>();
    private long roleWordFalsePositives;

    private static Counts of(Map<String, long[]> map, String type) {
      long[] v = map.get(type);
      return v == null ? new Counts(0, 0) : new Counts(v[0], v[1]);
    }

    private static Counts sum(Map<String, long[]> map) {
      Counts total = new Counts(0, 0);
      for (long[] v : map.values()) {
        total = total.plus(new Counts(v[0], v[1]));
      }
      return total;
    }

    public Counts endToEnd(String type) {
      return of(endToEnd, type);
    }

    public Counts endToEndOverall() {
      return sum(endToEnd);
    }

    public Counts extractionRecall(String type) {
      return of(extraction, type);
    }

    public Counts extractionRecallOverall() {
      return sum(extraction);
    }

    public Counts precision(String type) {
      return of(precision, type);
    }

    public Counts precisionOverall() {
      return sum(precision);
    }

    public long roleWordFalsePositives() {
      return roleWordFalsePositives;
    }

    /** Gold types that occur, in first-seen order. */
    public List<String> goldTypes() {
      return new ArrayList<>(endToEnd.keySet());
    }
  }

  public static Scores score(List<Contract> contracts, Predicate<String> isRoleWord) {
    Scores s = new Scores();
    for (Contract c : contracts) {
      String redacted = norm(c.redactedText());
      for (Gold g : c.gold()) {
        boolean gone = !redacted.contains(norm(g.value()));
        add(s.endToEnd, g.type(), gone);
        String kind = MODEL_KINDS.get(g.type());
        if (kind != null) {
          add(s.extraction, g.type(), returned(c.raw(), kind).contains(norm(g.value())));
        }
      }
      for (Map.Entry<String, String> e : MODEL_KINDS.entrySet()) {
        List<String> golds =
            c.gold().stream()
                .filter(g -> g.type().equals(e.getKey()))
                .map(g -> norm(g.value()))
                .toList();
        for (String value : returned(c.raw(), e.getValue())) {
          boolean correct =
              golds.stream().anyMatch(g -> g.equals(value) || wholeWordPart(g, value));
          add(s.precision, e.getKey(), correct);
          if (!correct && isRoleWord.test(value)) {
            s.roleWordFalsePositives++;
          }
        }
      }
    }
    return s;
  }

  private static void add(Map<String, long[]> map, String type, boolean hit) {
    long[] v = map.computeIfAbsent(type, t -> new long[2]);
    v[1]++;
    if (hit) {
      v[0]++;
    }
  }

  private static Set<String> returned(LocalEntities raw, String kind) {
    List<String> values =
        switch (kind) {
          case "persons" -> raw.persons();
          case "organisations" -> raw.organisations();
          case "addresses" -> raw.addresses();
          default -> raw.employeeIds();
        };
    Set<String> out = new LinkedHashSet<>();
    for (String v : values) {
      String n = norm(v);
      if (!n.isEmpty()) {
        out.add(n);
      }
    }
    return out;
  }

  /** {@code part} is one or more whole words of {@code whole}, in order and adjacent. */
  private static boolean wholeWordPart(String whole, String part) {
    List<String> w = Arrays.asList(whole.split("\\s+"));
    List<String> p = Arrays.asList(part.split("\\s+"));
    return p.size() < w.size() && Collections.indexOfSubList(w, p) >= 0;
  }

  /** NFC, edge punctuation removed, lower case. */
  static String norm(String value) {
    String nfc = Normalizer.normalize(value.strip(), Normalizer.Form.NFC);
    return EDGE.matcher(nfc).replaceAll("").toLowerCase(Locale.ROOT);
  }
}
