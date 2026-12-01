package bd.shromikai.eval;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Writes {@code report.md} and {@code report.json} (evaluation.md §12). Generation fails when a
 * metric of the catalog is missing for ShromikAI, or when the report has no limitations: a metric
 * that was not measured is reported as not available, not done or not run, never dropped (§11).
 */
public final class ReportGenerator {

  /** The metrics of the headline table, baseline beside ShromikAI. */
  static final List<String> HEADLINE =
      List.of("M-01", "M-03", "M-04", "M-11", "M-12", "M-16", "M-19", "M-20");

  private static final ObjectMapper JSON =
      new ObjectMapper().findAndRegisterModules().enable(SerializationFeature.INDENT_OUTPUT);

  private ReportGenerator() {}

  /** Writes both files into {@code dir}. */
  public static void write(EvalReport report, Path dir) {
    write(report, dir, runFolder(report.config()));
  }

  private static void write(EvalReport report, Path dir, String runFolder) {
    validate(report);
    try {
      Files.createDirectories(dir);
      Files.writeString(dir.resolve("report.md"), markdown(report), StandardCharsets.UTF_8);
      Files.writeString(
          dir.resolve("report.json"),
          JSON.writeValueAsString(json(report, runFolder)) + "\n",
          StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /** Writes the latest report and keeps a copy of it, with its configuration, under runs/. */
  public static void writeRun(EvalReport report, Path reportsDir) {
    writeRun(report, reportsDir, runFolder(report.config()));
  }

  /**
   * As above, for results kept in a named folder under runs/ (for example a report regenerated
   * later from the recorded results of an earlier run date); the report's {@code runDir} names it.
   */
  public static void writeRun(EvalReport report, Path reportsDir, String runFolder) {
    write(report, reportsDir, runFolder);
    Path run = reportsDir.resolve("runs").resolve(runFolder);
    write(report, run, runFolder);
    try {
      Files.writeString(
          run.resolve("config.json"),
          JSON.writeValueAsString(report.config()) + "\n",
          StandardCharsets.UTF_8);
    } catch (IOException e) {
      throw new UncheckedIOException(e);
    }
  }

  /**
   * The folder name of a run: {@code runDate} (ISO date) when given, else {@code today}, then the
   * run ID. Lets the {@code report} step read the recorded results of an earlier date.
   */
  public static String runFolder(String runDate, String runId, java.time.LocalDate today) {
    if (!runId.matches("[A-Za-z0-9][A-Za-z0-9_-]*")) {
      throw new IllegalArgumentException("Invalid run ID: " + runId);
    }
    java.time.LocalDate date =
        runDate == null || runDate.isBlank() ? today : java.time.LocalDate.parse(runDate);
    return date + "-" + runId;
  }

  public static String runFolder(EvalReport.Config config) {
    return config.generatedAt().substring(0, 10) + "-" + config.runId();
  }

  static void validate(EvalReport report) {
    Map<String, MetricResult> shromikai = report.metricsBySystem().get("shromikai");
    if (shromikai == null) {
      throw new IllegalStateException("The report has no metrics for shromikai");
    }
    for (String id : MetricCatalog.ids()) {
      if (!shromikai.containsKey(id)) {
        throw new IllegalStateException(
            "Metric " + id + " is missing: report it as not available, not done or not run");
      }
    }
    for (var system : report.metricsBySystem().values()) {
      for (MetricResult m : system.values()) {
        // M-33 is a macro average with a bootstrap interval, not a count over n.
        if (m.status() == MetricResult.Status.MEASURED
            && m.ci95() != null
            && !"M-33".equals(m.id())
            && (m.count() == null || m.n() == null)) {
          throw new IllegalStateException(m.id() + " is a proportion without its count");
        }
      }
    }
    if (report.limitations().isEmpty()) {
      throw new IllegalStateException("Limitations are empty: every report states its limitations");
    }
  }

  // ------------------------------------------------------------------ headline wording

  /**
   * The headline's name for a metric. M-03 is "fabricated" for ShromikAI's own claims, but for the
   * plain baseline most unresolved citations point at the contract's own clauses or use a key the
   * corpus cannot resolve; the headline therefore says "not resolvable", never "fabricated" (R-07).
   */
  static String headlineName(String id) {
    return "M-03".equals(id)
        ? "Citations not resolvable against the corpus (objective checks)"
        : MetricCatalog.get(id).name();
  }

  /**
   * One headline cell. The full figures stay in the per-metric tables; the headline adds what a
   * reader needs not to misread a number: what an unresolvable baseline citation pointed at (M-03)
   * and which part of the M-04 catch rate is independent evidence.
   */
  static String headlineCell(String id, String system, MetricResult m) {
    if (m.status() != MetricResult.Status.MEASURED) {
      return m.display();
    }
    if ("M-03".equals(id) && "baseline".equals(system)) {
      return "not resolvable against the corpus: " + m.display() + shapes(m.extra());
    }
    if ("M-04".equals(id) && "shromikai".equals(system)) {
      Object advCaught = m.extra().get("adversarialCaught");
      Object advTotal = m.extra().get("adversarialFabricated");
      if (advCaught instanceof Number c && advTotal instanceof Number t) {
        long k = c.longValue();
        long n = t.longValue();
        double rate = n == 0 ? 0 : (double) k / n;
        return String.format(
            Locale.ROOT,
            "%.3f (%d of %d) on the independent adversarial set; in addition %d of %d baseline"
                + " and %d of %d raw-agent citations caught by the same check that defines"
                + " them (a consistency check, not independent evidence)",
            rate,
            k,
            n,
            num(m.extra().get("baselineCaught")),
            num(m.extra().get("baselineFabricated")),
            num(m.extra().get("rawAgentCaught")),
            num(m.extra().get("rawAgentFabricated")));
      }
    }
    return m.display();
  }

  private static long num(Object value) {
    return value instanceof Number n ? n.longValue() : 0;
  }

  private static String shapes(Map<String, Object> extra) {
    if (!(extra.get("unresolvedByKeyShape") instanceof Map<?, ?> byShape) || byShape.isEmpty()) {
      return "";
    }
    List<String> parts = new java.util.ArrayList<>();
    byShape.forEach(
        (shape, count) ->
            parts.add(
                count
                    + " "
                    + switch (String.valueOf(shape)) {
                      case "contract-clause-reference" -> "cite the contract's own clauses";
                      case "malformed-statute-reference" -> "malformed keys";
                      default -> "use a key of shape " + shape;
                    }));
    return ": " + String.join(", ", parts);
  }

  // ------------------------------------------------------------------ JSON

  static ObjectNode json(EvalReport report) {
    return json(report, runFolder(report.config()));
  }

  static ObjectNode json(EvalReport report, String runFolder) {
    ObjectNode root = JSON.createObjectNode();
    EvalReport.Config c = report.config();
    ObjectNode provenance = root.putObject("provenance");
    provenance.put("gitSha", c.gitSha());
    provenance.put("generatedAt", c.generatedAt());
    provenance.put("corpusRelease", c.corpusRelease());
    provenance.put("generatedBy", "./gradlew evaluate (bd.shromikai.eval); never edited by hand");
    ObjectNode config = JSON.valueToTree(c);
    config.put("runDir", "runs/" + runFolder);
    root.set("config", config);
    ArrayNode headline = root.putArray("headline");
    for (String id : HEADLINE) {
      ObjectNode row = headline.addObject();
      row.put("id", id);
      row.put("metric", headlineName(id));
      MetricResult base = report.metricsBySystem().getOrDefault("baseline", Map.of()).get(id);
      MetricResult ours = report.metricsBySystem().get("shromikai").get(id);
      row.put("baseline", base == null ? "not applicable" : headlineCell(id, "baseline", base));
      row.put("shromikai", headlineCell(id, "shromikai", ours));
      row.put("target", MetricCatalog.get(id).target());
      if (ours.met() == null) {
        row.putNull("met");
      } else {
        row.put("met", ours.met());
      }
    }
    ObjectNode metrics = root.putObject("metrics");
    report
        .metricsBySystem()
        .forEach(
            (system, byId) -> {
              ObjectNode s = metrics.putObject(system);
              byId.forEach((id, m) -> s.set(id, JSON.valueToTree(m)));
            });
    root.set("ablations", JSON.valueToTree(report.ablations()));
    ObjectNode bias = root.putObject("bias");
    var ours = report.metricsBySystem().get("shromikai");
    bias.set("M-13", JSON.valueToTree(ours.get("M-13")));
    bias.set("M-14", JSON.valueToTree(ours.get("M-14")));
    root.set("failures", JSON.valueToTree(report.failures()));
    root.set("limitations", JSON.valueToTree(report.limitations()));
    root.set("knownFailures", JSON.valueToTree(report.knownFailures()));
    root.set("errata", JSON.valueToTree(report.errata()));
    return root;
  }

  // ------------------------------------------------------------------ Markdown

  private static String esc(String s) {
    return s.replace("|", "\\|").replace("\n", " ");
  }

  private static String money(long micros) {
    return String.format(Locale.ROOT, "US$%.4f", micros / 1_000_000.0);
  }

  static String markdown(EvalReport report) {
    EvalReport.Config c = report.config();
    StringBuilder md = new StringBuilder();
    md.append("# Evaluation report ").append(c.runId()).append("\n\n");
    md.append(
        "_This file is generated by the evaluation runner; do not edit by hand (R-07). Mistakes"
            + " found later go into Errata._\n\n");
    md.append("## Configuration\n\n");
    md.append("- Set / split / systems / runs: ")
        .append(c.set())
        .append(" / ")
        .append(c.split())
        .append(" / ")
        .append(String.join(", ", c.systems()))
        .append(" / ")
        .append(c.runs())
        .append('\n');
    md.append("- Contracts: ").append(String.join(", ", c.contracts())).append('\n');
    md.append("- Git SHA: ")
        .append(c.gitSha())
        .append(c.gitClean() ? " (clean tree)" : " (tree not clean)")
        .append("; corpus release ")
        .append(c.corpusRelease())
        .append("; generated ")
        .append(c.generatedAt())
        .append("; seed ")
        .append(c.seed())
        .append('\n');
    md.append("- Hardware: ").append(c.hardware()).append('\n');
    md.append("- Models per prompt: ");
    c.models().forEach((role, model) -> md.append(role).append(" = ").append(model).append("; "));
    md.append('\n');
    md.append("- Verifier independence: ").append(c.verifierIndependence()).append('\n');
    md.append("- Prompt versions: ");
    c.promptVersions().forEach((id, v) -> md.append(id).append(" v").append(v).append("; "));
    md.append('\n');
    md.append("- Live spend of this run (ledger): ")
        .append(money(c.liveSpendMicros()))
        .append("; ledger total after the run: ")
        .append(money(c.ledgerTotalMicros()))
        .append('\n');
    md.append("- Data: ").append(c.dataNote()).append('\n');
    md.append("- Labels: ")
        .append(c.reviewedLabelFiles())
        .append(" reviewed labels (")
        .append(c.reviewedLabelFiles())
        .append(" of ")
        .append(c.labelFiles())
        .append(" label files reviewed)\n");
    md.append("- Adversarial citations: ")
        .append(c.adversarialCases())
        .append(" cases, ")
        .append(c.reviewedAdversarial())
        .append(" reviewed by a person\n\n");

    md.append("## Headline: baseline vs ShromikAI\n\n");
    md.append("| Metric | Baseline | ShromikAI | Difference | Target | Met |\n");
    md.append("| --- | --- | --- | --- | --- | --- |\n");
    for (String id : HEADLINE) {
      MetricResult base = report.metricsBySystem().getOrDefault("baseline", Map.of()).get(id);
      MetricResult ours = report.metricsBySystem().get("shromikai").get(id);
      md.append("| ")
          .append(id)
          .append(' ')
          .append(esc(headlineName(id)))
          .append(" | ")
          .append(base == null ? "not applicable" : esc(headlineCell(id, "baseline", base)))
          .append(" | ")
          .append(esc(headlineCell(id, "shromikai", ours)))
          .append(" | ")
          .append("no interval: fewer than 10 contracts (indicative)")
          .append(" | ")
          .append(esc(String.valueOf(MetricCatalog.get(id).target())))
          .append(" | ")
          .append(met(ours))
          .append(" |\n");
    }
    md.append('\n');

    md.append("## All metrics (per run and mean)\n\n");
    md.append("One run per system; there is no mean or range to report.\n\n");
    md.append(
        "| ID | Metric | System | Result | CI95 (Wilson) | Target | Met | Basis | Details |\n");
    md.append("| --- | --- | --- | --- | --- | --- | --- | --- | --- |\n");
    report
        .metricsBySystem()
        .forEach(
            (system, byId) ->
                byId.values()
                    .forEach(
                        m ->
                            md.append("| ")
                                .append(m.id())
                                .append(" | ")
                                .append(esc(m.name()))
                                .append(" | ")
                                .append(system)
                                .append(" | ")
                                .append(esc(m.display()))
                                .append(" | ")
                                .append(
                                    m.ci95() == null
                                        ? ""
                                        : String.format(
                                            Locale.ROOT,
                                            "%.3f to %.3f",
                                            m.ci95().get(0),
                                            m.ci95().get(1)))
                                .append(" | ")
                                .append(esc(String.valueOf(m.target())))
                                .append(" | ")
                                .append(met(m))
                                .append(" | ")
                                .append(esc(m.basis()))
                                .append(" | ")
                                .append(esc(details(m)))
                                .append(" |\n")));
    md.append('\n');

    indicativeSection(md, report.metricsBySystem().get("shromikai"));

    md.append("## Ablations\n\n");
    if (report.ablations().isEmpty()) {
      md.append("None run.\n");
    }
    for (EvalReport.Ablation a : report.ablations()) {
      md.append("- **").append(a.name()).append("** (").append(a.how()).append(")");
      a.values().forEach((k, v) -> md.append("; ").append(k).append(": ").append(v));
      md.append('\n');
    }
    md.append('\n');

    md.append("## Bias: bilingual consistency and side balance\n\n");
    var ours = report.metricsBySystem().get("shromikai");
    md.append("- M-13: ").append(ours.get("M-13").display()).append('\n');
    md.append("- M-14: ").append(ours.get("M-14").display()).append("\n\n");

    md.append("## Failures and abstentions (case IDs, reason codes)\n\n");
    list(md, report.failures(), "None.");
    md.append("## Limitations\n\n");
    list(md, report.limitations(), "None stated.");
    md.append("## Known failures\n\n");
    list(md, report.knownFailures(), "None found.");
    md.append("## Errata\n\n");
    list(md, report.errata(), "None.");
    return md.toString();
  }

  private static long long_(Object o) {
    return o instanceof Number n ? n.longValue() : 0;
  }

  /** M-29 to M-31 with their confusion tables; each is labelled indicative (evaluation.md §6). */
  private static void indicativeSection(StringBuilder md, Map<String, MetricResult> ours) {
    md.append("## Indicative metrics (M-29 to M-33)\n\n");
    md.append(
        "These five are computed from recorded results on draft, unreviewed labels and a handful"
            + " of runs. They are indicative, not accuracy against a gold standard.\n\n");
    MetricResult m29 = ours.get("M-29");
    md.append("- M-29 ").append(esc(m29.name())).append(": ").append(esc(m29.display()));
    if (m29.status() == MetricResult.Status.MEASURED) {
      md.append(" (")
          .append(esc(m29.basis()))
          .append("; TP ")
          .append(m29.extra().get("tp"))
          .append(", FP ")
          .append(m29.extra().get("fp"))
          .append(", FN ")
          .append(m29.extra().get("fn"))
          .append(")");
    }
    md.append('\n');
    MetricResult m30 = ours.get("M-30");
    md.append("- M-30 ").append(esc(m30.name())).append(": ").append(esc(m30.display()));
    if (m30.status() == MetricResult.Status.MEASURED) {
      md.append(" (").append(esc(m30.basis())).append(")");
    }
    md.append('\n');
    MetricResult m31 = ours.get("M-31");
    md.append("- M-31 ").append(esc(m31.name())).append(": precision ").append(esc(m31.display()));
    if (m31.status() == MetricResult.Status.MEASURED) {
      md.append("; recall ")
          .append(m31.extra().get("recall"))
          .append("; rejection recall ")
          .append(m31.extra().get("rejectionRecall"))
          .append("; rejection precision ")
          .append(m31.extra().get("rejectionPrecision"))
          .append(" (")
          .append(esc(m31.basis()))
          .append(")");
    }
    md.append("\n\n");
    if (m30.status() == MetricResult.Status.MEASURED
        && m30.extra().get("byType") instanceof Map<?, ?> byType) {
      md.append("M-30 confusion by labelled clause type:\n\n");
      md.append("| Labelled type | Matched | Correct | Wrong ones |\n| --- | --- | --- | --- |\n");
      byType.forEach(
          (type, row) -> {
            Map<?, ?> r = (Map<?, ?>) row;
            List<String> wrong = new java.util.ArrayList<>();
            if (r.get("predictedAs") instanceof Map<?, ?> p) {
              p.forEach((k, v) -> wrong.add("predicted as " + k + ": " + v));
            }
            md.append("| ")
                .append(esc(String.valueOf(type)))
                .append(" | ")
                .append(r.get("total"))
                .append(" | ")
                .append(r.get("correct"))
                .append(" | ")
                .append(esc(String.join(", ", wrong)))
                .append(" |\n");
          });
      md.append('\n');
    }
    if (m31.status() == MetricResult.Status.MEASURED) {
      md.append("M-31 confusion on the adversarial set (VERIFIED is the positive class):\n\n");
      md.append("| Verifier outcome | Valid controls | Fabricated |\n| --- | --- | --- |\n");
      md.append("| VERIFIED | ")
          .append(long_(m31.extra().get("tp")))
          .append(" | ")
          .append(long_(m31.extra().get("fp")))
          .append(" |\n");
      md.append("| not VERIFIED | ")
          .append(long_(m31.extra().get("fn")))
          .append(" | ")
          .append(long_(m31.extra().get("tn")))
          .append(" |\n\n");
      if (m31.extra().get("byClass") instanceof Map<?, ?> byClass) {
        md.append("By case class (outcomes): ");
        List<String> parts = new java.util.ArrayList<>();
        byClass.forEach((cls, outcomes) -> parts.add(cls + " " + outcomes));
        md.append(esc(String.join("; ", parts))).append("\n\n");
      }
    }

    renderLanguageAndMacro(md, ours);
  }

  private static String ci(Object o) {
    if (o instanceof List<?> l && l.size() == 2) {
      return String.format(
          Locale.ROOT,
          "%.3f to %.3f",
          ((Number) l.get(0)).doubleValue(),
          ((Number) l.get(1)).doubleValue());
    }
    return "";
  }

  private static void renderLanguageAndMacro(StringBuilder md, Map<String, MetricResult> ours) {
    MetricResult m32 = ours.get("M-32");
    md.append("M-32 ")
        .append(esc(m32.name()))
        .append(": ")
        .append(esc(m32.display()))
        .append("\n\n");
    if (m32.status() == MetricResult.Status.MEASURED
        && m32.extra().get("byLanguage") instanceof Map<?, ?> byLanguage) {
      md.append(
          "| Language | Analysed runs | Risk F1 | Risk F1 ci95 | TP / FP / FN | Clause accuracy |"
              + " Clause accuracy ci95 |\n| --- | --- | --- | --- | --- | --- | --- |\n");
      byLanguage.forEach(
          (language, row) -> {
            Map<?, ?> r = (Map<?, ?>) row;
            Map<?, ?> risk = (Map<?, ?>) r.get("riskF1");
            Map<?, ?> clause = (Map<?, ?>) r.get("clauseAccuracy");
            md.append("| ")
                .append(esc(String.valueOf(language)))
                .append(" | ")
                .append(r.get("analysedRuns"))
                .append(" | ")
                .append(esc(String.valueOf(risk.get("display"))))
                .append(" | ")
                .append(ci(risk.get("ci95")))
                .append(" | ")
                .append(risk.get("tp"))
                .append(" / ")
                .append(risk.get("fp"))
                .append(" / ")
                .append(risk.get("fn"))
                .append(" | ")
                .append(esc(String.valueOf(clause.get("display"))))
                .append(" | ")
                .append(ci(clause.get("ci95")))
                .append(" |\n");
          });
      md.append("\n").append(esc(String.valueOf(m32.extra().get("caveat")))).append("\n\n");
    }
    MetricResult m33 = ours.get("M-33");
    md.append("M-33 ")
        .append(esc(m33.name()))
        .append(": ")
        .append(esc(m33.display()))
        .append("\n\n");
    if (m33.status() == MetricResult.Status.MEASURED) {
      for (String key : List.of("supportedOnly", "union")) {
        if (m33.extra().get(key) instanceof Map<?, ?> c) {
          md.append("- ")
              .append("supportedOnly".equals(key) ? "supported-only" : "union")
              .append(": ")
              .append(c.get("display"))
              .append("; ci95 ")
              .append(ci(c.get("ci95")))
              .append(" (percentile bootstrap)\n");
        }
      }
      md.append(
          "\n| Type | Support | TP | FP | FN | F1 |\n| --- | --- | --- | --- | --- | --- |\n");
      if (m33.extra().get("perType") instanceof Map<?, ?> perType) {
        perType.forEach(
            (type, row) -> {
              Map<?, ?> r = (Map<?, ?>) row;
              md.append("| ")
                  .append(esc(String.valueOf(type)))
                  .append(" | ")
                  .append(r.get("support"))
                  .append(" | ")
                  .append(r.get("tp"))
                  .append(" | ")
                  .append(r.get("fp"))
                  .append(" | ")
                  .append(r.get("fn"))
                  .append(" | ")
                  .append(String.format(Locale.ROOT, "%.3f", ((Number) r.get("f1")).doubleValue()))
                  .append(" |\n");
            });
      }
      md.append("\n").append(esc(String.valueOf(m33.extra().get("note")))).append("\n\n");
    }
  }

  private static String met(MetricResult m) {
    return m.met() == null ? "" : m.met() ? "yes" : "no (missed)";
  }

  private static String details(MetricResult m) {
    StringBuilder out = new StringBuilder();
    m.extra().forEach((k, v) -> out.append(k).append('=').append(v).append("; "));
    if (m.note() != null && m.status() == MetricResult.Status.MEASURED) {
      out.append(m.note());
    }
    return out.toString().replace("%", " percent");
  }

  private static void list(StringBuilder md, List<String> items, String empty) {
    if (items.isEmpty()) {
      md.append(empty).append("\n\n");
      return;
    }
    items.forEach(i -> md.append("- ").append(i).append('\n'));
    md.append('\n');
  }
}
