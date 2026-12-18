package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, ADR-0037: the real edge nginx.conf in front of a throwaway backend that is recreated with
 * another address, as {@code stack.sh reload}, {@code stack.sh mode live|recorded} and the
 * watchdog's fallback do. The edge must answer from the new backend without a restart. Needs Docker
 * and the images {@code nginx:1.27-alpine}; nothing here reaches a cloud service.
 */
@Tag("it")
@Requirement("FR-85")
class EdgeDynamicUpstreamIT {

  private static final Path CONF =
      Path.of("../deploy/mac/edge/nginx.conf").toAbsolutePath().normalize();
  private final String id = UUID.randomUUID().toString().substring(0, 8);
  private final String net = "edge-it-" + id;
  private final List<String> containers = new ArrayList<>();

  private String docker(String... args) throws Exception {
    List<String> command = new ArrayList<>(List.of("docker"));
    command.addAll(List.of(args));
    Process p = new ProcessBuilder(command).redirectErrorStream(true).start();
    String out = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
    assertThat(p.waitFor(120, TimeUnit.SECONDS)).isTrue();
    assertThat(p.exitValue()).as("docker %s: %s", String.join(" ", args), out).isZero();
    return out;
  }

  private void backend(String name, String ip) throws Exception {
    String conf =
        "server { listen 8080; location / { default_type text/plain; return 200 '"
            + name
            + "'; } }";
    String container = "edge-it-" + name + "-" + id;
    containers.add(container);
    docker(
        "run",
        "-d",
        "--name",
        container,
        "--network",
        net,
        "--ip",
        ip,
        "--network-alias",
        "backend",
        "--entrypoint",
        "sh",
        "nginx:1.27-alpine",
        "-c",
        "echo \"" + conf + "\" > /etc/nginx/conf.d/default.conf && exec nginx -g 'daemon off;'");
  }

  private int get(int port, String path, StringBuilder body) throws Exception {
    HttpClient client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
    try {
      HttpResponse<String> r =
          client.send(
              HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                  .timeout(Duration.ofSeconds(4))
                  .build(),
              HttpResponse.BodyHandlers.ofString());
      body.setLength(0);
      body.append(r.body());
      return r.statusCode();
    } catch (java.io.IOException e) {
      return -1;
    }
  }

  /** Seconds until the edge answers 200 with the expected backend, or -1 after the limit. */
  private long untilAnswers(int port, String path, String expected, int limitSeconds)
      throws Exception {
    long start = System.nanoTime();
    StringBuilder body = new StringBuilder();
    while (System.nanoTime() - start < limitSeconds * 1_000_000_000L) {
      if (get(port, path, body) == 200 && body.toString().equals(expected)) {
        return (System.nanoTime() - start) / 1_000_000_000L;
      }
      Thread.sleep(250);
    }
    return -1;
  }

  @Test
  void theEdgeFollowsTheBackendToItsNewAddressWithoutARestart() throws Exception {
    docker("network", "create", "--subnet", "10.231.77.0/24", net);
    try {
      backend("one", "10.231.77.10");
      String edge = "edge-it-edge-" + id;
      containers.add(edge);
      docker(
          "create",
          "--name",
          edge,
          "--network",
          net,
          "-p",
          "127.0.0.1::8080",
          "--entrypoint",
          "sh",
          "nginx:1.27-alpine",
          "-c",
          "mkdir -p /tmp/nginx /etc/nginx/probe /usr/share/nginx/html && exec nginx -g 'daemon off;'");
      docker("cp", CONF.toString(), edge + ":/etc/nginx/nginx.conf");
      docker("start", edge);
      int port =
          Integer.parseInt(
              docker("port", edge, "8080/tcp")
                  .lines()
                  .findFirst()
                  .orElseThrow()
                  .replaceAll(".*:", ""));

      assertThat(untilAnswers(port, "/api/v1/meta", "one", 20))
          .as("first answer")
          .isGreaterThanOrEqualTo(0);

      // recreate the backend: the old one is gone and the new one has another address
      docker("rm", "-f", containers.get(0));
      backend("two", "10.231.77.11");

      long seconds = untilAnswers(port, "/api/v1/meta", "two", 30);
      assertThat(seconds)
          .as("seconds until the edge answers from the new backend")
          .isBetween(0L, 15L);
      assertThat(untilAnswers(port, "/actuator/health/readiness", "two", 10))
          .isGreaterThanOrEqualTo(0);
    } finally {
      for (String c : containers) {
        try {
          docker("rm", "-f", c);
        } catch (AssertionError ignored) {
          // already gone
        }
      }
      try {
        docker("network", "rm", net);
      } catch (AssertionError ignored) {
        // already gone
      }
    }
  }
}
