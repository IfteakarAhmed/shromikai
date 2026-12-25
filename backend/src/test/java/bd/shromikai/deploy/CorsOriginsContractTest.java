package bd.shromikai.deploy;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import bd.shromikai.api.internal.WebConfig;
import bd.shromikai.shared.config.ShromikaiProperties;
import bd.shromikai.testsupport.Requirement;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.servlet.config.annotation.CorsRegistry;

/**
 * FR-85, ADR-0037: the public site is served by Vercel and rewrites {@code /api} to the laptop. The
 * browser still sends the site's own {@code Origin} on every POST, so the laptop's allowed list
 * must name it, or every sign-in is refused with 403 "Invalid CORS request".
 */
@Tag("unit")
@Requirement("FR-85")
class CorsOriginsContractTest {

  private static final String SITE = "https://shromikai.vercel.app";
  private static final String FUNNEL = "https://shromikai.tail1d4248.ts.net";

  private static List<String> exampleOrigins() throws IOException {
    String line =
        Files.readAllLines(Path.of("../deploy/mac.env.example"), StandardCharsets.UTF_8).stream()
            .filter(l -> l.startsWith("CORS_ORIGINS="))
            .findFirst()
            .orElseThrow();
    return Arrays.stream(line.substring("CORS_ORIGINS=".length()).split(","))
        .map(String::trim)
        .toList();
  }

  /** The CORS rule the application really registers for this allowed list. */
  private static CorsConfiguration apiRule(List<String> origins) {
    ShromikaiProperties properties = mock(ShromikaiProperties.class);
    when(properties.cors()).thenReturn(new ShromikaiProperties.Cors(origins));
    var registry =
        new CorsRegistry() {
          Map<String, CorsConfiguration> rules() {
            return getCorsConfigurations();
          }
        };
    new WebConfig(properties).addCorsMappings(registry);
    return registry.rules().get("/api/**");
  }

  @Test
  void theDeploymentExampleAllowsThePublicSiteAndTheFunnelAndNothingElse() throws IOException {
    assertThat(exampleOrigins()).containsExactlyInAnyOrder(FUNNEL, SITE);
  }

  @Test
  void aBrowserOnThePublicSiteIsAcceptedAndAPreviewOrStrangerIsNot() throws IOException {
    CorsConfiguration rule = apiRule(exampleOrigins());

    assertThat(rule.checkOrigin(SITE)).isEqualTo(SITE);
    assertThat(rule.checkOrigin("https://shromikai-git-x-someone.vercel.app")).isNull();
    assertThat(rule.checkOrigin("https://example.invalid")).isNull();
  }
}
