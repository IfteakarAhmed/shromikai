package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, ADR-0037: the native Ollama of the MacBook deployment has one launch method, a LaunchAgent
 * on the default port 11434 with the parallelism and keep-alive of the measurement. The template is
 * pinned here; {@code scripts/ollama-agent.sh --dry-run} prints the commands and changes nothing.
 */
@Tag("unit")
@Requirement("FR-85")
class OllamaAgentTest {

  private static final Path PLIST =
      Path.of("../deploy/mac/com.shromikai.ollama.plist").toAbsolutePath().normalize();
  private static final Path SCRIPT =
      Path.of("../scripts/ollama-agent.sh").toAbsolutePath().normalize();

  private static String plist() throws Exception {
    return Files.readString(PLIST, StandardCharsets.UTF_8);
  }

  private static String stringFor(String text, String key) {
    java.util.regex.Matcher m =
        java.util.regex.Pattern.compile(
                "<key>" + java.util.regex.Pattern.quote(key) + "</key>\\s*<string>([^<]*)</string>")
            .matcher(text);
    assertThat(m.find()).as("key %s", key).isTrue();
    return m.group(1);
  }

  @Test
  void shouldRunTheMeasuredServerOnTheDefaultPortWithTheMeasuredSettings() throws Exception {
    String text = plist();

    assertThat(stringFor(text, "OLLAMA_HOST")).isEqualTo("127.0.0.1:11434");
    assertThat(stringFor(text, "OLLAMA_NUM_PARALLEL")).isEqualTo("2");
    assertThat(stringFor(text, "OLLAMA_KEEP_ALIVE")).isEqualTo("-1");
    assertThat(stringFor(text, "OLLAMA_MAX_LOADED_MODELS")).isEqualTo("2");
    // the Homebrew binary of the measurement, not the older one inside Ollama.app
    assertThat(text)
        .contains("<string>/opt/homebrew/bin/ollama</string>")
        .contains("<string>serve</string>");
    assertThat(text).doesNotContain("11436");
  }

  @Test
  void shouldStartAtLoginAndComeBackAfterACrashButNotInALoop() throws Exception {
    String text = plist();

    assertThat(text).containsPattern("<key>RunAtLoad</key>\\s*<true/>");
    assertThat(text).containsPattern("<key>KeepAlive</key>\\s*<true/>");
    assertThat(text).contains("<key>ThrottleInterval</key>");
    assertThat(stringFor(text, "Label")).isEqualTo("com.shromikai.ollama");
    assertThat(text).contains("__HOME__/Library/Logs/shromikai-ollama.log");
  }

  @Test
  void shouldHoldNoSecretAndNoUserName() throws Exception {
    assertThat(plist())
        .doesNotContainIgnoringCase("ifteakar")
        .doesNotContainIgnoringCase("password");
  }

  private static String run(String... args) throws Exception {
    java.util.List<String> command =
        new java.util.ArrayList<>(java.util.List.of("bash", SCRIPT.toString()));
    command.addAll(java.util.List.of(args));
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
        .contains("Library/LaunchAgents/com.shromikai.ollama.plist")
        .contains("exit=0");
    assertThat(out).doesNotContain("password");
  }

  @Test
  void theCheckNamesTheOtherLaunchMethodsThatWouldStartASecondServer() throws Exception {
    String out = run("--dry-run", "check");

    assertThat(out)
        .contains("Ollama.app")
        .contains("brew services")
        .contains("Login Items")
        .contains("exit=0");
  }

  @Test
  void anUnknownCommandIsRefused() throws Exception {
    assertThat(run("--dry-run", "frobnicate"))
        .contains("usage: scripts/ollama-agent.sh")
        .doesNotContain("exit=0");
  }
}
