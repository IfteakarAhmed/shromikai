package bd.shromikai.shared.ai;

import static bd.shromikai.testsupport.TestGateways.MAPPER;
import static bd.shromikai.testsupport.TestGateways.json;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.privacy.LocalEntityExtractor;
import bd.shromikai.shared.config.ShromikaiProperties;
import bd.shromikai.testsupport.Requirement;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-31, R-03, ADR-0034: the call timeout of the local PII role is a setting; the effective timeout
 * is the larger of the setting and the prompt's own, only for {@code LOCAL_PII}, and a timeout
 * still ends the analysis before any cloud call. All values are invented.
 */
@Tag("unit")
@Requirement("FR-31")
class LocalPiiTimeoutTest {

  private static final String ANSWER =
      "{\"status\":\"OK\",\"reason\":\"NONE\",\"persons\":[],\"organisations\":[],"
          + "\"addresses\":[],\"employee_ids\":[]}";

  private static ModelGateway gateway(
      Duration localPiiTimeout, String provider, Function<ChatRequest, ChatResponse> answer) {
    ChatPort port =
        new ChatPort() {
          @Override
          public String provider() {
            return provider;
          }

          @Override
          public ChatResponse call(ChatRequest request) {
            return answer.apply(request);
          }
        };
    var models =
        new ShromikaiProperties.Models(
            "claude-sonnet-5-5",
            "claude-haiku-5-5",
            null,
            "claude-haiku-5-5",
            null,
            "qwen2.5:7b-instruct",
            "bge-m3",
            localPiiTimeout);
    return new ModelGateway(
        new PromptRegistry(MAPPER), new PromptRenderer(MAPPER), List.of(port), models);
  }

  private static ChatResponse ok() {
    return new ChatResponse(json(ANSWER), "stub", TokenUsage.NONE, false);
  }

  @Test
  void shouldUseTheLargerOfTheSettingAndThePromptTimeoutForTheLocalPiiRole() {
    List<Duration> seen = new ArrayList<>();
    ModelGateway gateway =
        gateway(
            Duration.ofSeconds(90),
            "ollama",
            request -> {
              seen.add(request.timeout());
              return ok();
            });

    gateway.call("pii-extract", Map.of("text", "x"));

    assertThat(seen).containsExactly(Duration.ofSeconds(90)); // prompt says 30 s
  }

  @Test
  void shouldKeepThePromptTimeoutWhenTheSettingIsSmaller() {
    List<Duration> seen = new ArrayList<>();
    ModelGateway gateway =
        gateway(
            Duration.ofSeconds(10),
            "ollama",
            request -> {
              seen.add(request.timeout());
              return ok();
            });

    gateway.call("pii-extract", Map.of("text", "x"));

    assertThat(seen).containsExactly(Duration.ofSeconds(30));
  }

  @Test
  void shouldNotTouchTheTimeoutOfOtherRoles() {
    List<Duration> seen = new ArrayList<>();
    ModelGateway gateway =
        gateway(
            Duration.ofSeconds(90),
            "anthropic",
            request -> {
              seen.add(request.timeout());
              throw new ModelTimeoutException("stop-after-capture");
            });

    assertThatThrownBy(() -> gateway.call("query-rewrite", Map.of("clause", "x")))
        .isInstanceOf(ModelTimeoutException.class);

    assertThat(seen).first().isEqualTo(Duration.ofSeconds(10)); // FAST role, prompt value
  }

  @Test
  void shouldStillFailClosedWhenTheLongerTimeoutIsReached() {
    ModelGateway gateway =
        gateway(
            Duration.ofSeconds(90),
            "ollama",
            request -> {
              throw new ModelTimeoutException("ollama-timeout");
            });

    assertThatThrownBy(() -> new LocalEntityExtractor(gateway).extract("চুক্তির শর্ত লেখা আছে।"))
        .isInstanceOf(LocalModelUnavailableException.class);
  }
}
