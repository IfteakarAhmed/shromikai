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
    Files.writeString(root.resolve(".gitignore"), ".env\n.stack-release\n");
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
  void watchOnceSwitchesToRecordedModeAfterFifteenMinutesNotReady() throws Exception {
    Files.writeString(
        root.resolve(".env"),
        Files.readString(root.resolve(".env")).replace("MODE=recorded", "MODE=live"));
    Files.writeString(
        root.resolve(".stack-notready-since"), "0\n"); // epoch: far longer than 15 min

    Result r = stack(Map.of("STACK_SIMULATE_READY", "fail"), "--dry-run", "watch", "--once");

    assertThat(r.exit()).isZero();
    assertThat(r.out()).contains("mode recorded").contains("notify");
  }
}
