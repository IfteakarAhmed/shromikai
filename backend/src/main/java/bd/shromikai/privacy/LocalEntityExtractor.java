package bd.shromikai.privacy;

import bd.shromikai.shared.ai.LocalModelUnavailableException;
import bd.shromikai.shared.ai.ModelException;
import bd.shromikai.shared.ai.ModelGateway;
import bd.shromikai.shared.config.ShromikaiProperties;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.Semaphore;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Local named-entity extraction with {@code pii-extract} on qwen2.5:7b-instruct (FR-29, FR-31,
 * architecture §10.3). Chunks of at most 1,500 characters overlap by 200; by default two at a time
 * (setting {@code shromikai.privacy.local-model-parallelism}, ADR-0034). Each chunk gets two
 * attempts. A second failure throws {@link LocalModelUnavailableException}, so the analysis stops
 * before any cloud call (R-03). Strings that are only a generic role word (data file {@code
 * role-words.yaml}, ADR-0025) are dropped from the answer, whole value only.
 */
@Component
public final class LocalEntityExtractor {

  static final int CHUNK = 1500;
  static final int OVERLAP = 200;

  /**
   * Chunks sent to Ollama at once when nothing is configured: two (ADR-0034). On a CPU-only host,
   * four in flight made 5 of 15 benchmark runs time out at 30 s; at the 90 s timeout one and two
   * had no failed run and two had the lower median, the pre-registered rule.
   */
  public static final int DEFAULT_PARALLEL = 2;

  static final String PROMPT = "pii-extract";

  private final ModelGateway gateway;
  private final RoleWordAllowlist roleWords;
  private final int parallel;
  private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();

  @Autowired
  public LocalEntityExtractor(
      ModelGateway gateway, RoleWordAllowlist roleWords, ShromikaiProperties properties) {
    this(gateway, roleWords, properties.privacy().localModelParallelism());
  }

  public LocalEntityExtractor(ModelGateway gateway, RoleWordAllowlist roleWords) {
    this(gateway, roleWords, DEFAULT_PARALLEL);
  }

  /** With a chosen number of chunks in flight (the setting {@code local-model-parallelism}). */
  public LocalEntityExtractor(ModelGateway gateway, RoleWordAllowlist roleWords, int parallel) {
    if (parallel < 1) {
      throw new IllegalArgumentException("parallel must be at least 1");
    }
    this.gateway = gateway;
    this.roleWords = roleWords;
    this.parallel = parallel;
  }

  /** With the repository's role-word list (tests that run from {@code backend/}). */
  public LocalEntityExtractor(ModelGateway gateway) {
    this(gateway, RoleWordAllowlist.bundled());
  }

  public LocalEntities extract(String text) {
    List<String> chunks = chunks(text);
    Semaphore permits = new Semaphore(parallel);
    List<Future<LocalEntities>> futures = new ArrayList<>();
    for (String chunk : chunks) {
      futures.add(
          executor.submit(
              () -> {
                permits.acquire();
                try {
                  return extractChunk(chunk);
                } finally {
                  permits.release();
                }
              }));
    }
    LocalEntities all = LocalEntities.NONE;
    for (Future<LocalEntities> future : futures) {
      try {
        all = all.merge(future.get());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        futures.forEach(f -> f.cancel(true));
        throw new LocalModelUnavailableException("pii-extract-interrupted");
      } catch (ExecutionException e) {
        futures.forEach(f -> f.cancel(true));
        if (e.getCause() instanceof LocalModelUnavailableException unavailable) {
          throw unavailable;
        }
        throw new LocalModelUnavailableException("pii-extract-failed");
      }
    }
    return roleWords.withoutRoleWords(all);
  }

  private LocalEntities extractChunk(String chunk) {
    for (int attempt = 1; ; attempt++) {
      try {
        JsonNode out = gateway.call(PROMPT, Map.of("text", chunk)).output();
        return "OK".equals(out.path("status").asText())
            ? new LocalEntities(
                strings(out, "persons"),
                strings(out, "organisations"),
                strings(out, "addresses"),
                strings(out, "employee_ids"))
            : LocalEntities.NONE;
      } catch (ModelException | IllegalStateException e) {
        if (attempt >= 2) {
          throw new LocalModelUnavailableException("pii-extract-failed");
        }
      }
    }
  }

  private static List<String> strings(JsonNode node, String field) {
    List<String> out = new ArrayList<>();
    node.path(field).forEach(v -> out.add(v.asText()));
    return out;
  }

  /** Chunks of at most {@link #CHUNK} characters overlapping by {@link #OVERLAP}. */
  public static List<String> chunks(String text) {
    List<String> out = new ArrayList<>();
    if (text.isBlank()) {
      return out;
    }
    int step = CHUNK - OVERLAP;
    for (int start = 0; start < text.length(); start += step) {
      int end = Math.min(text.length(), start + CHUNK);
      out.add(text.substring(start, end));
      if (end == text.length()) {
        break;
      }
    }
    return out;
  }
}
