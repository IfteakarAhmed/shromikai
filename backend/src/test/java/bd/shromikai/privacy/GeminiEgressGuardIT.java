package bd.shromikai.privacy;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.anyRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.anyUrl;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathMatching;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.EgressBlockedException;
import bd.shromikai.shared.ai.ModelGateway;
import bd.shromikai.shared.ai.anthropic.AnthropicChatAdapter;
import bd.shromikai.shared.ai.gemini.GeminiChatAdapter;
import bd.shromikai.shared.ai.internal.Backoff;
import bd.shromikai.shared.config.ShromikaiProperties;
import bd.shromikai.shared.text.OverlapChecker;
import bd.shromikai.testsupport.Requirement;
import bd.shromikai.testsupport.TestGateways;
import bd.shromikai.trace.AuditAction;
import bd.shromikai.trace.AuditEvent;
import bd.shromikai.trace.AuditService;
import bd.shromikai.verify.VerifyFixtures;
import bd.shromikai.verify.internal.SupportVerifier;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.mockito.ArgumentCaptor;
import org.mockito.Mockito;

/**
 * R-03 on the Gemini path (ADR-0031): the real {@link PrivacyEgressGuard} sits inside the real
 * {@link GeminiChatAdapter}. A claim that still holds an unredacted value is blocked, a {@code
 * PRIVACY_BLOCK} audit event is written, nothing reaches Google and the support check does not turn
 * the block into a Claude fallback; the analysis stops.
 */
@Tag("it")
@Requirement("NFR-06")
@Requirement("FR-44")
class GeminiEgressGuardIT {

  private static final String VERDICT =
      "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{\\\"label\\\":\\\"SUPPORTS\\\","
          + "\\\"confidence\\\":0.9,\\\"reason\\\":\\\"stand-in\\\"}\"}]},\"finishReason\":\"STOP\"}],"
          + "\"usageMetadata\":{\"promptTokenCount\":9,\"candidatesTokenCount\":9}}";

  @RegisterExtension
  static WireMockExtension gemini =
      WireMockExtension.newInstance()
          .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
          .build();

  @RegisterExtension
  static WireMockExtension anthropic =
      WireMockExtension.newInstance()
          .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
          .build();

  private final AuditService audit = Mockito.mock(AuditService.class);
  private final SimpleMeterRegistry meters = new SimpleMeterRegistry();
  private SupportVerifier verifier;

  @BeforeEach
  void setUp() {
    gemini.resetAll();
    anthropic.resetAll();
    gemini.stubFor(post(urlPathMatching("/v1beta/models/.*")).willReturn(okJson(VERDICT)));
    anthropic.stubFor(post(anyUrl()).willReturn(aResponse().withStatus(500)));
    var guard = new PrivacyEgressGuard(new PiiDetector(), audit, meters);
    var geminiAdapter =
        new GeminiChatAdapter(
            guard,
            new ShromikaiProperties.Provider("gemini-key", gemini.baseUrl()),
            TestGateways.MAPPER,
            new Backoff(Duration.ZERO, millis -> {}));
    var claudeAdapter =
        new AnthropicChatAdapter(
            guard,
            new ShromikaiProperties.Provider("claude-key", anthropic.baseUrl()),
            TestGateways.MAPPER);
    ShromikaiProperties.Models models = VerifyFixtures.models("gemini-test");
    ModelGateway gateway = VerifyFixtures.gateway(models, geminiAdapter, claudeAdapter);
    verifier = new SupportVerifier(gateway, models);
  }

  private SupportVerifier.Outcome verify(
      String claim, bd.shromikai.shared.ai.EgressContext egress) {
    return verifier.verify(
        SensitiveText.of(claim),
        VerifyFixtures.NOTICE_TEXT,
        null,
        VerifyFixtures.QUOTE_NOTICE,
        egress,
        OverlapChecker.of());
  }

  @Test
  void shouldBlockAnUnredactedNidOnTheGeminiPath_withAPrivacyBlockAudit() {
    assertThatThrownBy(
            () ->
                verify(
                    "The employee with NID 1234567890123 was dismissed without notice.",
                    bd.shromikai.shared.ai.EgressContext.NONE))
        .isInstanceOf(EgressBlockedException.class);

    gemini.verify(0, anyRequestedFor(anyUrl()));
    anthropic.verify(0, anyRequestedFor(anyUrl())); // a block is not a reason to fall back
    ArgumentCaptor<AuditEvent> event = ArgumentCaptor.forClass(AuditEvent.class);
    Mockito.verify(audit).record(event.capture());
    assertThat(event.getValue().action()).isEqualTo(AuditAction.PRIVACY_BLOCK);
    assertThat(meters.find("shromikai_privacy_blocks_total").counter().count()).isEqualTo(1.0);
  }

  @Test
  void shouldBlockAKnownPersonNameThatSlippedThroughRedaction() {
    PlaceholderMap map = new PlaceholderMap("job-1");
    map.placeholderFor(PiiType.PERSON, "Imran Sample Khan");

    assertThatThrownBy(
            () -> verify("Imran Sample Khan was dismissed without the required notice.", map))
        .isInstanceOf(EgressBlockedException.class);

    gemini.verify(0, anyRequestedFor(anyUrl()));
    Mockito.verify(audit).record(Mockito.any(AuditEvent.class));
  }

  @Test
  void shouldSendARedactedClaimToGeminiWithoutBlocking() {
    var outcome =
        verify(
            "The employee [PERSON_1] was dismissed without the notice the section requires.",
            bd.shromikai.shared.ai.EgressContext.NONE);

    assertThat(outcome).isInstanceOf(SupportVerifier.Judged.class);
    gemini.verify(1, postRequestedFor(urlPathMatching("/v1beta/models/.*")));
    Mockito.verifyNoInteractions(audit);
    assertThat(meters.find("shromikai_privacy_blocks_total").counter().count()).isZero();
  }
}
