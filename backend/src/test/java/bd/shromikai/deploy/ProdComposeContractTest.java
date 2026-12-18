package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

/**
 * FR-85, R-02, R-03, ADR-0037: the production compose file of the MacBook deployment keeps its
 * promises: pinned images, a health check, a restart policy and a memory limit on every service
 * that keeps running, one published port on the loopback address only, no literal secret, no Gemini
 * variable, no probe in the default start, and the deployment's pinned settings.
 */
@Tag("unit")
@Requirement("FR-85")
class ProdComposeContractTest {

  static final Path ROOT = Path.of("..");
  private static final Path COMPOSE = ROOT.resolve("docker-compose.prod.yml");
  private static final List<String> ONE_SHOT = List.of("corpus-init", "ollama-init");

  @SuppressWarnings("unchecked")
  static Map<String, Object> compose() throws IOException {
    try (InputStream in = Files.newInputStream(COMPOSE)) {
      return new Yaml().load(in);
    }
  }

  @SuppressWarnings("unchecked")
  static Map<String, Map<String, Object>> services() throws IOException {
    return (Map<String, Map<String, Object>>) compose().get("services");
  }

  @SuppressWarnings("unchecked")
  private static List<String> profiles(Map<String, Object> service) {
    Object value = service.get("profiles");
    return value == null ? List.of() : (List<String>) value;
  }

  @Test
  void shouldNotShareItsProjectNameAndVolumesWithTheDevelopmentCompose() throws IOException {
    assertThat(compose().get("name")).isEqualTo("shromikai-live");
    assertThat(compose().get("name"))
        .isNotEqualTo(
            new Yaml()
                .<Map<String, Object>>load(Files.readString(ROOT.resolve("docker-compose.yml")))
                .get("name"));
  }

  @Test
  void shouldHaveTheServicesOfTheDeployment() throws IOException {
    assertThat(services().keySet())
        .contains(
            "db", "corpus-init", "gotenberg", "backend", "edge", "ollama", "ollama-init", "probe");
  }

  @Test
  void shouldPinEveryImageWithoutFloatingTags() throws IOException {
    for (var entry : services().entrySet()) {
      Object image = entry.getValue().get("image");
      assertThat(image).as("image of %s", entry.getKey()).isNotNull();
      String tag = image.toString();
      assertThat(tag).as("tag of %s", entry.getKey()).doesNotEndWith(":latest").contains(":");
    }
  }

  @Test
  void shouldGiveEveryLongRunningServiceAHealthCheckARestartPolicyAndAMemoryLimit()
      throws IOException {
    for (var entry : services().entrySet()) {
      String name = entry.getKey();
      Map<String, Object> service = entry.getValue();
      if (ONE_SHOT.contains(name)) {
        assertThat(service.get("restart")).as("restart of one-shot %s", name).isEqualTo("no");
        continue;
      }
      assertThat(service).as("healthcheck of %s", name).containsKey("healthcheck");
      assertThat(service).as("mem_limit of %s", name).containsKey("mem_limit");
      if (profiles(service).contains("probe")) {
        continue; // rehearsal only
      }
      assertThat(service.get("restart")).as("restart of %s", name).isEqualTo("unless-stopped");
    }
  }

  /** Runs the backend health check with a fake curl that prints the URL it was asked to fetch. */
  private static String backendProbeUrl(String mode) throws Exception {
    @SuppressWarnings("unchecked")
    Map<String, Object> check = (Map<String, Object>) services().get("backend").get("healthcheck");
    @SuppressWarnings("unchecked")
    List<String> test = (List<String>) check.get("test");
    String command = test.get(1).replace("$$", "$"); // compose turns $$ into $
    Path bin = Files.createTempDirectory("fakecurl");
    Path curl = bin.resolve("curl");
    Files.writeString(curl, "#!/bin/sh\nfor last; do :; done\necho \"$last\"\n");
    curl.toFile().setExecutable(true);
    ProcessBuilder builder = new ProcessBuilder("/bin/sh", "-c", command);
    builder.environment().put("PATH", bin + ":" + System.getenv("PATH"));
    builder.environment().put("MODE", mode);
    builder.redirectErrorStream(true);
    Process process = builder.start();
    String out = new String(process.getInputStream().readAllBytes()).trim();
    process.waitFor();
    return out;
  }

  @Test
  void shouldProbeReadinessInLiveModeAndTheMetaEndpointInRecordedMode() throws Exception {
    // The readiness group is off with the fake-models profile (ReadinessConfigTest), so a recorded
    // stack would otherwise never turn healthy.
    assertThat(backendProbeUrl("live")).endsWith("/actuator/health/readiness");
    assertThat(backendProbeUrl("recorded")).endsWith("/api/v1/meta");
    assertThat(backendProbeUrl("")).endsWith("/api/v1/meta");
  }

  @Test
  @SuppressWarnings("unchecked")
  void shouldPublishOnlyLoopbackPorts_andOnlyTheEdgeInTheDefaultStart() throws IOException {
    for (var entry : services().entrySet()) {
      List<String> ports = (List<String>) entry.getValue().getOrDefault("ports", List.of());
      for (String port : ports) {
        assertThat(port).as("port of %s", entry.getKey()).startsWith("127.0.0.1:");
      }
      if (profiles(entry.getValue()).isEmpty() && !entry.getKey().equals("edge")) {
        assertThat(ports).as("ports of %s", entry.getKey()).isEmpty();
      }
    }
    assertThat((List<String>) services().get("edge").get("ports"))
        .containsExactly("127.0.0.1:8088:8080");
    assertThat(services().get("db")).doesNotContainKey("ports");
  }

  @Test
  @SuppressWarnings("unchecked")
  void shouldHoldNoLiteralSecret() throws IOException {
    Pattern secret = Pattern.compile("(PASSWORD|SECRET|API_KEY|TOKEN)");
    for (var entry : services().entrySet()) {
      Object env = entry.getValue().get("environment");
      if (!(env instanceof Map<?, ?> map)) {
        continue;
      }
      for (var variable : ((Map<String, Object>) map).entrySet()) {
        if (secret.matcher(variable.getKey()).find()) {
          assertThat(String.valueOf(variable.getValue()))
              .as("%s of %s", variable.getKey(), entry.getKey())
              .startsWith("${");
        }
      }
    }
  }

  @Test
  void shouldKeepGeminiOutOfTheDeployment() throws IOException {
    String text = Files.readString(COMPOSE);
    String example = Files.readString(ROOT.resolve("deploy/mac.env.example"));
    String entry = Files.readString(ROOT.resolve("deploy/mac/backend-entrypoint.sh"));

    assertThat(text).doesNotContainIgnoringCase("gemini");
    assertThat(example).doesNotContainPattern("(?m)^GEMINI");
    // the entrypoint only removes Gemini variables, it never sets one
    assertThat(entry).doesNotContainPattern("export\\s+GEMINI");
  }

  @Test
  void shouldNotStartTheProbeOrOpenARouteToItByDefault() throws IOException {
    assertThat(profiles(services().get("probe"))).containsExactly("probe");
    @SuppressWarnings("unchecked")
    Map<String, Object> edgeEnv = (Map<String, Object>) services().get("edge").get("environment");
    assertThat(String.valueOf(edgeEnv.get("EDGE_PROBE"))).isEqualTo("${EDGE_PROBE:-0}");
    String nginx = Files.readString(ROOT.resolve("deploy/mac/edge/nginx.conf"));
    assertThat(nginx).doesNotContain("__probe").contains("include /etc/nginx/probe/*.conf;");
  }

  @Test
  @SuppressWarnings("unchecked")
  void shouldPinTheSettingsTheDeploymentDependsOn() throws IOException {
    Map<String, Object> env = (Map<String, Object>) services().get("backend").get("environment");

    assertThat(env.get("SHROMIKAI_MODELS_LOCALPIITIMEOUT")).isEqualTo("120s");
    assertThat(String.valueOf(env.get("SHROMIKAI_INTAKE_MAXTEXTCHARACTERS"))).isEqualTo("5000");
    assertThat(String.valueOf(env.get("SHROMIKAI_AUTH_HSTS"))).isEqualTo("true");
    assertThat(String.valueOf(env.get("SHROMIKAI_BUDGET_DAILYUSD"))).contains(":-1.50}");
    assertThat(String.valueOf(env.get("SHROMIKAI_BUDGET_PERANALYSISUSD"))).contains(":-0.60}");
    assertThat(String.valueOf(env.get("SHROMIKAI_PRIVACY_MAXCONCURRENTREDACTIONS")))
        .contains(":-1}");
    assertThat(String.valueOf(env.get("MODE"))).isEqualTo("${MODE:-recorded}");
  }

  @Test
  void shouldKeepSecretsAndTheCorpusDumpOutOfGit() throws IOException {
    String ignore = Files.readString(ROOT.resolve(".gitignore"));
    String example = Files.readString(ROOT.resolve("deploy/mac.env.example"));

    assertThat(ignore).contains("\n.env\n").contains("deploy/corpus.dump");
    for (String name : List.of("DB_PASSWORD", "JWT_SECRET", "DEMO_PASSWORD", "ANTHROPIC_API_KEY")) {
      assertThat(example).containsPattern("(?m)^" + name + "=$");
    }
  }

  @Test
  void shouldRunTheEdgeWithoutAnAccessLogAndWithoutBufferingTheEventStream() throws IOException {
    String nginx = Files.readString(ROOT.resolve("deploy/mac/edge/nginx.conf"));

    assertThat(nginx).contains("access_log off;").doesNotContain("access_log /");
    assertThat(nginx).contains("proxy_buffering off;").contains("client_max_body_size 11m;");
    assertThat(nginx).doesNotContain("/swagger-ui").doesNotContain("/v3/api-docs");
  }

  @Test
  @SuppressWarnings("unchecked")
  void shouldKeepTheDockerOllamaFallbackWithoutAHostPortSoItNeverCollidesWithTheNativeServer()
      throws IOException {
    Map<String, Object> ollama = services().get("ollama");
    Map<String, Object> init = services().get("ollama-init");

    assertThat(profiles(ollama)).containsExactly("docker-ollama");
    assertThat(profiles(init)).containsExactly("docker-ollama");
    // the native server of the LaunchAgent owns 127.0.0.1:11434 (ADR-0037); the container is
    // reached by the backend over the internal network only
    assertThat(ollama).doesNotContainKey("ports");
    assertThat(ollama.get("mem_limit")).isEqualTo("9g");
    // the backend never waits for it: with the native runtime the profile is not started
    Map<String, Object> backend = services().get("backend");
    assertThat((Map<String, Object>) backend.get("depends_on")).doesNotContainKey("ollama");
    assertThat(String.valueOf(init.get("entrypoint"))).contains("bge-m3").contains("qwen2.5");
  }

  @Test
  @SuppressWarnings("unchecked")
  void shouldGiveTheEdgeTheModeAndTheProbeExpiryItNeedsToRefuseAPublicProbe() throws IOException {
    Map<String, Object> env = (Map<String, Object>) services().get("edge").get("environment");

    assertThat(env).containsKeys("MODE", "EDGE_PROBE", "EDGE_PROBE_UNTIL");
    assertThat(String.valueOf(env.get("EDGE_PROBE"))).contains(":-0");
  }

  @Test
  void shouldTagTheEdgeImageWithItsOwnReleaseSoTheEdgeCanBeRebuiltAlone() throws IOException {
    Map<String, Object> edge = services().get("edge");

    assertThat(String.valueOf(edge.get("image"))).contains("${EDGE_RELEASE:-${RELEASE:-dev}}");
    assertThat(services().get("backend").get("image").toString()).contains("${RELEASE:-dev}");
  }
}
