package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, ADR-0037: the watchdog ({@code stack.sh watch}) runs as a LaunchAgent that starts at login
 * (no auto-login: FileVault) and is restarted if it dies. The template is pinned here; {@code
 * scripts/watch-agent.sh --dry-run} prints the commands and changes nothing.
 */
@Tag("unit")
@Requirement("FR-85")
class WatchdogAgentTest {

  private static final Path PLIST =
      Path.of("../deploy/mac/com.shromikai.watchdog.plist").toAbsolutePath().normalize();
  private static final Path SCRIPT =
      Path.of("../scripts/watch-agent.sh").toAbsolutePath().normalize();

  private static String plist() throws Exception {
    return Files.readString(PLIST, StandardCharsets.UTF_8);
  }

  @Test
  void shouldRunTheWatchLoopOfTheStackScriptFromTheRepositoryRoot() throws Exception {
    String text = plist();

    assertThat(text).contains("<string>com.shromikai.watchdog</string>");
    assertThat(text).contains("__ROOT__/scripts/stack.sh");
    assertThat(text).containsPattern("<string>watch</string>");
    assertThat(text).doesNotContain("--once");
    assertThat(text).containsPattern("<key>WorkingDirectory</key>\\s*<string>__ROOT__</string>");
  }

  @Test
  void shouldStartAtLoginAndComeBackAfterACrashButNotInALoop() throws Exception {
    String text = plist();

    assertThat(text).containsPattern("<key>RunAtLoad</key>\\s*<true/>");
    assertThat(text).containsPattern("<key>KeepAlive</key>\\s*<true/>");
    assertThat(text).contains("<key>ThrottleInterval</key>");
    assertThat(text).contains("__HOME__/Library/Logs/shromikai-watchdog.log");
  }

  @Test
  void shouldFindDockerAndTailscaleWithoutALoginShell() throws Exception {
    String text = plist();

    assertThat(text).contains("<key>PATH</key>");
    assertThat(text).contains("/opt/homebrew/bin").contains("/usr/local/bin");
    assertThat(text).contains("/Applications/Docker.app/Contents/Resources/bin");
  }

  @Test
  void shouldHoldNoSecretAndNoUserName() throws Exception {
    assertThat(plist())
        .doesNotContainIgnoringCase("ifteakar")
        .doesNotContainIgnoringCase("password")
        .doesNotContainIgnoringCase("api_key");
  }

  private static String run(String... args) throws Exception {
    List<String> command = new ArrayList<>(List.of("bash", SCRIPT.toString()));
    command.addAll(List.of(args));
    Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
    return out + "\nexit=" + p.exitValue();
  }

  @Test
  void aDryRunInstallPrintsTheCommandsAndChangesNothing() throws Exception {
    String out = run("--dry-run", "install");

    assertThat(out)
        .contains("launchctl bootstrap gui/")
        .contains("Library/LaunchAgents/com.shromikai.watchdog.plist")
        .contains("exit=0");
  }

  @Test
  void installRefusesWhileAWatchLoopRunsSomewhereElse() throws Exception {
    String out = run("--dry-run", "check");

    assertThat(out).contains("stack.sh watch").contains("one watchdog").contains("exit=0");
  }

  @Test
  void anUnknownCommandIsRefused() throws Exception {
    assertThat(run("--dry-run", "frobnicate"))
        .contains("usage: scripts/watch-agent.sh")
        .doesNotContain("exit=0");
  }
}
