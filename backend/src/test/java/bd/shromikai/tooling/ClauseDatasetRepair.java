package bd.shromikai.tooling;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.JsonNode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * Repair and top-up of the synthetic clause dataset (ADR-0029): {@code ./gradlew datasetRepair
 * -PliveOk=dataset -PrepairCapUsd=0.30}. Runs the pair checks ({@link ClauseDatasetScan}) over
 * {@code clauses.jsonl}, regenerates only the flagged pairs (at most twice each, the reason given
 * as a hint), then adds new specs after the existing ones until the dataset has at least 5,000
 * accepted translation pairs again. Spend goes to the dataset ledger only; the run stops starting
 * calls at 80 % of its cap. The reports and the manifest are rewritten for the whole dataset.
 * Development tooling, not product code.
 */
public final class ClauseDatasetRepair {

  static final int TARGET_PAIRS = 5000;
  static final double PLANNING_PAIRS_PER_SPEC = 9.0;
  static final int MAX_TOP_UP_ROUNDS = 3;
  static final int MAX_TOP_UP_SPECS_PER_ROUND = 60;

  private ClauseDatasetRepair() {}

  private static final TypeReference<LinkedHashMap<String, Object>> MAP = new TypeReference<>() {};

  public static void main(String[] args) throws Exception {
    Path repo = Path.of(args[0]).toAbsolutePath().normalize();
    long runCapMicros = Math.round(Double.parseDouble(args[1]) * 1_000_000);
    Path ds = repo.resolve("eval/datasets/synthetic-clauses-v1");
    Path clausesFile = ds.resolve("clauses/clauses.jsonl");

    List<ClauseDatasetSpecs.Row> planting =
        ClauseDatasetPilot.loadRows(ds.resolve("planting-table.yaml"));
    String corpusRelease = ClauseDatasetPilot.verifyAgainstCorpus(planting);
    JsonNode oldReport =
        ClauseDatasetPilot.JSON.readTree(ds.resolve("reports/dataset-report.json").toFile());
    JsonNode oldSummary = oldReport.path("summary");

    // The dataset as it is: rows by spec, in file order.
    Map<String, List<Map<String, Object>>> rowsBySpec = new LinkedHashMap<>();
    for (String line : Files.readAllLines(clausesFile, StandardCharsets.UTF_8)) {
      if (!line.isBlank()) {
        Map<String, Object> row = ClauseDatasetPilot.COMPACT.readValue(line, MAP);
        rowsBySpec.computeIfAbsent((String) row.get("pairId"), k -> new ArrayList<>()).add(row);
      }
    }
    int existingSpecs = rowsBySpec.size();
    long pairsBefore = acceptedPairs(rowsBySpec);

    // Flagged pairs by spec and clause.
    Map<String, Map<String, String>> flaggedBySpec = new LinkedHashMap<>();
    Map<String, Integer> flaggedByReason = new TreeMap<>();
    int flaggedCount = 0;
    for (ClauseDatasetScan.Flag f : ClauseDatasetScan.flagged(clausesFile)) {
      flaggedBySpec
          .computeIfAbsent(f.pairId(), k -> new LinkedHashMap<>())
          .put(f.clauseId(), f.reason());
      flaggedByReason.merge(f.reason(), 1, Integer::sum);
      flaggedCount++;
    }
    System.out.println(
        "existing: "
            + existingSpecs
            + " specs, "
            + pairsBefore
            + " accepted pairs; flagged by the pair checks: "
            + flaggedCount
            + " "
            + flaggedByReason
            + " in "
            + flaggedBySpec.size()
            + " specs");

    // The specs are rebuilt from the seed and must equal the files already written.
    List<Map<String, Object>> specs =
        ClauseDatasetSpecs.build(
            planting, existingSpecs + MAX_TOP_UP_SPECS_PER_ROUND, ClauseDatasetPilot.SEED);
    Map<String, String> specSha = new HashMap<>();
    for (int i = 0; i < existingSpecs; i++) {
      Map<String, Object> spec = specs.get(i);
      String id = (String) spec.get("id");
      byte[] onDisk = Files.readAllBytes(ds.resolve("specs").resolve(id + ".spec.yaml"));
      byte[] rebuilt = ClauseDatasetPilot.dumpYaml(spec).getBytes(StandardCharsets.UTF_8);
      // Compared as data, not as bytes: the first run wrote some key orders that differ.
      Yaml yaml = new Yaml(new SafeConstructor(new LoaderOptions()));
      if (!java.util.Objects.equals(
          yaml.load(new String(onDisk, StandardCharsets.UTF_8)),
          yaml.load(new String(rebuilt, StandardCharsets.UTF_8)))) {
        throw new IllegalStateException("spec " + id + " differs from the file on disk");
      }
      specSha.put(id, ClauseDatasetPilot.sha256(onDisk));
    }

    // Counters carry on from the first run; the near-duplicate pool holds every pair that stays.
    ClauseDatasetPilot.Stats stats = new ClauseDatasetPilot.Stats();
    oldSummary
        .path("rejectEventsByReason")
        .fields()
        .forEachRemaining(
            e ->
                stats
                    .rejectEvents
                    .computeIfAbsent(
                        e.getKey(), k -> new java.util.concurrent.atomic.AtomicInteger())
                    .set(e.getValue().asInt()));
    stats.regenerations.set(oldSummary.path("regenerations").asInt());
    stats.tokensIn.set(oldSummary.path("tokensIn").asLong());
    stats.tokensOut.set(oldSummary.path("tokensOut").asLong());
    stats.styleChecked.set(oldSummary.path("styleFirstAttemptChecked").asInt());
    stats.styleOkFirst.set(oldSummary.path("styleFirstAttemptCompliant").asInt());
    ClauseDatasetChecks.NearDuplicatePool pool =
        new ClauseDatasetChecks.NearDuplicatePool(ClauseDatasetPilot.NEAR_DUPLICATE);
    rowsBySpec.forEach(
        (specId, rows) -> {
          Map<String, String> flagged = flaggedBySpec.getOrDefault(specId, Map.of());
          for (Map<String, Object> row : rows) {
            if ("ACCEPTED".equals(row.get("status")) && !flagged.containsKey(clauseOf(row))) {
              pool.accept(
                  row.get("clauseType") + "|" + row.get("language"), (String) row.get("text"));
            }
          }
        });

    int maxCalls = (flaggedBySpec.size() + MAX_TOP_UP_SPECS_PER_ROUND * MAX_TOP_UP_ROUNDS) * 3 + 40;
    ClauseDatasetPilot.Run run =
        ClauseDatasetPilot.openRun(
            repo,
            ds,
            runCapMicros,
            maxCalls,
            specSha,
            corpusRelease,
            pool,
            stats,
            "repair",
            flaggedCount + " flagged pairs, then top-up to " + TARGET_PAIRS + " pairs");
    long oldRunSpendMicros = Math.round(oldSummary.path("runSpendUsd").asDouble() * 1_000_000);

    Map<String, Map<String, Object>> contracts = new LinkedHashMap<>();
    oldReport
        .path("contracts")
        .forEach(
            c -> {
              Map<String, Object> m = ClauseDatasetPilot.COMPACT.convertValue(c, MAP);
              contracts.put((String) m.get("specId"), m);
            });
    List<Map<String, Object>> batches = new ArrayList<>();
    oldReport
        .path("batches")
        .forEach(b -> batches.add(ClauseDatasetPilot.COMPACT.convertValue(b, MAP)));

    ExecutorService threads = Executors.newFixedThreadPool(ClauseDatasetPilot.THREADS);
    int recovered = 0;
    int stillRejected = 0;
    List<String> topUpIds = new ArrayList<>();
    int topUpRounds = 0;
    try {
      // Stage 1: regenerate only the flagged pairs.
      List<Future<ClauseDatasetPilot.SpecResult>> futures = new ArrayList<>();
      List<String> repairedSpecs = new ArrayList<>(flaggedBySpec.keySet());
      for (String specId : repairedSpecs) {
        Map<String, Object> spec = specs.get(Integer.parseInt(specId.substring(4)) - 1);
        Map<String, ClauseDatasetPilot.ClauseState> initial =
            initialState(spec, rowsBySpec.get(specId), flaggedBySpec.get(specId));
        Map<String, Map<String, Object>> previous = new HashMap<>();
        for (String lang : List.of("bn", "en")) {
          previous.put(
              lang,
              loadMeta(
                  ds.resolve("contracts")
                      .resolve(lang)
                      .resolve(specId + "-" + lang + ".meta.yml")));
        }
        futures.add(
            threads.submit(() -> ClauseDatasetPilot.processSpec(run, spec, initial, previous)));
      }
      for (int i = 0; i < repairedSpecs.size(); i++) {
        ClauseDatasetPilot.SpecResult result = futures.get(i).get();
        String specId = repairedSpecs.get(i);
        Map<String, String> flagged = flaggedBySpec.get(specId);
        for (Map<String, Object> row : result.rows()) {
          if ("bn".equals(row.get("language")) && flagged.containsKey(clauseOf(row))) {
            if ("ACCEPTED".equals(row.get("status"))) {
              recovered++;
            } else {
              stillRejected++;
            }
          }
        }
        rowsBySpec.put(specId, result.rows());
        mergeReport(contracts, result.report());
      }
      record(
          batches, contracts.size(), acceptedPairs(rowsBySpec), oldRunSpendMicros, run, "repair");

      // Stage 2: new specs after the existing ones until the target is met again.
      while (!stats.aborted.get() && topUpRounds < MAX_TOP_UP_ROUNDS) {
        long need = TARGET_PAIRS - acceptedPairs(rowsBySpec);
        if (need <= 0) {
          break;
        }
        int next = rowsBySpec.size();
        int count =
            (int)
                Math.min(MAX_TOP_UP_SPECS_PER_ROUND, Math.ceil(need / PLANNING_PAIRS_PER_SPEC) + 1);
        List<Map<String, Object>> all =
            ClauseDatasetSpecs.build(planting, next + count, ClauseDatasetPilot.SEED);
        List<Map<String, Object>> fresh = all.subList(next, next + count);
        Files.createDirectories(ds.resolve("specs"));
        for (Map<String, Object> spec : fresh) {
          String id = (String) spec.get("id");
          Path file = ds.resolve("specs").resolve(id + ".spec.yaml");
          Files.writeString(file, ClauseDatasetPilot.dumpYaml(spec), StandardCharsets.UTF_8);
          specSha.put(id, ClauseDatasetPilot.sha256(Files.readAllBytes(file)));
          topUpIds.add(id);
        }
        topUpRounds++;
        System.out.println(
            "top-up round " + topUpRounds + ": need " + need + " pairs, " + count + " new specs");
        List<Future<ClauseDatasetPilot.SpecResult>> round = new ArrayList<>();
        for (Map<String, Object> spec : fresh) {
          round.add(threads.submit(() -> ClauseDatasetPilot.processSpec(run, spec)));
        }
        for (int i = 0; i < round.size(); i++) {
          ClauseDatasetPilot.SpecResult result = round.get(i).get();
          if (result != null) {
            String id = (String) fresh.get(i).get("id");
            rowsBySpec.put(id, result.rows());
            contracts.put(id, result.report());
          }
        }
        record(
            batches, contracts.size(), acceptedPairs(rowsBySpec), oldRunSpendMicros, run, "top-up");
      }
    } finally {
      threads.shutdownNow();
    }

    // Write everything back: the rows, the report, the manifest.
    StringBuilder jsonl = new StringBuilder();
    List<Map<String, Object>> allRows = new ArrayList<>();
    for (List<Map<String, Object>> rows : rowsBySpec.values()) {
      for (Map<String, Object> row : rows) {
        jsonl.append(ClauseDatasetPilot.COMPACT.writeValueAsString(row)).append('\n');
        allRows.add(row);
      }
    }
    Files.writeString(clausesFile, jsonl.toString(), StandardCharsets.UTF_8);
    long thisRunMicros = run.ledger().spentMicros() - run.spentAtStart();
    Map<String, Object> report =
        ClauseDatasetPilot.report(
            run,
            rowsBySpec.size(),
            new ArrayList<>(contracts.values()),
            allRows,
            batches,
            oldRunSpendMicros + thisRunMicros);
    @SuppressWarnings("unchecked")
    Map<String, Object> summary = (Map<String, Object>) report.get("summary");
    summary.put("kind", "full+repair");
    summary.put("specsRequested", rowsBySpec.size());
    summary.put("runCapUsd", oldSummary.path("runCapUsd").asDouble());
    summary.put("stopAtUsd", oldSummary.path("stopAtUsd").asDouble());
    Map<String, Object> repair = new LinkedHashMap<>();
    repair.put(
        "checksAdded",
        List.of(
            "STRAY_STYLE_TOKEN", "NUMBER_MISMATCH", "ECHO_OR_SCRIPT_MIX", "DIRECTION_MISMATCH"));
    repair.put("acceptedPairsBefore", pairsBefore);
    repair.put("pairsFlaggedOnScan", flaggedCount);
    repair.put("flaggedByReason", flaggedByReason);
    repair.put("flaggedRecovered", recovered);
    repair.put("flaggedStillRejected", stillRejected);
    repair.put("topUpRounds", topUpRounds);
    repair.put("topUpSpecs", topUpIds.size());
    repair.put(
        "topUpSpecIds",
        topUpIds.isEmpty()
            ? List.of()
            : List.of(topUpIds.get(0), topUpIds.get(topUpIds.size() - 1)));
    repair.put("aborted", stats.aborted.get());
    repair.put("abortReason", stats.abortReason);
    repair.put("repairRunSpendUsd", thisRunMicros / 1e6);
    repair.put("datasetLedgerSpentAtRepairStartUsd", run.spentAtStart() / 1e6);
    repair.put("datasetLedgerSpentAtEndUsd", run.ledger().spentMicros() / 1e6);
    repair.put("repairRunCapUsd", run.runCapMicros() / 1e6);
    repair.put("repairStopAtUsd", run.abortMicros() / 1e6);
    // Every repair run is kept as its own record; this run's is added to the earlier ones.
    List<Object> runs = new ArrayList<>();
    JsonNode earlier = oldSummary.path("repairRuns");
    if (earlier.isArray()) {
      earlier.forEach(n -> runs.add(ClauseDatasetPilot.COMPACT.convertValue(n, MAP)));
    } else if (oldSummary.path("repair").isObject()) {
      runs.add(ClauseDatasetPilot.COMPACT.convertValue(oldSummary.path("repair"), MAP));
    }
    runs.add(repair);
    summary.put("repairRuns", runs);
    Files.writeString(
        ds.resolve("reports/dataset-report.json"),
        ClauseDatasetPilot.JSON.writeValueAsString(report) + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        ds.resolve("reports/dataset-report.md"),
        ClauseDatasetPilot.markdown(report),
        StandardCharsets.UTF_8);
    ClauseDatasetPilot.writeManifest(ds);
    System.out.println(ClauseDatasetPilot.JSON.writeValueAsString(repair));
    System.out.println("headline: " + summary.get("headline"));
  }

  // ---------------------------------------------------------------- helpers

  private static String clauseOf(Map<String, Object> row) {
    String id = (String) row.get("clauseId");
    return id.substring(id.lastIndexOf('-') + 1);
  }

  private static long acceptedPairs(Map<String, List<Map<String, Object>>> rowsBySpec) {
    return rowsBySpec.values().stream()
        .flatMap(List::stream)
        .filter(r -> "ACCEPTED".equals(r.get("status")) && "bn".equals(r.get("language")))
        .count();
  }

  /** The earlier state of every clause of a spec; the flagged ones are open for regeneration. */
  @SuppressWarnings("unchecked")
  private static Map<String, ClauseDatasetPilot.ClauseState> initialState(
      Map<String, Object> spec, List<Map<String, Object>> rows, Map<String, String> flagged) {
    Map<String, ClauseDatasetPilot.ClauseState> out = new LinkedHashMap<>();
    for (Map<String, Object> clause : (List<Map<String, Object>>) spec.get("clauses")) {
      String id = (String) clause.get("id");
      ClauseDatasetPilot.ClauseState cs = new ClauseDatasetPilot.ClauseState(clause);
      for (Map<String, Object> row : rows) {
        if (!clauseOf(row).equals(id)) {
          continue;
        }
        String status = (String) row.get("status");
        if ("bn".equals(row.get("language"))) {
          cs.bn = (String) row.get("text");
        } else {
          cs.en = (String) row.get("text");
        }
        cs.accepted = "ACCEPTED".equals(status);
        cs.reason = cs.accepted ? "ACCEPTED" : status.replaceFirst("^REJECTED_", "");
        cs.attempts = ((Number) row.get("attempts")).intValue();
      }
      cs.frozen = true;
      if (flagged.containsKey(id)) {
        cs.frozen = false;
        cs.repair = true;
        cs.accepted = false;
        cs.reason = flagged.get(id);
      }
      out.put(id, cs);
    }
    return out;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> loadMeta(Path file) throws Exception {
    return new Yaml(new SafeConstructor(new LoaderOptions()))
        .load(Files.readString(file, StandardCharsets.UTF_8));
  }

  /** Adds this run's calls, tokens and cost of a repaired spec to its entry of the first run. */
  private static void mergeReport(
      Map<String, Map<String, Object>> contracts, Map<String, Object> fresh) {
    String id = (String) fresh.get("specId");
    Map<String, Object> entry = contracts.get(id);
    for (String key : List.of("calls", "tokensIn", "tokensOut", "costMicros")) {
      entry.put(key, ((Number) entry.get(key)).longValue() + ((Number) fresh.get(key)).longValue());
    }
    entry.put("repairCalls", fresh.get("calls"));
    entry.put("clausesAccepted", fresh.get("clausesAccepted"));
  }

  private static void record(
      List<Map<String, Object>> batches,
      int specsDone,
      long pairs,
      long oldSpendMicros,
      ClauseDatasetPilot.Run run,
      String stage) {
    long spent = oldSpendMicros + run.ledger().spentMicros() - run.spentAtStart();
    Map<String, Object> batch = new LinkedHashMap<>();
    batch.put("batch", batches.size() + 1);
    batch.put("stage", stage);
    batch.put("specsDone", specsDone);
    batch.put("acceptedPairsSoFar", pairs);
    batch.put("cumulativeSpendUsd", spent / 1e6);
    batches.add(batch);
    System.out.println(
        stage
            + ": "
            + specsDone
            + " specs, "
            + pairs
            + " accepted pairs, cumulative spend US$"
            + spent / 1e6);
  }
}
