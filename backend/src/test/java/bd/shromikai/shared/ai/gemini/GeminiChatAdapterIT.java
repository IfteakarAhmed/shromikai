package bd.shromikai.shared.ai.gemini;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.wireMockConfig;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.EgressBlockedException;
import bd.shromikai.shared.ai.ModelOutputInvalidException;
import bd.shromikai.shared.ai.ModelRefusedException;
import bd.shromikai.shared.ai.ModelRequestRejectedException;
import bd.shromikai.shared.ai.ModelRole;
import bd.shromikai.shared.ai.UpstreamUnavailableException;
import bd.shromikai.shared.ai.gemini.GeminiPacerTest.MutableClock;
import bd.shromikai.shared.ai.internal.Backoff;
import bd.shromikai.shared.ai.internal.FailClosedEgressGuard;
import bd.shromikai.shared.config.GeminiProperties;
import bd.shromikai.shared.config.ShromikaiProperties;
import bd.shromikai.shared.problem.ProblemType;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.github.tomakehurst.wiremock.junit5.WireMockExtension;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.github.tomakehurst.wiremock.verification.LoggedRequest;
import java.time.Duration;
import java.time.Instant;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

/** WireMock contract of the Gemini adapter (test-strategy.md §6.2, ADR-0005). */
@Tag("it")
@Requirement("NFR-06")
class GeminiChatAdapterIT {

  private static final String PATH = "/v1beta/models/gemini-test:generateContent";

  @RegisterExtension
  static WireMockExtension gemini =
      WireMockExtension.newInstance()
          .options(wireMockConfig().dynamicPort().http2PlainDisabled(true))
          .build();

  private final ObjectMapper mapper = new ObjectMapper();
  private final GeminiChatAdapter adapter =
      new GeminiChatAdapter(
          request -> {},
          new ShromikaiProperties.Provider("gemini-key", gemini.baseUrl()),
          mapper,
          new Backoff(Duration.ZERO, millis -> {}));

  private ChatRequest request() {
    return new ChatRequest(
        "xx-echo",
        1,
        ModelRole.VERIFIER,
        "gemini-test",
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

  private static String answer(String finishReason, String text) {
    return """
        {"candidates":[{"content":{"parts":[{"text":%s}]},"finishReason":"%s"}],
         "usageMetadata":{"promptTokenCount":7,"candidatesTokenCount":3},"modelVersion":"gemini-test-001"}
        """
        .formatted(new ObjectMapper().valueToTree(text).toString(), finishReason);
  }

  @Test
  void shouldUseJsonModeTemperatureZeroAndKeyHeader() throws Exception {
    gemini.stubFor(
        post(urlPathEqualTo(PATH)).willReturn(okJson(answer("STOP", "{\"echo\":\"hello\"}"))));

    ChatResponse response = adapter.call(request());

    assertThat(response.output().get("echo").asText()).isEqualTo("hello");
    assertThat(response.modelId()).isEqualTo("gemini-test-001");
    assertThat(response.usage().inputTokens()).isEqualTo(7);
    LoggedRequest sent = gemini.findAll(postRequestedFor(urlPathEqualTo(PATH))).get(0);
    assertThat(sent.getUrl()).doesNotContain("key=").doesNotContain("gemini-key");
    assertThat(sent.getHeader("x-goog-api-key")).isEqualTo("gemini-key");
    JsonNode body = mapper.readTree(sent.getBodyAsString());
    assertThat(body.at("/generationConfig/responseMimeType").asText())
        .isEqualTo("application/json");
    assertThat(body.at("/generationConfig/responseJsonSchema/type").asText()).isEqualTo("object");
    assertThat(body.at("/generationConfig/responseJsonSchema").has("$schema")).isFalse();
    assertThat(body.at("/generationConfig/responseJsonSchema").has("$id")).isFalse();
    assertThat(body.at("/generationConfig/temperature").asDouble()).isZero();
    assertThat(body.at("/contents/0/parts/0/text").asText()).isEqualTo("hello");
    assertThat(adapter.provider()).isEqualTo("gemini");
  }

  @Test
  void shouldRetryTwice_whenServiceIsUnavailable() {
    gemini.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(503)));

    assertThatThrownBy(() -> adapter.call(request()))
        .isInstanceOf(UpstreamUnavailableException.class);
    gemini.verify(
        3,
        postRequestedFor(urlPathEqualTo(PATH)).withHeader("x-goog-api-key", equalTo("gemini-key")));
  }

  @Test
  void shouldPassRetryAfterThrough_whenServiceIsUnavailable() {
    gemini.stubFor(
        post(urlPathEqualTo(PATH))
            .willReturn(aResponse().withStatus(503).withHeader("Retry-After", "9")));

    assertThatThrownBy(() -> adapter.call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> {
              assertThat(e.retryAfterSeconds()).isEqualTo(9);
              assertThat(e.detail()).isNull();
            });
  }

  @Test
  void shouldMapClientError_toInternalErrorWithoutRetry() {
    gemini.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(400)));

    assertThatThrownBy(() -> adapter.call(request()))
        .isInstanceOfSatisfying(
            ModelRequestRejectedException.class,
            e -> {
              assertThat(e.type()).isEqualTo(ProblemType.INTERNAL_ERROR);
              assertThat(e.httpStatus()).isEqualTo(400);
            });
    gemini.verify(1, postRequestedFor(urlPathEqualTo(PATH)));
  }

  @Test
  void shouldMapSafetyStop_toRefusal_andBadJson_toInvalidOutput() {
    gemini.stubFor(post(urlPathEqualTo(PATH)).willReturn(okJson(answer("SAFETY", ""))));
    assertThatThrownBy(() -> adapter.call(request())).isInstanceOf(ModelRefusedException.class);

    gemini.stubFor(post(urlPathEqualTo(PATH)).willReturn(okJson(answer("STOP", "not json"))));
    assertThatThrownBy(() -> adapter.call(request()))
        .isInstanceOf(ModelOutputInvalidException.class);
  }

  @Test
  void shouldSendNothing_whenGuardBlocksOrKeyIsMissing() {
    GeminiChatAdapter blocked =
        new GeminiChatAdapter(
            new FailClosedEgressGuard(),
            new ShromikaiProperties.Provider("k", gemini.baseUrl()),
            mapper,
            new Backoff());
    GeminiChatAdapter unconfigured =
        new GeminiChatAdapter(
            request -> {},
            new ShromikaiProperties.Provider(null, gemini.baseUrl()),
            mapper,
            new Backoff());

    assertThatThrownBy(() -> blocked.call(request())).isInstanceOf(EgressBlockedException.class);
    assertThatThrownBy(() -> unconfigured.call(request()))
        .isInstanceOf(UpstreamUnavailableException.class);
    gemini.verify(0, postRequestedFor(urlPathEqualTo(PATH)));
  }

  @Test
  void shouldKeepGoogleErrorStatusInTheReasonCodeOfARejectedRequest() {
    gemini.stubFor(
        post(urlPathEqualTo(PATH))
            .willReturn(
                aResponse()
                    .withStatus(403)
                    .withBody(
                        "{\"error\":{\"code\":403,\"status\":\"PERMISSION_DENIED\","
                            + "\"message\":\"The caller does not have permission\"}}")));

    assertThatThrownBy(() -> adapter.call(request()))
        .isInstanceOfSatisfying(
            ModelRequestRejectedException.class,
            e -> {
              assertThat(e.reasonCode())
                  .startsWith("gemini-http-403 PERMISSION_DENIED")
                  .contains("does not have permission");
              assertThat(e.detail()).isNull();
            });
  }

  @Test
  void shouldTurnThinkingOffForGemini25AndCountThinkingTokensAsOutput() throws Exception {
    gemini.stubFor(
        post(urlPathEqualTo("/v1beta/models/gemini-2.5-flash:generateContent"))
            .willReturn(
                okJson(
                    "{\"candidates\":[{\"content\":{\"parts\":[{\"text\":\"{}\"}]},"
                        + "\"finishReason\":\"STOP\"}],\"usageMetadata\":{\"promptTokenCount\":10,"
                        + "\"candidatesTokenCount\":5,\"thoughtsTokenCount\":40}}")));
    ChatRequest base = request();
    ChatRequest flash =
        new ChatRequest(
            base.promptId(),
            base.promptVersion(),
            base.role(),
            "gemini-2.5-flash",
            base.system(),
            base.user(),
            base.outputSchema(),
            150,
            base.timeout(),
            null,
            null);

    ChatResponse response = adapter.call(flash);

    assertThat(response.usage().outputTokens()).as("candidates plus thinking").isEqualTo(45);
    LoggedRequest sent =
        gemini
            .findAll(
                postRequestedFor(urlPathEqualTo("/v1beta/models/gemini-2.5-flash:generateContent")))
            .get(0);
    JsonNode body = mapper.readTree(sent.getBodyAsString());
    assertThat(body.at("/generationConfig/thinkingConfig/thinkingBudget").asInt(-1)).isZero();
    assertThat(body.at("/generationConfig/maxOutputTokens").asInt()).isEqualTo(150);
  }

  @Test
  void shouldLeaveThinkingSettingsAloneForOtherModels() throws Exception {
    gemini.stubFor(
        post(urlPathEqualTo(PATH)).willReturn(okJson(answer("STOP", "{\"echo\":\"hello\"}"))));

    adapter.call(request());

    LoggedRequest sent = gemini.findAll(postRequestedFor(urlPathEqualTo(PATH))).get(0);
    assertThat(
            mapper.readTree(sent.getBodyAsString()).at("/generationConfig").has("thinkingConfig"))
        .isFalse();
  }

  @Test
  void shouldMapModelNotFound_toRejectedRequestWithoutRetry() {
    gemini.stubFor(
        post(urlPathEqualTo(PATH))
            .willReturn(
                aResponse()
                    .withStatus(404)
                    .withBody(
                        "{\"error\":{\"code\":404,\"status\":\"NOT_FOUND\","
                            + "\"message\":\"models/gemini-test is not found\"}}")));

    assertThatThrownBy(() -> adapter.call(request()))
        .isInstanceOfSatisfying(
            ModelRequestRejectedException.class,
            e -> {
              assertThat(e.httpStatus()).isEqualTo(404);
              assertThat(e.reasonCode()).startsWith("gemini-http-404 NOT_FOUND");
            });
    gemini.verify(1, postRequestedFor(urlPathEqualTo(PATH)));
  }

  private static final String QUOTA_429 =
      """
      {"error":{"code":429,"message":"You exceeded your current quota. Clause text: the worker shall pay 5000",
       "status":"RESOURCE_EXHAUSTED","details":[
        {"@type":"type.googleapis.com/google.rpc.QuotaFailure","violations":[
          {"quotaMetric":"generativelanguage.googleapis.com/generate_content_free_tier_requests",
           "quotaId":"GenerateRequestsPerMinutePerProjectPerModel-FreeTier",
           "quotaDimensions":{"location":"global","model":"gemini-test"},"quotaValue":"5"}]},
        {"@type":"type.googleapis.com/google.rpc.RetryInfo","retryDelay":"34s"}]}}
      """;

  private GeminiChatAdapter quickAdapter() {
    return new GeminiChatAdapter(
        request -> {},
        new ShromikaiProperties.Provider("gemini-key", gemini.baseUrl()),
        GeminiProperties.defaults(),
        mapper,
        new Backoff(Duration.ofMillis(1), ms -> {}),
        null);
  }

  @Test
  void shouldCarryAContentFreeQuotaDiagnostic_onAnExhausted429() {
    gemini.stubFor(
        post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(429).withBody(QUOTA_429)));

    assertThatThrownBy(() -> quickAdapter().call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> {
              var d = e.diagnostic();
              assertThat(d).isNotNull();
              assertThat(d.httpStatus()).isEqualTo(429);
              assertThat(d.errorStatus()).isEqualTo("RESOURCE_EXHAUSTED");
              assertThat(d.retryDelaySeconds()).isEqualTo(34);
              assertThat(d.violations()).hasSize(1);
              var v = d.violations().getFirst();
              assertThat(v.quotaMetric()).endsWith("generate_content_free_tier_requests");
              assertThat(v.quotaId())
                  .isEqualTo("GenerateRequestsPerMinutePerProjectPerModel-FreeTier");
              assertThat(v.quotaValue()).isEqualTo("5");
              assertThat(v.model()).isEqualTo("gemini-test");
              // Google's free-text message is never kept: it could echo request text.
              assertThat(d.toString()).doesNotContain("Clause text").doesNotContain("5000");
              assertThat(d.summary()).contains("RESOURCE_EXHAUSTED").contains("limit=5");
            });
  }

  @Test
  void shouldGiveAnEmptyDiagnostic_whenThe429BodyIsEmptyOrNotJson() {
    gemini.stubFor(
        post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(429).withBody("<html>")));

    assertThatThrownBy(() -> quickAdapter().call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> {
              assertThat(e.diagnostic()).isNotNull();
              assertThat(e.diagnostic().httpStatus()).isEqualTo(429);
              assertThat(e.diagnostic().errorStatus()).isEmpty();
              assertThat(e.diagnostic().violations()).isEmpty();
            });
  }

  @Test
  void shouldRetryAfter429_andReturnTheLaterAnswer() {
    gemini.stubFor(
        post(urlPathEqualTo(PATH))
            .inScenario("429")
            .whenScenarioStateIs(Scenario.STARTED)
            .willReturn(aResponse().withStatus(429))
            .willSetStateTo("second"));
    gemini.stubFor(
        post(urlPathEqualTo(PATH))
            .inScenario("429")
            .whenScenarioStateIs("second")
            .willReturn(okJson(answer("STOP", "{\"echo\":\"late\"}"))));

    ChatResponse response = adapter.call(request());

    assertThat(response.output().get("echo").asText()).isEqualTo("late");
    gemini.verify(2, postRequestedFor(urlPathEqualTo(PATH)));
  }

  @Test
  void shouldBackOffAt500msThenOneSecond_beforeGivingUpOn429() {
    gemini.stubFor(post(urlPathEqualTo(PATH)).willReturn(aResponse().withStatus(429)));
    java.util.List<Long> sleeps = new java.util.ArrayList<>();
    GeminiChatAdapter real =
        new GeminiChatAdapter(
            request -> {},
            new ShromikaiProperties.Provider("gemini-key", gemini.baseUrl()),
            GeminiProperties.defaults(),
            mapper,
            new Backoff(Duration.ofMillis(500), sleeps::add),
            null);

    assertThatThrownBy(() -> real.call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class, e -> assertThat(e.httpStatus()).isEqualTo(429));

    assertThat(sleeps).containsExactly(500L, 1000L);
    gemini.verify(3, postRequestedFor(urlPathEqualTo(PATH)));
  }

  @Test
  void shouldStopCallingGoogle_duringTheCoolDownAfterAnExhausted429() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-10T10:00:00Z"));
    GeminiPacer pacer =
        new GeminiPacer(
            100, 100, Duration.ofSeconds(5), Duration.ofSeconds(60), clock, millis -> {});
    GeminiChatAdapter paced =
        new GeminiChatAdapter(
            request -> {},
            new ShromikaiProperties.Provider("gemini-key", gemini.baseUrl()),
            GeminiProperties.defaults(),
            mapper,
            new Backoff(Duration.ZERO, millis -> {}),
            pacer);
    gemini.stubFor(
        post(urlPathEqualTo(PATH))
            .willReturn(aResponse().withStatus(429).withHeader("Retry-After", "30")));

    assertThatThrownBy(() -> paced.call(request()))
        .isInstanceOf(UpstreamUnavailableException.class);
    gemini.verify(3, postRequestedFor(urlPathEqualTo(PATH)));

    assertThatThrownBy(() -> paced.call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> {
              assertThat(e.reasonCode()).isEqualTo("gemini-cooling-down");
              assertThat(e.httpStatus()).isEqualTo(429);
              assertThat(e.retryAfterSeconds()).isEqualTo(30);
            });
    gemini.verify(3, postRequestedFor(urlPathEqualTo(PATH))); // nothing new was sent

    clock.advance(Duration.ofSeconds(31));
    gemini.stubFor(post(urlPathEqualTo(PATH)).willReturn(okJson(answer("STOP", "{}"))));
    assertThat(paced.call(request()).output()).isNotNull();
  }

  @Test
  void shouldUseTheRetryDelayInTheErrorBody_whenThereIsNoRetryAfterHeader() {
    MutableClock clock = new MutableClock(Instant.parse("2026-12-10T10:00:00Z"));
    GeminiPacer pacer =
        new GeminiPacer(
            100, 100, Duration.ofSeconds(5), Duration.ofSeconds(60), clock, millis -> {});
    GeminiChatAdapter paced =
        new GeminiChatAdapter(
            request -> {},
            new ShromikaiProperties.Provider("gemini-key", gemini.baseUrl()),
            GeminiProperties.defaults(),
            mapper,
            new Backoff(Duration.ZERO, millis -> {}),
            pacer);
    gemini.stubFor(
        post(urlPathEqualTo(PATH))
            .willReturn(
                aResponse()
                    .withStatus(429)
                    .withBody(
                        "{\"error\":{\"code\":429,\"status\":\"RESOURCE_EXHAUSTED\","
                            + "\"details\":[{\"@type\":\"type.googleapis.com/google.rpc.RetryInfo\","
                            + "\"retryDelay\":\"34s\"}]}}")));

    assertThatThrownBy(() -> paced.call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> assertThat(e.retryAfterSeconds()).isEqualTo(34));
    assertThatThrownBy(() -> paced.call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> assertThat(e.retryAfterSeconds()).isEqualTo(34));
  }

  @Test
  void shouldNotSendAnything_whenTheDailyLimitIsUsed() {
    GeminiPacer pacer =
        new GeminiPacer(
            100,
            1,
            Duration.ofSeconds(5),
            Duration.ofSeconds(60),
            new MutableClock(Instant.parse("2026-12-10T10:00:00Z")),
            millis -> {});
    GeminiChatAdapter paced =
        new GeminiChatAdapter(
            request -> {},
            new ShromikaiProperties.Provider("gemini-key", gemini.baseUrl()),
            GeminiProperties.defaults(),
            mapper,
            new Backoff(Duration.ZERO, millis -> {}),
            pacer);
    gemini.stubFor(post(urlPathEqualTo(PATH)).willReturn(okJson(answer("STOP", "{}"))));

    paced.call(request());

    assertThatThrownBy(() -> paced.call(request()))
        .isInstanceOfSatisfying(
            UpstreamUnavailableException.class,
            e -> assertThat(e.reasonCode()).isEqualTo("gemini-daily-limit"));
    gemini.verify(1, postRequestedFor(urlPathEqualTo(PATH)));
  }

  @Test
  void shouldAddThinkingHeadroomAndLevel_forModelsThatThinkByDefault() throws Exception {
    gemini.stubFor(post(urlPathEqualTo(PATH)).willReturn(okJson(answer("STOP", "{}"))));
    GeminiProperties settings =
        new GeminiProperties(
            GeminiProperties.DataPolicy.FREE_TIER,
            5,
            100,
            Duration.ofSeconds(10),
            Duration.ofSeconds(60),
            "low",
            512,
            true);
    GeminiChatAdapter thinking =
        new GeminiChatAdapter(
            request -> {},
            new ShromikaiProperties.Provider("gemini-key", gemini.baseUrl()),
            settings,
            mapper,
            new Backoff(Duration.ZERO, millis -> {}),
            null);

    thinking.call(request());

    LoggedRequest sent = gemini.findAll(postRequestedFor(urlPathEqualTo(PATH))).get(0);
    JsonNode body = mapper.readTree(sent.getBodyAsString());
    assertThat(body.at("/generationConfig/maxOutputTokens").asInt()).isEqualTo(64 + 512);
    assertThat(body.at("/generationConfig/thinkingConfig/thinkingLevel").asText()).isEqualTo("low");
  }

  @Test
  void shouldReportMaxTokensAsInvalidOutput_notAsAnAnswer() {
    gemini.stubFor(
        post(urlPathEqualTo(PATH)).willReturn(okJson(answer("MAX_TOKENS", "{\"label\":\"SUP"))));

    assertThatThrownBy(() -> adapter.call(request()))
        .isInstanceOfSatisfying(
            ModelOutputInvalidException.class,
            e -> assertThat(e.reasonCode()).isEqualTo("gemini-max-tokens"));
  }
}
