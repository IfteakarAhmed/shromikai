package bd.shromikai.eval;

import bd.shromikai.eval.PiiBenchMetrics.Contract;
import bd.shromikai.eval.PiiBenchMetrics.Gold;
import bd.shromikai.ingest.IntakeProperties;
import bd.shromikai.ingest.IntakeService;
import bd.shromikai.privacy.InjectionDetector;
import bd.shromikai.privacy.LocalEntities;
import bd.shromikai.privacy.LocalEntityExtractor;
import bd.shromikai.privacy.PiiDetector;
import bd.shromikai.privacy.PlaceholderMap;
import bd.shromikai.privacy.PrivacyShield;
import bd.shromikai.privacy.RedactedParagraph;
import bd.shromikai.privacy.Redactor;
import bd.shromikai.privacy.RoleWordAllowlist;
import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.ModelGateway;
import bd.shromikai.shared.ai.PromptRegistry;
import bd.shromikai.shared.ai.PromptRenderer;
import bd.shromikai.shared.ai.ollama.LocalModelWarmup;
import bd.shromikai.shared.ai.ollama.OllamaChatAdapter;
import bd.shromikai.shared.ai.ollama.OllamaEmbeddingAdapter;
import bd.shromikai.shared.ai.ollama.OllamaKeepAlive;
import bd.shromikai.shared.config.ShromikaiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.fasterxml.jackson.dataformat.yaml.YAMLMapper;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;

/**
 * Local PII model benchmark, one configuration per run (R-03, R-07): the real {@link
 * LocalEntityExtractor}, {@link Redactor} and {@code pii-extract} prompt against an Ollama server,
 * the model overridden for the run only. No cloud port exists in this process, so nothing can leave
 * the machine. Arguments: {@code key=value} pairs: {@code model}, {@code label}, {@code ollama}
 * (URL), {@code serverParallel} (what the server was started with, recorded), {@code
 * clientParallel} (chunks in flight), {@code passes}, {@code container} (Docker container, for
 * memory), {@code out} (result JSON), {@code root} (repository root).
 *
 * <p>Method: one warm-up call (the first chunk of the first contract), then {@code passes} passes
 * over the five contracts in the same order. Time is the wall clock of {@code PrivacyShield.redact}
 * for one contract (extraction plus redaction). Memory is read from the container's cgroup: the
 * kernel's peak since the container started (it includes the model load and page cache) and the
 * highest anonymous memory seen by a 250 ms sampler.
 */
public final class PiiBenchmark {

  static final List<String> IDS =
      List.of("syn-bn-01", "syn-bn-02", "syn-bn-03", "syn-en-01", "syn-en-02");
  private static final ObjectMapper JSON = new ObjectMapper();
  private static final org.slf4j.Logger LOG = org.slf4j.LoggerFactory.getLogger(PiiBenchmark.class);

  private PiiBenchmark() {}

  public static void main(String[] argv) throws Exception {
    java.util.Map<String, String> args = new java.util.HashMap<>();
    for (String a : argv) {
      int i = a.indexOf('=');
      args.put(a.substring(0, i), a.substring(i + 1));
    }
    List<String> ids =
        args.containsKey("contracts") ? List.of(args.get("contracts").split(",")) : IDS;
    String model = args.get("model");
    String label = args.get("label");
    String url = args.getOrDefault("ollama", "http://localhost:11434");
    int clientParallel = Integer.parseInt(args.getOrDefault("clientParallel", "1"));
    int passes = Integer.parseInt(args.getOrDefault("passes", "3"));
    String container = args.getOrDefault("container", "");
    Path root = Path.of(args.getOrDefault("root", ".."));
    Path out = Path.of(args.get("out"));

    CopyOnWriteArrayList<JsonNode> captured = new CopyOnWriteArrayList<>();
    CopyOnWriteArrayList<String> failures = new CopyOnWriteArrayList<>();
    CopyOnWriteArrayList<long[]> callLog = new CopyOnWriteArrayList<>();
    ModelGateway gateway = gateway(model, url, captured, failures, callLog);
    RoleWordAllowlist roleWords = RoleWordAllowlist.bundled();
    PrivacyShield shield =
        new PrivacyShield(
            new LocalEntityExtractor(gateway, roleWords, clientParallel),
            new Redactor(new PiiDetector(), roleWords),
            new InjectionDetector());
    IntakeService intake = new IntakeService(IntakeProperties.defaults(), image -> null);

    List<String> texts = new ArrayList<>();
    List<List<String>> paragraphs = new ArrayList<>();
    List<List<Gold>> golds = new ArrayList<>();
    for (String id : ids) {
      Path dir = root.resolve("eval/contracts/synthetic");
      String text = Files.readString(dir.resolve(id + ".md"), StandardCharsets.UTF_8);
      texts.add(text);
      paragraphs.add(
          intake.fromText(text).paragraphs().stream().map(p -> p.text().reveal()).toList());
      List<Gold> g = new ArrayList<>();
      YAMLMapper.builder()
          .build()
          .readTree(dir.resolve(id + ".entities.yaml").toFile())
          .path("entities")
          .forEach(e -> g.add(new Gold(e.path("type").asText(), e.path("value").asText())));
      golds.add(g);
    }

    MemorySampler memory = container.isBlank() ? null : MemorySampler.start(container);
    double loadBefore = loadAvg();

    // Warm-up through the real production class (ADR-0034): one tiny pii-extract request and one
    // bge-m3 request, retried as the application would. Not timed as a contract, not scored.
    LocalModelWarmup warmup =
        new LocalModelWarmup(
            gateway, OllamaEmbeddingAdapter.forServer(url, "bge-m3", OllamaKeepAlive.FOREVER));
    long warmStart = System.nanoTime();
    warmup.run();
    long warmMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - warmStart);
    int warmAttempts = warmup.attempts();
    boolean warmReady = warmup.isReady();
    callLog.clear();
    captured.clear();

    ObjectNode result = JSON.createObjectNode();
    result.put("label", label);
    result.put("model", model);
    result.put("ollama", url);
    result.put("serverParallel", args.getOrDefault("serverParallel", "unknown"));
    result.put("clientParallel", clientParallel);
    result.put("passes", passes);
    result.put("startedAt", Instant.now().toString());
    result.put("warmUpMs", warmMs);
    result.put("warmUpAttempts", warmAttempts);
    result.put("warmUpReady", warmReady);
    result.put("localPiiTimeoutSeconds", models("unused").localPiiTimeout().toSeconds());
    result.put("keepAlive", OllamaKeepAlive.FOREVER);
    result.put("loadAverageBefore", loadBefore);
    result.put("cpus", Runtime.getRuntime().availableProcessors());
    ArrayNode contractsNode = result.putArray("contracts");
    for (int c = 0; c < ids.size(); c++) {
      ObjectNode cn = contractsNode.addObject();
      cn.put("id", ids.get(c));
      cn.put("chunks", LocalEntityExtractor.chunks(String.join("\n\n", paragraphs.get(c))).size());
      cn.putArray("ms");
      cn.putArray("failedMs");
      cn.putArray("failureKinds");
      cn.putArray("calls");
      cn.putArray("answers");
      cn.putArray("redacted");
      cn.put("failed", 0);
    }
    for (int pass = 0; pass < passes; pass++) {
      for (int c = 0; c < ids.size(); c++) {
        ObjectNode cn = (ObjectNode) contractsNode.get(c);
        captured.clear();
        failures.clear();
        callLog.clear();
        PlaceholderMap map = new PlaceholderMap("bench-" + ids.get(c));
        long t0 = System.nanoTime();
        String redacted = null;
        try {
          List<RedactedParagraph> r = shield.redact(paragraphs.get(c), map);
          redacted = String.join("\n", r.stream().map(p -> p.text().reveal()).toList());
        } catch (RuntimeException e) {
          cn.put("failed", cn.path("failed").asInt() + 1);
          cn.put("failure", e.getClass().getSimpleName());
        }
        long ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        map.clear();
        ((ArrayNode) cn.get(redacted == null ? "failedMs" : "ms")).add(ms);
        ArrayNode calls = ((ArrayNode) cn.get("calls")).addArray();
        callLog.forEach(
            rec -> calls.addObject().put("chars", rec[0]).put("ms", rec[1]).put("ok", rec[2] == 1));
        if (redacted == null) {
          ((ArrayNode) cn.get("failureKinds"))
              .add(String.join(" | ", new java.util.TreeSet<>(failures)));
        }
        ArrayNode answers = ((ArrayNode) cn.get("answers")).addArray();
        captured.forEach(answers::add);
        ((ArrayNode) cn.get("redacted"))
            .add(redacted == null ? JSON.nullNode() : JSON.valueToTree(redacted));
        LOG.info(
            String.format(Locale.ROOT, "%s pass %d %s %d ms", label, pass + 1, ids.get(c), ms));
      }
    }
    if (memory != null) {
      result.set("memory", memory.stop());
    }
    result.put("finishedAt", Instant.now().toString());
    Files.createDirectories(out.getParent());
    Files.writeString(out, JSON.writerWithDefaultPrettyPrinter().writeValueAsString(result));
    LOG.info("wrote {}", out);
  }

  private static double loadAvg() {
    return java.lang.management.ManagementFactory.getOperatingSystemMXBean().getSystemLoadAverage();
  }

  /** Reconstructs the raw entity lists of one contract from its recorded chunk answers. */
  static LocalEntities rawEntities(JsonNode answers) {
    LocalEntities all = LocalEntities.NONE;
    for (JsonNode out : answers) {
      if ("OK".equals(out.path("status").asText())) {
        all =
            all.merge(
                new LocalEntities(
                    strings(out, "persons"),
                    strings(out, "organisations"),
                    strings(out, "addresses"),
                    strings(out, "employee_ids")));
      }
    }
    return all;
  }

  private static List<String> strings(JsonNode node, String field) {
    List<String> out = new ArrayList<>();
    node.path(field).forEach(v -> out.add(v.asText()));
    return out;
  }

  static Contract contract(String id, List<Gold> gold, JsonNode answers, String redacted) {
    return new Contract(id, gold, rawEntities(answers), redacted);
  }

  private static ModelGateway gateway(
      String model,
      String url,
      CopyOnWriteArrayList<JsonNode> captured,
      CopyOnWriteArrayList<String> failures,
      CopyOnWriteArrayList<long[]> callLog) {
    OllamaChatAdapter ollama =
        OllamaChatAdapter.forServer(url, model, JSON, OllamaKeepAlive.FOREVER);
    ChatPort recording =
        new ChatPort() {
          @Override
          public String provider() {
            return ollama.provider();
          }

          @Override
          public ChatResponse call(ChatRequest request) {
            long t0 = System.nanoTime();
            long chars = request.user().reveal().length();
            try {
              ChatResponse response = ollama.call(request);
              captured.add(response.output());
              callLog.add(new long[] {chars, (System.nanoTime() - t0) / 1_000_000, 1});
              return response;
            } catch (RuntimeException e) {
              failures.add(e.getClass().getSimpleName() + ": " + e.getMessage());
              callLog.add(new long[] {chars, (System.nanoTime() - t0) / 1_000_000, 0});
              throw e;
            }
          }
        };
    ShromikaiProperties.Models models = models(model);
    return new ModelGateway(
        new PromptRegistry(JSON), new PromptRenderer(JSON), List.of(recording), models);
  }

  /** The settings the deployment uses for the local role, with the default call timeout. */
  private static ShromikaiProperties.Models models(String model) {
    return new ShromikaiProperties.Models(
        "unused", "unused", null, "unused", null, model, "bge-m3");
  }

  /** Reads a Docker container's cgroup memory counters on a background thread. */
  static final class MemorySampler {
    private final String container;
    private volatile boolean running = true;
    private volatile long peakAnon;
    private volatile long peakCurrent;
    private final Thread thread;

    private MemorySampler(String container) {
      this.container = container;
      this.thread = new Thread(this::loop, "mem-sampler");
      this.thread.setDaemon(true);
    }

    static MemorySampler start(String container) {
      MemorySampler s = new MemorySampler(container);
      s.thread.start();
      return s;
    }

    private void loop() {
      while (running) {
        try {
          String text =
              sh("cat /sys/fs/cgroup/memory.current; grep '^anon ' /sys/fs/cgroup/memory.stat");
          String[] lines = text.strip().split("\\R");
          peakCurrent = Math.max(peakCurrent, Long.parseLong(lines[0].strip()));
          peakAnon = Math.max(peakAnon, Long.parseLong(lines[1].split(" ")[1].strip()));
          Thread.sleep(250);
        } catch (InterruptedException e) {
          return;
        } catch (Exception e) {
          // a missed sample is acceptable; the kernel's own peak is read at the end
        }
      }
    }

    private String sh(String command) throws IOException, InterruptedException {
      Process p =
          new ProcessBuilder("docker", "exec", container, "sh", "-c", command)
              .redirectErrorStream(true)
              .start();
      String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
      p.waitFor();
      return out;
    }

    ObjectNode stop() throws Exception {
      running = false;
      thread.interrupt();
      thread.join(2000);
      ObjectNode n = JSON.createObjectNode();
      n.put("kernelPeakBytes", Long.parseLong(sh("cat /sys/fs/cgroup/memory.peak").strip()));
      n.put("sampledPeakAnonBytes", peakAnon);
      n.put("sampledPeakCurrentBytes", peakCurrent);
      return n;
    }
  }
}
