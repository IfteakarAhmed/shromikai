package bd.shromikai.tooling;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.CostCalculator;
import bd.shromikai.shared.ai.EgressBlockedException;
import bd.shromikai.shared.ai.EgressGuard;
import bd.shromikai.shared.ai.ModelOutputInvalidException;
import bd.shromikai.shared.ai.ModelRole;
import bd.shromikai.shared.ai.anthropic.AnthropicChatAdapter;
import bd.shromikai.shared.config.PricingProperties;
import bd.shromikai.shared.config.ShromikaiProperties;
import bd.shromikai.shared.json.JsonSchemas;
import bd.shromikai.shared.logging.LogRedactor;
import bd.shromikai.shared.text.QuoteMatcher;
import bd.shromikai.testsupport.live.CappedChatPort;
import bd.shromikai.testsupport.live.LiveEnv;
import bd.shromikai.testsupport.live.LiveSpendLedger;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The generator of the synthetic clause dataset (ADR-0029): {@code ./gradlew datasetPilot
 * -PliveOk=dataset -PpilotSpecs=N -PpilotCapUsd=X}. Development-time tooling, not product code. It
 * builds contract specs without a model ({@link ClauseDatasetSpecs}) from {@code
 * planting-table.yaml} (every quote is checked against the corpus first and the run stops on a
 * miss, R-10), makes cloud calls (the Bangla clauses and their English translations in one answer,
 * so one spec is two contract texts), checks every clause ({@link ClauseDatasetChecks}) and
 * regenerates a rejected clause up to twice. A clause still rejected after that is kept only in
 * {@code clauses.jsonl}, marked rejected, and is left out of the contract files. Specs run in
 * batches of 50 on four threads; the cumulative spend is printed and recorded after each batch.
 * Spend is held by a {@link LiveSpendLedger} of its own ({@code .live-spend/dataset-ledger.json},
 * total cap US$1.50, purpose prefix {@code dataset:}); the live-spend ledger and its cap are not
 * touched. A run has its own hard cap and stops starting new calls at 80 % of it. The model is
 * called through the adapter and {@link CappedChatPort} with a local schema check and no repair
 * attempt (ADR-0029 decision 7).
 */
public final class ClauseDatasetPilot {

  static final long DATASET_LEDGER_CAP_MICROS = 1_500_000;
  static final String PREFIX = "dataset:";
  static final String MODEL = "claude-haiku-5-5";
  static final int PROMPT_VERSION = 3;
  static final long SEED = 20261202L;
  static final double NEAR_DUPLICATE = 0.8;
  static final int MAX_REGENERATIONS = 2;
  static final int BATCH = 50;
  static final int THREADS = 4;
  static final long FULL_RUN_TARGET_DISTINCT_CLAUSES = 5000;
  static final double REGENERATION_ALLOWANCE = 1.15;
  static final int QUOTA_SUBSTANTIVE = 200;
  static final int QUOTA_OTHER = 80;

  static final ObjectMapper JSON =
      new ObjectMapper().findAndRegisterModules().enable(SerializationFeature.INDENT_OUTPUT);
  static final ObjectMapper COMPACT = new ObjectMapper().findAndRegisterModules();
  private static final Pattern UPPERCASE_TOKEN = Pattern.compile("\\b[A-Z]{3,}\\b");

  private ClauseDatasetPilot() {}

  /** One clause of one spec, as it ends the run. */
  static final class ClauseState {
    final Map<String, Object> spec;
    String bn = "";
    String en = "";
    String reason = "NOT_TRIED";
    boolean accepted;
    int attempts;

    /** Not to be regenerated in this run: already accepted, or finally rejected earlier. */
    boolean frozen;

    /** Accepted earlier but flagged by a pair check: regenerated with the reason as a hint. */
    boolean repair;

    ClauseState(Map<String, Object> spec) {
      this.spec = spec;
    }
  }

  /** What one spec produced. */
  record SpecResult(
      Map<String, Object> report, List<Map<String, Object>> rows, int accepted, int requested) {}

  /** Counters shared by the worker threads. */
  static final class Stats {
    final AtomicLong spendMicros = new AtomicLong();
    final AtomicLong tokensIn = new AtomicLong();
    final AtomicLong tokensOut = new AtomicLong();
    final AtomicInteger calls = new AtomicInteger();
    final AtomicInteger callFailures = new AtomicInteger();
    final AtomicInteger regenerations = new AtomicInteger();
    final AtomicInteger styleChecked = new AtomicInteger();
    final AtomicInteger styleOkFirst = new AtomicInteger();
    final Map<String, AtomicInteger> rejectEvents = new ConcurrentHashMap<>();
    final AtomicBoolean aborted = new AtomicBoolean();
    volatile String abortReason;

    void reject(String reason) {
      rejectEvents.computeIfAbsent(reason, k -> new AtomicInteger()).incrementAndGet();
    }

    void abort(String reason) {
      if (aborted.compareAndSet(false, true)) {
        abortReason = reason;
      }
    }
  }

  /** Everything a worker needs to process a spec. */
  record Run(
      Path ds,
      String system,
      String userTemplate,
      JsonNode schema,
      ChatPort adapter,
      LiveSpendLedger ledger,
      CostCalculator cost,
      long runCapMicros,
      long spentAtStart,
      long abortMicros,
      int maxCalls,
      Map<String, String> specSha,
      String corpusRelease,
      String gitSha,
      Set<String> canaries,
      ClauseDatasetChecks.NearDuplicatePool pool,
      Stats stats,
      String kind) {}

  public static void main(String[] args) throws Exception {
    Path repo = Path.of(args[0]).toAbsolutePath().normalize();
    int specCount = Integer.parseInt(args[1]);
    long runCapMicros = Math.round(Double.parseDouble(args[2]) * 1_000_000);
    long abortMicros = Math.round(runCapMicros * 0.8);
    String kind = specCount > BATCH ? "full" : "pilot";
    Path ds = repo.resolve("eval/datasets/synthetic-clauses-v1");

    List<ClauseDatasetSpecs.Row> rows = loadRows(ds.resolve("planting-table.yaml"));
    String corpusRelease = verifyAgainstCorpus(rows);
    System.out.println(
        "planting table: "
            + rows.size()
            + " rows, every quote found in the corpus ("
            + corpusRelease
            + ")");

    // Generated output is rebuilt from scratch so that no file of an earlier run is left behind.
    for (String generated : List.of("specs", "contracts", "clauses", "reports")) {
      deleteTree(ds.resolve(generated));
    }
    List<Map<String, Object>> specs = ClauseDatasetSpecs.build(rows, specCount, SEED);
    Files.createDirectories(ds.resolve("specs"));
    Map<String, String> specSha = new LinkedHashMap<>();
    for (Map<String, Object> spec : specs) {
      String id = (String) spec.get("id");
      Path file = ds.resolve("specs").resolve(id + ".spec.yaml");
      Files.writeString(file, dumpYaml(spec), StandardCharsets.UTF_8);
      specSha.put(id, sha256(Files.readAllBytes(file)));
    }

    Stats stats = new Stats();
    Run run =
        openRun(
            repo,
            ds,
            runCapMicros,
            specCount * (1 + MAX_REGENERATIONS) + 20,
            specSha,
            corpusRelease,
            new ClauseDatasetChecks.NearDuplicatePool(NEAR_DUPLICATE),
            stats,
            kind,
            specCount + " specs");

    Files.createDirectories(ds.resolve("clauses"));
    Path clausesFile = ds.resolve("clauses/clauses.jsonl");
    Files.writeString(clausesFile, "", StandardCharsets.UTF_8);
    List<Map<String, Object>> contractReports = new ArrayList<>();
    List<Map<String, Object>> clauseRows = new ArrayList<>();
    List<Map<String, Object>> batches = new ArrayList<>();
    ExecutorService pool = Executors.newFixedThreadPool(THREADS);
    try {
      for (int from = 0; from < specs.size() && !stats.aborted.get(); from += BATCH) {
        List<Future<SpecResult>> futures = new ArrayList<>();
        for (Map<String, Object> spec : specs.subList(from, Math.min(specs.size(), from + BATCH))) {
          futures.add(pool.submit(() -> processSpec(run, spec)));
        }
        StringBuilder jsonl = new StringBuilder();
        for (Future<SpecResult> future : futures) {
          SpecResult result = future.get();
          if (result == null) {
            continue;
          }
          contractReports.add(result.report());
          clauseRows.addAll(result.rows());
          for (Map<String, Object> row : result.rows()) {
            jsonl.append(COMPACT.writeValueAsString(row)).append('\n');
          }
        }
        Files.writeString(
            clausesFile, jsonl.toString(), StandardCharsets.UTF_8, StandardOpenOption.APPEND);
        long spent = run.ledger().spentMicros() - run.spentAtStart();
        long pairs =
            clauseRows.stream()
                .filter(r -> "ACCEPTED".equals(r.get("status")) && "bn".equals(r.get("language")))
                .count();
        Map<String, Object> batch = new LinkedHashMap<>();
        batch.put("batch", batches.size() + 1);
        batch.put("specsDone", contractReports.size());
        batch.put("acceptedPairsSoFar", pairs);
        batch.put("cumulativeSpendUsd", spent / 1e6);
        batches.add(batch);
        System.out.println(
            "batch "
                + batches.size()
                + ": "
                + contractReports.size()
                + " specs done, "
                + pairs
                + " accepted pairs, cumulative spend US$"
                + spent / 1e6);
      }
    } finally {
      pool.shutdownNow();
    }

    Map<String, Object> report =
        report(
            run,
            specCount,
            contractReports,
            clauseRows,
            batches,
            run.ledger().spentMicros() - run.spentAtStart());
    Files.createDirectories(ds.resolve("reports"));
    Files.writeString(
        ds.resolve("reports/dataset-report.json"),
        JSON.writeValueAsString(report) + "\n",
        StandardCharsets.UTF_8);
    Files.writeString(
        ds.resolve("reports/dataset-report.md"), markdown(report), StandardCharsets.UTF_8);
    writeManifest(ds);
    System.out.println(JSON.writeValueAsString(report.get("summary")));
  }

  /** Everything a run needs: the prompt, the model adapter with its egress guard, the ledger. */
  static Run openRun(
      Path repo,
      Path ds,
      long runCapMicros,
      int maxCalls,
      Map<String, String> specSha,
      String corpusRelease,
      ClauseDatasetChecks.NearDuplicatePool pool,
      Stats stats,
      String kind,
      String scope)
      throws Exception {
    long abortMicros = Math.round(runCapMicros * 0.8);
    String promptFile =
        Files.readString(
            ds.resolve("prompts/clause-gen/v" + PROMPT_VERSION + ".md"), StandardCharsets.UTF_8);
    String system = between(promptFile, "<system>", "</system>").strip();
    String userTemplate = between(promptFile, "<user>", "</user>").strip();
    JsonNode schema =
        JSON.readTree(
            ds.resolve("prompts/clause-gen/v" + PROMPT_VERSION + ".schema.json").toFile());

    // Its own ledger and cap: the live-spend ledger (US$3.30) is not read or written here.
    LiveSpendLedger ledger =
        new LiveSpendLedger(
            Path.of("..", ".live-spend", "dataset-ledger.json"), DATASET_LEDGER_CAP_MICROS);
    long spentAtStart = ledger.spentMicros();
    CostCalculator cost = new CostCalculator(pricing(repo));
    EgressGuard guard =
        request -> {
          if (!LogRedactor.piiMatches(request.system() + "\n" + request.user().reveal())
              .isEmpty()) {
            throw new EgressBlockedException("pii-in-dataset-prompt");
          }
        };
    ChatPort adapter =
        new AnthropicChatAdapter(
            guard,
            new ShromikaiProperties.Provider(
                LiveEnv.get("ANTHROPIC_API_KEY"), "https://api.anthropic.com"),
            COMPACT);
    System.out.println(
        "dataset ledger: US$"
            + spentAtStart / 1e6
            + " of US$"
            + ledger.capMicros() / 1e6
            + "; this run's cap US$"
            + runCapMicros / 1e6
            + ", stop at US$"
            + abortMicros / 1e6
            + ", "
            + scope
            + ", batches of "
            + BATCH
            + " on "
            + THREADS
            + " threads");
    return new Run(
        ds,
        system,
        userTemplate,
        schema,
        adapter,
        ledger,
        cost,
        runCapMicros,
        spentAtStart,
        abortMicros,
        maxCalls,
        specSha,
        corpusRelease,
        git(repo, "rev-parse", "--short", "HEAD"),
        canaries(repo),
        pool,
        stats,
        kind);
  }

  // ---------------------------------------------------------------- one spec

  static SpecResult processSpec(Run run, Map<String, Object> spec) throws Exception {
    return processSpec(run, spec, null, null);
  }

  /**
   * Writes the clauses of a spec that are not frozen. {@code initial} gives the state of a spec
   * that was written before (a repair run: its frozen clauses are kept as they are, flagged ones
   * are regenerated); {@code previousMeta} (by language) carries the earlier cost into the new
   * files.
   */
  static SpecResult processSpec(
      Run run,
      Map<String, Object> spec,
      Map<String, ClauseState> initial,
      Map<String, Map<String, Object>> previousMeta)
      throws Exception {
    Stats stats = run.stats();
    String specId = (String) spec.get("id");
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> clauses = (List<Map<String, Object>>) spec.get("clauses");
    Map<String, ClauseState> state = new LinkedHashMap<>();
    if (initial == null) {
      clauses.forEach(c -> state.put((String) c.get("id"), new ClauseState(c)));
    } else {
      state.putAll(initial);
    }
    List<String> pending =
        state.entrySet().stream().filter(e -> !e.getValue().frozen).map(Map.Entry::getKey).toList();
    boolean repairing = state.values().stream().anyMatch(cs -> cs.repair);
    int lastAttempt = repairing ? MAX_REGENERATIONS - 1 : MAX_REGENERATIONS;
    int calls = 0;
    long tin = 0;
    long tout = 0;
    long micros = 0;
    List<String> schemaErrors = new ArrayList<>();

    for (int attempt = 0; attempt <= lastAttempt && !pending.isEmpty(); attempt++) {
      if (stats.aborted.get()) {
        break;
      }
      if (stats.spendMicros.get() >= run.abortMicros()) {
        stats.abort("80 % of this run's cap reached (US$" + stats.spendMicros.get() / 1e6 + ")");
        break;
      }
      if (stats.calls.incrementAndGet() > run.maxCalls()) {
        stats.abort("call limit " + run.maxCalls() + " reached");
        break;
      }
      ObjectNode view = COMPACT.createObjectNode();
      view.put("sector", (String) spec.get("sector"));
      view.put("register", (String) spec.get("register"));
      ArrayNode viewClauses = view.putArray("clauses");
      for (String id : pending) {
        @SuppressWarnings("unchecked")
        Map<String, Object> visible =
            new LinkedHashMap<>((Map<String, Object>) state.get(id).spec.get("modelView"));
        if (attempt > 0 || state.get(id).repair) {
          visible.put("retry", retryHint(state.get(id).reason));
        }
        viewClauses.add(COMPACT.valueToTree(visible));
      }
      ChatRequest request =
          new ChatRequest(
              "clause-gen",
              PROMPT_VERSION,
              ModelRole.FAST,
              MODEL,
              run.system(),
              SensitiveText.of(
                  run.userTemplate().replace("{{spec}}", COMPACT.writeValueAsString(view))),
              run.schema(),
              7000,
              Duration.ofSeconds(180),
              null,
              null);
      // One capped port per call: a call that returns invalid output must not stop the other
      // threads.
      CappedChatPort port =
          new CappedChatPort(
              run.adapter(),
              run.ledger(),
              run.cost(),
              PREFIX + run.kind(),
              1,
              Map.of(),
              PREFIX,
              run.spentAtStart() + run.runCapMicros(),
              new AtomicBoolean());
      ChatResponse response;
      try {
        response = port.call(request);
      } catch (LiveSpendLedger.SpendCapException e) {
        stats.abort("spend cap: " + e.getMessage());
        break;
      } catch (ModelOutputInvalidException e) {
        failAttempt(pending, state, stats, "MODEL_OUTPUT_INVALID", attempt);
        continue;
      } catch (RuntimeException e) {
        if (stats.callFailures.incrementAndGet() >= 10) {
          stats.abort("10 failed calls, last " + e.getClass().getSimpleName());
          break;
        }
        failAttempt(pending, state, stats, "CALL_FAILED", attempt);
        continue;
      }
      calls++;
      long in = response.usage().totalInputTokens();
      long out = response.usage().outputTokens();
      long c = run.cost().usdMicros(response.modelId(), response.usage());
      tin += in;
      tout += out;
      micros += c;
      stats.tokensIn.addAndGet(in);
      stats.tokensOut.addAndGet(out);
      stats.spendMicros.addAndGet(c);

      List<String> errors = JsonSchemas.validate(run.schema(), response.output());
      schemaErrors.addAll(errors);
      Map<String, JsonNode> byId = new LinkedHashMap<>();
      response.output().path("clauses").forEach(n -> byId.put(n.path("id").asText(), n));
      List<String> stillPending = new ArrayList<>();
      for (String id : pending) {
        ClauseState cs = state.get(id);
        cs.attempts++;
        if (attempt > 0 || cs.repair) {
          stats.regenerations.incrementAndGet();
        }
        JsonNode node = byId.get(id);
        String bn = node == null ? "" : node.path("bn").asText();
        String en = node == null ? "" : node.path("en").asText();
        if (!bn.isBlank()) {
          cs.bn = bn;
        }
        if (!en.isBlank()) {
          cs.en = en;
        }
        String reason = errors.isEmpty() ? evaluate(run, cs, bn, en, attempt) : "SCHEMA_INVALID";
        if (reason == null) {
          cs.accepted = true;
          cs.reason = "ACCEPTED";
        } else {
          cs.reason = reason;
          stats.reject(reason);
          stillPending.add(id);
        }
      }
      pending = stillPending;
    }

    List<ClauseDatasetRender.Entry> bnEntries = new ArrayList<>();
    List<ClauseDatasetRender.Entry> enEntries = new ArrayList<>();
    for (ClauseState cs : state.values()) {
      bnEntries.add(new ClauseDatasetRender.Entry(cs.bn, cs.accepted));
      enEntries.add(new ClauseDatasetRender.Entry(cs.en, cs.accepted));
    }
    List<Integer> labels = ClauseDatasetRender.labels(bnEntries);
    List<Map<String, Object>> rows = new ArrayList<>();
    int accepted = 0;
    int index = 0;
    for (ClauseState cs : state.values()) {
      accepted += cs.accepted ? 1 : 0;
      for (String lang : List.of("bn", "en")) {
        Map<String, Object> clause = cs.spec;
        Map<String, Object> row = new LinkedHashMap<>();
        row.put("clauseId", specId + "-" + lang + "-" + clause.get("id"));
        row.put("contractId", specId + "-" + lang);
        row.put("pairId", specId);
        row.put("language", lang);
        row.put("label", labels.get(index));
        row.put("clauseType", clause.get("clauseType"));
        row.put("status", cs.accepted ? "ACCEPTED" : "REJECTED_" + cs.reason);
        row.put("attempts", cs.attempts);
        row.put("mode", clause.get("mode"));
        row.put("valueClass", clause.get("valueClass"));
        row.put("numberStyle", clause.get("numberStyle"));
        row.put("gold", clause.get("gold"));
        row.put("facts", clause.get("facts"));
        row.put("text", lang.equals("bn") ? cs.bn : cs.en);
        rows.add(row);
      }
      index++;
    }
    int rejected = clauses.size() - accepted;
    writeContract(
        run,
        specId,
        "bn",
        ClauseDatasetRender.contract("bn", bnEntries),
        spec,
        accepted,
        rejected,
        micros,
        tin,
        tout,
        previousMeta == null ? null : previousMeta.get("bn"));
    writeContract(
        run,
        specId,
        "en",
        ClauseDatasetRender.contract("en", enEntries),
        spec,
        accepted,
        rejected,
        micros,
        tin,
        tout,
        previousMeta == null ? null : previousMeta.get("en"));

    Map<String, Object> report = new LinkedHashMap<>();
    report.put("specId", specId);
    report.put("calls", calls);
    report.put("tokensIn", tin);
    report.put("tokensOut", tout);
    report.put("costMicros", micros);
    report.put("clausesRequested", clauses.size());
    report.put("clausesAccepted", accepted);
    report.put("schemaErrors", schemaErrors);
    return new SpecResult(report, rows, accepted, clauses.size());
  }

  private static void failAttempt(
      List<String> pending,
      Map<String, ClauseState> state,
      Stats stats,
      String reason,
      int attempt) {
    for (String id : pending) {
      ClauseState cs = state.get(id);
      cs.attempts++;
      cs.reason = reason;
      stats.reject(reason);
      if (attempt > 0 || cs.repair) {
        stats.regenerations.incrementAndGet();
      }
    }
  }

  /** What the model is told about a rejected clause; the direction reason is spelled out. */
  static String retryHint(String reason) {
    if ("DIRECTION_MISMATCH".equals(reason)) {
      return "rejected: DIRECTION_MISMATCH (words such as at most, at least, maximum, minimum or"
          + " up to contradicted the intended meaning or differed between the two languages; state"
          + " the value plainly without such words, in both languages)";
    }
    return "rejected: " + reason;
  }

  /** The reason a clause pair is rejected, or null when it is accepted (and added to the pool). */
  private static String evaluate(Run run, ClauseState cs, String bn, String en, int attempt) {
    if (bn.isBlank() || en.isBlank() || bn.equals("UNWRITABLE") || en.equals("UNWRITABLE")) {
      return bn.equals("UNWRITABLE") || en.equals("UNWRITABLE") ? "UNWRITABLE" : "MISSING";
    }
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> facts = (List<Map<String, Object>>) cs.spec.get("facts");
    List<Number> values = facts.stream().map(f -> (Number) f.get("value")).toList();
    List<String> units = facts.stream().map(f -> String.valueOf(f.get("unit"))).toList();
    if (!ClauseDatasetChecks.factsPresent(bn, values)) {
      return "FACT_MISSING_BN";
    }
    if (!ClauseDatasetChecks.factsPresent(en, values)) {
      return "FACT_MISSING_EN";
    }
    String style = (String) cs.spec.get("numberStyle");
    if (style != null) {
      boolean ok = true;
      for (Number v : values) {
        ok &=
            ClauseDatasetChecks.numberStyleFollowed(bn, v.doubleValue(), style)
                && ClauseDatasetChecks.numberStyleFollowed(en, v.doubleValue(), style);
      }
      if (attempt == 0 && !cs.repair) {
        run.stats().styleChecked.incrementAndGet();
        if (ok) {
          run.stats().styleOkFirst.incrementAndGet();
        }
      }
      if (!ok) {
        return "STYLE_MISMATCH";
      }
    }
    if (ClauseDatasetChecks.unitLeak(bn, units) || ClauseDatasetChecks.unitLeak(en, units)) {
      return "UNIT_LEAK";
    }
    @SuppressWarnings("unchecked")
    Map<String, Object> gold = (Map<String, Object>) cs.spec.get("gold");
    String pairProblem =
        ClauseDatasetChecks.pairProblem(
            bn,
            en,
            gold == null
                ? null
                : ClauseDatasetChecks.specDirection(
                    (String) gold.get("limitKind"), (String) gold.get("directionBasis")));
    if (pairProblem != null) {
      return pairProblem;
    }
    if ("VAGUE".equals(cs.spec.get("mode"))
        && (ClauseDatasetChecks.describesItselfAsVague(bn)
            || ClauseDatasetChecks.describesItselfAsVague(en))) {
      return "SELF_DESCRIBED_VAGUE";
    }
    if (!ClauseDatasetChecks.isPlainModernBangla(bn)) {
      return "OLD_BANGLA";
    }
    for (String text : List.of(bn, en)) {
      if (LogRedactor.piiMatches(text).stream().anyMatch(m -> !run.canaries().contains(m))) {
        return "PII_LIKE";
      }
    }
    String type = (String) cs.spec.get("clauseType");
    synchronized (run.pool()) {
      if (run.pool().worst(type + "|bn", bn) >= NEAR_DUPLICATE) {
        return "NEAR_DUPLICATE_BN";
      }
      if (run.pool().worst(type + "|en", en) >= NEAR_DUPLICATE) {
        return "NEAR_DUPLICATE_EN";
      }
      run.pool().accept(type + "|bn", bn);
      run.pool().accept(type + "|en", en);
    }
    return null;
  }

  // ---------------------------------------------------------------- output

  static void writeContract(
      Run run,
      String specId,
      String lang,
      String text,
      Map<String, Object> spec,
      int accepted,
      int rejected,
      long cost,
      long tin,
      long tout,
      Map<String, Object> previous)
      throws Exception {
    Path dir = Files.createDirectories(run.ds().resolve("contracts").resolve(lang));
    String id = specId + "-" + lang;
    Files.writeString(dir.resolve(id + ".md"), text, StandardCharsets.UTF_8);
    Map<String, Object> meta = new LinkedHashMap<>();
    meta.put("id", id);
    meta.put("provenance", "synthetic");
    meta.put("source", "team spec (" + specId + ") written out by a model; not a real contract");
    meta.put("licence", "CC0 (team-authored synthetic)");
    meta.put("language", lang);
    meta.put("pairId", specId);
    meta.put("specId", specId);
    meta.put("specSha256", run.specSha().get(specId));
    meta.put("generator", MODEL);
    meta.put("promptId", "clause-gen");
    meta.put("promptVersion", PROMPT_VERSION);
    meta.put("seed", SEED);
    meta.put("corpusRelease", run.corpusRelease());
    meta.put("gitSha", run.gitSha());
    meta.put("generatedAt", LocalDate.now().toString());
    meta.put("legallyReviewed", false);
    meta.put("legalLinks", "unreviewed");
    meta.put("run", run.kind());
    meta.put("sector", spec.get("sector"));
    meta.put("register", spec.get("register"));
    meta.put("clausesInContract", accepted);
    meta.put("clausesRejectedAndLeftOut", rejected);
    meta.put(
        "translation",
        lang.equals("en")
            ? "model translation of the Bangla clause, same call"
            : "model-written from the spec");
    if (previous == null) {
      meta.put("specCostMicrosUsd", cost);
      meta.put("specTokensIn", tin);
      meta.put("specTokensOut", tout);
    } else {
      // A repaired contract: the first run's figures stay, this run's are added beside them.
      meta.put("run", previous.get("run"));
      meta.put("generatedAt", previous.get("generatedAt"));
      meta.put("gitSha", previous.get("gitSha"));
      meta.put("repairRun", run.kind());
      meta.put("repairedOn", LocalDate.now().toString());
      meta.put("repairGitSha", run.gitSha());
      meta.put(
          "specCostMicrosUsd", ((Number) previous.get("specCostMicrosUsd")).longValue() + cost);
      meta.put("specTokensIn", ((Number) previous.get("specTokensIn")).longValue() + tin);
      meta.put("specTokensOut", ((Number) previous.get("specTokensOut")).longValue() + tout);
      meta.put("repairCostMicrosUsd", cost);
    }
    Files.writeString(dir.resolve(id + ".meta.yml"), dumpYaml(meta), StandardCharsets.UTF_8);
  }

  static Map<String, Object> report(
      Run run,
      int specCount,
      List<Map<String, Object>> contracts,
      List<Map<String, Object>> rows,
      List<Map<String, Object>> batches,
      long ledgerSpend) {
    Stats stats = run.stats();
    long acceptedTexts = rows.stream().filter(r -> "ACCEPTED".equals(r.get("status"))).count();
    long pairs = acceptedTexts / 2;
    long requestedPairs = rows.size() / 2;
    long finalRejectedPairs = requestedPairs - pairs;
    int done = contracts.size();
    double perSpec = done == 0 ? 0 : (double) ledgerSpend / done;
    double pairsPerSpec = done == 0 ? 0 : (double) pairs / done;
    double specsNeeded =
        pairsPerSpec == 0 ? 0 : Math.ceil(FULL_RUN_TARGET_DISTINCT_CLAUSES / pairsPerSpec);

    Map<String, Integer> valueClasses = new TreeMap<>();
    Map<String, Integer> styles = new TreeMap<>();
    Map<String, Integer> modes = new TreeMap<>();
    Map<String, Integer> legal = new TreeMap<>();
    Map<String, Integer> byType = new LinkedHashMap<>();
    ClauseDatasetSpecs.TYPES.forEach(t -> byType.put(t, 0));
    Set<String> uppercaseTokens = new TreeSet<>();
    int uppercaseRows = 0;
    int vaguePairs = 0;
    int vagueSelfDescribed = 0;
    int styleRows = 0;
    int styleRowsOk = 0;
    int banglaTexts = 0;
    int banglaWithLatinDigits = 0;
    for (Map<String, Object> r : rows) {
      boolean accepted = "ACCEPTED".equals(r.get("status"));
      boolean bn = "bn".equals(r.get("language"));
      @SuppressWarnings("unchecked")
      Map<String, Object> gold = (Map<String, Object>) r.get("gold");
      if (bn) {
        modes.merge(String.valueOf(r.get("mode")), 1, Integer::sum);
        if (r.get("valueClass") != null) {
          valueClasses.merge(String.valueOf(r.get("valueClass")), 1, Integer::sum);
          styles.merge(String.valueOf(r.get("numberStyle")), 1, Integer::sum);
        }
        if (gold.get("legalStatus") != null) {
          legal.merge(String.valueOf(gold.get("legalStatus")), 1, Integer::sum);
        }
        if (accepted) {
          byType.merge(String.valueOf(r.get("clauseType")), 1, Integer::sum);
        }
      }
      if (!accepted) {
        continue;
      }
      String text = String.valueOf(r.get("text"));
      if (bn) {
        banglaTexts++;
        banglaWithLatinDigits += text.matches("(?s).*[0-9].*") ? 1 : 0;
      }
      // Independent of the generation filter: any capitalised Latin word of three letters or more.
      var matcher = UPPERCASE_TOKEN.matcher(text);
      boolean any = false;
      while (matcher.find()) {
        uppercaseTokens.add(matcher.group());
        any = true;
      }
      uppercaseRows += any ? 1 : 0;
      if ("VAGUE".equals(r.get("mode")) && !bn) {
        vaguePairs++;
        vagueSelfDescribed += ClauseDatasetChecks.describesItselfAsVague(text) ? 1 : 0;
      }
      if (r.get("numberStyle") != null) {
        styleRows++;
        @SuppressWarnings("unchecked")
        List<Map<String, Object>> facts = (List<Map<String, Object>>) r.get("facts");
        boolean ok = true;
        for (Map<String, Object> f : facts) {
          ok &=
              ClauseDatasetChecks.numberStyleFollowed(
                  text,
                  ((Number) f.get("value")).doubleValue(),
                  String.valueOf(r.get("numberStyle")));
        }
        styleRowsOk += ok ? 1 : 0;
      }
    }
    Map<String, Object> balance = new LinkedHashMap<>();
    List<String> shortfalls = new ArrayList<>();
    byType.forEach(
        (type, n) -> {
          int quota = type.equals("OTHER") ? QUOTA_OTHER : QUOTA_SUBSTANTIVE;
          balance.put(
              type, Map.of("acceptedPairs", n, "targetPairs", quota, "meetsTarget", n >= quota));
          if (n < quota) {
            shortfalls.add(type + " " + n + "/" + quota);
          }
        });
    Map<String, Integer> rejects = new TreeMap<>();
    stats.rejectEvents.forEach((k, v) -> rejects.put(k, v.get()));
    int nearDupEvents =
        rejects.getOrDefault("NEAR_DUPLICATE_BN", 0) + rejects.getOrDefault("NEAR_DUPLICATE_EN", 0);

    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("kind", run.kind());
    summary.put("specsRequested", specCount);
    summary.put("specsRun", done);
    summary.put("contractTexts", done * 2);
    summary.put("aborted", stats.aborted.get());
    summary.put("abortReason", stats.abortReason);
    summary.put("headline", acceptedTexts + " clause texts (" + pairs + " translation pairs)");
    summary.put("clausePairsRequested", requestedPairs);
    summary.put("clausePairsFinallyRejected", finalRejectedPairs);
    summary.put(
        "finallyRejectedPercent",
        requestedPairs == 0 ? 0 : Math.round(1000.0 * finalRejectedPairs / requestedPairs) / 10.0);
    summary.put("rejectEventsByReason", rejects);
    summary.put("regenerations", stats.regenerations.get());
    summary.put("nearDuplicateRejectEvents", nearDupEvents);
    summary.put("nearDuplicateThreshold", NEAR_DUPLICATE);
    summary.put("maxJaccardSeen", Math.round(run.pool().maxSeen() * 1000) / 1000.0);
    summary.put("unitLeakRejectEvents", rejects.getOrDefault("UNIT_LEAK", 0));
    summary.put("uppercaseTokenRowsInAcceptedText", uppercaseRows);
    summary.put("uppercaseTokensInAcceptedText", uppercaseTokens);
    summary.put("banglaTextsAccepted", banglaTexts);
    summary.put("banglaTextsWithLatinDigits", banglaWithLatinDigits);
    summary.put("vaguePairsAccepted", vaguePairs);
    summary.put("vaguePairsSelfDescribedInAcceptedText", vagueSelfDescribed);
    summary.put("vagueRejectEvents", rejects.getOrDefault("SELF_DESCRIBED_VAGUE", 0));
    summary.put("styleFirstAttemptChecked", stats.styleChecked.get());
    summary.put("styleFirstAttemptCompliant", stats.styleOkFirst.get());
    summary.put("styleAcceptedTexts", styleRows);
    summary.put("styleAcceptedTextsCompliant", styleRowsOk);
    summary.put("legalLinksReviewed", false);
    summary.put("legalStatusOfRowsUsed", legal);
    summary.put("modes", modes);
    summary.put("valueClassesPlanted", valueClasses);
    summary.put("numberStylesRequested", styles);
    summary.put("balancePerClauseType", balance);
    summary.put("typesBelowTarget", shortfalls);
    summary.put("runSpendUsd", ledgerSpend / 1e6);
    summary.put("runCapUsd", run.runCapMicros() / 1e6);
    summary.put("stopAtUsd", run.abortMicros() / 1e6);
    summary.put("datasetLedgerCapUsd", DATASET_LEDGER_CAP_MICROS / 1e6);
    summary.put("tokensIn", stats.tokensIn.get());
    summary.put("tokensOut", stats.tokensOut.get());
    summary.put("calls", totalCalls(contracts));
    summary.put("costPerSpecUsd", perSpec / 1e6);
    summary.put("costPerContractTextUsd", perSpec / 2e6);
    summary.put("acceptedPairsPerSpec", pairsPerSpec);
    summary.put("fullRunSpecsNeededForFiveThousandDistinctClauses", specsNeeded);
    summary.put("projectedFullRunUsdMeasured", specsNeeded * perSpec / 1e6);
    summary.put(
        "projectedFullRunUsdWith15PercentAllowance",
        specsNeeded * perSpec * REGENERATION_ALLOWANCE / 1e6);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("synthetic", true);
    report.put(
        "legalLinksNote",
        "Legal links (section keys, limits, planted conflicts) are unreviewed: no person has checked them as law.");
    report.put("gitSha", run.gitSha());
    report.put("corpusRelease", run.corpusRelease());
    report.put("model", MODEL);
    report.put("promptId", "clause-gen");
    report.put("promptVersion", PROMPT_VERSION);
    report.put("seed", SEED);
    report.put("summary", summary);
    report.put("batches", batches);
    report.put("contracts", contracts);
    return report;
  }

  /** Calls over all contracts; a figure may be an Integer or, once merged, a Long. */
  static int totalCalls(List<Map<String, Object>> contracts) {
    return contracts.stream().mapToInt(c -> ((Number) c.get("calls")).intValue()).sum();
  }

  @SuppressWarnings("unchecked")
  static String markdown(Map<String, Object> report) {
    Map<String, Object> s = (Map<String, Object>) report.get("summary");
    StringBuilder md = new StringBuilder();
    md.append("# Synthetic clause dataset: ").append(s.get("kind")).append(" report\n\n");
    md.append(
            "**This dataset is synthetic. It is not real-world data.** Legal links are unreviewed: ")
        .append("no person has checked the planted conflicts, section keys or limits as law. ")
        .append(
            "Nothing here is legal advice (`এটা আইনি পরামর্শ নয়`). All numbers come from `dataset-report.json`, ")
        .append("written by the generator.\n\n");
    md.append("## Headline\n\n**").append(s.get("headline")).append("**\n\n");
    md.append("- Specs run: ")
        .append(s.get("specsRun"))
        .append(" of ")
        .append(s.get("specsRequested"))
        .append(" (")
        .append(s.get("contractTexts"))
        .append(" contract texts)")
        .append(
            Boolean.TRUE.equals(s.get("aborted"))
                ? "; **stopped early: " + s.get("abortReason") + "**"
                : "")
        .append('\n');
    md.append("- Clause pairs requested: ")
        .append(s.get("clausePairsRequested"))
        .append("; finally rejected: ")
        .append(s.get("clausePairsFinallyRejected"))
        .append(" (")
        .append(s.get("finallyRejectedPercent"))
        .append(
            " %). Rejected clauses are kept only in `clauses/clauses.jsonl`, marked rejected, and are not in the contract files.\n");
    md.append("- Setup: model `")
        .append(report.get("model"))
        .append("`, prompt `clause-gen` v")
        .append(report.get("promptVersion"))
        .append(", seed ")
        .append(report.get("seed"))
        .append(", corpus release ")
        .append(report.get("corpusRelease"))
        .append(", git `")
        .append(report.get("gitSha"))
        .append("`.\n\n");
    md.append(
        "## Balance per ClauseType\n\nAccepted clause pairs against the target (200 per substantive type, 80 for `OTHER`).\n\n");
    md.append("| ClauseType | Accepted pairs | Target | Met |\n| --- | ---: | ---: | --- |\n");
    ((Map<String, Map<String, Object>>) s.get("balancePerClauseType"))
        .forEach(
            (t, v) ->
                md.append("| ")
                    .append(t)
                    .append(" | ")
                    .append(v.get("acceptedPairs"))
                    .append(" | ")
                    .append(v.get("targetPairs"))
                    .append(" | ")
                    .append(Boolean.TRUE.equals(v.get("meetsTarget")) ? "yes" : "**no**")
                    .append(" |\n"));
    md.append("\nTypes below target: ")
        .append(
            ((List<Object>) s.get("typesBelowTarget")).isEmpty()
                ? "none"
                : s.get("typesBelowTarget"))
        .append("\n\n");
    md.append("## Rejections and regeneration\n\n");
    md.append("| Reason | Rejection events |\n| --- | ---: |\n");
    ((Map<String, Object>) s.get("rejectEventsByReason"))
        .forEach((k, v) -> md.append("| ").append(k).append(" | ").append(v).append(" |\n"));
    md.append("\nA rejected clause pair is regenerated up to ")
        .append(MAX_REGENERATIONS)
        .append(" times; clause regenerations made: ")
        .append(s.get("regenerations"))
        .append(".\n\n");
    md.append("## Dedup\n\n");
    md.append(
            "- Method: 5-word shingle Jaccard overlap against every accepted clause of the same type and language; rejected at ")
        .append(s.get("nearDuplicateThreshold"))
        .append(" or more.\n");
    md.append("- Near-duplicate rejection events: ")
        .append(s.get("nearDuplicateRejectEvents"))
        .append("; highest overlap seen with an accepted clause: ")
        .append(s.get("maxJaccardSeen"))
        .append(".\n\n");
    md.append("## Text checks\n\n");
    md.append("- Unit-leak rejection events (raw tokens such as `DAYS`): ")
        .append(s.get("unitLeakRejectEvents"))
        .append(
            "; accepted texts with any capitalised Latin word of 3+ letters (independent scan): ")
        .append(s.get("uppercaseTokenRowsInAcceptedText"))
        .append(" ")
        .append(s.get("uppercaseTokensInAcceptedText"))
        .append(".\n");
    md.append("- Number style, first attempt: ")
        .append(s.get("styleFirstAttemptCompliant"))
        .append(" of ")
        .append(s.get("styleFirstAttemptChecked"))
        .append(" clause pairs followed the requested style; accepted texts compliant: ")
        .append(s.get("styleAcceptedTextsCompliant"))
        .append(" of ")
        .append(s.get("styleAcceptedTexts"))
        .append(".\n");
    md.append("- Vague clauses: ")
        .append(s.get("vaguePairsSelfDescribedInAcceptedText"))
        .append(" of ")
        .append(s.get("vaguePairsAccepted"))
        .append(
            " accepted English texts describe themselves as unspecified or unclear; rejection events for it: ")
        .append(s.get("vagueRejectEvents"))
        .append(".\n\n");
    md.append("- Accepted Bangla clause texts that contain Latin digits (0-9): ")
        .append(s.get("banglaTextsWithLatinDigits"))
        .append(" of ")
        .append(s.get("banglaTextsAccepted"))
        .append(".\n\n");
    md.append("## Planting\n\n- Modes: ")
        .append(s.get("modes"))
        .append("\n- Value classes planted: ")
        .append(s.get("valueClassesPlanted"))
        .append("\n- Number styles requested: ")
        .append(s.get("numberStylesRequested"))
        .append("\n- Legal status of the planting rows used: ")
        .append(s.get("legalStatusOfRowsUsed"))
        .append(" (all unreviewed)\n");
    if (s.get("directionBasis") instanceof Map<?, ?> basis) {
      md.append(
              "- Direction basis of the limit rows (accepted rows and pairs; `textual`: the quote has a direction word, `interpretive`: the direction is our reading, legal review pending): ")
          .append(basis)
          .append("; planting rows: ")
          .append(s.get("plantingRowsByDirectionBasis"))
          .append(
              ". Interpretive rows are not held to the spec direction by the direction check; the Bangla and English texts must still agree. Filter on `directionBasis` in `clauses.jsonl`.\n");
    }
    md.append("\n");
    md.append("## Cost\n\n");
    md.append("- Run spend: US$")
        .append(s.get("runSpendUsd"))
        .append(" of a run cap of US$")
        .append(s.get("runCapUsd"))
        .append(" (stop at US$")
        .append(s.get("stopAtUsd"))
        .append("); dataset ledger cap US$")
        .append(s.get("datasetLedgerCapUsd"))
        .append(". The live-spend ledger was not used.\n");
    md.append("- Calls: ")
        .append(s.get("calls"))
        .append("; tokens: ")
        .append(s.get("tokensIn"))
        .append(" in, ")
        .append(s.get("tokensOut"))
        .append(" out.\n");
    md.append("- Per spec: US$")
        .append(s.get("costPerSpecUsd"))
        .append("; per contract text: US$")
        .append(s.get("costPerContractTextUsd"))
        .append(".\n\n");
    md.append(
        "| Batch | Specs done | Accepted pairs | Cumulative spend (US$) |\n| ---: | ---: | ---: | ---: |\n");
    ((List<Map<String, Object>>) report.get("batches"))
        .forEach(
            b ->
                md.append("| ")
                    .append(b.get("batch"))
                    .append(" | ")
                    .append(b.get("specsDone"))
                    .append(" | ")
                    .append(b.get("acceptedPairsSoFar"))
                    .append(" | ")
                    .append(b.get("cumulativeSpendUsd"))
                    .append(" |\n"));
    if (s.get("repairRuns") instanceof List<?> runs && !runs.isEmpty()) {
      md.append("\n## Repair and top-up\n\n");
      md.append(
          "After the first run, pair checks were added (`STRAY_STYLE_TOKEN`: a leaked instruction word such as `(WORDS)`; `NUMBER_MISMATCH`: the Bangla and English clause do not state the same numbers; `ECHO_OR_SCRIPT_MIX`: a number or short phrase echoed in brackets, a Latin word in brackets in Bangla text or Bangla letters in English text; `DIRECTION_MISMATCH`: a direction word such as at most / at least that contradicts the direction of the limit in the spec, in either language, or points opposite ways in the two texts). Each repair run scans the whole dataset, regenerates only the flagged pairs (at most twice each) and, if the dataset has fewer than 5,000 accepted pairs, adds new specifications after the existing ones.\n\n");
      int n = 0;
      for (Object o : runs) {
        Map<?, ?> r = (Map<?, ?>) o;
        n++;
        md.append("**Repair run ").append(n).append("**\n\n");
        md.append("- Accepted pairs before: ")
            .append(r.get("acceptedPairsBefore"))
            .append("; flagged: ")
            .append(r.get("pairsFlaggedOnScan"))
            .append(" ")
            .append(r.get("flaggedByReason"))
            .append("; regenerated and accepted: ")
            .append(r.get("flaggedRecovered"))
            .append("; still rejected after regeneration: ")
            .append(r.get("flaggedStillRejected"))
            .append(".\n");
        md.append("- Top-up: ")
            .append(r.get("topUpSpecs"))
            .append(" new specification(s) in ")
            .append(r.get("topUpRounds"))
            .append(" round(s) ")
            .append(r.get("topUpSpecIds"))
            .append(".\n");
        md.append("- Spend of this run: US$")
            .append(r.get("repairRunSpendUsd"))
            .append(" of a cap of US$")
            .append(r.get("repairRunCapUsd"))
            .append(" (stop at US$")
            .append(r.get("repairStopAtUsd"))
            .append(
                Boolean.TRUE.equals(r.get("aborted"))
                    ? "); **stopped early: " + r.get("abortReason") + "**"
                    : ")")
            .append("; dataset ledger at its start US$")
            .append(r.get("datasetLedgerSpentAtRepairStartUsd"))
            .append(", at its end US$")
            .append(r.get("datasetLedgerSpentAtEndUsd"))
            .append(
                " (the ledger also holds the pilots and any run that stopped before writing its report).\n\n");
      }
      md.append(
          "The run spend in the cost section is the total of the first run and all repair runs.\n");
    }
    md.append("\n## Limitations\n\n");
    md.append(
        "- Synthetic, model-written text; the English is a model translation made in the same call.\n");
    md.append(
        "- Gold risk labels are by construction. Legal links are unreviewed and some planted values may be lawful under other provisions (see `planting-table.yaml`).\n");
    md.append(
        "- Latin digits appear inside some Bangla clauses (counted above); this is left as generated.\n");
    md.append(
        "- A reversed meaning between the Bangla and the English clause (for example \"at most\" against \"at least\") is not checked automatically; the number checks compare numbers only, and leave out the number 1.\n");
    md.append(
        "- No human spot-check has been done (ADR-0029 decision 10); the checks above are automatic.\n");
    md.append(
        "- Wording comes from one model; near-duplicate rejection limits repetition but does not prove diversity.\n");
    return md.toString();
  }

  static void deleteTree(Path dir) throws IOException {
    if (!Files.exists(dir)) {
      return;
    }
    try (Stream<Path> walk = Files.walk(dir)) {
      for (Path p : walk.sorted(Comparator.reverseOrder()).toList()) {
        Files.delete(p);
      }
    }
  }

  // ---------------------------------------------------------------- planting table, corpus and
  // helpers

  @SuppressWarnings("unchecked")
  static List<ClauseDatasetSpecs.Row> loadRows(Path file) throws Exception {
    Map<String, Object> root =
        new Yaml(new SafeConstructor(new LoaderOptions()))
            .load(Files.readString(file, StandardCharsets.UTF_8));
    List<ClauseDatasetSpecs.Row> rows = new ArrayList<>();
    for (Object o : (List<Object>) root.get("rows")) {
      Map<String, Object> m = (Map<String, Object>) o;
      rows.add(
          new ClauseDatasetSpecs.Row(
              (String) m.get("id"),
              (String) m.get("clauseType"),
              (String) m.get("parameter"),
              ((Number) m.get("value")).doubleValue(),
              (String) m.get("unit"),
              (String) m.get("limitKind"),
              (String) m.get("sectionKey"),
              (String) m.get("quote"),
              (String) m.get("sourceUrl"),
              (String) m.get("legalStatus"),
              (String) m.get("caveat"),
              requireBasis(m)));
    }
    return rows;
  }

  private static String requireBasis(Map<String, Object> row) {
    Object basis = row.get("directionBasis");
    if (!"textual".equals(basis) && !"interpretive".equals(basis)) {
      throw new IllegalStateException(
          "planting row " + row.get("id") + ": directionBasis must be textual or interpretive");
    }
    return (String) basis;
  }

  /**
   * Fails fast if a quote is not in its current section (R-10); returns the corpus release label.
   */
  static String verifyAgainstCorpus(List<ClauseDatasetSpecs.Row> rows) throws Exception {
    String url = env("DB_URL", "jdbc:postgresql://localhost:5432/shromikai");
    try (Connection db =
        DriverManager.getConnection(
            url, env("DB_USER", "shromikai"), env("DB_PASSWORD", "shromikai"))) {
      for (ClauseDatasetSpecs.Row row : rows) {
        try (PreparedStatement st =
            db.prepareStatement(
                "select case when a.authoritative_lang = 'bn' then s.text_bn else s.text_en end"
                    + " from law_section s join law_act a on a.id = s.act_id"
                    + " where s.section_key = ? and s.is_current")) {
          st.setString(1, row.sectionKey());
          try (ResultSet rs = st.executeQuery()) {
            if (!rs.next() || QuoteMatcher.similarity(row.quote(), rs.getString(1)) < 1.0) {
              throw new IllegalStateException(
                  "planting row " + row.id() + ": quote not found in " + row.sectionKey());
            }
          }
        }
      }
      try (var st = db.createStatement();
          ResultSet rs = st.executeQuery("select * from corpus_release order by id desc limit 1")) {
        return rs.next() ? rs.getString(2) : "unknown";
      }
    }
  }

  static void writeManifest(Path ds) throws Exception {
    StringBuilder lines = new StringBuilder();
    try (Stream<Path> walk = Files.walk(ds)) {
      for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
        String relative = ds.relativize(file).toString().replace('\\', '/');
        if (!relative.equals("MANIFEST.sha256") && !relative.endsWith(".DS_Store")) {
          lines.append(sha256(Files.readAllBytes(file))).append("  ").append(relative).append('\n');
        }
      }
    }
    Files.writeString(ds.resolve("MANIFEST.sha256"), lines.toString(), StandardCharsets.UTF_8);
  }

  @SuppressWarnings("unchecked")
  static PricingProperties pricing(Path repo) throws Exception {
    String text =
        Files.readString(
            repo.resolve("backend/src/main/resources/application.yml"), StandardCharsets.UTF_8);
    for (Object doc : new Yaml(new SafeConstructor(new LoaderOptions())).loadAll(text)) {
      if (doc instanceof Map<?, ?> m
          && m.get("shromikai") instanceof Map<?, ?> s
          && s.get("pricing") instanceof Map<?, ?> p
          && p.get(MODEL) instanceof Map<?, ?> price) {
        Map<String, Object> pr = (Map<String, Object>) price;
        return new PricingProperties(
            Map.of(
                MODEL,
                new PricingProperties.Price(
                    ((Number) pr.get("input")).doubleValue(),
                    ((Number) pr.get("output")).doubleValue(),
                    ((Number) pr.get("cache-write-5m")).doubleValue(),
                    ((Number) pr.get("cache-write-1h")).doubleValue(),
                    ((Number) pr.get("cache-read")).doubleValue(),
                    null)));
      }
    }
    throw new IllegalStateException("no price for " + MODEL + " in application.yml");
  }

  @SuppressWarnings("unchecked")
  static Set<String> canaries(Path repo) throws Exception {
    Map<String, Object> root =
        new Yaml(new SafeConstructor(new LoaderOptions()))
            .load(
                Files.readString(
                    repo.resolve("backend/src/test/resources/fixtures/canaries.yml"),
                    StandardCharsets.UTF_8));
    Set<String> values = new HashSet<>();
    ((Map<String, Object>) root.get("values"))
        .values()
        .forEach(g -> ((List<Object>) g).forEach(v -> values.add(String.valueOf(v))));
    return values;
  }

  static String dumpYaml(Map<String, Object> map) {
    DumperOptions o = new DumperOptions();
    o.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
    o.setAllowUnicode(true);
    o.setWidth(1000);
    return new Yaml(o).dump(map);
  }

  static String between(String text, String open, String close) {
    int a = text.indexOf(open) + open.length();
    int b = text.lastIndexOf(close);
    return text.substring(a, b);
  }

  static String git(Path repo, String... args) throws Exception {
    List<String> cmd = new ArrayList<>(List.of("git"));
    cmd.addAll(List.of(args));
    Process p = new ProcessBuilder(cmd).directory(repo.toFile()).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    p.waitFor();
    return out;
  }

  static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  static String env(String name, String fallback) {
    String v = LiveEnv.get(name);
    return v == null || v.isBlank() ? fallback : v;
  }
}
