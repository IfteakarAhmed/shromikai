package bd.shromikai.shared.config;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.testsupport.Requirement;
import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.mock.env.MockEnvironment;

@Tag("unit")
@Requirement("NFR-05")
class StartupGuardsTest {

  @Test
  void shouldRefuseToStart_whenContractStorageIsOn() {
    assertThatThrownBy(() -> StartupGuards.check(new MockEnvironment(), properties(true)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("store-contracts");
  }

  @Test
  void shouldRefuseToStart_whenProdAndDemoAreActive() {
    MockEnvironment environment = new MockEnvironment();
    environment.setActiveProfiles("prod", "demo");

    assertThatThrownBy(() -> StartupGuards.check(environment, properties(false)))
        .hasMessageContaining("prod");
  }

  @Test
  void shouldRefuseToStart_whenProdAndDevAreActive() {
    MockEnvironment environment = new MockEnvironment();
    environment.setActiveProfiles("prod", "dev");

    assertThatThrownBy(() -> StartupGuards.check(environment, properties(false)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("dev");
  }

  @Test
  void shouldRefuseToStart_whenProdAndFakeModelsAreActive() {
    MockEnvironment environment = new MockEnvironment();
    environment.setActiveProfiles("prod", "fake-models");

    assertThatThrownBy(() -> StartupGuards.check(environment, properties(false)))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("fake-models");
  }

  @Test
  void shouldStart_whenConfigurationIsSafe() {
    MockEnvironment environment = new MockEnvironment();
    environment.setActiveProfiles("prod");

    assertThatCode(() -> StartupGuards.check(environment, properties(false)))
        .doesNotThrowAnyException();
  }

  @Test
  void shouldRefuseToStart_whenProdSendsDataToAGeminiFreeTierKey() {
    MockEnvironment environment = new MockEnvironment();
    environment.setActiveProfiles("prod");
    GeminiProperties free = gemini(GeminiProperties.DataPolicy.FREE_TIER);

    assertThatThrownBy(() -> StartupGuards.check(environment, properties(false, "gemini-x"), free))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("data-policy");
  }

  @Test
  void shouldStart_whenProdUsesGeminiOnThePaidTier() {
    MockEnvironment environment = new MockEnvironment();
    environment.setActiveProfiles("prod");

    assertThatCode(
            () ->
                StartupGuards.check(
                    environment,
                    properties(false, "gemini-x"),
                    gemini(GeminiProperties.DataPolicy.PAID)))
        .doesNotThrowAnyException();
  }

  @Test
  void shouldStart_whenDemoUsesGeminiOnTheFreeTier_orProdHasNoGeminiModel() {
    MockEnvironment demo = new MockEnvironment();
    demo.setActiveProfiles("demo");
    MockEnvironment prod = new MockEnvironment();
    prod.setActiveProfiles("prod");
    GeminiProperties free = gemini(GeminiProperties.DataPolicy.FREE_TIER);

    assertThatCode(() -> StartupGuards.check(demo, properties(false, "gemini-x"), free))
        .doesNotThrowAnyException();
    assertThatCode(() -> StartupGuards.check(prod, properties(false, ""), free))
        .doesNotThrowAnyException();
  }

  private static GeminiProperties gemini(GeminiProperties.DataPolicy policy) {
    GeminiProperties d = GeminiProperties.defaults();
    return new GeminiProperties(
        policy,
        d.requestsPerMinute(),
        d.requestsPerDay(),
        d.maxPacingWait(),
        d.coolDown(),
        null,
        d.thinkingHeadroomTokens(),
        true);
  }

  static ShromikaiProperties properties(boolean storeContracts) {
    return properties(storeContracts, "");
  }

  static ShromikaiProperties properties(boolean storeContracts, String verifier) {
    return new ShromikaiProperties(
        new ShromikaiProperties.Models("r", "f", verifier, "vf", null, "l", "e"),
        new ShromikaiProperties.Privacy(storeContracts, false, "role-words.yaml"),
        new ShromikaiProperties.Cors(List.of("http://localhost:5173")),
        new ShromikaiProperties.Ollama("http://localhost:11434", Duration.ofSeconds(1)),
        new ShromikaiProperties.Providers(
            new ShromikaiProperties.Provider("", "http://a"),
            new ShromikaiProperties.Provider(null, "http://g")),
        new ShromikaiProperties.FakeModels("fixtures/llm", "default"),
        ShromikaiPropertiesTestData.auth("0123456789-0123456789-0123456789-ab"),
        ShromikaiPropertiesTestData.quotas());
  }
}
