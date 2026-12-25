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

  private static final String SECRET = "invented-bypass-value-0123";

  private record Fake(String out, String log) {}

  /** Runs a script with a fake curl that logs its arguments and the content of any @header file. */
  private static Fake runWithFakeCurl(
      java.nio.file.Path dir, Path script, java.util.Map<String, String> env, String... args)
      throws Exception {
    Path bin = dir.resolve("bin");
    Files.createDirectories(bin);
    Path log = dir.resolve("curl.log");
    Path curl = bin.resolve("curl");
    Files.writeString(
        curl,
        "#!/bin/sh\necho CALL >> "
            + log
            + "\nfor a in \"$@\"; do\n  echo \"ARG $a\" >> "
            + log
            + "\n"
            + "  case \"$a\" in @*) cat \"${a#@}\" | sed 's/^/HEADERFILE /' >> "
            + log
            + " ;; esac\n"
            + "done\nexit 0\n");
    curl.toFile().setExecutable(true);
    List<String> command = new ArrayList<>(List.of("bash", script.toString()));
    command.addAll(List.of(args));
    ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
    pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
    pb.environment().putAll(env);
    Process p = pb.start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(60, TimeUnit.SECONDS)).isTrue();
    return new Fake(out, Files.exists(log) ? Files.readString(log) : "");
  }

  @Test
  void bothScriptsTakeThePreviewUrlFromTheEnvironmentAndChosenStepsAfterIt(
      @org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
    java.util.Map<String, String> env =
        java.util.Map.of("PROBE_BASE_URL", "https://example.vercel.app");

    assertThat(runWithEnv(PROBE, env, "--list")).contains("exit=0").contains("delay");
    assertThat(runWithEnv(SMOKE, env, "--list")).contains("exit=0").contains("live-status");
    // an explicit URL wins over the environment
    Fake fake = runWithFakeCurl(tmp, PROBE, env, "https://other.vercel.app", "headers");
    assertThat(fake.log())
        .contains("https://other.vercel.app/api/__probe/headers")
        .doesNotContain("example.vercel.app");
    // steps without a URL use the environment
    Fake byEnv = runWithFakeCurl(tmp.resolve("b"), PROBE, env, "headers");
    assertThat(byEnv.log()).contains("https://example.vercel.app/api/__probe/headers");
  }

  private static String runWithEnv(Path script, java.util.Map<String, String> env, String... args)
      throws Exception {
    List<String> command = new ArrayList<>(List.of("bash", script.toString()));
    command.addAll(List.of(args));
    ProcessBuilder pb = new ProcessBuilder(command).redirectErrorStream(true);
    pb.environment().putAll(env);
    Process p = pb.start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();
    return out + "\nexit=" + p.exitValue();
  }

  @Test
  void theProtectionBypassTravelsInAHeaderFileNeverInTheArgumentsOrTheOutput(
      @org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
    java.util.Map<String, String> env =
        java.util.Map.of(
            "PROBE_BASE_URL", "https://example.vercel.app", "VERCEL_PROTECTION_BYPASS", SECRET);

    Fake probe = runWithFakeCurl(tmp, PROBE, env, "headers");
    Fake smoke = runWithFakeCurl(tmp.resolve("s"), SMOKE, env);

    for (Fake f : List.of(probe, smoke)) {
      assertThat(f.out()).doesNotContain(SECRET);
      assertThat(f.log()).contains("HEADERFILE x-vercel-protection-bypass: " + SECRET);
      assertThat(f.log().lines().filter(l -> l.startsWith("ARG ")).toList())
          .noneMatch(l -> l.contains(SECRET));
    }
  }

  /** The arguments of every POST the script made to the API, one list per curl call. */
  private static List<List<String>> apiPosts(String log) {
    return java.util.Arrays.stream(log.split("CALL\n"))
        .map(c -> c.lines().toList())
        .filter(c -> c.contains("ARG POST") && c.stream().anyMatch(l -> l.contains("/api/")))
        .toList();
  }

  @Test
  void everyApiPostCarriesTheOriginABrowserWouldSend(@org.junit.jupiter.api.io.TempDir Path tmp)
      throws Exception {
    String base = "https://example.vercel.app";
    Fake smoke = runWithFakeCurl(tmp.resolve("s"), SMOKE, java.util.Map.of(), base);
    Fake probe =
        runWithFakeCurl(
            tmp.resolve("p"),
            PROBE,
            java.util.Map.of("PROBE_BODY_MB", "1"),
            base,
            "body",
            "limit",
            "cookies");

    for (Fake f : List.of(smoke, probe)) {
      assertThat(apiPosts(f.log()))
          .isNotEmpty()
          .allSatisfy(call -> assertThat(call).contains("ARG Origin: " + base));
    }
  }

  @Test
  void aPreviewCanBeCheckedAsThePublicSite(@org.junit.jupiter.api.io.TempDir Path tmp)
      throws Exception {
    Fake smoke =
        runWithFakeCurl(
            tmp,
            SMOKE,
            java.util.Map.of("SITE_ORIGIN", "https://site.example"),
            "https://preview.vercel.app");

    assertThat(apiPosts(smoke.log()))
        .isNotEmpty()
        .allSatisfy(call -> assertThat(call).contains("ARG Origin: https://site.example"));
  }

  @Test
  void theSmokeTestNamesTheAllowedListWhenTheApiRefusesTheOrigin(
      @org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
    Path bin = tmp.resolve("bin");
    Files.createDirectories(bin);
    Path curl = bin.resolve("curl");
    Files.writeString(curl, "#!/bin/sh\nprintf 403\n");
    curl.toFile().setExecutable(true);
    ProcessBuilder pb =
        new ProcessBuilder("bash", SMOKE.toString(), "https://example.vercel.app")
            .redirectErrorStream(true);
    pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
    Process p = pb.start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();

    assertThat(out).containsPattern("FAIL  5 sign-in .*HTTP 403.*CORS_ORIGINS");
  }

  @Test
  void withoutABypassValueNoHeaderFileIsSent(@org.junit.jupiter.api.io.TempDir Path tmp)
      throws Exception {
    Fake probe =
        runWithFakeCurl(
            tmp,
            PROBE,
            java.util.Map.of("PROBE_BASE_URL", "https://example.vercel.app"),
            "headers");

    assertThat(probe.log()).doesNotContain("HEADERFILE").doesNotContain("protection-bypass");
  }

  @Test
  void theBodyLadderBisectsTheBoundaryOneMegabyteAtATimeAndCanBeSetFromTheEnvironment(
      @org.junit.jupiter.api.io.TempDir Path tmp) throws Exception {
    String list = run(PROBE, "--list", "https://example.vercel.app");
    for (int mb : new int[] {1, 4, 5, 6, 7, 8, 9, 10}) {
      assertThat(list).contains("body " + mb + " MB");
    }

    Fake fake =
        runWithFakeCurl(
            tmp,
            PROBE,
            java.util.Map.of("PROBE_BODY_MB", "2 3"),
            "https://example.vercel.app",
            "body");

    long posts = fake.log().lines().filter(l -> l.equals("ARG --data-binary")).count();
    assertThat(posts).isEqualTo(2);
    assertThat(fake.out()).contains("body 2 MB").contains("body 3 MB").doesNotContain("body 10 MB");
  }

  @Test
  void aFailedBodyStepNamesTheLayerThatAnswered(@org.junit.jupiter.api.io.TempDir Path tmp)
      throws Exception {
    // a fake curl that answers 502 and writes a Vercel-style header file
    Path bin = tmp.resolve("bin");
    Files.createDirectories(bin);
    Path curl = bin.resolve("curl");
    Files.writeString(
        curl,
        "#!/bin/sh\nwhile [ $# -gt 0 ]; do\n  case \"$1\" in\n"
            + "    -D) printf 'HTTP/2 502\\r\\nserver: Vercel\\r\\nx-vercel-id: fra1::abc\\r\\n' > \"$2\"; shift ;;\n"
            + "    -o) : > \"$2\"; shift ;;\n  esac\n  shift\ndone\nprintf 502\n");
    curl.toFile().setExecutable(true);
    ProcessBuilder pb =
        new ProcessBuilder("bash", PROBE.toString(), "https://example.vercel.app", "body")
            .redirectErrorStream(true);
    pb.environment().put("PATH", bin + ":" + System.getenv("PATH"));
    pb.environment().put("PROBE_BODY_MB", "1");
    Process p = pb.start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
    assertThat(p.waitFor(30, TimeUnit.SECONDS)).isTrue();

    assertThat(out)
        .contains("FAIL")
        .contains("HTTP 502")
        .contains("server=Vercel")
        .contains("x-vercel-id=fra1::abc");
  }
}
