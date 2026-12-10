package bd.shromikai.analysis.live;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import bd.shromikai.privacy.PiiDetector;
import bd.shromikai.privacy.PrivacyEgressGuard;
import bd.shromikai.shared.ai.EgressContext;
import bd.shromikai.shared.ai.ModelException;
import bd.shromikai.shared.ai.ModelGateway;
import bd.shromikai.shared.ai.gemini.GeminiChatAdapter;
import bd.shromikai.shared.ai.gemini.GeminiPacer;
import bd.shromikai.shared.ai.internal.Backoff;
import bd.shromikai.shared.config.GeminiProperties;
import bd.shromikai.shared.config.ShromikaiProperties;
import bd.shromikai.testsupport.Requirement;
import bd.shromikai.testsupport.TestGateways;
import bd.shromikai.testsupport.live.GeminiFreeLedger;
import bd.shromikai.testsupport.live.GeminiFreeTierPort;
import bd.shromikai.testsupport.live.LiveEnv;
import bd.shromikai.trace.AuditService;
import bd.shromikai.verify.VerifyFixtures;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

/**
 * FR-44, ADR-0031 (live, free tier): proves that the real Gemini adapter and the {@code
 * verify-support} prompt get a schema-valid verdict from a Flash model, with no cloud call other
 * than Gemini (no Anthropic key is configured) and no US dollar spend. It makes at most three HTTP
 * requests in total (retries count): the first model of {@code GEMINI_SMOKE_MODELS} (default {@code
 * gemini-3.7-flash}), and a backup only when the one before it failed. The input is one fictional
 * statute sentence; nothing here is a contract. Calls are recorded at cost zero in {@link
 * GeminiFreeLedger}, never in the dollar ledger. Runs only with {@code -PliveOk=gemini-smoke}.
 * Writes {@code .live-spend/gemini-smoke-last.json} (content-free).
 */
@Tag("live")
@Requirement("FR-44")
class GeminiFreeTierSmokeIT {

  private static final int MAX_REQUESTS = 3;

  private static final Map<String, String> INPUT =
      Map.of(
          "claim", "An employer must give a worker written notice before dismissal.",
          "quote", "shall give a worker written notice of dismissal",
          "section_text",
              "Fictional section. An employer shall give a worker written notice of dismissal at"
                  + " least fourteen days before the dismissal takes effect.",
          "translation_text", "none");

  @BeforeAll
  static void optIn() {
    assumeTrue(LiveEnv.optedIn("gemini-smoke"), "run with -PliveOk=gemini-smoke");
    assumeTrue(LiveEnv.has("GEMINI_API_KEY"), "GEMINI_API_KEY is not set");
  }

  @Test
  void shouldGetASchemaValidVerdictFromAGeminiFlashModel() throws Exception {
    ObjectMapper mapper = TestGateways.MAPPER;
    List<String> candidates =
        List.of(
            (LiveEnv.has("GEMINI_SMOKE_MODELS")
                    ? LiveEnv.get("GEMINI_SMOKE_MODELS")
                    : "gemini-3.7-flash,gemini-3.6-flash,gemini-3.5-flash")
                .split("\\s*,\\s*"));
    GeminiProperties defaults = GeminiProperties.defaults();
    GeminiProperties settings =
        new GeminiProperties(
            GeminiProperties.DataPolicy.FREE_TIER,
            MAX_REQUESTS,
            MAX_REQUESTS,
            Duration.ZERO,
            defaults.coolDown(),
            LiveEnv.has("GEMINI_THINKING_LEVEL") ? LiveEnv.get("GEMINI_THINKING_LEVEL") : null,
            defaults.thinkingHeadroomTokens(),
            false);
    // One pacer for the whole run: the third HTTP request (a retry included) is the last.
    GeminiPacer pacer =
        new GeminiPacer(
            MAX_REQUESTS,
            MAX_REQUESTS,
            Duration.ZERO,
            defaults.coolDown(),
            Clock.systemUTC(),
            Thread::sleep);
    GeminiFreeLedger ledger =
        new GeminiFreeLedger(
            LiveEnv.has("GEMINI_RPD") ? Integer.parseInt(LiveEnv.get("GEMINI_RPD")) : 100);
    var guard =
        new PrivacyEgressGuard(
            new PiiDetector(), Mockito.mock(AuditService.class), new SimpleMeterRegistry());

    ArrayNode attempts = mapper.createArrayNode();
    ObjectNode success = null;
    for (String model : candidates) {
      if (success != null || pacer.usedToday() >= MAX_REQUESTS) {
        break;
      }
      GeminiChatAdapter adapter =
          new GeminiChatAdapter(
              guard,
              new ShromikaiProperties.Provider(
                  LiveEnv.get("GEMINI_API_KEY"), "https://generativelanguage.googleapis.com"),
              settings,
              mapper,
              new Backoff(),
              pacer);
      var port = new GeminiFreeTierPort(adapter, ledger, "smoke", 1, pacer::usedToday);
      ModelGateway gateway = VerifyFixtures.gateway(VerifyFixtures.models(model), port);
      ObjectNode attempt = attempts.addObject().put("model", model);
      try {
        ModelGateway.Result result = gateway.call("verify-support", INPUT, EgressContext.NONE);
        attempt.put("outcome", "OK").put("modelVersion", result.modelId());
        attempt.put("promptVersion", result.promptVersion());
        attempt.put("label", result.output().path("label").asText());
        attempt.put("confidence", result.output().path("confidence").asDouble());
        attempt.put("tokensIn", result.usage().totalInputTokens());
        attempt.put("tokensOutIncludingThinking", result.usage().outputTokens());
        attempt.put("latencyMs", result.latencyMs());
        attempt.put("finishReason", String.valueOf(result.stopReason()));
        success = attempt;
      } catch (ModelException e) {
        attempt.put("outcome", e.getClass().getSimpleName()).put("reason", e.reasonCode());
      }
      attempt.put("httpRequestsSoFar", pacer.usedToday());
    }

    ObjectNode report = mapper.createObjectNode();
    report.put("maxRequests", MAX_REQUESTS);
    report.put("httpRequests", pacer.usedToday());
    report.put("costUsd", 0);
    report.set("attempts", attempts);
    Path out = Path.of("..", ".live-spend", "gemini-smoke-last.json");
    Files.createDirectories(out.getParent());
    Files.writeString(
        out,
        mapper.copy().enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(report) + "\n",
        StandardCharsets.UTF_8);

    assertThat(pacer.usedToday()).isLessThanOrEqualTo(MAX_REQUESTS);
    assertThat(success)
        .as("no candidate answered; see .live-spend/gemini-smoke-last.json")
        .isNotNull();
    assertThat(success.path("label").asText())
        .isIn("SUPPORTS", "PARTIAL", "CONTRADICTS", "UNRELATED");
  }
}
