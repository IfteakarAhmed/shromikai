package bd.shromikai.eval;

import bd.shromikai.eval.PiiBenchMetrics.Contract;
import bd.shromikai.eval.PiiBenchMetrics.Counts;
import bd.shromikai.eval.PiiBenchMetrics.Gold;
import bd.shromikai.eval.PiiBenchMetrics.Scores;
import bd.shromikai.privacy.RoleWordAllowlist;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.Stream;

/**
 * Writes {@code eval/reports/pii-model-benchmark.md} and {@code .json} from the result files of
 * {@link PiiBenchmark} (R-07: every number in the report is computed here, none typed by hand).
 * Arguments: {@code dir} (folder of result JSON files), {@code root} (repository root).
 */
public final class PiiBenchReport {

  private static final ObjectMapper JSON = new ObjectMapper();
  private static final org.slf4j.Logger LOG =
      org.slf4j.LoggerFactory.getLogger(PiiBenchReport.class);
  private static final List<String> TYPES =
      List.of(
          "PERSON", "ORG", "ADDRESS", "EMPLOYEE_ID", "NID", "PHONE", "EMAIL", "DOB", "PASSPORT");

  private PiiBenchReport() {}

  private record Run(
      String label,
      JsonNode node,
      Scores scores,
      List<Double> allMs,
      List<Scores> byPass,
      Path env) {}

  public static void main(String[] argv) throws Exception {
    Map<String, String> args = new HashMap<>();
    for (String a : argv) {
      int i = a.indexOf('=');
      args.put(a.substring(0, i), a.substring(i + 1));
    }
    Path root = Path.of(args.getOrDefault("root", ".."));
    Path dir = Path.of(args.get("dir"));
    RoleWordAllowlist roleWords = RoleWordAllowlist.bundled();

    Map<String, List<Gold>> gold = new LinkedHashMap<>();
    for (String id : PiiBenchmark.IDS) {
      List<Gold> g = new ArrayList<>();
      YAMLMapper.builder()
          .build()
          .readTree(
              root.resolve("eval/contracts/synthetic").resolve(id + ".entities.yaml").toFile())
          .path("entities")
          .forEach(e -> g.add(new Gold(e.path("type").asText(), e.path("value").asText())));
      gold.put(id, g);
    }

    List<Run> runs = new ArrayList<>();
    Path baseline = args.containsKey("baseline") ? Path.of(args.get("baseline")) : null;
    try (Stream<Path> files = Files.list(dir)) {
      List<Path> all =
          new ArrayList<>(
              files
                  .filter(
                      p -> p.toString().endsWith(".json") && !p.toString().endsWith(".env.json"))
                  .sorted()
                  .toList());
      if (baseline != null) {
        all.add(baseline);
      }
      for (Path f : all) {
        JsonNode node = JSON.readTree(f.toFile());
        String label =
            f.equals(baseline)
                ? args.getOrDefault("baselineLabel", "baseline")
                : node.path("label").asText();
        Path env = f.resolveSibling(f.getFileName().toString().replace(".json", ".env.json"));
        List<Contract> contracts = new ArrayList<>();
        List<Double> ms = new ArrayList<>();
        for (JsonNode c : node.path("contracts")) {
          for (JsonNode m : c.path("ms")) {
            ms.add(m.asDouble());
          }
          for (int pass = 0; pass < c.path("redacted").size(); pass++) {
            JsonNode redacted = c.path("redacted").path(pass);
            if (!redacted.isNull()) {
              contracts.add(
                  PiiBenchmark.contract(
                      c.path("id").asText(),
                      gold.get(c.path("id").asText()),
                      c.path("answers").path(pass),
                      redacted.asText()));
              break;
            }
          }
        }
        List<Scores> byPass = new ArrayList<>();
        for (int pass = 0; pass < node.path("passes").asInt(); pass++) {
          List<Contract> ofPass = new ArrayList<>();
          for (JsonNode c : node.path("contracts")) {
            JsonNode redacted = c.path("redacted").path(pass);
            if (!redacted.isMissingNode() && !redacted.isNull()) {
              ofPass.add(
                  PiiBenchmark.contract(
                      c.path("id").asText(),
                      gold.get(c.path("id").asText()),
                      c.path("answers").path(pass),
                      redacted.asText()));
            }
          }
          byPass.add(PiiBenchMetrics.score(ofPass, roleWords::isRoleWord));
        }
        runs.add(
            new Run(
                label,
                node,
                PiiBenchMetrics.score(contracts, roleWords::isRoleWord),
                ms,
                byPass,
                env));
      }
    }
    runs.sort(Comparator.comparing(Run::label));

    StringBuilder md = new StringBuilder();
    ObjectNode out = JSON.createObjectNode();
    header(md, runs, root, args.getOrDefault("title", "Local PII model benchmark (M-25)"));
    timing(md, out, runs);
    quality(md, out, runs, gold);
    perContract(md, runs);
    byPassTiming(md, runs);
    firstPass(md, out, runs);
    environment(md, out, runs, dir);
    failures(md, runs, dir);
    worstCase(md, out, runs, root, Integer.parseInt(args.getOrDefault("deployedMaxChars", "0")));
    decision(md, out, runs);
    runtimeDecision(md, out, runs);
    notes(md, runs);

    Path reports = root.resolve("eval/reports");
    String name = args.getOrDefault("out", "pii-model-benchmark");
    Files.writeString(reports.resolve(name + ".md"), md.toString());
    Files.writeString(
        reports.resolve(name + ".json"),
        JSON.writerWithDefaultPrettyPrinter().writeValueAsString(out));
    LOG.info("wrote {}", reports.resolve(name + ".md"));
  }

  private static String f(double v) {
    return String.format(Locale.ROOT, "%.0f", v);
  }

  private static String mib(long bytes) {
    return String.format(Locale.ROOT, "%.0f MiB", bytes / 1048576.0);
  }

  private static void header(StringBuilder md, List<Run> runs, Path root, String title) {
    md.append("# ").append(title).append("\n\n");
    md.append(
            "Generated by `./gradlew benchPiiReport` from the result files listed below; no number ")
        .append("in this file is typed by hand (R-07). Git SHA when the report was generated: `")
        .append(git(root))
        .append("`. Prompt: `pii-extract` v1. Production model unchanged (`qwen2.5:7b-instruct`); ")
        .append(
            "the model of each run was overridden for that run only. No cloud call can occur in ")
        .append("the benchmark process (no cloud port is built).\n\n");
    md.append(
            "Sample: the 5 synthetic contracts in `eval/contracts/synthetic` (3 Bangla, 2 English) ")
        .append(
            "and their gold lists (36 values). Intervals are 95 % Wilson intervals. Small sample: ")
        .append("see the separation statements.\n\n");
    md.append(
        "| Configuration | Model | Server `OLLAMA_NUM_PARALLEL` | Chunks in flight (client) | Passes | CPUs | Load avg before | Started |\n");
    md.append("|---|---|---|---|---|---|---|---|\n");
    for (Run r : runs) {
      JsonNode n = r.node;
      md.append(
          String.format(
              Locale.ROOT,
              "| `%s` | %s | %s | %d | %d | %d | %.2f | %s |%n",
              r.label,
              n.path("model").asText(),
              n.path("serverParallel").asText(),
              n.path("clientParallel").asInt(),
              n.path("passes").asInt(),
              n.path("cpus").asInt(),
              n.path("loadAverageBefore").asDouble(),
              n.path("startedAt").asText()));
    }
    md.append("\n");
  }

  private static String git(Path root) {
    try {
      Process p =
          new ProcessBuilder("git", "-C", root.toString(), "rev-parse", "--short", "HEAD")
              .redirectErrorStream(true)
              .start();
      String out = new String(p.getInputStream().readAllBytes()).strip();
      return p.waitFor() == 0 ? out : "unknown";
    } catch (IOException e) {
      return "unknown";
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      return "unknown";
    }
  }

  private static void timing(StringBuilder md, ObjectNode out, List<Run> runs) {
    md.append("## Time and memory\n\n");
    md.append(
            "Time is the wall clock of `PrivacyShield.redact` for one contract (local extraction plus ")
        .append("redaction) after one warm-up call. Median and maximum are over all measured ")
        .append("contract runs (n = contracts × passes). Memory is the container's cgroup: ")
        .append("*kernel peak* since the container started (includes the model load and the page ")
        .append(
            "cache of the memory-mapped model file), *sampled peak anon* is the highest anonymous ")
        .append(
            "memory seen by a 250 ms sampler. A run that failed (the local model failed twice on ")
        .append("a chunk, for example by exceeding the call timeout, so the ")
        .append(
            "analysis would stop before any cloud call) is not timed and is counted in the last ")
        .append("column; recall is then scored on the contracts that completed.\n\n");
    md.append(
        "| Configuration | ms per contract, median | ms per contract, max | n (completed runs) | Peak RAM (kernel) | Peak anon (sampled) | Failed runs (fail closed, not timed) |\n");
    md.append("|---|---|---|---|---|---|---|\n");
    ArrayNode arr = out.putArray("timing");
    for (Run r : runs) {
      double median = Stats.nearestRank(r.allMs, 0.5);
      double max = Stats.nearestRank(r.allMs, 1.0);
      JsonNode mem = r.node.path("memory");
      int failed = 0;
      for (JsonNode c : r.node.path("contracts")) {
        failed += c.path("failedMs").size();
      }
      md.append(
          String.format(
              Locale.ROOT,
              "| `%s` | %s | %s | %d | %s | %s | %d |%n",
              r.label,
              f(median),
              f(max),
              r.allMs.size(),
              mem.isMissingNode() ? "n/a" : mib(mem.path("kernelPeakBytes").asLong()),
              mem.isMissingNode() ? "n/a" : mib(mem.path("sampledPeakAnonBytes").asLong()),
              failed));
      ObjectNode t = arr.addObject();
      t.put("label", r.label);
      t.put("medianMs", median);
      t.put("maxMs", max);
      t.put("n", r.allMs.size());
      t.put("failed", failed);
      if (!mem.isMissingNode()) {
        t.set("memory", mem);
      }
    }
    md.append("\n");
  }

  private static void quality(
      StringBuilder md, ObjectNode out, List<Run> runs, Map<String, List<Gold>> gold) {
    md.append("## Recall and precision\n\n");
    md.append(
            "Quality is scored, per contract, on its first completed pass (the other passes are shown ")
        .append(
            "under stability below). **End-to-end recall**: a gold value counts as recalled if it no ")
        .append(
            "longer occurs in the redacted text (all PII types, deterministic detectors included). ")
        .append("**Extraction recall**: the model returned exactly that string, as the right kind ")
        .append(
            "(model kinds only). **Precision**: distinct strings the model returned per contract ")
        .append("and kind that equal a gold value or are a whole-word part of one; role words and ")
        .append(
            "strings not in the gold list count as wrong (model kinds only; the detectors have ")
        .append("no model precision). Each cell: rate (hits/total) [95 % Wilson interval, %].\n\n");
    ArrayNode q = out.putArray("quality");
    for (String metric : List.of("End-to-end recall", "Extraction recall", "Precision")) {
      md.append("### ").append(metric).append("\n\n| Type |");
      for (Run r : runs) {
        md.append(" `").append(r.label).append("` |");
      }
      md.append("\n|---|");
      runs.forEach(r -> md.append("---|"));
      md.append("\n");
      List<String> rows = new ArrayList<>(TYPES);
      rows.add("ALL");
      for (String type : rows) {
        List<String> cells = new ArrayList<>();
        for (Run r : runs) {
          Counts c = counts(metric, r.scores, type);
          cells.add(c.format());
          ObjectNode o = q.addObject();
          o.put("metric", metric);
          o.put("type", type);
          o.put("label", r.label);
          o.put("k", c.k());
          o.put("n", c.n());
        }
        if (cells.stream().allMatch(c -> c.startsWith("n/a"))) {
          continue;
        }
        md.append("| ").append(type).append(" | ").append(String.join(" | ", cells)).append(" |\n");
      }
      md.append("\n");
    }
    byPass(md, runs);
    Run a = find(runs, "7b-seq");
    Run b = find(runs, "3b-seq");
    if (a != null && b != null) {
      md.append("### Can this sample separate `7b-seq` from `3b-seq`?\n\n");
      for (String metric : List.of("End-to-end recall", "Extraction recall", "Precision")) {
        Counts x = counts(metric, a.scores, "ALL");
        Counts y = counts(metric, b.scores, "ALL");
        boolean sep = PiiBenchMetrics.separable(x, y);
        md.append(
            String.format(
                Locale.ROOT,
                "- %s, all types: 7b %d/%d, 3b %d/%d, difference %.1f percentage points. The 95 %% intervals %s, so the sample %s.%n",
                metric,
                x.k(),
                x.n(),
                y.k(),
                y.n(),
                (x.rate() - y.rate()) * 100,
                sep ? "do not overlap" : "overlap",
                sep
                    ? "separates the two models on this metric"
                    : "cannot separate the two models on this metric"));
      }
      md.append("\n");
    }
  }

  private static void byPass(StringBuilder md, List<Run> runs) {
    md.append("### Stability across passes\n\n");
    md.append(
            "The model runs at temperature 0, yet answers can differ between passes (see the checks ")
        .append("below), and with them recall. Every pass, end-to-end recall over all types and ")
        .append(
            "extraction recall over the model kinds, completed contracts only (a failed contract has ")
        .append(
            "no redaction to score).\n\n| Configuration | Pass | End-to-end recall | Extraction recall |\n|---|---|---|---|\n");
    for (Run r : runs) {
      for (int p = 0; p < r.byPass.size(); p++) {
        md.append(
            String.format(
                Locale.ROOT,
                "| `%s` | %d | %s | %s |%n",
                r.label,
                p + 1,
                r.byPass.get(p).endToEndOverall().format(),
                r.byPass.get(p).extractionRecallOverall().format()));
      }
    }
    md.append("\n");
  }

  private static Counts counts(String metric, Scores s, String type) {
    boolean all = type.equals("ALL");
    return switch (metric) {
      case "End-to-end recall" -> all ? s.endToEndOverall() : s.endToEnd(type);
      case "Extraction recall" -> all ? s.extractionRecallOverall() : s.extractionRecall(type);
      default -> all ? s.precisionOverall() : s.precision(type);
    };
  }

  private static Run find(List<Run> runs, String label) {
    return runs.stream().filter(r -> r.label.equals(label)).findFirst().orElse(null);
  }

  private static void perContract(StringBuilder md, List<Run> runs) {
    md.append("## Median ms per contract\n\n| Contract | Chunks |");
    runs.forEach(r -> md.append(" `").append(r.label).append("` |"));
    md.append("\n|---|---|");
    runs.forEach(r -> md.append("---|"));
    md.append("\n");
    if (runs.isEmpty()) {
      return;
    }
    JsonNode first = runs.getFirst().node.path("contracts");
    for (int c = 0; c < first.size(); c++) {
      md.append("| ")
          .append(first.get(c).path("id").asText())
          .append(" | ")
          .append(first.get(c).path("chunks").asInt())
          .append(" |");
      for (Run r : runs) {
        List<Double> ms = new ArrayList<>();
        r.node.path("contracts").get(c).path("ms").forEach(m -> ms.add(m.asDouble()));
        md.append(" ").append(f(Stats.nearestRank(ms, 0.5))).append(" |");
      }
      md.append("\n");
    }
    md.append("\n");
  }

  /**
   * The first pass against all later passes, pooled: after a warm-up that prepared the model for a
   * full-size request the first pass should not be the slow one (ADR-0034).
   */
  private static void firstPass(StringBuilder md, ObjectNode out, List<Run> runs) {
    md.append("## First pass compared with later passes\n\n");
    md.append(
        "Median ms per contract in pass 1 and in all later passes pooled (completed runs only, "
            + "shown only for configurations without failed runs). A ratio well above 1 means the "
            + "first request after the warm-up was still slow.\n\n"
            + "| Configuration | Median ms, pass 1 | Median ms, later passes | Ratio | n (pass 1 / later) |\n"
            + "|---|---|---|---|---|\n");
    ArrayNode rows = out.putArray("firstPass");
    for (Run r : runs) {
      if (failedRuns(r) > 0 || r.node.path("passes").asInt() < 2) {
        md.append("| `")
            .append(r.label)
            .append("` | n/a | n/a | n/a | has failed runs or one pass |\n");
        continue;
      }
      List<Double> first = new ArrayList<>();
      List<Double> later = new ArrayList<>();
      for (JsonNode c : r.node.path("contracts")) {
        for (int pass = 0; pass < c.path("ms").size(); pass++) {
          (pass == 0 ? first : later).add(c.path("ms").get(pass).asDouble());
        }
      }
      double a = Stats.nearestRank(first, 0.5);
      double b = Stats.nearestRank(later, 0.5);
      md.append(
          String.format(
              Locale.ROOT,
              "| `%s` | %s | %s | %.1f × | %d / %d |%n",
              r.label,
              f(a),
              f(b),
              a / b,
              first.size(),
              later.size()));
      ObjectNode row = rows.addObject();
      row.put("label", r.label);
      row.put("medianFirstMs", a);
      row.put("medianLaterMs", b);
      row.put("ratio", a / b);
    }
    md.append("\n");
  }

  /** Median and maximum ms per contract for each pass: the first pass is often the slow one. */
  private static void byPassTiming(StringBuilder md, List<Run> runs) {
    md.append("## Time by pass\n\n");
    md.append(
            "Median and maximum ms per contract within each pass (5 contracts per pass). Shown only for ")
        .append(
            "configurations without failed runs, where the position in the result list is the pass. ")
        .append(
            "A first pass slower than the later ones means the warm-up did not fully prepare the model for ")
        .append(
            "a full-size request.\n\n| Configuration | Pass | Median ms | Max ms | n |\n|---|---|---|---|---|\n");
    for (Run r : runs) {
      if (failedRuns(r) > 0) {
        md.append("| `").append(r.label).append("` | n/a | n/a | n/a | has failed runs |\n");
        continue;
      }
      for (int pass = 0; pass < r.node.path("passes").asInt(); pass++) {
        List<Double> ms = new ArrayList<>();
        for (JsonNode c : r.node.path("contracts")) {
          if (c.path("ms").size() > pass) {
            ms.add(c.path("ms").get(pass).asDouble());
          }
        }
        md.append(
            String.format(
                Locale.ROOT,
                "| `%s` | %d | %s | %s | %d |%n",
                r.label,
                pass + 1,
                f(Stats.nearestRank(ms, 0.5)),
                f(Stats.nearestRank(ms, 1.0)),
                ms.size()));
      }
    }
    md.append("\n");
  }

  /** Machine, Docker VM, power, thermal, swap and OOM state per configuration (env files). */
  private static void environment(StringBuilder md, ObjectNode out, List<Run> runs, Path dir)
      throws IOException {
    md.append("## Run environment and resource events\n\n");
    md.append(
            "Read from `<label>.env.json` written by `scripts/bench-pii-model.sh` before and after ")
        .append(
            "each run; the runtime of each configuration is listed under the checks. A failure in a configuration whose ")
        .append(
            "container was OOM-killed or that swapped is **not** a normal fail-closed outcome and is ")
        .append("listed here instead.\n\n");
    md.append(
        "| Configuration | Docker VM | Model volume | Container state | OOM events | Swap in container (peak) | VM pages swapped in/out during run | Host swap before → after | Power before → after | Thermal / CPU speed limit |\n");
    md.append("|---|---|---|---|---|---|---|---|---|---|\n");
    ArrayNode arr = out.putArray("environment");
    for (Run r : runs) {
      Path f = r.env;
      if (!Files.exists(f)) {
        md.append("| `").append(r.label).append("` | no environment file | | | | | | | | |\n");
        continue;
      }
      JsonNode e = JSON.readTree(f.toFile());
      arr.add(e);
      String cg = e.path("cgroup").asText();
      String oomKill = field(cg, "oom_kill");
      String oom = field(cg, "oom");
      String swapPeak = field(cg, "swap_peak");
      JsonNode b = e.path("before");
      JsonNode a = e.path("after");
      String samples = String.join(" ", jsonList(e.path("samples")));
      boolean throttled = samples.matches("(?s).*CPU_Speed_Limit\\s*=\\s*(?!100\\b)\\d+.*");
      md.append(
          String.format(
              Locale.ROOT,
              "| `%s` | %d CPUs, %.1f GiB (%d B) | %s | %s | oom=%s, oom_kill=%s | %s | %s → %s | %s → %s | %s → %s | %s |%n",
              r.label,
              e.path("dockerVm").path("cpus").asInt(),
              e.path("dockerVm").path("memTotalBytes").asLong() / 1073741824.0,
              e.path("dockerVm").path("memTotalBytes").asLong(),
              e.path("volumeMount").asText(),
              e.path("containerState").asText(),
              oom,
              oomKill,
              swapPeak.isEmpty() ? "n/a" : swapPeak + " B",
              b.path("vm_pswp").asText().trim(),
              a.path("vm_pswp").asText().trim(),
              b.path("host_swap")
                  .asText()
                  .replaceAll("\\s+", " ")
                  .replaceAll(".*used = ([^ ]+).*", "$1"),
              a.path("host_swap")
                  .asText()
                  .replaceAll("\\s+", " ")
                  .replaceAll(".*used = ([^ ]+).*", "$1"),
              b.path("pmset_batt")
                  .asText()
                  .replaceAll(".*InternalBattery[^\\d]*(\\d+%; [a-z ]+).*", "$1")
                  .replaceAll("Now drawing from '([^']+)'.*", "$1"),
              a.path("pmset_batt")
                  .asText()
                  .replaceAll(".*InternalBattery[^\\d]*(\\d+%; [a-z ]+).*", "$1")
                  .replaceAll("Now drawing from '([^']+)'.*", "$1"),
              throttled
                  ? "CPU speed limit below 100 seen"
                  : "no throttling reported by `pmset -g therm`"));
      md.append(
          String.format(
              Locale.ROOT,
              "|  | before: %s | after: %s | caffeinate pid: %s | gradle exit %d | | | | | |%n",
              b.path("pmset_therm").asText().replaceAll("\\s+", " ").trim(),
              a.path("pmset_therm").asText().replaceAll("\\s+", " ").trim(),
              b.path("caffeinate").asText(),
              e.path("gradleExit").asInt()));
    }
    md.append("\n");
    md.append("Host: ").append(hostLine(dir, runs)).append("\n\n");
    md.append(
            "`pmset -g therm` on Apple silicon reports no speed limit unless macOS has recorded a ")
        .append(
            "thermal event; it does not expose die temperature, so a fanless MacBook Air can still ")
        .append(
            "have throttled without it showing here. Compare the median ms of the passes of one ")
        .append(
            "configuration (per-pass timings are in the JSON) before trusting small differences.\n\n");
  }

  private static String hostLine(Path dir, List<Run> runs) throws IOException {
    for (Run r : runs) {
      Path f = r.env;
      if (Files.exists(f)) {
        return "`"
            + JSON.readTree(f.toFile()).path("before").path("host_model").asText()
            + "` (model identifier, logical CPUs and bytes of RAM from `sysctl`).";
      }
    }
    return "not recorded.";
  }

  /** Failed runs per configuration, by cause, kept apart from OOM or swap trouble. */
  private static void failures(StringBuilder md, List<Run> runs, Path dir) throws IOException {
    md.append("## Fail-closed runs per configuration\n\n");
    md.append(
            "A run fails closed when the local model failed twice on a chunk, so the analysis stops ")
        .append(
            "before any cloud call (R-03): nothing leaked, the user gets no result. Cause is the ")
        .append("exception the Ollama adapter raised.\n\n");
    md.append(
        "| Configuration | Failed runs | Of | Causes | Container OOM-killed or swapping? |\n|---|---|---|---|---|\n");
    for (Run r : runs) {
      int failed = 0;
      int total = 0;
      java.util.Map<String, Integer> kinds = new java.util.TreeMap<>();
      for (JsonNode c : r.node.path("contracts")) {
        failed += c.path("failedMs").size();
        total += c.path("failedMs").size() + c.path("ms").size();
        c.path("failureKinds").forEach(k -> kinds.merge(k.asText(), 1, Integer::sum));
      }
      String trouble = "no env file";
      Path f = r.env;
      if (Files.exists(f)) {
        JsonNode e = JSON.readTree(f.toFile());
        String cg = e.path("cgroup").asText();
        String kill = field(cg, "oom_kill");
        boolean oom =
            e.path("containerState").asText().contains("oomkilled=true")
                || (!kill.isEmpty() && !"0".equals(kill));
        String swap = field(cg, "swap_peak");
        boolean swapped = !swap.isEmpty() && !"0".equals(swap);
        trouble =
            oom
                ? "**OOM-killed: failures here are not normal fail-closed**"
                : swapped ? "swapped (container swap peak " + swap + " B)" : "no";
      }
      md.append(
          String.format(
              Locale.ROOT,
              "| `%s` | %d | %d | %s | %s |%n",
              r.label,
              failed,
              total,
              kinds.isEmpty() ? "none" : kinds.toString().replace("|", "/"),
              trouble));
    }
    md.append("\n");
  }

  private static final String RULE =
      "Pre-registered rule for the default of `shromikai.privacy.local-model-parallelism`: choose 2 "
          + "only if `7b-p2` has no more failed runs than `7b-p1` and a lower median ms per contract "
          + "(completed runs); otherwise keep 1. The rule was fixed before the runs and is applied "
          + "as written.";

  /** The pre-registered rule applied to the two parallelism runs. */
  private static void decision(StringBuilder md, ObjectNode out, List<Run> runs) {
    Run one = find(runs, "7b-p1");
    Run two = find(runs, "7b-p2");
    if (one == null || two == null) {
      return;
    }
    int failedOne = failedRuns(one);
    int failedTwo = failedRuns(two);
    double medianOne = Stats.nearestRank(one.allMs, 0.5);
    double medianTwo = Stats.nearestRank(two.allMs, 0.5);
    boolean pickTwo = failedTwo <= failedOne && medianTwo < medianOne;
    md.append("## Default for the number of chunks in flight (pre-registered rule)\n\n")
        .append(RULE)
        .append("\n\n")
        .append(
            String.format(
                Locale.ROOT,
                "| Configuration | Failed runs | Median ms (completed) | n |%n|---|---|---|---|%n"
                    + "| `7b-p1` | %d | %s | %d |%n| `7b-p2` | %d | %s | %d |%n%n",
                failedOne,
                f(medianOne),
                one.allMs.size(),
                failedTwo,
                f(medianTwo),
                two.allMs.size()))
        .append(
            String.format(
                Locale.ROOT,
                "Rule applied: failed runs of 2 (%d) <= of 1 (%d): %s; median of 2 (%s) < of 1 (%s): %s. **Result: the default is %d.**%n%n",
                failedTwo,
                failedOne,
                failedTwo <= failedOne,
                f(medianTwo),
                f(medianOne),
                medianTwo < medianOne,
                pickTwo ? 2 : 1));
    ObjectNode d = out.putObject("decision");
    d.put("rule", RULE);
    d.put("failedP1", failedOne);
    d.put("failedP2", failedTwo);
    d.put("medianP1", medianOne);
    d.put("medianP2", medianTwo);
    d.put("defaultParallelism", pickTwo ? 2 : 1);
  }

  private static final String RUNTIME_RULE =
      "Pre-registered rule for the local model runtime (ADR-0037): choose native Ollama (Metal) over "
          + "Ollama in Docker only if `native-7b` has no more failed runs than `docker-7b`, a lower "
          + "median ms per contract, a lower first-pass median, complete end-to-end recall on the "
          + "scored pass, and a host swap growth (used, before to after) no larger than "
          + "`docker-7b`'s. Every criterion must hold; otherwise keep Docker. The rule was fixed "
          + "before the runs and is applied as written.";

  private static final String DEVIATION_ADDENDUM =
      "This run is a post-hoc deviation chosen after seeing the first result: the rule above chose "
          + "docker because the host swap grew more with native, and the owner asked whether that was "
          + "an effect of the Docker Desktop VM keeping its large memory allocation while the native "
          + "model ran. Docker Desktop's memory was lowered to a value measured for the stack without "
          + "Ollama, and native was run once more. The rule and the five criteria are the same, and "
          + "the comparison is again against `docker-7b` of the first measurement, which is "
          + "unchanged. Swap used is recorded before the run, after it and after settling. Because "
          + "the choice was made after the first result, a native win is recorded as post-hoc in "
          + "ADR-0037, together with the extra operational risk: a native process that must survive "
          + "a reboot as a LaunchAgent.";

  /** The pre-registered runtime rule applied to {@code docker-7b} and each native run. */
  private static void runtimeDecision(StringBuilder md, ObjectNode out, List<Run> runs) {
    Run docker = find(runs, "docker-7b");
    Run nativeRun = find(runs, "native-7b");
    if (docker == null || nativeRun == null) {
      return;
    }
    boolean pickNative =
        criteria(
            md, docker, nativeRun, "## Local model runtime (pre-registered rule)", RUNTIME_RULE);
    md.append(
        String.format(
            Locale.ROOT, "**Result: the runtime is %s.**%n%n", pickNative ? "native" : "docker"));
    ObjectNode d = out.putObject("runtimeDecision");
    d.put("rule", RUNTIME_RULE);
    d.put("failedDocker", failedRuns(docker));
    d.put("failedNative", failedRuns(nativeRun));
    d.put("medianDocker", Stats.nearestRank(docker.allMs, 0.5));
    d.put("medianNative", Stats.nearestRank(nativeRun.allMs, 0.5));
    d.put("firstPassDocker", Stats.nearestRank(firstPassMs(docker), 0.5));
    d.put("firstPassNative", Stats.nearestRank(firstPassMs(nativeRun), 0.5));
    d.put("swapGrowthMibDocker", swapGrowthMib(docker));
    d.put("swapGrowthMibNative", swapGrowthMib(nativeRun));
    d.put("runtime", pickNative ? "native" : "docker");

    ArrayNode deviations = out.putArray("postHocDeviations");
    for (Run dev : runs) {
      if (!dev.label.startsWith("native-7b-")) {
        continue;
      }
      boolean win =
          criteria(
              md,
              docker,
              dev,
              "## Post-hoc deviation: `" + dev.label + "` (Docker Desktop memory lowered)",
              DEVIATION_ADDENDUM);
      md.append(
          "### Host swap used, before, after and after settling\n\n"
              + "| Configuration | Before | After | After settling |\n|---|---|---|---|\n");
      for (Run r : List.of(docker, nativeRun, dev)) {
        JsonNode e = envNode(r);
        md.append(
            String.format(
                Locale.ROOT,
                "| `%s` | %s | %s | %s |%n",
                r.label,
                usedText(e.path("before").path("host_swap").asText()),
                usedText(e.path("after").path("host_swap").asText()),
                e.path("afterSettled").isMissingNode()
                    ? "n/a"
                    : usedText(e.path("afterSettled").path("host_swap").asText())));
      }
      if (swapGrowthMib(dev) < 0) {
        md.append(
            String.format(
                Locale.ROOT,
                "%nSwap fell during this run (%d MiB): the value before it was left over from earlier "
                    + "activity on the host and was released while the run went on. The swap criterion "
                    + "therefore holds, but it does not show that native uses less swap than Docker; "
                    + "the settled value is the level the host stood at afterwards.%n",
                swapGrowthMib(dev)));
      }
      md.append(
          String.format(
              Locale.ROOT,
              "%n**Result of the deviation: the runtime %s.**%n%n",
              win ? "is native (post-hoc)" : "stays docker"));
      ObjectNode o = deviations.addObject();
      o.put("label", dev.label);
      o.put("runtime", win ? "native" : "docker");
      o.put("swapGrowthMib", swapGrowthMib(dev));
    }
  }

  /** Writes the five criteria of a native run against Docker; true if every one holds. */
  private static boolean criteria(
      StringBuilder md, Run docker, Run nativeRun, String heading, String rule) {
    int failedDocker = failedRuns(docker);
    int failedNative = failedRuns(nativeRun);
    double medianDocker = Stats.nearestRank(docker.allMs, 0.5);
    double medianNative = Stats.nearestRank(nativeRun.allMs, 0.5);
    double firstDocker = Stats.nearestRank(firstPassMs(docker), 0.5);
    double firstNative = Stats.nearestRank(firstPassMs(nativeRun), 0.5);
    PiiBenchMetrics.Counts recall = nativeRun.scores.endToEndOverall();
    long swapDocker = swapGrowthMib(docker);
    long swapNative = swapGrowthMib(nativeRun);
    boolean c1 = failedNative <= failedDocker;
    boolean c2 = medianNative < medianDocker;
    boolean c3 = firstNative < firstDocker;
    boolean c4 = recall.n() > 0 && recall.k() == recall.n();
    boolean c5 = swapNative <= swapDocker;
    md.append(heading).append("\n\n");
    if (!heading.contains("Post-hoc")) {
      md.append(rule).append("\n\n");
    } else {
      md.append("**").append(rule).append("**\n\n").append(RUNTIME_RULE).append("\n\n");
    }
    md.append(
        String.format(
            Locale.ROOT,
            "Run compared: `%s` against `%s`.%n%n| Criterion | Holds |%n|---|---|%n"
                + "| Failed runs: native %d <= docker %d | %s |%n"
                + "| Median ms: native %s < docker %s | %s |%n"
                + "| First-pass median ms: native %s < docker %s | %s |%n"
                + "| End-to-end recall of native is complete: %d/%d | %s |%n"
                + "| Host swap growth: native %d MiB <= docker %d MiB | %s |%n%n",
            nativeRun.label,
            docker.label,
            failedNative,
            failedDocker,
            c1,
            f(medianNative),
            f(medianDocker),
            c2,
            f(firstNative),
            f(firstDocker),
            c3,
            recall.k(),
            recall.n(),
            c4,
            swapNative,
            swapDocker,
            c5));
    return c1 && c2 && c3 && c4 && c5;
  }

  private static JsonNode envNode(Run r) {
    if (r.env == null || !Files.exists(r.env)) {
      return JSON.createObjectNode();
    }
    try {
      return JSON.readTree(r.env.toFile());
    } catch (java.io.IOException ex) {
      throw new java.io.UncheckedIOException(ex);
    }
  }

  private static String usedText(String swapUsage) {
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile("used = ([^\\s]+)").matcher(swapUsage);
    return m.find() ? m.group(1) : "n/a";
  }

  private static List<Double> firstPassMs(Run r) {
    List<Double> first = new ArrayList<>();
    for (JsonNode c : r.node.path("contracts")) {
      if (!c.path("ms").isEmpty()) {
        first.add(c.path("ms").get(0).asDouble());
      }
    }
    return first;
  }

  /**
   * Growth of the host's used swap during the run, in MiB, from the env file ({@code 0} if absent).
   */
  private static long swapGrowthMib(Run r) {
    if (r.env == null || !Files.exists(r.env)) {
      return 0;
    }
    try {
      JsonNode e = JSON.readTree(r.env.toFile());
      return Math.round(
          usedMib(e.path("after").path("host_swap").asText())
              - usedMib(e.path("before").path("host_swap").asText()));
    } catch (java.io.IOException ex) {
      throw new java.io.UncheckedIOException(ex);
    }
  }

  private static double usedMib(String swapUsage) {
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile("used = ([0-9.]+)([MG])").matcher(swapUsage);
    if (!m.find()) {
      return 0;
    }
    double v = Double.parseDouble(m.group(1));
    return "G".equals(m.group(2)) ? v * 1024 : v;
  }

  private static int failedRuns(Run r) {
    int failed = 0;
    for (JsonNode c : r.node.path("contracts")) {
      failed += c.path("failedMs").size();
    }
    return failed;
  }

  /** Worst-case REDACT time for the largest allowed input against the hard timeout. */
  private static void worstCase(
      StringBuilder md, ObjectNode out, List<Run> runs, Path root, int deployedMaxChars)
      throws IOException {
    int chunks = bd.shromikai.privacy.LocalEntityExtractor.chunks("a".repeat(60_000)).size();
    double hardSeconds = hardTimeoutSeconds(root);
    md.append("## Worst-case REDACT time for the largest input\n\n");
    md.append(
        String.format(
            Locale.ROOT,
            "The intake accepts pasted text of up to 60,000 characters (`IntakeService.MAX_TEXT`). The real "
                + "chunker (`LocalEntityExtractor.chunks`: 1,500 characters, 200 overlap) cuts 60,000 characters "
                + "into **%d chunks**. Per-chunk time is measured per call in these runs, for calls with at "
                + "least 90 %% of the longest call's text (the full-size chunks). Waves = ceil(chunks / chunks "
                + "in flight). Estimated time = waves × per-chunk time. **The hard timeout of %s s "
                + "(`shromikai.analysis.hard-timeout`) does not limit REDACT**: its clock starts when the "
                + "pipeline starts, after INTAKE, REDACT and CLASSIFY (`AnalysisService.execute`, "
                + "`AnalysisPipeline`), and no step timeout is applied to REDACT. It is used here only as a "
                + "yardstick for the time the rest of the analysis is allowed. Per-chunk time "
                + "under load grows with the chunks in flight, so each configuration uses its own "
                + "measurement. These are estimates from measured calls, not a measurement of a 60,000-character run.\n\n",
            chunks,
            f(hardSeconds)));
    md.append(
        "| Configuration | Chunks in flight | Full-size calls (n) | Median ms per chunk | Max ms per chunk | Waves | Estimate with median | Estimate with max | Over the yardstick? | Largest input that fits at the median (chunks, about characters) |\n");
    md.append("|---|---|---|---|---|---|---|---|---|---|\n");
    ArrayNode arr = out.putArray("worstCase");
    List<String> slowest = new ArrayList<>();
    List<Object[]> perConfig = new ArrayList<>();
    for (Run r : runs) {
      List<long[]> calls = new ArrayList<>();
      long maxChars = 0;
      for (JsonNode c : r.node.path("contracts")) {
        for (JsonNode pass : c.path("calls")) {
          for (JsonNode call : pass) {
            if (call.path("ok").asBoolean()) {
              calls.add(new long[] {call.path("chars").asLong(), call.path("ms").asLong()});
              maxChars = Math.max(maxChars, call.path("chars").asLong());
            }
          }
        }
      }
      if (calls.isEmpty()) {
        continue;
      }
      double slowestMs = calls.stream().mapToLong(c -> c[1]).max().orElse(0);
      int timeoutSeconds = r.node.path("localPiiTimeoutSeconds").asInt(0);
      if (timeoutSeconds > 0) {
        slowest.add(
            String.format(
                Locale.ROOT,
                "- `%s`: the slowest successful call took %s s, %.0f %% of the %d s call timeout.",
                r.label,
                f(slowestMs / 1000.0),
                slowestMs / (timeoutSeconds * 10.0),
                timeoutSeconds));
      }
      List<Double> full = new ArrayList<>();
      for (long[] call : calls) {
        if (call[0] >= 0.9 * maxChars) {
          full.add((double) call[1]);
        }
      }
      int p = r.node.path("clientParallel").asInt(1);
      long waves = (chunks + p - 1) / p;
      double med = Stats.nearestRank(full, 0.5);
      double max = Stats.nearestRank(full, 1.0);
      perConfig.add(new Object[] {r.label, p, med, max});
      double estMed = waves * med / 1000.0;
      double estMax = waves * max / 1000.0;
      long fitChunks = Math.max(0, (long) Math.floor(hardSeconds / (med / 1000.0))) * p;
      long fitChars = fitChunks == 0 ? 0 : 1300 * (fitChunks - 1) + 1500;
      md.append(
          String.format(
              Locale.ROOT,
              "| `%s` | %d | %d | %s | %s | %d | %s s | %s s | %s | %d chunks, about %d characters |%n",
              r.label,
              p,
              full.size(),
              f(med),
              f(max),
              waves,
              f(estMed),
              f(estMax),
              estMed > hardSeconds || estMax > hardSeconds ? "**yes**" : "no",
              fitChunks,
              fitChars));
      ObjectNode o = arr.addObject();
      o.put("label", r.label);
      o.put("chunksFor60000Chars", chunks);
      o.put("medianChunkMs", med);
      o.put("maxChunkMs", max);
      o.put("estimateMedianSeconds", estMed);
      o.put("estimateMaxSeconds", estMax);
      o.put("hardTimeoutSeconds", hardSeconds);
    }
    md.append("\n### Estimated REDACT time by input size\n\n");
    md.append(
            "Chunks from the real chunker for an input of that many characters; time = waves × measured ")
        .append(
            "per-chunk time of the configuration (median, and maximum in brackets); `>` marks an ")
        .append(
            "estimate above the 150 s yardstick (the hard timeout does not apply to REDACT).\n\n| Input (characters) | Chunks |");
    for (Object[] c : perConfig) {
      md.append(" `").append(c[0]).append("` (").append(c[1]).append(" in flight) |");
    }
    md.append("\n|---|---|");
    perConfig.forEach(c -> md.append("---|"));
    md.append("\n");
    for (int chars : new int[] {2_000, 5_000, 10_000, 15_000, 20_000, 30_000, 60_000}) {
      int n = bd.shromikai.privacy.LocalEntityExtractor.chunks("a".repeat(chars)).size();
      md.append(String.format(Locale.ROOT, "| %,d | %d |", chars, n));
      for (Object[] c : perConfig) {
        int p = (Integer) c[1];
        long w = (n + p - 1) / p;
        double m = w * (Double) c[2] / 1000.0;
        double x = w * (Double) c[3] / 1000.0;
        md.append(
            String.format(
                Locale.ROOT,
                " %s%s s (%s%s s) |",
                m > hardSeconds ? "> " : "",
                f(m),
                x > hardSeconds ? "> " : "",
                f(x)));
      }
      md.append("\n");
    }
    md.append("\n").append(String.join("\n", slowest)).append(slowest.isEmpty() ? "" : "\n");
    md.append(
            "\nA single chunk that keeps failing takes two attempts of the call timeout before the ")
        .append(
            "analysis stops, so the worst case of one chunk alone is twice `local-pii-timeout` ")
        .append(
            "(2 × "
                + wholeSeconds(runs)
                + " s = "
                + 2 * wholeSeconds(runs)
                + " s). REDACT has no overall deadline: it ends when every chunk answered ")
        .append(
            "or one chunk failed twice, and either way nothing has been sent to the cloud while it ")
        .append("runs (R-03). The time the user waits is REDACT plus the pipeline (up to the hard ")
        .append("timeout), and an analysis job is kept in memory for a limited time.\n\n");
    redactBudget(md, runs, perConfig, hardSeconds, deployedMaxChars);
    recordedModeNote(md);
  }

  /**
   * The recorded replay (ADR-0026) finds its recordings through query embeddings; they only match
   * when bge-m3 runs on the CPU, as on the recording machine. A fact about the deployment, not a
   * number, so it is stated whatever the runtime decision is.
   */
  private static void recordedModeNote(StringBuilder md) {
    md.append(
        "\n## Recorded mode is tied to CPU embeddings\n\n"
            + "The recorded replay looks up its recordings with query embeddings from bge-m3. They only "
            + "match the recordings when they come from a CPU bge-m3, as on the recording machine. "
            + "Measured on 2026-12-17: with the embeddings served by the native Ollama (Metal) the "
            + "replay answered `not-recorded`; with a CPU bge-m3 in a container it answered from the "
            + "recordings. So, **even if native Ollama is the runtime** for the local PII model, the "
            + "recorded replay's embeddings must still come from a CPU bge-m3 (a container with "
            + "`OLLAMA_URL` pointing at it), or the replay returns `not-recorded`. Live mode does not "
            + "depend on this.\n\n");
  }

  /**
   * What the hard timeout means for REDACT and why the deployment's character limit bounds REDACT
   * (ADR-0034, ADR-0037): the limit is a setting of the deployment, given to the generator.
   */
  private static void redactBudget(
      StringBuilder md,
      List<Run> runs,
      List<Object[]> perConfig,
      double hardSeconds,
      int deployedMaxChars) {
    if (deployedMaxChars <= 0) {
      return;
    }
    int chunks =
        bd.shromikai.privacy.LocalEntityExtractor.chunks("a".repeat(deployedMaxChars)).size();
    md.append(
        String.format(
            Locale.ROOT,
            "## What the %s s hard timeout means for REDACT, and why the character limit bounds it%n%n"
                + "The %s s is `shromikai.analysis.hard-timeout`. Its clock starts when the pipeline starts, "
                + "after INTAKE, REDACT and CLASSIFY, so it **does not cover REDACT**. REDACT has no deadline "
                + "of its own: only the call timeout of the local model per chunk (%s) with two attempts, so "
                + "its duration grows with the number of chunks and nothing else stops it. What bounds it is "
                + "the intake text limit: the deployment sets `shromikai.intake.max-text-characters` to "
                + "**%,d characters** (environment `SHROMIKAI_INTAKE_MAXTEXTCHARACTERS`, pinned by "
                + "`DeploymentEnvBindingTest`), checked for pasted text and for text read from PDFs and "
                + "photos before REDACT starts; longer text is refused with `text-too-long`. %,d characters "
                + "are **%d chunks** for the real chunker, so REDACT takes at most the waves below instead "
                + "of the worst case of the largest accepted input in the previous section. Estimates, from "
                + "measured calls, not a measurement of a run at the limit.%n%n",
            f(hardSeconds),
            f(hardSeconds),
            callTimeoutText(runs),
            deployedMaxChars,
            deployedMaxChars,
            chunks));
    md.append(
        "| Configuration | Chunks in flight | Chunks at the limit | Waves | Estimate with median | Estimate with max | Within the yardstick? |\n|---|---|---|---|---|---|---|\n");
    for (Object[] c : perConfig) {
      int p = (Integer) c[1];
      long waves = (chunks + p - 1) / p;
      double estMed = waves * (Double) c[2] / 1000.0;
      double estMax = waves * (Double) c[3] / 1000.0;
      md.append(
          String.format(
              Locale.ROOT,
              "| `%s` | %d | %d | %d | %s s | %s s | %s |%n",
              c[0],
              p,
              chunks,
              waves,
              f(estMed),
              f(estMax),
              estMed > hardSeconds || estMax > hardSeconds ? "**no**" : "yes"));
    }
    md.append("\n");
  }

  /**
   * The recorded call timeout in seconds if all runs agree, else 90 (the default of older runs).
   */
  private static int wholeSeconds(List<Run> runs) {
    java.util.Set<Integer> seconds = new java.util.TreeSet<>();
    runs.forEach(r -> seconds.add(r.node.path("localPiiTimeoutSeconds").asInt(0)));
    return seconds.size() == 1 && seconds.iterator().next() > 0 ? seconds.iterator().next() : 90;
  }

  /** The call timeout recorded in the run files, or the wording for older run files. */
  private static String callTimeoutText(List<Run> runs) {
    java.util.TreeSet<Integer> seconds = new java.util.TreeSet<>();
    for (Run r : runs) {
      int t = r.node.path("localPiiTimeoutSeconds").asInt(0);
      if (t > 0) {
        seconds.add(t);
      }
    }
    if (seconds.isEmpty()) {
      return "the call timeout of the prompt";
    }
    return seconds.size() == 1
        ? "the " + seconds.first() + " s call timeout recorded in these runs"
        : "the call timeouts recorded in these runs (" + seconds + " s)";
  }

  /** How a run's Ollama was started, from its env file (older files say Docker). */
  private static boolean isNative(Run r) {
    if (r.env == null || !Files.exists(r.env)) {
      return false;
    }
    try {
      return JSON.readTree(r.env.toFile()).path("image").asText().startsWith("native");
    } catch (java.io.IOException ex) {
      throw new java.io.UncheckedIOException(ex);
    }
  }

  private static double hardTimeoutSeconds(Path root) throws IOException {
    JsonNode yaml =
        YAMLMapper.builder()
            .build()
            .readTree(root.resolve("backend/src/main/resources/application.yml").toFile());
    String text = yaml.path("shromikai").path("analysis").path("hard-timeout").asText("150s");
    return Double.parseDouble(text.replace("s", ""));
  }

  private static List<String> jsonList(JsonNode n) {
    List<String> l = new ArrayList<>();
    n.forEach(x -> l.add(x.asText()));
    return l;
  }

  private static String field(String cgroup, String key) {
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile("(?:^|\\s)" + key + "[ =](\\d+)").matcher(cgroup);
    return m.find() ? m.group(1) : "";
  }

  private static void notes(StringBuilder md, List<Run> runs) {
    md.append("## Checks and caveats\n\n");
    for (Run r : runs) {
      int agree = 0;
      int total = 0;
      for (JsonNode c : r.node.path("contracts")) {
        // passes agree if the sorted chunk answers of every pass are the same entity lists
        List<String> sigs = new ArrayList<>();
        for (JsonNode pass : c.path("answers")) {
          List<String> items = new ArrayList<>();
          pass.forEach(
              o ->
                  items.add(
                      o.path("persons").toString()
                          + o.path("organisations")
                          + o.path("addresses")
                          + o.path("employee_ids")));
          items.sort(String::compareTo);
          sigs.add(String.join("|", items));
        }
        if (sigs.size() > 1) {
          total++;
          if (sigs.stream().distinct().count() == 1) {
            agree++;
          }
        }
      }
      md.append(
          String.format(
              Locale.ROOT,
              "- `%s`: model answers identical across passes for %d of %d contracts; role words returned as names (wrong): %d.%n",
              r.label,
              agree,
              total,
              r.scores.roleWordFalsePositives()));
    }
    md.append(
            "- Median and maximum times count completed runs only. Failed runs were the slow ones (they hit "
                + callTimeoutText(runs)
                + " twice), so the medians of configurations with failed runs understate what a user would wait.\n")
        .append(
            "- `Load avg before` is the 1-minute load average when the run started; it still contains the previous configuration's CPU use, so it is not a measure of what else was running.\n");
    md.append(
            "- Temperature is 0, so repeated passes are expected to agree; a disagreement would be reported above.\n")
        .append("- Absolute times and memory are for this machine only.\n");
    for (Run r : runs) {
      md.append(
          String.format(
              Locale.ROOT,
              "- `%s`: %s%n",
              r.label,
              isNative(r)
                  ? "native Ollama on the host (Metal GPU)."
                  : "Ollama in Docker on the Mac, CPU only."));
    }
    md.append("")
        .append(
            "- Gold list: 36 values (PERSON 12, ORG 5, ADDRESS 5, NID 4, PHONE 4, EMAIL 4, DOB 1, PASSPORT 1; no EMPLOYEE_ID). ")
        .append("Rows with a total of 0 are omitted.\n")
        .append(
            "- Five synthetic contracts by one author are a small and easy sample: intervals are wide and the ")
        .append("result does not predict performance on real contracts.\n");
  }
}
