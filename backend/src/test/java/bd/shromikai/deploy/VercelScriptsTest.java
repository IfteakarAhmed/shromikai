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
 * FR-85, ADR-0037: the rehearsal probes and the smoke test of the Vercel front door. {@code --list}
 * prints the steps and sends nothing. The smoke test never starts an analysis (no spend).
 */
@Tag("unit")
@Requirement("FR-85")
class VercelScriptsTest {

  private static final Path PROBE =
      Path.of("../scripts/probe-vercel.sh").toAbsolutePath().normalize();
  private static final Path SMOKE =
      Path.of("../scripts/smoke-vercel.sh").toAbsolutePath().normalize();

  private static String run(Path script, String... args) throws Exception {
    List<String> command = new ArrayList<>(List.of("bash", script.toString()));
    command.addAll(List.of(args));
    Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
    return out + "\nexit=" + p.exitValue();
  }

  @Test
  void theProbeListsEveryQuestionTheRehearsalMustAnswer() throws Exception {
    String out = run(PROBE, "--list", "https://example.vercel.app");

    assertThat(out)
        .contains("exit=0")
        .contains("delay 100 s")
        .contains("delay 115 s")
        .contains("delay 125 s")
        .contains("sse 200 s")
        .contains("body 1 MB")
        .contains("body 4 MB")
        .contains("body 5 MB")
        .contains("body 10 MB")
        .contains("blob 12 MB")
        .contains("client-ip headers")
        .contains("spoofed client-ip headers")
        .contains("per-ip limit")
        .contains("cache of an api answer")
        .contains("cookies and hsts");
  }

  @Test
  void theProbeSendsNothingWithList() throws Exception {
    String out = run(PROBE, "--list", "https://example.vercel.app");

    assertThat(out).doesNotContain("HTTP ").doesNotContain("PASS").doesNotContain("FAIL");
  }

  @Test
  void theProbeRefusesWithoutAnHttpsBaseUrl() throws Exception {
    assertThat(run(PROBE, "--list")).contains("usage").doesNotContain("exit=0");
    assertThat(run(PROBE, "--list", "ftp://x")).contains("usage").doesNotContain("exit=0");
  }

  @Test
  void theSmokeTestListsItsChecksAndNeverStartsAnAnalysis() throws Exception {
    String out = run(SMOKE, "--list", "https://example.vercel.app");
    String source = Files.readString(SMOKE, StandardCharsets.UTF_8);

    assertThat(out)
        .contains("exit=0")
        .contains("live-status")
        .contains("static replay files")
        .contains("meta through the rewrite")
        .contains("cookie flags")
        .contains("hsts");
    // no spend: the script has no request that starts an analysis or renders a memo
    assertThat(source).doesNotContain("/api/v1/analyses").doesNotContain("memos/render");
  }
}
