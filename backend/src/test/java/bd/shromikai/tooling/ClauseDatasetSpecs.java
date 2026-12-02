package bd.shromikai.tooling;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;

/**
 * The deterministic spec builder of the synthetic clause dataset (ADR-0029): no model, no network.
 * A spec lists ten clauses of one contract with their facts and gold labels. Every planted value is
 * derived from the limit of a planting-table row (read from the corpus, R-10), never from a number
 * of this class. Development tooling, not product code.
 *
 * <p>Value classes of a clause that states a limit-bearing fact:
 *
 * <ul>
 *   <li>{@code COMPLIANT_AT_LIMIT}: exactly the limit (right on the edge, not a risk);
 *   <li>{@code COMPLIANT_GENEROUS}: clearly on the permitted side of the limit;
 *   <li>{@code VIOLATING_NEAR}: just past the limit (a small step, so the number alone is not a
 *       giveaway);
 *   <li>{@code VIOLATING_FAR}: well past the limit;
 *   <li>{@code AMBIGUOUS_QUALIFIED}: exactly the limit, but with a qualification that leaves it
 *       unclear whether the entitlement really holds (kind {@code AMBIGUITY}).
 * </ul>
 */
final class ClauseDatasetSpecs {

  private ClauseDatasetSpecs() {}

  /** The 22 values of {@code ClauseType} (api.md §5.1) in their natural contract order. */
  static final List<String> TYPES =
      List.of(
          "APPOINTMENT_AND_ROLE",
          "PROBATION",
          "WAGES",
          "WAGE_PAYMENT_AND_DEDUCTIONS",
          "WORKING_HOURS",
          "OVERTIME",
          "REST_AND_HOLIDAYS",
          "LEAVE",
          "MATERNITY_BENEFIT",
          "NOTICE_AND_RESIGNATION",
          "TERMINATION",
          "DISCIPLINE_AND_MISCONDUCT",
          "SERVICE_BENEFITS",
          "TRANSFER_AND_DEPLOYMENT",
          "CONFIDENTIALITY",
          "NON_COMPETE",
          "INTELLECTUAL_PROPERTY",
          "HEALTH_AND_SAFETY",
          "DISPUTE_RESOLUTION",
          "GOVERNING_LAW",
          "GENERAL_PROVISIONS",
          "OTHER");

  /** What the model is told a clause of each type is about (a description, not a legal rule). */
  static final Map<String, String> TOPICS =
      Map.ofEntries(
          Map.entry("APPOINTMENT_AND_ROLE", "appointment, job title and reporting line"),
          Map.entry("PROBATION", "probation period and confirmation"),
          Map.entry("WAGES", "monthly wage, allowances and increments"),
          Map.entry(
              "WAGE_PAYMENT_AND_DEDUCTIONS",
              "when and how wages are paid and what may be deducted"),
          Map.entry("WORKING_HOURS", "working hours and shifts"),
          Map.entry("OVERTIME", "overtime work and its pay"),
          Map.entry("REST_AND_HOLIDAYS", "weekly rest day and festival holidays"),
          Map.entry("LEAVE", "casual, sick and annual leave"),
          Map.entry("MATERNITY_BENEFIT", "maternity leave and benefit"),
          Map.entry("NOTICE_AND_RESIGNATION", "the Employee's resignation and notice"),
          Map.entry("TERMINATION", "termination of employment by the Employer and notice"),
          Map.entry("DISCIPLINE_AND_MISCONDUCT", "misconduct, warnings and disciplinary procedure"),
          Map.entry(
              "SERVICE_BENEFITS", "gratuity, provident fund and other end-of-service benefits"),
          Map.entry("TRANSFER_AND_DEPLOYMENT", "transfer between sites and deployment"),
          Map.entry("CONFIDENTIALITY", "confidentiality of business information"),
          Map.entry("NON_COMPETE", "restriction on joining a competitor after leaving"),
          Map.entry("INTELLECTUAL_PROPERTY", "ownership of work product and inventions"),
          Map.entry("HEALTH_AND_SAFETY", "workplace health, safety and protective equipment"),
          Map.entry("DISPUTE_RESOLUTION", "how disputes between the parties are resolved"),
          Map.entry("GOVERNING_LAW", "the law and courts that govern the contract"),
          Map.entry("GENERAL_PROVISIONS", "entire agreement, amendment and severability"),
          Map.entry("OTHER", "a miscellaneous workplace rule not covered by another heading"));

  /** How the model is told to describe a planting-table parameter (a description only). */
  static final Map<String, String> PHRASES =
      Map.ofEntries(
          Map.entry("DAILY_HOURS", "ordinary working hours per day"),
          Map.entry("WEEKLY_HOURS", "ordinary working hours per week"),
          Map.entry("OVERTIME_RATE_MULTIPLE", "overtime pay as a multiple of the ordinary rate"),
          Map.entry("WEEKLY_REST_FACTORY", "paid weekly rest days in a factory"),
          Map.entry("FESTIVAL_HOLIDAYS", "paid festival holidays per year"),
          Map.entry("CASUAL_LEAVE", "casual leave days per year on full wages"),
          Map.entry("SICK_LEAVE", "sick leave days per year on full wages"),
          Map.entry("MATERNITY_LEAVE", "maternity leave days"),
          Map.entry(
              "WAGE_PAYMENT_DEADLINE",
              "working days after the wage period within which wages are paid"),
          Map.entry(
              "NOTICE_BY_EMPLOYER_PERMANENT_MONTHLY",
              "days of written notice the Employer gives a permanent monthly-paid Employee before ending the job"),
          Map.entry(
              "NOTICE_BY_WORKER_PERMANENT",
              "days of written notice a permanent Employee gives before resigning"));

  static final List<String> SECTORS =
      List.of(
          "ready-made garments",
          "tea estate",
          "construction",
          "software and IT services",
          "retail shop",
          "pharmaceutical factory",
          "hospitality");

  static final List<String> REGISTERS =
      List.of(
          "formal legal drafting",
          "plain everyday language",
          "offer-letter style",
          "numbered handbook style",
          "concise sentences");

  static final List<String> NUMBER_STYLES = List.of("DIGITS", "WORDS", "BOTH", "DIGITS");

  /** A planting-table row: one limit read from the corpus. */
  record Row(
      String id,
      String type,
      String parameter,
      double value,
      String unit,
      String limitKind,
      String sectionKey,
      String quote,
      String sourceUrl,
      String legalStatus,
      String caveat,
      String directionBasis) {}

  static List<Map<String, Object>> build(List<Row> rows, int count, long seed) {
    Random rng = new Random(seed);
    Map<String, List<Row>> byType = new LinkedHashMap<>();
    rows.forEach(r -> byType.computeIfAbsent(r.type(), k -> new ArrayList<>()).add(r));
    List<Map<String, Object>> specs = new ArrayList<>();
    for (int i = 0; i < count; i++) {
      List<Integer> slots = new ArrayList<>();
      for (int k = 0; k < 10; k++) {
        slots.add((i * 10 + k) % TYPES.size());
      }
      Collections.sort(slots);
      List<String> types = slots.stream().map(TYPES::get).toList();
      int target = 2 + rng.nextInt(3);

      // Which limit-bearing clauses are planted (violating or ambiguous), up to the target.
      Map<Integer, String> classOf = new LinkedHashMap<>();
      int planted = 0;
      for (int k = 0; k < types.size(); k++) {
        if (!byType.containsKey(types.get(k))) {
          continue;
        }
        String valueClass = drawValueClass(rng);
        boolean isPlanted = !valueClass.startsWith("COMPLIANT");
        if (isPlanted && planted >= target) {
          valueClass = "COMPLIANT_AT_LIMIT";
          isPlanted = false;
        }
        planted += isPlanted ? 1 : 0;
        classOf.put(k, valueClass);
      }
      List<Integer> vagueCandidates = new ArrayList<>();
      for (int k = 0; k < types.size(); k++) {
        if (!byType.containsKey(types.get(k))) {
          vagueCandidates.add(k);
        }
      }
      Collections.shuffle(vagueCandidates, rng);
      Set<Integer> vague = new HashSet<>();
      for (int k : vagueCandidates) {
        if (planted >= target) {
          break;
        }
        vague.add(k);
        planted++;
      }

      List<Map<String, Object>> clauses = new ArrayList<>();
      List<Map<String, Object>> risks = new ArrayList<>();
      for (int k = 0; k < types.size(); k++) {
        String type = types.get(k);
        Map<String, Object> clause = new LinkedHashMap<>();
        String id = String.format("c%02d", k + 1);
        clause.put("id", id);
        clause.put("clauseType", type);
        String length = new String[] {"short", "medium", "medium", "long"}[rng.nextInt(4)];
        clause.put("length", length);
        Map<String, Object> gold = new LinkedHashMap<>();
        List<Map<String, Object>> facts = new ArrayList<>();
        String mode;
        String numberStyle = null;
        String valueClass = classOf.get(k);
        if (valueClass != null) {
          List<Row> typeRows = byType.get(type);
          Row row = typeRows.get((i + k) % typeRows.size());
          double value = valueFor(row, valueClass, rng);
          boolean violating = valueClass.startsWith("VIOLATING");
          boolean ambiguous = valueClass.equals("AMBIGUOUS_QUALIFIED");
          mode = ambiguous ? "STATE_FACTS_QUALIFIED" : "STATE_FACTS";
          numberStyle = styleFor(value, rng);
          facts.add(
              fact(
                  row.parameter(),
                  PHRASES.getOrDefault(
                      row.parameter(), row.parameter().toLowerCase().replace('_', ' ')),
                  value,
                  row.unit()));
          boolean risk = violating || ambiguous;
          gold.put("planted", risk);
          gold.put("riskKind", violating ? "CONFLICT" : ambiguous ? "AMBIGUITY" : null);
          gold.put("plantingRow", row.id());
          gold.put("limitKind", row.limitKind());
          gold.put("limitValue", num(row.value()));
          gold.put("requiresCitation", risk);
          gold.put("acceptableSectionKeys", risk ? List.of(row.sectionKey()) : List.of());
          gold.put("legalStatus", row.legalStatus());
          gold.put("directionBasis", row.directionBasis());
          if (risk) {
            risks.add(
                risk(id, type, violating ? "CONFLICT" : "AMBIGUITY", ambiguous, row.sectionKey()));
          }
        } else {
          boolean isVague = vague.contains(k);
          mode = isVague ? "VAGUE" : "NEUTRAL";
          gold.put("planted", isVague);
          gold.put("riskKind", isVague ? "AMBIGUITY" : null);
          gold.put("plantingRow", null);
          gold.put("requiresCitation", false);
          gold.put("acceptableSectionKeys", List.of());
          gold.put("legalStatus", null);
          gold.put("directionBasis", null);
          if (isVague) {
            risks.add(risk(id, type, "AMBIGUITY", true, null));
          }
        }
        clause.put("mode", mode);
        clause.put("valueClass", valueClass);
        clause.put("numberStyle", numberStyle);
        clause.put("facts", facts);
        clause.put("gold", gold);

        // What the model sees: no labels, no limits, no section keys, no word for risk.
        Map<String, Object> view = new LinkedHashMap<>();
        view.put("id", id);
        view.put("topic", TOPICS.get(type));
        view.put("mode", mode);
        view.put("length", length);
        if (!facts.isEmpty()) {
          List<Map<String, Object>> viewFacts = new ArrayList<>();
          facts.forEach(
              f -> {
                Map<String, Object> shown = new LinkedHashMap<>();
                shown.put("what", f.get("what"));
                shown.put("value", f.get("value"));
                shown.put("unit", unitPhrase((String) f.get("unit")));
                viewFacts.add(shown);
              });
          view.put("facts", viewFacts);
          view.put("numberStyle", numberStyle);
        }
        clause.put("modelView", view);
        clauses.add(clause);
      }
      Map<String, Object> spec = new LinkedHashMap<>();
      spec.put("id", String.format("scl-%04d", i + 1));
      spec.put("schemaVersion", 3);
      spec.put("seed", seed);
      spec.put("sector", SECTORS.get(i % SECTORS.size()));
      spec.put("register", REGISTERS.get(i % REGISTERS.size()));
      spec.put("clauses", clauses);
      List<Map<String, Object>> omissions = new ArrayList<>();
      if (i % 2 == 0) {
        for (String type : byType.keySet()) {
          if (!types.contains(type)) {
            Row row = byType.get(type).get(0);
            omissions.add(risk(null, type, "OMISSION", true, row.sectionKey()));
            break;
          }
        }
      }
      spec.put("plantedRisks", risks);
      spec.put("omissions", omissions);
      specs.add(spec);
    }
    return specs;
  }

  private static String drawValueClass(Random rng) {
    double d = rng.nextDouble();
    if (d < 0.22) {
      return "COMPLIANT_AT_LIMIT";
    }
    if (d < 0.44) {
      return "COMPLIANT_GENEROUS";
    }
    if (d < 0.66) {
      return "VIOLATING_NEAR";
    }
    if (d < 0.78) {
      return "VIOLATING_FAR";
    }
    return "AMBIGUOUS_QUALIFIED";
  }

  /** A value for the class, derived from the row's limit alone. */
  static double valueFor(Row row, String valueClass, Random rng) {
    double l = row.value();
    boolean max = "MAX".equals(row.limitKind());
    double sign = max ? 1 : -1;
    double step = l < 5 ? 0.5 : 1;
    double nearStep = Math.max(step, round(0.1 * l, step));
    switch (valueClass) {
      case "COMPLIANT_AT_LIMIT", "AMBIGUOUS_QUALIFIED":
        return l;
      case "COMPLIANT_GENEROUS":
        {
          double[] factors = max ? new double[] {0.9, 0.75} : new double[] {1.1, 1.25, 1.5};
          double v = round(l * factors[rng.nextInt(factors.length)], step);
          return max ? Math.min(v, l - nearStep) : Math.max(v, l + nearStep);
        }
      case "VIOLATING_NEAR":
        return l + sign * nearStep;
      case "VIOLATING_FAR":
        {
          double[] factors = max ? new double[] {1.25, 1.5} : new double[] {0.75, 0.5};
          double v = round(l * factors[rng.nextInt(factors.length)], step);
          double far = Math.max(step, round(0.2 * l, step));
          return max ? Math.max(v, l + far) : Math.min(v, l - far);
        }
      default:
        throw new IllegalArgumentException(valueClass);
    }
  }

  private static double round(double v, double step) {
    return Math.round(v / step) * step;
  }

  /** Words only for values that have a word form; decimals otherwise stay in digits. */
  private static String styleFor(double value, Random rng) {
    String style = NUMBER_STYLES.get(rng.nextInt(NUMBER_STYLES.size()));
    if (!style.equals("DIGITS") && ClauseDatasetChecks.wordForms(value).isEmpty()) {
      return "DIGITS";
    }
    return style;
  }

  private static Map<String, Object> fact(
      String parameter, String what, double value, String unit) {
    Map<String, Object> f = new LinkedHashMap<>();
    f.put("parameter", parameter);
    f.put("what", what);
    f.put("value", num(value));
    f.put("unit", unit);
    return f;
  }

  private static Map<String, Object> risk(
      Object clauseId, String type, String kind, boolean nonObvious, String sectionKey) {
    Map<String, Object> r = new LinkedHashMap<>();
    r.put("clauseId", clauseId);
    r.put("clauseType", type);
    r.put("kind", kind);
    r.put("nonObvious", nonObvious);
    r.put("sectionKey", sectionKey);
    return r;
  }

  /** The unit as plain English for the model, never the raw enum token. */
  static String unitPhrase(String unit) {
    if (unit.equals("TIMES_ORDINARY_RATE")) {
      return "times the ordinary rate";
    }
    return unit.toLowerCase().replace('_', ' ');
  }

  static Object num(double v) {
    return v == Math.rint(v) ? (Object) (long) v : (Object) v;
  }
}
