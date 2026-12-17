package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * FR-85, R-02, ADR-0037: the rehearsal probe routes of the edge are public through the Funnel, so
 * they exist only in recorded mode, only with an expiry that is at most two hours away, and they
 * remove themselves when it passes. Every other start has no probe route.
 */
@Tag("unit")
@Requirement("FR-85")
class EdgeEntrypointTest {

  private static final Path SCRIPT =
      Path.of("../deploy/mac/edge/docker-entrypoint.sh").toAbsolutePath().normalize();

  @TempDir Path dir;

  private Path conf() {
    return dir.resolve("probe/probe.conf");
  }

  private String run(Map<String, String> env) throws Exception {
    Files.createDirectories(dir.resolve("probe"));
    Path fake = dir.resolve("nginx");
    Files.writeString(fake, "#!/bin/sh\necho \"$@\" >> " + dir.resolve("nginx.calls") + "\n");
    fake.toFile().setExecutable(true);
    ProcessBuilder pb = new ProcessBuilder("/bin/sh", SCRIPT.toString());
    Map<String, String> e = new HashMap<>(env);
    e.put("PROBE_DIR", dir.resolve("probe").toString());
    e.put("NGINX_BIN", fake.toString());
    pb.environment().putAll(e);
    pb.redirectErrorStream(true);
    Process p = pb.start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(20, TimeUnit.SECONDS)).isTrue();
    assertThat(p.exitValue()).as(out).isZero();
    return out;
  }

  private static String in(long seconds) {
    return String.valueOf(Instant.now().getEpochSecond() + seconds);
  }

  @Test
  void hasNoProbeRouteInAnOrdinaryStart() throws Exception {
    run(Map.of("MODE", "live"));
    assertThat(conf()).doesNotExist();
    run(Map.of("MODE", "recorded", "EDGE_PROBE", "0"));
    assertThat(conf()).doesNotExist();
  }

  @Test
  void opensTheProbeRouteInRecordedModeUntilTheExpiry() throws Exception {
    String out = run(Map.of("MODE", "recorded", "EDGE_PROBE", "1", "EDGE_PROBE_UNTIL", in(600)));

    assertThat(conf()).exists();
    assertThat(Files.readString(conf())).contains("location /api/__probe/");
    assertThat(out).contains("probe routes open until");
  }

  @Test
  void refusesTheProbeRouteInLiveMode() throws Exception {
    String out = run(Map.of("MODE", "live", "EDGE_PROBE", "1", "EDGE_PROBE_UNTIL", in(600)));

    assertThat(conf()).doesNotExist();
    assertThat(out).contains("refused").contains("live");
  }

  @Test
  void refusesTheProbeRouteWithoutAnExpiryWithAnExpiredOneOrOneTooFarAway() throws Exception {
    assertThat(run(Map.of("MODE", "recorded", "EDGE_PROBE", "1"))).contains("refused");
    assertThat(conf()).doesNotExist();
    assertThat(run(Map.of("MODE", "recorded", "EDGE_PROBE", "1", "EDGE_PROBE_UNTIL", in(-5))))
        .contains("refused");
    assertThat(conf()).doesNotExist();
    assertThat(run(Map.of("MODE", "recorded", "EDGE_PROBE", "1", "EDGE_PROBE_UNTIL", in(7300))))
        .contains("refused");
    assertThat(conf()).doesNotExist();
  }

  @Test
  void closesTheProbeRouteBySelfWhenTheExpiryPasses() throws Exception {
    run(Map.of("MODE", "recorded", "EDGE_PROBE", "1", "EDGE_PROBE_UNTIL", in(2)));
    assertThat(conf()).exists();

    long deadline = System.currentTimeMillis() + 10_000;
    while (Files.exists(conf()) && System.currentTimeMillis() < deadline) {
      Thread.sleep(200);
    }

    assertThat(conf()).doesNotExist();
    Thread.sleep(500);
    assertThat(Files.readString(dir.resolve("nginx.calls"))).contains("-s reload");
  }
}
