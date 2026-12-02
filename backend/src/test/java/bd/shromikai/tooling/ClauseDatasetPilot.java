package bd.shromikai.tooling;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.CostCalculator;
import bd.shromikai.shared.ai.EgressBlockedException;
import bd.shromikai.shared.ai.EgressGuard;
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
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.time.Duration;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Stream;
import org.yaml.snakeyaml.DumperOptions;
import org.yaml.snakeyaml.LoaderOptions;
import org.yaml.snakeyaml.Yaml;
import org.yaml.snakeyaml.constructor.SafeConstructor;

/**
 * The capped pilot of the synthetic clause dataset (ADR-0029): {@code ./gradlew datasetPilot
 * -PliveOk=dataset}. Development-time tooling, not product code. It builds contract specs without a
 * model ({@link ClauseDatasetSpecs}) from {@code planting-table.yaml} (every quote is checked
 * against the corpus first and the run stops on a miss, R-10), makes cloud calls (the Bangla
 * clauses and their English translations in one answer, so one spec is two contract texts), checks
 * every clause ({@link ClauseDatasetChecks}) and regenerates a rejected clause up to twice. Spend
 * is held by a {@link LiveSpendLedger} of its own ({@code .live-spend/dataset-ledger.json}, total
 * cap US$1.50, purpose prefix {@code dataset:}); the live-spend ledger and its cap are not touched.
 * A run has its own hard cap and aborts at 80 % of it. The model is called through the adapter and
 * {@link CappedChatPort} with a local schema check and no repair attempt (ADR-0029 decision 7).
 */
public final class ClauseDatasetPilot {

  static final long DATASET_LEDGER_CAP_MICROS = 1_500_000;
  static final String PREFIX = "dataset:";
  static final String MODEL = "claude-haiku-5-5";
  static final int PROMPT_VERSION = 2;
  static final long SEED = 20261202L;
  static final double NEAR_DUPLICATE = 0.8;
  static final int MAX_REGENERATIONS = 2;
  static final long FULL_RUN_TARGET_DISTINCT_CLAUSES = 5000;
  static final double REGENERATION_ALLOWANCE = 1.15;

  private static final ObjectMapper JSON =
      new ObjectMapper().findAndRegisterModules().enable(SerializationFeature.INDENT_OUTPUT);
  private static final ObjectMapper COMPACT = new ObjectMapper().findAndRegisterModules();

  private ClauseDatasetPilot() {}

  /** One clause of one spec, as it ends the run. */
  private static final class ClauseState {
    final Map<String, Object> spec;
    String bn = "";
    String en = "";
    String reason = "NOT_TRIED";
    boolean accepted;
    int attempts;

    ClauseState(Map<String, Object> spec) {
      this.spec = spec;
    }
  }

  public static void main(String[] args) throws Exception {
    Path repo = Path.of(args[0]).toAbsolutePath().normalize();
    int specCount = Integer.parseInt(args[1]);
    long runCapMicros = Math.round(Double.parseDouble(args[2]) * 1_000_000);
    long abortMicros = Math.round(runCapMicros * 0.8);
    Path ds = repo.resolve("eval/datasets/synthetic-clauses-v1");

    List<ClauseDatasetSpecs.Row> rows = loadRows(ds.resolve("planting-table.yaml"));
    String corpusRelease = verifyAgainstCorpus(rows);
    System.out.println(
        "planting table: "
            + rows.size()
            + " rows, every quote found in the corpus ("
            + corpusRelease
            + ")");

    List<Map<String, Object>> specs = ClauseDatasetSpecs.build(rows, specCount, SEED);
    Files.createDirectories(ds.resolve("specs"));
    Map<String, String> specSha = new LinkedHashMap<>();
    for (Map<String, Object> spec : specs) {
      String id = (String) spec.get("id");
      Path file = ds.resolve("specs").resolve(id + ".spec.yaml");
      Files.writeString(file, dumpYaml(spec), StandardCharsets.UTF_8);
      specSha.put(id, sha256(Files.readAllBytes(file)));
    }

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
    int ledgerStart = ledger.entryCount();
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
    int maxCalls = specCount * (1 + MAX_REGENERATIONS);
    CappedChatPort port =
        new CappedChatPort(
            adapter,
            ledger,
            cost,
            PREFIX + "pilot",
            maxCalls,
            Map.of("clause-gen", maxCalls),
            PREFIX,
            spentAtStart + runCapMicros,
            new AtomicBoolean());
    System.out.println(
        "dataset ledger: US$"
            + spentAtStart / 1e6
            + " of US$"
            + ledger.capMicros() / 1e6
            + "; this run's cap US$"
            + runCapMicros / 1e6
            + ", abort at US$"
            + abortMicros / 1e6);

    String gitSha = git(repo, "rev-parse", "--short", "HEAD");
    Set<String> canaries = canaries(repo);
    ClauseDatasetChecks.NearDuplicatePool pool =
        new ClauseDatasetChecks.NearDuplicatePool(NEAR_DUPLICATE);

    List<Map<String, Object>> contractReports = new ArrayList<>();
    List<Map<String, Object>> clauseRows = new ArrayList<>();
    Map<String, Integer> rejectEvents = new LinkedHashMap<>();
    int regenerations = 0;
    boolean aborted = false;
    String abortReason = null;

    for (Map<String, Object> spec : specs) {
      String specId = (String) spec.get("id");
      @SuppressWarnings("unchecked")
      List<Map<String, Object>> clauses = (List<Map<String, Object>>) spec.get("clauses");
      Map<String, ClauseState> state = new LinkedHashMap<>();
      clauses.forEach(c -> state.put((String) c.get("id"), new ClauseState(c)));
      List<String> pending = new ArrayList<>(state.keySet());
      int callsForSpec = 0;
      int specLedgerStart = ledger.entryCount();
      List<String> schemaErrors = new ArrayList<>();

      for (int attempt = 0; attempt <= MAX_REGENERATIONS && !pending.isEmpty(); attempt++) {
        if (spentSince(ledger, ledgerStart) >= abortMicros) {
          aborted = true;
          abortReason = "80 % of this run's cap reached at " + specId + " attempt " + attempt;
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
          if (attempt > 0) {
            visible.put("retry", "rejected: " + state.get(id).reason);
          }
          viewClauses.add(COMPACT.valueToTree(visible));
        }
        ChatRequest request =
            new ChatRequest(
                "clause-gen",
                PROMPT_VERSION,
                ModelRole.FAST,
                MODEL,
                system,
                SensitiveText.of(
                    userTemplate.replace("{{spec}}", COMPACT.writeValueAsString(view))),
                schema,
                7000,
                Duration.ofSeconds(180),
                null,
                null);
        ChatResponse response;
        try {
          response = port.call(request);
        } catch (RuntimeException e) {
          aborted = true;
          abortReason = specId + " attempt " + attempt + ": " + e.getClass().getSimpleName();
          System.out.println("STOPPED at " + abortReason);
          break;
        }
        callsForSpec++;
        List<String> errors = JsonSchemas.validate(schema, response.output());
        schemaErrors.addAll(errors);
        Map<String, JsonNode> byId = new LinkedHashMap<>();
        response.output().path("clauses").forEach(n -> byId.put(n.path("id").asText(), n));
        List<String> stillPending = new ArrayList<>();
        for (String id : pending) {
          ClauseState cs = state.get(id);
          cs.attempts++;
          if (attempt > 0) {
            regenerations++;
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
          String reason =
              errors.isEmpty() ? evaluate(cs, bn, en, pool, canaries) : "SCHEMA_INVALID";
          if (reason == null) {
            cs.accepted = true;
            cs.reason = "ACCEPTED";
          } else {
            cs.reason = reason;
            rejectEvents.merge(reason, 1, Integer::sum);
            stillPending.add(id);
          }
        }
        pending = stillPending;
      }

      long callCost = 0;
      long tin = 0;
      long tout = 0;
      for (LiveSpendLedger.Entry entry : ledger.entriesFrom(specLedgerStart)) {
        callCost += entry.costMicros();
        tin += entry.tokensIn();
        tout += entry.tokensOut();
      }
      StringBuilder bnDoc =
          new StringBuilder("# চাকরির চুক্তি (কাল্পনিক নমুনা: গবেষণার জন্য তৈরি, বাস্তব নয়)\n\n");
      StringBuilder enDoc =
          new StringBuilder("# Employment contract (invented sample for research; not real)\n\n");
      int label = 0;
      int acceptedClauses = 0;
      for (ClauseState cs : state.values()) {
        label++;
        bnDoc
            .append("## ধারা ")
            .append(banglaDigits(label))
            .append("\n\n")
            .append(cs.bn.isBlank() ? "(missing)" : cs.bn)
            .append("\n\n");
        enDoc
            .append("## Clause ")
            .append(label)
            .append("\n\n")
            .append(cs.en.isBlank() ? "(missing)" : cs.en)
            .append("\n\n");
        acceptedClauses += cs.accepted ? 1 : 0;
        for (String lang : List.of("bn", "en")) {
          Map<String, Object> clause = cs.spec;
          Map<String, Object> row = new LinkedHashMap<>();
          row.put("clauseId", specId + "-" + lang + "-" + clause.get("id"));
          row.put("contractId", specId + "-" + lang);
          row.put("pairId", specId);
          row.put("language", lang);
          row.put("label", label);
          row.put("clauseType", clause.get("clauseType"));
          row.put("status", cs.accepted ? "ACCEPTED" : "REJECTED_" + cs.reason);
          row.put("attempts", cs.attempts);
          row.put("mode", clause.get("mode"));
          row.put("valueClass", clause.get("valueClass"));
          row.put("numberStyle", clause.get("numberStyle"));
          row.put("gold", clause.get("gold"));
          row.put("facts", clause.get("facts"));
          row.put("text", lang.equals("bn") ? cs.bn : cs.en);
          clauseRows.add(row);
        }
      }
      Map<String, Object> report = new LinkedHashMap<>();
      report.put("specId", specId);
      report.put("calls", callsForSpec);
      report.put("tokensIn", tin);
      report.put("tokensOut", tout);
      report.put("costMicros", callCost);
      report.put("clausesRequested", clauses.size());
      report.put("clausesAccepted", acceptedClauses);
      report.put("schemaErrors", schemaErrors);
      contractReports.add(report);
      writeContract(
          ds,
          specId,
          "bn",
          bnDoc.toString(),
          specSha.get(specId),
          corpusRelease,
          gitSha,
          spec,
          callCost,
          tin,
          tout);
      writeContract(
          ds,
          specId,
          "en",
          enDoc.toString(),
          specSha.get(specId),
          corpusRelease,
          gitSha,
          spec,
          callCost,
          tin,
          tout);
      System.out.println(
          specId
              + ": "
              + acceptedClauses
              + "/"
              + clauses.size()
              + " accepted, "
              + callsForSpec
              + " call(s), US$"
              + callCost / 1e6
              + ", run spend US$"
              + spentSince(ledger, ledgerStart) / 1e6);
      if (aborted) {
        break;
      }
    }

    Path clausesFile = Files.createDirectories(ds.resolve("clauses")).resolve("clauses.jsonl");
    StringBuilder jsonl = new StringBuilder();
    for (Map<String, Object> row : clauseRows) {
      jsonl.append(COMPACT.writeValueAsString(row)).append('\n');
    }
    Files.writeString(clausesFile, jsonl.toString(), StandardCharsets.UTF_8);

    Map<String, Object> report =
        report(
            contractReports,
            clauseRows,
            rejectEvents,
            regenerations,
            pool.maxSeen(),
            aborted,
            abortReason,
            ledger,
            ledgerStart,
            runCapMicros,
            abortMicros,
            corpusRelease,
            gitSha);
    Files.createDirectories(ds.resolve("reports"));
    Files.writeString(
        ds.resolve("reports/dataset-report.json"),
        JSON.writeValueAsString(report) + "\n",
        StandardCharsets.UTF_8);
    writeManifest(ds);
    System.out.println(JSON.writeValueAsString(report.get("summary")));
  }

  /** The reason a clause pair is rejected, or null when it is accepted (and added to the pool). */
  private static String evaluate(
      ClauseState cs,
      String bn,
      String en,
      ClauseDatasetChecks.NearDuplicatePool pool,
      Set<String> canaries) {
    if (bn.isBlank() || en.isBlank() || bn.equals("UNWRITABLE") || en.equals("UNWRITABLE")) {
      return bn.equals("UNWRITABLE") || en.equals("UNWRITABLE") ? "UNWRITABLE" : "MISSING";
    }
    @SuppressWarnings("unchecked")
    List<Map<String, Object>> facts = (List<Map<String, Object>>) cs.spec.get("facts");
    List<Number> values = facts.stream().map(f -> (Number) f.get("value")).toList();
    if (!ClauseDatasetChecks.factsPresent(bn, values)) {
      return "FACT_MISSING_BN";
    }
    if (!ClauseDatasetChecks.factsPresent(en, values)) {
      return "FACT_MISSING_EN";
    }
    if (!ClauseDatasetChecks.isPlainModernBangla(bn)) {
      return "OLD_BANGLA";
    }
    for (String text : List.of(bn, en)) {
      if (LogRedactor.piiMatches(text).stream().anyMatch(m -> !canaries.contains(m))) {
        return "PII_LIKE";
      }
    }
    String type = (String) cs.spec.get("clauseType");
    if (pool.worst(type + "|bn", bn) >= NEAR_DUPLICATE) {
      return "NEAR_DUPLICATE_BN";
    }
    if (pool.worst(type + "|en", en) >= NEAR_DUPLICATE) {
      return "NEAR_DUPLICATE_EN";
    }
    pool.accept(type + "|bn", bn);
    pool.accept(type + "|en", en);
    return null;
  }

  // ---------------------------------------------------------------- planting table and corpus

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
              (String) m.get("caveat")));
    }
    return rows;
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

  // ---------------------------------------------------------------- output

  private static void writeContract(
      Path ds,
      String specId,
      String lang,
      String text,
      String specSha,
      String corpusRelease,
      String gitSha,
      Map<String, Object> spec,
      long cost,
      long tin,
      long tout)
      throws Exception {
    Path dir = Files.createDirectories(ds.resolve("contracts").resolve(lang));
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
    meta.put("specSha256", specSha);
    meta.put("generator", MODEL);
    meta.put("promptId", "clause-gen");
    meta.put("promptVersion", PROMPT_VERSION);
    meta.put("seed", SEED);
    meta.put("corpusRelease", corpusRelease);
    meta.put("gitSha", gitSha);
    meta.put("generatedAt", LocalDate.now().toString());
    meta.put("legallyReviewed", false);
    meta.put("legalLinks", "unreviewed");
    meta.put("pilot", true);
    meta.put("sector", spec.get("sector"));
    meta.put("register", spec.get("register"));
    meta.put(
        "translation",
        lang.equals("en")
            ? "model translation of the Bangla clause, same call"
            : "model-written from the spec");
    meta.put("specCostMicrosUsd", cost);
    meta.put("specTokensIn", tin);
    meta.put("specTokensOut", tout);
    Files.writeString(dir.resolve(id + ".meta.yml"), dumpYaml(meta), StandardCharsets.UTF_8);
  }

  private static Map<String, Object> report(
      List<Map<String, Object>> contracts,
      List<Map<String, Object>> rows,
      Map<String, Integer> rejectEvents,
      int regenerations,
      double maxJaccard,
      boolean aborted,
      String abortReason,
      LiveSpendLedger ledger,
      int ledgerStart,
      long runCap,
      long abortAt,
      String corpusRelease,
      String gitSha) {
    long cost = spentSince(ledger, ledgerStart);
    long tin = 0;
    long tout = 0;
    for (LiveSpendLedger.Entry e : ledger.entriesFrom(ledgerStart)) {
      tin += e.tokensIn();
      tout += e.tokensOut();
    }
    long acceptedTexts = rows.stream().filter(r -> "ACCEPTED".equals(r.get("status"))).count();
    long pairs = acceptedTexts / 2;
    long finalRejected =
        rows.stream()
            .filter(r -> !"ACCEPTED".equals(r.get("status")) && "bn".equals(r.get("language")))
            .count();
    int done = contracts.size();
    double perSpec = done == 0 ? 0 : (double) cost / done;
    double pairsPerSpec = done == 0 ? 0 : (double) pairs / done;
    double specsNeeded =
        pairsPerSpec == 0 ? 0 : Math.ceil(FULL_RUN_TARGET_DISTINCT_CLAUSES / pairsPerSpec);
    Map<String, Integer> valueClasses = new LinkedHashMap<>();
    Map<String, Integer> styles = new LinkedHashMap<>();
    Map<String, Integer> legal = new LinkedHashMap<>();
    Map<String, Integer> types = new LinkedHashMap<>();
    for (Map<String, Object> r : rows) {
      if (!"bn".equals(r.get("language"))) {
        continue;
      }
      if (r.get("valueClass") != null) {
        valueClasses.merge(String.valueOf(r.get("valueClass")), 1, Integer::sum);
        styles.merge(String.valueOf(r.get("numberStyle")), 1, Integer::sum);
      }
      @SuppressWarnings("unchecked")
      Map<String, Object> gold = (Map<String, Object>) r.get("gold");
      if (gold.get("legalStatus") != null) {
        legal.merge(String.valueOf(gold.get("legalStatus")), 1, Integer::sum);
      }
      if ("ACCEPTED".equals(r.get("status"))) {
        types.merge(String.valueOf(r.get("clauseType")), 1, Integer::sum);
      }
    }
    Map<String, Object> summary = new LinkedHashMap<>();
    summary.put("specsRun", done);
    summary.put("contractTexts", done * 2);
    summary.put("aborted", aborted);
    summary.put("abortReason", abortReason);
    summary.put("headline", acceptedTexts + " clause texts (" + pairs + " translation pairs)");
    summary.put("clausePairsRequested", rows.size() / 2);
    summary.put("clausePairsFinallyRejected", finalRejected);
    summary.put("rejectEventsByReason", rejectEvents);
    summary.put("regenerations", regenerations);
    summary.put("maxJaccardSeen", Math.round(maxJaccard * 1000) / 1000.0);
    summary.put("legalLinksReviewed", false);
    summary.put("legalStatusOfRowsUsed", legal);
    summary.put("valueClassesPlanted", valueClasses);
    summary.put("numberStyles", styles);
    summary.put("acceptedPairsByClauseType", types);
    summary.put("runSpendUsd", cost / 1e6);
    summary.put("runCapUsd", runCap / 1e6);
    summary.put("abortAtUsd", abortAt / 1e6);
    summary.put("datasetLedgerCapUsd", DATASET_LEDGER_CAP_MICROS / 1e6);
    summary.put("tokensIn", tin);
    summary.put("tokensOut", tout);
    summary.put("costPerSpecUsd", perSpec / 1e6);
    summary.put("costPerContractTextUsd", perSpec / 2e6);
    summary.put("acceptedPairsPerSpec", pairsPerSpec);
    summary.put("fullRunSpecsNeededForFiveThousandDistinctClauses", specsNeeded);
    summary.put("projectedFullRunUsdMeasured", specsNeeded * perSpec / 1e6);
    summary.put(
        "projectedFullRunUsdWith15PercentAllowance",
        specsNeeded * perSpec * REGENERATION_ALLOWANCE / 1e6);
    Map<String, Object> report = new LinkedHashMap<>();
    report.put("kind", "pilot");
    report.put("synthetic", true);
    report.put(
        "legalLinksNote",
        "Legal links (section keys, limits, planted conflicts) are unreviewed: no person has checked them as law.");
    report.put("gitSha", gitSha);
    report.put("corpusRelease", corpusRelease);
    report.put("model", MODEL);
    report.put("promptId", "clause-gen");
    report.put("promptVersion", PROMPT_VERSION);
    report.put("summary", summary);
    report.put("contracts", contracts);
    return report;
  }

  private static void writeManifest(Path ds) throws Exception {
    StringBuilder lines = new StringBuilder();
    try (Stream<Path> walk = Files.walk(ds)) {
      for (Path file : walk.filter(Files::isRegularFile).sorted().toList()) {
        String relative = ds.relativize(file).toString().replace('\\', '/');
        if (!relative.equals("MANIFEST.sha256")) {
          lines.append(sha256(Files.readAllBytes(file))).append("  ").append(relative).append('\n');
        }
      }
    }
    Files.writeString(ds.resolve("MANIFEST.sha256"), lines.toString(), StandardCharsets.UTF_8);
  }

  // ---------------------------------------------------------------- small helpers

  private static long spentSince(LiveSpendLedger ledger, int start) {
    long sum = 0;
    for (LiveSpendLedger.Entry e : ledger.entriesFrom(start)) {
      sum += e.costMicros();
    }
    return sum;
  }

  private static String banglaDigits(int n) {
    StringBuilder out = new StringBuilder();
    for (char c : String.valueOf(n).toCharArray()) {
      out.append((char) ('০' + (c - '0')));
    }
    return out.toString();
  }

  @SuppressWarnings("unchecked")
  private static PricingProperties pricing(Path repo) throws Exception {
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
  private static Set<String> canaries(Path repo) throws Exception {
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

  private static String dumpYaml(Map<String, Object> map) {
    DumperOptions o = new DumperOptions();
    o.setDefaultFlowStyle(DumperOptions.FlowStyle.BLOCK);
    o.setAllowUnicode(true);
    o.setWidth(1000);
    return new Yaml(o).dump(map);
  }

  private static String between(String text, String open, String close) {
    int a = text.indexOf(open) + open.length();
    int b = text.lastIndexOf(close);
    return text.substring(a, b);
  }

  private static String git(Path repo, String... args) throws Exception {
    List<String> cmd = new ArrayList<>(List.of("git"));
    cmd.addAll(List.of(args));
    Process p = new ProcessBuilder(cmd).directory(repo.toFile()).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    p.waitFor();
    return out;
  }

  private static String sha256(byte[] bytes) throws Exception {
    return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
  }

  private static String env(String name, String fallback) {
    String v = LiveEnv.get(name);
    return v == null || v.isBlank() ? fallback : v;
  }
}
