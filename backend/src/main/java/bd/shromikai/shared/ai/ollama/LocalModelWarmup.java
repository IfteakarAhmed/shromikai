package bd.shromikai.shared.ai.ollama;

import bd.shromikai.shared.ai.EmbeddingPort;
import bd.shromikai.shared.ai.ModelGateway;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.actuate.health.Health;
import org.springframework.boot.actuate.health.HealthIndicator;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.annotation.Profile;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Component;

/**
 * Loads the local models before the first user request (ADR-0034). When the application is ready it
 * sends one {@code pii-extract} request with a synthetic chunk of the real chunk size and one
 * embedding request, so qwen2.5:7b-instruct and bge-m3 are in memory (the load took 80 to 145 s on
 * a CPU-only host, longer than the call timeout). It is the health component {@code
 * localModelWarmup} of the readiness group: out of service while warming, {@code UP} when both
 * models answered, {@code DOWN} if they never did (then every analysis would fail closed anyway,
 * R-03). Only in {@code demo} and {@code prod}, and never with {@code fake-models} or {@code test},
 * where nothing calls Ollama. The warm-up texts are fixed, synthetic and contain no contract text
 * (R-02).
 */
@Component
@Profile("(demo | prod) & !fake-models & !test")
public final class LocalModelWarmup implements HealthIndicator {

  private static final String PROMPT = "pii-extract";
  static final int DEFAULT_ATTEMPTS = 12;
  static final Duration DEFAULT_RETRY_DELAY = Duration.ofSeconds(10);

  private enum State {
    WARMING,
    READY,
    FAILED
  }

  private final Runnable warmChat;
  private final Runnable warmEmbedding;
  private final Duration retryDelay;
  private final int maxAttempts;
  private final Consumer<Duration> sleeper;
  private volatile State state = State.WARMING;
  private volatile int attempts;

  @Autowired
  public LocalModelWarmup(ModelGateway gateway, EmbeddingPort embeddings) {
    this(
        () -> warmChat(gateway),
        () -> embeddings.embed(List.of("warm-up")),
        DEFAULT_RETRY_DELAY,
        DEFAULT_ATTEMPTS,
        LocalModelWarmup::sleep);
  }

  LocalModelWarmup(
      Runnable warmChat,
      Runnable warmEmbedding,
      Duration retryDelay,
      int maxAttempts,
      Consumer<Duration> sleeper) {
    this.warmChat = warmChat;
    this.warmEmbedding = warmEmbedding;
    this.retryDelay = retryDelay;
    this.maxAttempts = maxAttempts;
    this.sleeper = sleeper;
  }

  /**
   * The chat warm-up: one {@code pii-extract} request with {@link #chunk()}, a chunk of the size
   * the extractor really sends, so the model is prepared for a full-size request.
   */
  static void warmChat(ModelGateway gateway) {
    gateway.call(PROMPT, Map.of("text", chunk()));
  }

  /**
   * The text of the chat warm-up: about 1,300 characters of generic, synthetic Bangla
   * employment-contract wording from {@code warmup/pii-extract-chunk-bn.txt}: team-authored, no
   * personal data, no statute or legal limit, nothing from a real contract (R-02, R-10).
   */
  static String chunk() {
    return Chunk.TEXT;
  }

  private static final class Chunk {
    static final String TEXT = read();

    private static String read() {
      try (java.io.InputStream in =
          LocalModelWarmup.class.getResourceAsStream("/warmup/pii-extract-chunk-bn.txt")) {
        if (in == null) {
          throw new java.io.UncheckedIOException(
              new java.io.FileNotFoundException("warmup/pii-extract-chunk-bn.txt"));
        }
        return java.text.Normalizer.normalize(
                new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8),
                java.text.Normalizer.Form.NFC)
            .strip();
      } catch (java.io.IOException e) {
        throw new java.io.UncheckedIOException(e);
      }
    }
  }

  /** Starts the warm-up in the background; the server already answers (liveness stays UP). */
  @EventListener(ApplicationReadyEvent.class)
  void start() {
    Thread.ofVirtual().name("local-model-warmup").start(this::run);
  }

  /** Warms both models, retrying a failed one; a model that answered is not asked again. */
  public void run() {
    boolean chatDone = false;
    boolean embeddingDone = false;
    for (int attempt = 1; attempt <= maxAttempts; attempt++) {
      attempts = attempt;
      try {
        if (!chatDone) {
          warmChat.run();
          chatDone = true;
        }
        if (!embeddingDone) {
          warmEmbedding.run();
          embeddingDone = true;
        }
        state = State.READY;
        return;
      } catch (RuntimeException e) {
        if (attempt < maxAttempts) {
          sleeper.accept(retryDelay);
        }
      }
    }
    state = State.FAILED;
  }

  /** Attempts the last {@link #run()} made (the benchmark records it). */
  public int attempts() {
    return attempts;
  }

  /** {@code true} once both models answered. */
  public boolean isReady() {
    return state == State.READY;
  }

  /** {@code true} once the warm-up gave up (then every analysis would fail closed, R-03). */
  public boolean isFailed() {
    return state == State.FAILED;
  }

  @Override
  public Health health() {
    return switch (state) {
      case READY -> Health.up().build();
      case WARMING -> Health.outOfService().withDetail("reason", "warming-up").build();
      case FAILED -> Health.down().withDetail("reason", "warm-up-failed").build();
    };
  }

  private static void sleep(Duration duration) {
    try {
      Thread.sleep(duration);
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
    }
  }
}
