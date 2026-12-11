package bd.shromikai.shared.config;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.MapConfigurationPropertySource;

/**
 * FR-03, FR-31, ADR-0034: the settings of the local models (chunks in flight, call timeout of the
 * local PII role, keep-alive of the Ollama requests) have safe defaults and are validated.
 */
@Tag("unit")
@Requirement("FR-03")
@Requirement("FR-31")
class LocalModelSettingsTest {

  private static final Validator VALIDATOR =
      Validation.buildDefaultValidatorFactory().getValidator();

  private static <T> T bind(String prefix, Class<T> type, Map<String, String> values) {
    return new Binder(new MapConfigurationPropertySource(values)).bind(prefix, type).get();
  }

  @Test
  void shouldDefaultToTwoChunksInFlight() {
    ShromikaiProperties.Privacy privacy =
        bind(
            "shromikai.privacy",
            ShromikaiProperties.Privacy.class,
            Map.of("shromikai.privacy.role-words-file", "role-words.yaml"));

    assertThat(privacy.localModelParallelism()).isEqualTo(2);
    assertThat(new ShromikaiProperties.Privacy(false, false, "x").localModelParallelism())
        .isEqualTo(2);
  }

  @Test
  void shouldBindAConfiguredParallelism() {
    ShromikaiProperties.Privacy privacy =
        bind(
            "shromikai.privacy",
            ShromikaiProperties.Privacy.class,
            Map.of(
                "shromikai.privacy.role-words-file", "role-words.yaml",
                "shromikai.privacy.local-model-parallelism", "3"));

    assertThat(privacy.localModelParallelism()).isEqualTo(3);
  }

  @Test
  void shouldRefuseAParallelismOutsideOneToEight() {
    assertThat(VALIDATOR.validate(new ShromikaiProperties.Privacy(false, false, "x", 0)))
        .hasSize(1);
    assertThat(VALIDATOR.validate(new ShromikaiProperties.Privacy(false, false, "x", 9)))
        .hasSize(1);
    assertThat(VALIDATOR.validate(new ShromikaiProperties.Privacy(false, false, "x", 8))).isEmpty();
  }

  @Test
  void shouldDefaultTheLocalPiiTimeoutToNinetySecondsAndBindAnother() {
    Map<String, String> base =
        Map.of(
            "m.reasoning", "r",
            "m.fast", "f",
            "m.verifier-fallback", "vf",
            "m.local-pii", "l",
            "m.embedding", "e");

    assertThat(bind("m", ShromikaiProperties.Models.class, base).localPiiTimeout())
        .isEqualTo(java.time.Duration.ofSeconds(90));
    assertThat(
            bind(
                    "m",
                    ShromikaiProperties.Models.class,
                    new java.util.HashMap<>(base) {
                      {
                        put("m.local-pii-timeout", "2m");
                      }
                    })
                .localPiiTimeout())
        .isEqualTo(java.time.Duration.ofMinutes(2));
  }
}
