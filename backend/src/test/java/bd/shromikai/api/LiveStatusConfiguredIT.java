package bd.shromikai.api;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.IntegrationTest;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.JsonNode;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.test.context.TestPropertySource;

/**
 * FR-85, ADR-0037: with a (fake) cloud key and a daily budget that has room for one analysis the
 * status is live; with a budget below one analysis' cap it is {@code DAILY_CAP}. The key is a
 * placeholder and no request ever leaves the process.
 */
@IntegrationTest
@Requirement("FR-85")
@TestPropertySource(
    properties = {
      "shromikai.providers.anthropic.api-key=placeholder-never-sent",
      "shromikai.budget.per-analysis-usd=0.60",
      "shromikai.budget.daily-usd=0.40"
    })
class LiveStatusConfiguredIT {

  @Autowired TestRestTemplate http;

  @Test
  void shouldCloseTheLiveSystem_whenTheDailyBudgetIsBelowOneAnalysis() {
    JsonNode body = http.getForObject("/api/v1/live-status", JsonNode.class);

    assertThat(body.get("live").asBoolean()).isFalse();
    assertThat(body.get("reason").asText()).isEqualTo("DAILY_CAP");
  }
}
