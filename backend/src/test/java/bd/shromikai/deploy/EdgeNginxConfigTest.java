package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, ADR-0037: the edge finds the backend again after the backend was recreated with another
 * address (reload, mode switch, the watchdog's fallback), so the proxy asks Docker's DNS at request
 * time with a short cache instead of keeping the address it resolved at start (18 Dec 2026: a
 * reload left the edge on 503 until it was restarted). The settings that must not change stay
 * pinned.
 */
@Tag("unit")
@Requirement("FR-85")
class EdgeNginxConfigTest {

  private static final Path CONF = Path.of("../deploy/mac/edge/nginx.conf");

  private static String conf() throws IOException {
    return Files.readString(CONF, StandardCharsets.UTF_8);
  }

  @Test
  void shouldAskDockersDnsAtRequestTimeWithAShortCache() throws IOException {
    String text = conf();
    Matcher resolver =
        Pattern.compile("resolver\\s+127\\.0\\.0\\.11\\s+valid=(\\d+)s").matcher(text);

    assertThat(resolver.find()).as("a resolver directive for Docker's DNS").isTrue();
    assertThat(Integer.parseInt(resolver.group(1))).isBetween(1, 10);
    assertThat(text).doesNotContainPattern("(?m)^\\s*upstream\\s+backend");
  }

  @Test
  void shouldUseAVariableInEveryProxyPassSoNothingIsResolvedOnlyAtStart() throws IOException {
    List<String> passes =
        conf().lines().map(String::strip).filter(l -> l.startsWith("proxy_pass ")).toList();

    assertThat(passes).isNotEmpty();
    assertThat(passes).allMatch(l -> l.contains("$"), "uses a variable: " + passes);
  }

  @Test
  void shouldKeepTheBodyLimitTheStreamingSettingsAndTheProbeInclude() throws IOException {
    String text = conf();

    assertThat(text)
        .contains("client_max_body_size 11m;")
        .contains("client_body_buffer_size 11m;")
        .contains("proxy_buffering off;")
        .contains("proxy_request_buffering on;")
        .contains("proxy_read_timeout 300s;")
        .contains("proxy_send_timeout 120s;")
        .contains("add_header X-Accel-Buffering no always;")
        .contains("include /etc/nginx/probe/*.conf;")
        .contains("error_page 502 503 504 = @api_down;")
        .contains("access_log off;");
  }
}
