package bd.shromikai.ingest;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.Configuration;

/**
 * FR-24, ADR-0034: {@code shromikai.intake.max-text-characters} is 5,000 in demo and prod (the size
 * the evaluation contracts cover; what a CPU-only host can redact in a reasonable time) and the old
 * 60,000 elsewhere. Reads the real {@code application.yml}; no server is started.
 */
@Tag("unit")
@Requirement("FR-24")
class IntakeLimitConfigTest {

  @Configuration
  static class Empty {}

  private static Integer limit(String... profiles) {
    try (ConfigurableApplicationContext context =
        new SpringApplicationBuilder(Empty.class)
            .web(WebApplicationType.NONE)
            .profiles(profiles)
            .properties("spring.main.banner-mode=off")
            .run()) {
      return context
          .getEnvironment()
          .getProperty("shromikai.intake.max-text-characters", Integer.class);
    }
  }

  @Test
  void shouldLimitDemoAndProdToFiveThousand() {
    assertThat(limit("demo")).isEqualTo(5_000);
    assertThat(limit("prod")).isEqualTo(5_000);
  }

  @Test
  void shouldKeepTheOldLimitInDevTestAndTheDefaultProfile() {
    assertThat(limit("dev")).isEqualTo(60_000);
    assertThat(limit("test")).isEqualTo(60_000);
    assertThat(limit()).isEqualTo(60_000);
  }

  @Test
  void shouldKeepFakeModelDemoRunsAtTheDemoLimit() {
    assertThat(limit("demo", "fake-models")).isEqualTo(5_000);
  }
}
