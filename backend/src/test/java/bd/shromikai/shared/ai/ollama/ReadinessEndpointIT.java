package bd.shromikai.shared.ai.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.IntegrationTest;
import bd.shromikai.testsupport.Requirement;
import java.time.Duration;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.context.TestPropertySource;

/**
 * FR-04, ADR-0034: {@code GET /actuator/health/readiness} answers 503 until the model warm-up has
 * finished and 200 after, without a token, while liveness {@code /actuator/health} stays UP. The
 * warm-up here waits on a latch instead of calling a model; the properties are those of the demo
 * and prod profiles.
 */
@IntegrationTest
@Requirement("FR-04")
@Import(ReadinessEndpointIT.Warmup.class)
@TestPropertySource(
    properties = {
      "management.endpoint.health.probes.enabled=true",
      "management.endpoint.health.group.readiness.include=readinessState,localModelWarmup"
    })
class ReadinessEndpointIT {

  static final CountDownLatch RELEASE = new CountDownLatch(1);

  @TestConfiguration
  static class Warmup {
    @Bean
    LocalModelWarmup localModelWarmup() {
      return new LocalModelWarmup(
          () -> {
            try {
              RELEASE.await(60, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
              Thread.currentThread().interrupt();
            }
          },
          () -> {},
          Duration.ofMillis(10),
          1,
          d -> {});
    }
  }

  @Autowired TestRestTemplate http;

  @Test
  void shouldBeNotReadyUntilTheWarmUpFinishedAndThenReady() throws Exception {
    ResponseEntity<String> before = http.getForEntity("/actuator/health/readiness", String.class);
    ResponseEntity<String> liveness = http.getForEntity("/actuator/health", String.class);

    assertThat(before.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
    assertThat(liveness.getStatusCode()).isEqualTo(HttpStatus.OK);

    RELEASE.countDown();
    HttpStatus after = HttpStatus.SERVICE_UNAVAILABLE;
    for (int i = 0; i < 100 && after != HttpStatus.OK; i++) {
      Thread.sleep(100);
      after =
          HttpStatus.valueOf(
              http.getForEntity("/actuator/health/readiness", String.class)
                  .getStatusCode()
                  .value());
    }
    assertThat(after).isEqualTo(HttpStatus.OK);
  }
}
