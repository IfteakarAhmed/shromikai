package bd.shromikai.api;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.IntegrationTest;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

/**
 * FR-85, R-12, ADR-0037: {@code GET /api/v1/live-status} is public, never cached, and says why the
 * system is not live. The {@code test} profile has no cloud key, so it is not configured.
 */
@IntegrationTest
@Requirement("FR-85")
class LiveStatusIT {

  @Autowired TestRestTemplate http;

  @Test
  void shouldAnswerWithoutATokenAndNeverBeCached() throws Exception {
    ResponseEntity<String> response = http.getForEntity("/api/v1/live-status", String.class);

    assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
    assertThat(response.getHeaders().getCacheControl()).contains("no-store");
    JsonNode body = new ObjectMapper().readTree(response.getBody());
    assertThat(body.fieldNames()).toIterable().containsExactlyInAnyOrder("live", "mode", "reason");
    assertThat(body.get("live").asBoolean()).isFalse();
    assertThat(body.get("mode").asText()).isEqualTo("LIVE");
    assertThat(body.get("reason").asText()).isEqualTo("NOT_CONFIGURED");
  }

  @Test
  void shouldCarryNoAmountAndNoModelName() {
    String body = http.getForObject("/api/v1/live-status", String.class);

    assertThat(body).doesNotContainIgnoringCase("usd", "claude", "qwen", "budget");
  }
}
