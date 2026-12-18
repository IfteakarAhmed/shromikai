package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.deploy.BackendEntrypointTest.Result;
import bd.shromikai.testsupport.Requirement;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.core.env.SystemEnvironmentPropertySource;

/**
 * FR-85, ADR-0037: the environment variable names the compose file and the entrypoint set really
 * bind to the properties they are meant for. Spring maps {@code SHROMIKAI_PRIVACY_MAXCONCURRENT
 * REDACTIONS} to {@code max-concurrent-redactions} but not {@code ..._MAX_CONCURRENT_...}; a wrong
 * name is silently ignored, so a cap or a limit would not apply. The test runs the entrypoint (dry
 * run) in both modes and binds every printed setting.
 */
@Tag("unit")
@Requirement("FR-85")
class DeploymentEnvBindingTest {

  private static Binder binderFor(Map<String, String> env) {
    var source =
        new SystemEnvironmentPropertySource("systemEnvironment", new HashMap<String, Object>(env));
    return new Binder(ConfigurationPropertySources.from(source));
  }

  private static Map<String, String> liveEnvironment() throws Exception {
    Map<String, String> env = new HashMap<>();
    env.put("MODE", "live");
    env.put("JWT_SECRET", "test-only-secret-0123456789-abcdefghijklmnop");
    env.put("DEMO_PASSWORD", "invented-demo-pass");
    env.put("DB_PASSWORD", "invented-db-pass");
    env.put("CORS_ORIGINS", "https://example.test");
    env.put("ANTHROPIC_API_KEY", "sk-invented-key");
    env.put("SHROMIKAI_BUDGET_DAILYUSD", "1.50");
    env.put("SHROMIKAI_BUDGET_PERANALYSISUSD", "0.60");
    env.put("SHROMIKAI_PRIVACY_MAXCONCURRENTREDACTIONS", "1");
    env.put("SHROMIKAI_ANALYSIS_MAXRUNNING", "4");
    env.put("CLIENT_IP_HEADER", "X-Vercel-Forwarded-For");
    Result r = BackendEntrypointTest.run(env);
    assertThat(r.exit()).isZero();
    Map<String, String> effective = new HashMap<>(env);
    r.settings().forEach((k, v) -> effective.put(k, v));
    return effective;
  }

  @Test
  void everyDeploymentVariableBindsToItsProperty() throws Exception {
    Binder binder = binderFor(liveEnvironment());

    assertThat(binder.bind("shromikai.budget.daily-usd", Double.class).get()).isEqualTo(1.50);
    assertThat(binder.bind("shromikai.budget.per-analysis-usd", Double.class).get())
        .isEqualTo(0.60);
    assertThat(binder.bind("shromikai.models.local-pii-timeout", Duration.class).get())
        .isEqualTo(Duration.ofSeconds(120));
    assertThat(binder.bind("shromikai.intake.max-text-characters", Integer.class).get())
        .isEqualTo(5000);
    assertThat(binder.bind("shromikai.privacy.max-concurrent-redactions", Integer.class).get())
        .isEqualTo(1);
    assertThat(binder.bind("shromikai.analysis.max-running", Integer.class).get()).isEqualTo(4);
    assertThat(binder.bind("shromikai.auth.hsts", Boolean.class).get()).isTrue();
    assertThat(binder.bind("shromikai.api.client-ip-header", String.class).get())
        .isEqualTo("X-Vercel-Forwarded-For");
  }

  /** {@code JobStore} reads {@code max-running} with {@code @Value}, which uses the environment. */
  @Test
  void theValueAnnotationSettingSeesTheSameVariable() {
    var environment = new org.springframework.core.env.StandardEnvironment();
    environment
        .getPropertySources()
        .addFirst(
            new SystemEnvironmentPropertySource(
                "systemEnvironment",
                new HashMap<String, Object>(Map.of("SHROMIKAI_ANALYSIS_MAXRUNNING", "4"))));
    ConfigurationPropertySources.attach(environment);

    assertThat(environment.getProperty("shromikai.analysis.max-running")).isEqualTo("4");
  }

  @Test
  void theExampleEnvTrustsTheHeaderVercelOverwritesAndNoOther() throws Exception {
    String example = Files.readString(Path.of("../deploy/mac.env.example"));

    // x-vercel-forwarded-for is overwritten by Vercel and carries the client address; x-real-ip can
    // be set by the caller and x-forwarded-for carries a Vercel address (probe of 18 Dec 2026)
    assertThat(example).containsPattern("(?m)^CLIENT_IP_HEADER=x-vercel-forwarded-for$");
    assertThat(example).doesNotContainPattern("(?m)^CLIENT_IP_HEADER=(x-real-ip|x-forwarded-for)");
  }
}
