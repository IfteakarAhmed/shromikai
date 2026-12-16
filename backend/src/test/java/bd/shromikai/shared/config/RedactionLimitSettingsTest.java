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
 * FR-85, ADR-0037: {@code shromikai.privacy.max-concurrent-redactions} defaults to no limit, binds
 * from the environment name used by the deployment and is limited to 0 to 8.
 */
@Tag("unit")
@Requirement("FR-85")
class RedactionLimitSettingsTest {

  private static final Validator VALIDATOR =
      Validation.buildDefaultValidatorFactory().getValidator();

  private static ShromikaiProperties.Privacy bind(Map<String, String> values) {
    return new Binder(new MapConfigurationPropertySource(values))
        .bind("shromikai.privacy", ShromikaiProperties.Privacy.class)
        .get();
  }

  @Test
  void shouldDefaultToNoLimit() {
    ShromikaiProperties.Privacy privacy =
        bind(Map.of("shromikai.privacy.role-words-file", "role-words.yaml"));

    assertThat(privacy.maxConcurrentRedactions()).isZero();
    assertThat(new ShromikaiProperties.Privacy(false, false, "x").maxConcurrentRedactions())
        .isZero();
  }

  @Test
  void shouldBindTheConfiguredLimit() {
    ShromikaiProperties.Privacy privacy =
        bind(
            Map.of(
                "shromikai.privacy.role-words-file", "role-words.yaml",
                "shromikai.privacy.max-concurrent-redactions", "1"));

    assertThat(privacy.maxConcurrentRedactions()).isEqualTo(1);
  }

  @Test
  void shouldRefuseALimitOutsideZeroToEight() {
    assertThat(VALIDATOR.validate(new ShromikaiProperties.Privacy(false, false, "x", 2, -1)))
        .hasSize(1);
    assertThat(VALIDATOR.validate(new ShromikaiProperties.Privacy(false, false, "x", 2, 9)))
        .hasSize(1);
    assertThat(VALIDATOR.validate(new ShromikaiProperties.Privacy(false, false, "x", 2, 8)))
        .isEmpty();
  }
}
