package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-85, ADR-0037: {@code scripts/stack.sh --dry-run} prints what it would run and never runs it.
 * The tests pin the rules of the MacBook deployment: at least 10 GB of disk free, no volume is ever
 * deleted, a dirty tree is never deployed, a failed readiness rolls back, a mode switch edits only
 * the {@code MODE} line of {@code .env}, and no secret is printed. The script lives in the
 * repository; the project it works on is a temporary directory ({@code STACK_ROOT}).
 */
@Tag("unit")
@Requirement("FR-85")
class StackScriptTest {

  private static final Path SCRIPT = Path.of("../scripts/stack.sh").toAbsolutePath().normalize();

  @TempDir Path root;

  record Result(int exit, String out, String err) {}

  @BeforeEach
  void project() throws Exception {
    Files.writeString(
        root.resolve(".env"),
        String.join(
            "\n",
            "DB_PASSWORD=invented-db-pass",
            "JWT_SECRET=test-only-secret-0123456789-abcdefghijklmnop",
            "DEMO_PASSWORD=invented-demo-pass",
            "CORS_ORIGINS=https://example.test",
            "ANTHROPIC_API_KEY=sk-invented-key",
            "MODE=recorded",
            "SHROMIKAI_BUDGET_DAILYUSD=1.50",
            "SHROMIKAI_BUDGET_PERANALYSISUSD=0.60",
            "")); // a final newline
    Files.writeString(root.resolve("docker-compose.prod.yml"), "services: {}\n");
    Files.createDirectories(root.resolve("deploy"));
    Files.writeString(root.resolve("deploy/corpus.dump"), "x");
    git("init", "-q");
    git("config", "user.email", "t@example.test");
    git("config", "user.name", "t");
    Files.writeString(
        root.resolve(".gitignore"),
        ".env\n.stack-release\n.stack-edge-release\n.stack-busy\n.stack-stopped\n.stack-notified-*\n");
    git("add", "-A");
    git("commit", "-q", "-m", "init");
  }

  private void git(String... args) throws Exception {
    List<String> command = new java.util.ArrayList<>(List.of("git", "-C", root.toString()));
    command.addAll(List.of(args));
    Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
    p.getInputStream().readAllBytes();
    assertThat(p.waitFor(20, TimeUnit.SECONDS)).isTrue();
  }

  private Result stack(Map<String, String> env, String... args)
      throws IOException, InterruptedException {
    List<String> command = new java.util.ArrayList<>(List.of("bash", SCRIPT.toString()));
    command.addAll(List.of(args));
    ProcessBuilder pb = new ProcessBuilder(command);
    pb.environment().put("STACK_ROOT", root.toString());
    pb.environment().put("STACK_FREE_GB", "50");
    pb.environment().put("STACK_SKIP_HOST_CHECKS", "1");
    pb.environment().putAll(env);
    Process process = pb.start();
    assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
    return new Result(
        process.exitValue(),
        new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8),
        new String(process.getErrorStream().readAllBytes(), StandardCharsets.UTF_8));
  }

  @Test
  void upPrintsTheComposeCommandAndRunsNothing() throws Exception {
    Result r = stack(Map.of(), "--dry-run", "up");

    assertThat(r.exit()).isZero();
    assertThat(r.out()).contains("docker compose").contains("up -d");
    assertThat(r.out()).contains("backend").contains("edge");
  }

  @Test
  void downNeverDeletesAVolume() throws Exception {
    Result r = stack(Map.of(), "--dry-run", "down");

    assertThat(r.exit()).isZero();
    assertThat(r.out()).contains("down");
    assertThat(r.out()).doesNotContain(" -v").doesNotContain("--volumes");
  }

  @Test
  void downAlsoStopsTheServicesOfEveryProfile() throws Exception {
    // compose ignores a profile service on "down" unless the profile is enabled, which would leave
    // the container Ollama running after a stop
    Result r = stack(Map.of(), "--dry-run", "down");

    assertThat(r.out()).contains("--profile *").contains(" down");
  }

  @Test
  void refusesToStartBelowTenGigabytesFree() throws Exception {
    Result r = stack(Map.of("STACK_FREE_GB", "9"), "--dry-run", "up");

    assertThat(r.exit()).isNotZero();
    assertThat(r.err()).contains("10 GB");
  }

  @Test
  void refusesLiveModeWithoutTheKeyOrTheCaps() throws Exception {
    Files.writeString(
        root.resolve(".env"),
        Files.readString(root.resolve(".env"))
            .replace("MODE=recorded", "MODE=live")
            .replace("ANTHROPIC_API_KEY=sk-invented-key\n", ""));

    Result r = stack(Map.of(), "--dry-run", "up");

    assertThat(r.exit()).isNotZero();
    assertThat(r.err()).contains("ANTHROPIC_API_KEY");
    assertThat(r.err()).doesNotContain("invented");
  }

  @Test
  void aDryRunModeSwitchChangesNothing() throws Exception {
    String before = Files.readString(root.resolve(".env"));

    Result r = stack(Map.of(), "--dry-run", "mode", "live");

    assertThat(r.exit()).isZero();
    assertThat(Files.readString(root.resolve(".env"))).isEqualTo(before);
    assertThat(r.out()).contains("MODE=live").doesNotContain("invented").doesNotContain("sk-");
  }

  @Test
  void modeEditsOnlyTheModeLineAndKeepsEverythingElse() throws Exception {
    String before = Files.readString(root.resolve(".env"));

    Result r = stack(Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "ok"), "mode", "live");

    assertThat(r.exit()).isZero();
    assertThat(Files.readString(root.resolve(".env")))
        .isEqualTo(before.replace("MODE=recorded", "MODE=live"));
    assertThat(r.out()).doesNotContain("invented").doesNotContain("sk-");
  }

  @Test
  void modeRejectsAnythingButLiveOrRecorded() throws Exception {
    assertThat(stack(Map.of(), "--dry-run", "mode", "prod").exit()).isNotZero();
    assertThat(stack(Map.of(), "--dry-run", "mode").exit()).isNotZero();
  }

  @Test
  void deployRefusesADirtyTree() throws Exception {
    Files.writeString(root.resolve("changed.txt"), "uncommitted");

    Result r = stack(Map.of(), "--dry-run", "deploy");

    assertThat(r.exit()).isNotZero();
    assertThat(r.err()).contains("uncommitted");
  }

  @Test
  void deployBuildsOnlyTheBackendAndTheEdgeFromTheCommit() throws Exception {
    Result r = stack(Map.of("STACK_SIMULATE_READY", "ok"), "--dry-run", "deploy");

    assertThat(r.exit()).isZero();
    assertThat(r.out()).contains("build backend edge");
    assertThat(r.out()).contains("up -d --no-deps backend edge");
    assertThat(r.out()).doesNotContain("db ").doesNotContain("ollama").doesNotContain("down");
  }

  @Test
  void deployRollsBackToThePreviousReleaseWhenReadinessFails() throws Exception {
    Files.writeString(root.resolve(".stack-release"), "abc1234\n");

    Result r = stack(Map.of("STACK_SIMULATE_READY", "fail"), "--dry-run", "deploy");

    assertThat(r.exit()).isNotZero();
    assertThat(r.out()).contains("RELEASE=abc1234").contains("rolling back");
    assertThat(Files.readString(root.resolve(".stack-release")).strip()).isEqualTo("abc1234");
  }

  @Test
  void neverPrintsASecret() throws Exception {
    for (String[] args :
        new String[][] {{"--dry-run", "up"}, {"--dry-run", "status"}, {"--dry-run", "deploy"}}) {
      Result r = stack(Map.of("STACK_SIMULATE_READY", "ok"), args);
      for (String secret :
          new String[] {
            "sk-invented-key", "invented-db-pass", "invented-demo-pass", "test-only-secret"
          }) {
        assertThat(r.out()).doesNotContain(secret);
        assertThat(r.err()).doesNotContain(secret);
      }
    }
  }

  @Test
  void watchOnceSwitchesToRecordedModeAfterFifteenMinutesNotReadyWhenTheContainerOllamaRuns()
      throws Exception {
    // recorded mode replays only with CPU embeddings, which the container Ollama provides
    Files.writeString(
        root.resolve(".env"),
        Files.readString(root.resolve(".env")).replace("MODE=recorded", "MODE=live")
            + "COMPOSE_PROFILES=docker-ollama\n");
    Files.writeString(
        root.resolve(".stack-notready-since"), "0\n"); // epoch: far longer than 15 min

    Result r = stack(Map.of("STACK_SIMULATE_READY", "fail"), "--dry-run", "watch", "--once");

    assertThat(r.exit()).isZero();
    assertThat(r.out()).contains("mode recorded").contains("notify");
  }

  @Test
  void runtimeDockerSwitchesOnlyTheOllamaUrlAndTheProfileAndSaysWhatToDoWithTheNativeServer()
      throws Exception {
    String before = Files.readString(root.resolve(".env"));

    Result dry = stack(Map.of(), "--dry-run", "runtime", "docker");

    assertThat(dry.exit()).isZero();
    assertThat(Files.readString(root.resolve(".env"))).isEqualTo(before);
    assertThat(dry.out())
        .contains("OLLAMA_URL=http://ollama:11434")
        .contains("COMPOSE_PROFILES=docker-ollama")
        .contains("12 GiB")
        .contains("scripts/ollama-agent.sh stop")
        .doesNotContain("invented")
        .doesNotContain("sk-");

    Result real =
        stack(Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "ok"), "runtime", "docker");

    assertThat(real.exit()).isZero();
    String after = Files.readString(root.resolve(".env"));
    assertThat(after).contains("OLLAMA_URL=http://ollama:11434\n");
    assertThat(after).contains("COMPOSE_PROFILES=docker-ollama\n");
    assertThat(after)
        .contains("DB_PASSWORD=invented-db-pass\n")
        .contains("MODE=recorded\n")
        .contains("ANTHROPIC_API_KEY=sk-invented-key\n");
  }

  @Test
  void runtimeNativePointsTheBackendAtTheHostAndDropsTheDockerOllamaProfile() throws Exception {
    stack(Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "ok"), "runtime", "docker");

    Result r =
        stack(Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "ok"), "runtime", "native");

    assertThat(r.exit()).isZero();
    String env = Files.readString(root.resolve(".env"));
    assertThat(env).contains("OLLAMA_URL=http://host.docker.internal:11434\n");
    assertThat(env).doesNotContain("docker-ollama");
    assertThat(r.out()).contains("scripts/ollama-agent.sh");
  }

  @Test
  void runtimeRefusesAnythingButNativeOrDocker() throws Exception {
    Result r = stack(Map.of(), "--dry-run", "runtime", "metal");

    assertThat(r.exit()).isNotZero();
    assertThat(r.err()).contains("usage: stack.sh runtime native|docker");
  }

  @Test
  void pressureIsOkBelowTheThresholdsAndExitsZero() throws Exception {
    Result r =
        stack(
            Map.of("STACK_SIMULATE_SWAP_MB", "1200", "STACK_SIMULATE_PRESSURE_LEVEL", "1"),
            "pressure");

    assertThat(r.exit()).isZero();
    assertThat(r.out()).contains("swap used: 1200 MiB OK").contains("memory pressure: normal OK");
  }

  @Test
  void pressureWarnsAtFourGibOfSwapAndAlertsAtEightGib() throws Exception {
    Result warn =
        stack(
            Map.of("STACK_SIMULATE_SWAP_MB", "4096", "STACK_SIMULATE_PRESSURE_LEVEL", "1"),
            "pressure");
    Result alert =
        stack(
            Map.of("STACK_SIMULATE_SWAP_MB", "8192", "STACK_SIMULATE_PRESSURE_LEVEL", "1"),
            "pressure");

    assertThat(warn.exit()).isEqualTo(1);
    assertThat(warn.out()).contains("swap used: 4096 MiB WARN");
    assertThat(alert.exit()).isEqualTo(2);
    assertThat(alert.out()).contains("swap used: 8192 MiB ALERT");
  }

  @Test
  void pressureFollowsTheSystemMemoryPressureLevel() throws Exception {
    Result warn =
        stack(
            Map.of("STACK_SIMULATE_SWAP_MB", "0", "STACK_SIMULATE_PRESSURE_LEVEL", "2"),
            "pressure");
    Result alert =
        stack(
            Map.of("STACK_SIMULATE_SWAP_MB", "0", "STACK_SIMULATE_PRESSURE_LEVEL", "4"),
            "pressure");

    assertThat(warn.exit()).isEqualTo(1);
    assertThat(warn.out()).contains("memory pressure: warning WARN");
    assertThat(alert.exit()).isEqualTo(2);
    assertThat(alert.out()).contains("memory pressure: critical ALERT");
  }

  @Test
  void statusIncludesThePressureCheckAndTheThresholds() throws Exception {
    Result r = stack(Map.of(), "--dry-run", "status");

    assertThat(r.out()).contains("memory_pressure").contains("vm.swapusage");
  }

  @Test
  void watchOnceNeverSwitchesToRecordedModeWithTheNativeOllamaBecauseItWouldAnswerNotRecorded()
      throws Exception {
    Files.writeString(
        root.resolve(".env"),
        Files.readString(root.resolve(".env")).replace("MODE=recorded", "MODE=live"));
    Files.writeString(root.resolve(".stack-notready-since"), "0\n");

    Result r = stack(Map.of("STACK_SIMULATE_READY", "fail"), "--dry-run", "watch", "--once");

    assertThat(r.exit()).isZero();
    assertThat(r.out()).doesNotContain("mode recorded");
    assertThat(r.out()).contains("notify").contains("recorded replay");
  }

  private String env() throws Exception {
    return Files.readString(root.resolve(".env"));
  }

  private static final Map<String, String> NO_DOCKER =
      Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "ok");

  @Test
  void probeOnIsTimeBoxedAndFlagsTheExpiryInTheEnvFile() throws Exception {
    long before = java.time.Instant.now().getEpochSecond();

    Result r = stack(NO_DOCKER, "probe", "on");

    assertThat(r.exit()).isZero();
    assertThat(env()).contains("EDGE_PROBE=1\n");
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile("EDGE_PROBE_UNTIL=(\\d+)").matcher(env());
    assertThat(m.find()).isTrue();
    long until = Long.parseLong(m.group(1));
    assertThat(until).isBetween(before + 30 * 60 - 5, before + 30 * 60 + 60);
    assertThat(r.out()).contains("30 minutes").contains("PUBLIC");
  }

  @Test
  void probeOnTakesAnExplicitNumberOfMinutesUpToTwoHours() throws Exception {
    assertThat(stack(NO_DOCKER, "--dry-run", "probe", "on", "45").out()).contains("45 minutes");
    assertThat(stack(NO_DOCKER, "probe", "on", "121").exit()).isNotZero();
    assertThat(stack(NO_DOCKER, "probe", "on", "0").exit()).isNotZero();
    assertThat(stack(NO_DOCKER, "probe", "on", "soon").exit()).isNotZero();
    assertThat(env()).doesNotContain("EDGE_PROBE=1");
  }

  @Test
  void probeOnIsRefusedInLiveMode() throws Exception {
    Files.writeString(root.resolve(".env"), env().replace("MODE=recorded", "MODE=live"));
    String before = env();

    Result r = stack(NO_DOCKER, "probe", "on");

    assertThat(r.exit()).isNotZero();
    assertThat(r.err()).contains("refused in live mode");
    assertThat(env()).isEqualTo(before);
  }

  @Test
  void switchingToLiveModeFirstClosesTheProbe() throws Exception {
    stack(NO_DOCKER, "probe", "on");

    Result r = stack(NO_DOCKER, "mode", "live");

    assertThat(r.exit()).isZero();
    assertThat(env()).contains("EDGE_PROBE=0\n").contains("MODE=live\n");
    assertThat(r.out()).contains("probe closed");
  }

  @Test
  void probeOffAndDownCloseTheProbeAndForgetTheExpiry() throws Exception {
    stack(NO_DOCKER, "probe", "on");
    stack(NO_DOCKER, "probe", "off");
    assertThat(env()).contains("EDGE_PROBE=0\n").doesNotContain("EDGE_PROBE_UNTIL=1");

    stack(NO_DOCKER, "probe", "on");
    stack(NO_DOCKER, "down");
    assertThat(env()).contains("EDGE_PROBE=0\n");
  }

  @Test
  void statusFlagsAnOpenProbeLoudlyAndNamesTheMinutesLeft() throws Exception {
    stack(NO_DOCKER, "probe", "on", "20");

    Result r = stack(NO_DOCKER, "--dry-run", "status");

    assertThat(r.out()).contains("probe: ON until").contains("PUBLIC").contains("probe off");
    stack(NO_DOCKER, "probe", "off");
    assertThat(stack(NO_DOCKER, "--dry-run", "status").out()).contains("probe: off");
  }

  @Test
  void statusSaysWhenTheProbeExpiryHasPassedButTheFlagIsStillSet() throws Exception {
    Files.writeString(root.resolve(".env"), env() + "EDGE_PROBE=1\nEDGE_PROBE_UNTIL=1000000000\n");

    Result r = stack(NO_DOCKER, "--dry-run", "status");

    assertThat(r.out()).contains("probe: EXPIRED").contains("probe off");
  }

  @Test
  void watchOnceClosesAnExpiredProbe() throws Exception {
    Files.writeString(root.resolve(".env"), env() + "EDGE_PROBE=1\nEDGE_PROBE_UNTIL=1000000000\n");

    Result r = stack(NO_DOCKER, "watch", "--once");

    assertThat(r.exit()).isZero();
    assertThat(env()).contains("EDGE_PROBE=0\n");
  }

  @Test
  void upNeverStartsWithAProbeThatIsStillSetInLiveMode() throws Exception {
    Files.writeString(
        root.resolve(".env"),
        env().replace("MODE=recorded", "MODE=live")
            + "EDGE_PROBE=1\nEDGE_PROBE_UNTIL=9999999999\n");

    Result r = stack(Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "ok"), "up");

    assertThat(env()).contains("EDGE_PROBE=0\n");
    assertThat(r.out()).contains("probe closed");
  }

  @Test
  void statusSaysThereIsNoCapInRecordedModeInsteadOfPrintingTheEnvValue() throws Exception {
    Result r = stack(NO_DOCKER, "--dry-run", "status");

    assertThat(r.out()).contains("daily cap: none in recorded mode");
    assertThat(r.out()).doesNotContain("daily cap: 1.50");
  }

  @Test
  void statusPrintsTheCapInForceInLiveMode() throws Exception {
    Files.writeString(root.resolve(".env"), env().replace("MODE=recorded", "MODE=live"));

    Result r = stack(NO_DOCKER, "--dry-run", "status");

    assertThat(r.out()).contains("daily cap: US$1.50").contains("per analysis: US$0.60");
  }

  @Test
  void everyComposeCallUsesTheRecordedReleasesNotTheDevTag() throws Exception {
    // without this, reload, mode and probe on silently started (and built) the "dev" images
    Files.writeString(root.resolve(".stack-release"), "abc1234\n");
    Files.writeString(root.resolve(".stack-edge-release"), "def5678\n");

    Result r = stack(Map.of(), "--dry-run", "reload");

    assertThat(r.out()).contains("RELEASE=abc1234").contains("EDGE_RELEASE=def5678");
  }

  @Test
  void theEdgeFollowsTheBackendReleaseWhenItHasNoReleaseOfItsOwn() throws Exception {
    Files.writeString(root.resolve(".stack-release"), "abc1234\n");

    Result r = stack(Map.of(), "--dry-run", "reload");

    assertThat(r.out()).contains("RELEASE=abc1234").contains("EDGE_RELEASE=abc1234");
  }

  @Test
  void upRecordsTheReleaseItStarted() throws Exception {
    Result r = stack(NO_DOCKER, "up");

    assertThat(r.exit()).isZero();
    String sha = Files.readString(root.resolve(".stack-release")).strip();
    assertThat(sha).matches("[0-9a-f]{7,}");
    assertThat(Files.readString(root.resolve(".stack-edge-release")).strip()).isEqualTo(sha);
  }

  @Test
  void deployEdgeBuildsAndRestartsOnlyTheEdgeAndRecordsItsRelease() throws Exception {
    Files.writeString(root.resolve(".stack-release"), "abc1234\n");

    Result dry = stack(NO_DOCKER, "--dry-run", "deploy-edge");
    assertThat(dry.exit()).isZero();
    assertThat(dry.out()).contains("build edge").contains("up -d --no-deps edge");
    assertThat(dry.out()).doesNotContain("build backend").doesNotContain("--no-deps backend");

    Result real = stack(NO_DOCKER, "deploy-edge");
    assertThat(real.exit()).isZero();
    assertThat(Files.readString(root.resolve(".stack-edge-release")).strip())
        .matches("[0-9a-f]{7,}");
    assertThat(Files.readString(root.resolve(".stack-release")).strip()).isEqualTo("abc1234");
  }

  @Test
  void deployEdgeRefusesADirtyTree() throws Exception {
    Files.writeString(root.resolve("dirty.txt"), "x");

    Result r = stack(NO_DOCKER, "--dry-run", "deploy-edge");

    assertThat(r.exit()).isNotZero();
    assertThat(r.err()).contains("uncommitted");
  }

  @Test
  void watchOnceLeavesAStackAloneThatWasStoppedOnPurpose() throws Exception {
    stack(NO_DOCKER, "down");
    assertThat(root.resolve(".stack-stopped")).exists();

    Result r =
        stack(Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "fail"), "watch", "--once");

    assertThat(r.exit()).isZero();
    assertThat(r.out()).contains("stopped on purpose").doesNotContain("compose up");
    stack(NO_DOCKER, "up");
    assertThat(root.resolve(".stack-stopped")).doesNotExist();
    assertThat(
            stack(Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "fail"), "watch", "--once")
                .out())
        .contains("compose up -d db gotenberg backend edge");
  }

  @Test
  void watchOnceLeavesARunningOperationAloneButNotAStaleOne() throws Exception {
    Map<String, String> notReady = Map.of("STACK_NO_DOCKER", "1", "STACK_SIMULATE_READY", "fail");
    Files.writeString(root.resolve(".stack-busy"), java.time.Instant.now().getEpochSecond() + "\n");

    Result fresh = stack(notReady, "watch", "--once");
    assertThat(fresh.out()).contains("an operation is running").doesNotContain("compose up");

    Files.writeString(root.resolve(".stack-busy"), "0\n"); // a crashed operation left it behind
    Result stale = stack(notReady, "watch", "--once");
    assertThat(stale.out()).contains("compose up -d db gotenberg backend edge");
  }

  @Test
  void aCommandThatChangesTheStackMarksItselfBusyAndCleansUp() throws Exception {
    Result r = stack(NO_DOCKER, "reload");

    assertThat(r.exit()).isZero();
    assertThat(root.resolve(".stack-busy")).doesNotExist();
  }

  @Test
  void theBatteryNoticeComesAtMostOnceEveryThirtyMinutes() throws Exception {
    Path log = root.resolve("notices.log");
    Map<String, String> onBattery =
        Map.of(
            "STACK_NO_DOCKER", "1",
            "STACK_SIMULATE_READY", "ok",
            "STACK_SKIP_HOST_CHECKS", "0",
            "STACK_SIMULATE_BATTERY", "1",
            "STACK_NOTIFY_LOG", log.toString());

    stack(onBattery, "watch", "--once");
    stack(onBattery, "watch", "--once");
    assertThat(Files.readAllLines(log)).hasSize(1).first().asString().contains("battery");

    Files.writeString(root.resolve(".stack-notified-battery"), "0\n"); // thirty minutes have passed
    stack(onBattery, "watch", "--once");
    assertThat(Files.readAllLines(log)).hasSize(2);
  }
}
