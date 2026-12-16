package bd.shromikai.shared.ai.anthropic;

import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ModelRole;
import bd.shromikai.shared.ai.UpstreamUnavailableException;
import bd.shromikai.shared.config.ShromikaiProperties;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import java.time.Duration;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/**
 * R-03, FR-85, ADR-0037: with a blank, empty, whitespace or missing Anthropic key the adapter fails
 * with {@code not-configured} before any connection is made, so a live-mode start without a key
 * (the free REDACT-only check of the Mac deployment) can never send, or be billed for, a request.
 * The mock server stands in for the provider; it must record nothing.
 */
@Tag("it")
@Requirement("FR-85")
@Requirement("NFR-06")
class BlankKeyNoEgressIT {

  @RegisterExtension
  static WireMockExtension provider =
      WireMockExtension.newInstance()
          .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
          .build();

  private final ObjectMapper mapper = new ObjectMapper();

  private ChatRequest request() {
    return new ChatRequest(
        "xx-echo",
        1,
        ModelRole.FAST,
        "claude-test",
        "You echo the input as JSON.",
        SensitiveText.of("hello"),
        mapper
            .createObjectNode()
            .put("$schema", "https://json-schema.org/draft/2020-12/schema")
            .put("$id", "urn:shromikai:schema:llm:xx-echo:1")
            .put("type", "object"),
        64,
        Duration.ofSeconds(5),
        null,
        null);
  }

  @Test
  void shouldSendNothingAndFailAsNotConfigured_forEveryKindOfMissingKey() {
    for (String key : new String[] {null, "", "   ", "\t"}) {
      AnthropicChatAdapter adapter =
          new AnthropicChatAdapter(
              r -> {}, new ShromikaiProperties.Provider(key, provider.baseUrl()), mapper);

      assertThatThrownBy(() -> adapter.call(request()))
          .isInstanceOfSatisfying(
              UpstreamUnavailableException.class,
              e ->
                  assertThat(e.httpStatus())
                      .isEqualTo(UpstreamUnavailableException.NOT_CONFIGURED));
    }

    provider.verify(0, anyRequestedFor(anyUrl()));
    assertThat(provider.getAllServeEvents()).isEmpty();
  }

  @Test
  void shouldRepeatTheSameAnswerOnEveryCallWithoutEverConnecting() {
    AnthropicChatAdapter adapter =
        new AnthropicChatAdapter(
            r -> {}, new ShromikaiProperties.Provider("", provider.baseUrl()), mapper);

    for (int i = 0; i < 3; i++) {
      assertThatThrownBy(() -> adapter.call(request()))
          .isInstanceOf(UpstreamUnavailableException.class);
    }

    assertThat(provider.getAllServeEvents()).isEmpty();
  }
}
