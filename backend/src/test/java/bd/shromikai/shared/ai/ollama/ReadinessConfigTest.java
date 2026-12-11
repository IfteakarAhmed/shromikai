package bd.shromikai.shared.ai.ollama;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * FR-04, ADR-0034: with the demo or prod profile (and not fake-models) the readiness probe {@code
 * /actuator/health/readiness} is on and includes the model warm-up; other profiles keep the
 * defaults. Reads the real {@code application.yml}; no server is started.
 */
@Tag("unit")
@Requirement("FR-04")
class ReadinessConfigTest {

  @Configuration
  static class Empty {}

  private static ConfigurableApplicationContext run(String... profiles) {
    return new SpringApplicationBuilder(Empty.class)
        .web(WebApplicationType.NONE)
        .profiles(profiles)
        .properties("spring.main.banner-mode=off")
        .run();
  }

  @Test
  void shouldEnableTheReadinessProbeWithTheWarmUpInProd() {
    try (ConfigurableApplicationContext context = run("prod")) {
      assertThat(
              context
                  .getEnvironment()
                  .getProperty("management.endpoint.health.probes.enabled", Boolean.class))
          .isTrue();
      assertThat(
              context
                  .getEnvironment()
                  .getProperty("management.endpoint.health.group.readiness.include"))
          .isEqualTo("readinessState,localModelWarmup");
    }
  }

  @Test
  void shouldDoTheSameInDemoButNotWithFakeModelsOrInDev() {
    try (ConfigurableApplicationContext context = run("demo")) {
      assertThat(
              context
                  .getEnvironment()
                  .getProperty("management.endpoint.health.group.readiness.include"))
          .isEqualTo("readinessState,localModelWarmup");
    }
    try (ConfigurableApplicationContext context = run("demo", "fake-models")) {
      assertThat(
              context
                  .getEnvironment()
                  .getProperty("management.endpoint.health.group.readiness.include"))
          .isNull();
    }
    try (ConfigurableApplicationContext context = run("test", "demo")) {
      assertThat(
              context
                  .getEnvironment()
                  .getProperty("management.endpoint.health.group.readiness.include"))
          .isNull();
    }
    try (ConfigurableApplicationContext context = run("dev")) {
      assertThat(
              context
                  .getEnvironment()
                  .getProperty("management.endpoint.health.group.readiness.include"))
          .isNull();
    }
  }
}
