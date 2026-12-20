package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** FR-85, ADR-0037: the drill poller only reads; it names what it watches and needs a label. */
@Tag("unit")
@Requirement("FR-85")
class DrillPollTest {

  private static final Path SCRIPT =
      Path.of("../scripts/drill-poll.sh").toAbsolutePath().normalize();

  private static String run(List<String> env, String... args) throws Exception {
    List<String> command = new ArrayList<>(List.of("env"));
    command.addAll(env);
    command.addAll(List.of("bash", SCRIPT.toString()));
    command.addAll(List.of(args));
    Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
    return out + "\nexit=" + p.exitValue();
  }

  @Test
  void listsEveryPathItWatchesAndSendsNothing() throws Exception {
    String out = run(List.of("PROBE_BASE_URL=https://x.example.test/"), "--list");

    assertThat(out)
        .contains("edge  GET http://127.0.0.1:8088/api/v1/live-status")
        .contains("funnel  GET https://shromikai.tail1d4248.ts.net/api/v1/live-status")
        .contains("ollama  GET http://127.0.0.1:11434/api/version")
        .contains("vercel  GET https://x.example.test/api/v1/live-status")
        .contains("exit=0");
  }

  @Test
  void needsALabel() throws Exception {
    assertThat(run(List.of())).contains("usage: scripts/drill-poll.sh").doesNotContain("exit=0");
  }

  @Test
  void watchesOnlyWithGetRequests() throws Exception {
    String text = java.nio.file.Files.readString(SCRIPT);

    assertThat(text).doesNotContain("-X POST").doesNotContain("--data").doesNotContain("-d ");
  }
}
