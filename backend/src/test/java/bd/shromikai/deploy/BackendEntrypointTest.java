package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, R-03, R-12, ADR-0037: the backend entrypoint (dry run, no Java started) refuses an unsafe
 * start, removes every key in recorded mode, never lets a Gemini variable through, puts recorded
 * mode on its own database so its spend never reaches the live cap, and never prints a secret.
 */
@Tag("unit")
@Requirement("FR-85")
class BackendEntrypointTest {

  private static final Path SCRIPT =
      Path.of("../deploy/mac/backend-entrypoint.sh").toAbsolutePath().normalize();

  /** A complete, invented environment; the values are not real secrets. */
  private static Map<String, String> base() {
    Map<String, String> env = new HashMap<>();
    env.put("JWT_SECRET", "test-only-secret-0123456789-abcdefghijklmnop");
    env.put("DEMO_PASSWORD", "invented-demo-pass");
    env.put("DB_PASSWORD", "invented-db-pass");
    env.put("CORS_ORIGINS", "https://example.test");
    env.put("OLLAMA_URL", "http://host.docker.internal:11434");
    return env;
  }

  record Result(int exit, String out, String err) {
    Map<String, String> settings() {
      Map<String, String> map = new HashMap<>();
      for (String line : out.split("\n")) {
        int eq = line.indexOf('=');
        if (eq > 0) {
          map.put(line.substring(0, eq), line.substring(eq + 1));
        }
      }
      return map;
    }
  }

  static Result run(Map<String, String> env) throws IOException, InterruptedException {
    ProcessBuilder pb = new ProcessBuilder("bash", SCRIPT.toString());
    pb.environment().clear();
    pb.environment().put("PATH", "/usr/bin:/bin");
    pb.environment().put("DRY_RUN", "1");
    pb.environment().putAll(env);
    Process process = pb.start();
    boolean done = process.waitFor(20, TimeUnit.SECONDS);
    assertThat(done).isTrue();
    return new Result(
        process.exitValue(),
        new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8),
        new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
  }

  @Test
  void recordedModeRemovesEveryKeyAndUsesItsOwnDatabase() throws Exception {
    Map<String, String> env = base();
    env.put("MODE", "recorded");
    env.put("ANTHROPIC_API_KEY", "sk-invented-key");
    env.put("GEMINI_API_KEY", "invented-gemini");
    env.put("GEMINI_MODEL", "gemini-invented");

    Result r = run(env);

    assertThat(r.exit()).isZero();
    assertThat(r.settings())
        .containsEntry("SPRING_PROFILES_ACTIVE", "demo,fake-models,local-embeddings")
        .containsEntry("DB_URL", "jdbc:postgresql://db:5432/shromikai_recorded")
        .containsEntry("ANTHROPIC_API_KEY", "<unset>")
        .containsEntry("GEMINI_API_KEY", "<unset>")
        .containsEntry("GEMINI_MODEL", "<unset>");
  }

  @Test
  void liveModeNeedsTheKeyAndTheCaps() throws Exception {
    Map<String, String> env = base();
    env.put("MODE", "live");

    assertThat(run(env).exit()).isNotZero(); // no key

    env.put("ANTHROPIC_API_KEY", "sk-invented-key");
    assertThat(run(env).exit()).isNotZero(); // no caps

    env.put("SHROMIKAI_BUDGET_DAILYUSD", "1.50");
    env.put("SHROMIKAI_BUDGET_PERANALYSISUSD", "0.60");
    Result r = run(env);

    assertThat(r.exit()).isZero();
    assertThat(r.settings())
        .containsEntry("SPRING_PROFILES_ACTIVE", "demo")
        .containsEntry("DB_URL", "jdbc:postgresql://db:5432/shromikai")
        .containsEntry("SHROMIKAI_BUDGET_DAILYUSD", "1.50")
        .containsEntry("SHROMIKAI_BUDGET_PERANALYSISUSD", "0.60")
        .containsEntry("ANTHROPIC_API_KEY", "<set>");
  }

  @Test
  void neverStartsTheProdProfileAndNeverLetsGeminiThrough() throws Exception {
    Map<String, String> env = base();
    env.put("MODE", "live");
    env.put("ANTHROPIC_API_KEY", "sk-invented-key");
    env.put("SHROMIKAI_BUDGET_DAILYUSD", "1.50");
    env.put("SHROMIKAI_BUDGET_PERANALYSISUSD", "0.60");
    env.put("GEMINI_API_KEY", "invented-gemini");
    env.put("GEMINI_MODEL", "gemini-invented");
    env.put("SPRING_PROFILES_ACTIVE", "prod");

    Result r = run(env);

    assertThat(r.settings().get("SPRING_PROFILES_ACTIVE")).isEqualTo("demo");
    assertThat(r.settings()).containsEntry("GEMINI_API_KEY", "<unset>");
    assertThat(r.settings()).containsEntry("GEMINI_MODEL", "<unset>");
  }

  @Test
  void pinsTheTimeoutTheTextLimitAndHsts() throws Exception {
    Map<String, String> env = base();
    env.put("MODE", "recorded");

    Map<String, String> s = run(env).settings();

    assertThat(s)
        .containsEntry("SHROMIKAI_MODELS_LOCALPIITIMEOUT", "120s")
        .containsEntry("SHROMIKAI_INTAKE_MAXTEXTCHARACTERS", "5000")
        .containsEntry("SHROMIKAI_AUTH_HSTS", "true");
  }

  @Test
  void refusesAWeakSecretAndAMissingOne() throws Exception {
    for (String name :
        new String[] {"JWT_SECRET", "DEMO_PASSWORD", "DB_PASSWORD", "CORS_ORIGINS"}) {
      Map<String, String> env = base();
      env.put("MODE", "recorded");
      env.remove(name);
      assertThat(run(env).exit()).as("without %s", name).isNotZero();
    }
    Map<String, String> weak = base();
    weak.put("MODE", "recorded");
    weak.put("JWT_SECRET", "short");
    assertThat(run(weak).exit()).isNotZero();
    weak = base();
    weak.put("MODE", "recorded");
    weak.put("DEMO_PASSWORD", "short");
    assertThat(run(weak).exit()).isNotZero();
    weak = base();
    weak.put("MODE", "nonsense");
    assertThat(run(weak).exit()).isNotZero();
  }

  @Test
  void neverPrintsASecretValue() throws Exception {
    Map<String, String> env = base();
    env.put("MODE", "live");
    env.put("ANTHROPIC_API_KEY", "sk-invented-key");
    env.put("SHROMIKAI_BUDGET_DAILYUSD", "1.50");
    env.put("SHROMIKAI_BUDGET_PERANALYSISUSD", "0.60");

    Result r = run(env);

    for (String secret :
        new String[] {
          "sk-invented-key", "invented-demo-pass", "invented-db-pass", env.get("JWT_SECRET")
        }) {
      assertThat(r.out()).doesNotContain(secret);
      assertThat(r.err()).doesNotContain(secret);
    }
  }
}
