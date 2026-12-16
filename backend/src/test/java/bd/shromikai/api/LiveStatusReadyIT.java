package bd.shromikai.api;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.IntegrationTest;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.TestPropertySource;

/** FR-85, ADR-0037: key configured and budget for at least one analysis: live and ready. */
@IntegrationTest
@Requirement("FR-85")
@TestPropertySource(
    properties = {
      "shromikai.providers.anthropic.api-key=placeholder-never-sent",
      "shromikai.budget.per-analysis-usd=0.60",
      "shromikai.budget.daily-usd=1.50"
    })
class LiveStatusReadyIT {

  @Autowired TestRestTemplate http;

  @Test
  void shouldBeLive_whenEverythingIsReady() {
    JsonNode body = http.getForObject("/api/v1/live-status", JsonNode.class);

    assertThat(body.get("live").asBoolean()).isTrue();
    assertThat(body.get("mode").asText()).isEqualTo("LIVE");
    assertThat(body.get("reason").asText()).isEqualTo("READY");
  }
}
