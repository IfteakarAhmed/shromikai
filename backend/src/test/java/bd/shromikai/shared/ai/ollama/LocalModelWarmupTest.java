package bd.shromikai.shared.ai.ollama;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;

import bd.shromikai.shared.ai.EmbeddingPort;
import bd.shromikai.shared.ai.ModelGateway;
import bd.shromikai.testsupport.Requirement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.actuate.health.Status;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.StandardEnvironment;

/**
 * FR-04, R-03, ADR-0034: the local PII model and bge-m3 are loaded at start-up, and readiness
 * reports not ready until both answered, so the first user does not meet a cold model (the load
 * took 80 to 145 s in the benchmark, longer than the call timeout). Nothing here calls Ollama.
 */
@Tag("unit")
@Requirement("FR-04")
class LocalModelWarmupTest {

  private final List<Duration> sleeps = new ArrayList<>();

  private LocalModelWarmup warmup(Runnable chat, Runnable embedding, int maxAttempts) {
    return new LocalModelWarmup(chat, embedding, Duration.ofSeconds(10), maxAttempts, sleeps::add);
  }

  @Test
  void shouldNotBeReadyBeforeTheWarmUpHasRun() {
    LocalModelWarmup warmup = warmup(() -> {}, () -> {}, 3);

    assertThat(warmup.health().getStatus()).isEqualTo(Status.OUT_OF_SERVICE);
  }

  @Test
  void shouldBeReadyAfterBothModelsAnsweredOnce() {
    AtomicInteger chat = new AtomicInteger();
    AtomicInteger embedding = new AtomicInteger();
    LocalModelWarmup warmup = warmup(chat::incrementAndGet, embedding::incrementAndGet, 3);

    warmup.run();

    assertThat(warmup.health().getStatus()).isEqualTo(Status.UP);
    assertThat(chat.get()).isEqualTo(1);
    assertThat(embedding.get()).isEqualTo(1);
    assertThat(sleeps).isEmpty();
  }

  @Test
  void shouldRetryAfterAFailureAndBecomeReadyWhenTheModelAnswers() {
    AtomicInteger chat = new AtomicInteger();
    LocalModelWarmup warmup =
        warmup(
            () -> {
              if (chat.incrementAndGet() < 3) {
                throw new IllegalStateException("model still loading");
              }
            },
            () -> {},
            5);

    warmup.run();

    assertThat(chat.get()).isEqualTo(3);
    assertThat(sleeps).containsExactly(Duration.ofSeconds(10), Duration.ofSeconds(10));
    assertThat(warmup.health().getStatus()).isEqualTo(Status.UP);
  }

  @Test
  void shouldNotRepeatAModelThatAlreadyAnswered() {
    AtomicInteger chat = new AtomicInteger();
    AtomicInteger embedding = new AtomicInteger();
    LocalModelWarmup warmup =
        warmup(
            chat::incrementAndGet,
            () -> {
              if (embedding.incrementAndGet() < 2) {
                throw new IllegalStateException("embedding model still loading");
              }
            },
            4);

    warmup.run();

    assertThat(chat.get()).isEqualTo(1);
    assertThat(embedding.get()).isEqualTo(2);
    assertThat(warmup.health().getStatus()).isEqualTo(Status.UP);
  }

  @Test
  void shouldStayNotReadyAndReportDownWhenTheModelNeverAnswers() {
    AtomicInteger chat = new AtomicInteger();
    LocalModelWarmup warmup =
        warmup(
            () -> {
              chat.incrementAndGet();
              throw new IllegalStateException("ollama unavailable");
            },
            () -> {},
            3);

    warmup.run();

    assertThat(chat.get()).isEqualTo(3);
    assertThat(warmup.health().getStatus()).isEqualTo(Status.DOWN);
    assertThat(warmup.health().getDetails()).containsEntry("reason", "warm-up-failed");
  }

  @Test
  void shouldNotLeakTheFailureTextIntoTheHealthDetails() {
    LocalModelWarmup warmup =
        warmup(
            () -> {
              throw new IllegalStateException("secret detail that must not be shown");
            },
            () -> {},
            1);

    warmup.run();

    assertThat(warmup.health().getDetails().toString()).doesNotContain("secret detail");
  }

  @Configuration
  @Import(LocalModelWarmup.class)
  static class Wiring {
    @Bean
    ModelGateway gateway() {
      return mock(ModelGateway.class);
    }

    @Bean
    EmbeddingPort embeddingPort() {
      return mock(EmbeddingPort.class);
    }
  }

  private static boolean present(String... profiles) {
    try (AnnotationConfigApplicationContext context = new AnnotationConfigApplicationContext()) {
      StandardEnvironment environment = new StandardEnvironment();
      environment.setActiveProfiles(profiles);
      context.setEnvironment(environment);
      context.register(Wiring.class);
      context.refresh();
      return context.getBeanNamesForType(LocalModelWarmup.class).length > 0;
    }
  }

  @Test
  void shouldExistOnlyInDemoAndProdAndNeverWithFakeModels() {
    assertThat(present("prod")).isTrue();
    assertThat(present("demo")).isTrue();
    assertThat(present("test")).isFalse();
    assertThat(present("dev")).isFalse();
    assertThat(present("demo", "fake-models")).isFalse();
    assertThat(present("prod", "fake-models")).isFalse();
    assertThat(present("test", "demo")).isFalse();
  }
}
