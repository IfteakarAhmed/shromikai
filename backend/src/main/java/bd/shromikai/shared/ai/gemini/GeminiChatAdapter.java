package bd.shromikai.shared.ai.gemini;

import bd.shromikai.shared.ai.ChatPort;
import bd.shromikai.shared.ai.ChatRequest;
import bd.shromikai.shared.ai.ChatResponse;
import bd.shromikai.shared.ai.EgressGuard;
import bd.shromikai.shared.ai.ModelOutputInvalidException;
import bd.shromikai.shared.ai.ModelRefusedException;
import bd.shromikai.shared.ai.ModelRequestRejectedException;
import bd.shromikai.shared.ai.ModelTimeoutException;
import bd.shromikai.shared.ai.TokenUsage;
import bd.shromikai.shared.ai.UpstreamDiagnostic;
import bd.shromikai.shared.ai.UpstreamUnavailableException;
import bd.shromikai.shared.ai.internal.Backoff;
import bd.shromikai.shared.ai.internal.RetryAfter;
import bd.shromikai.shared.config.GeminiProperties;
import bd.shromikai.shared.config.ShromikaiProperties;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ObjectNode;
import java.io.IOException;
import java.net.SocketTimeoutException;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.Set;
import org.jspecify.annotations.Nullable;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientResponseException;

/**
 * Gemini verifier and judge through a {@code RestClient} (ADR-0005): JSON response mode with a
 * response schema, temperature 0, API key in the {@code x-goog-api-key} header (never in the URL).
 * Every call takes a slot from the {@link GeminiPacer} first (free-tier limits, cool-down after an
 * exhausted 429; ADR-0031), and retries (2, from 500 ms, only on 408, 429, 5xx and connection
 * errors) each take a slot too. Only text that passed the egress guard is sent (R-03).
 */
public final class GeminiChatAdapter implements ChatPort {

  private static final Set<String> BLOCKED_FINISH =
      Set.of("SAFETY", "RECITATION", "BLOCKLIST", "PROHIBITED_CONTENT", "SPII");

  private final EgressGuard egressGuard;
  private final ShromikaiProperties.Provider provider;
  private final GeminiProperties settings;
  private final ObjectMapper mapper;
  private final Backoff backoff;
  private final @Nullable GeminiPacer pacer;
  private final HttpClient httpClient;

  /** An adapter without client-side pacing, for tests and tools that count their own calls. */
  public GeminiChatAdapter(
      EgressGuard egressGuard,
      ShromikaiProperties.Provider provider,
      ObjectMapper mapper,
      Backoff backoff) {
    this(egressGuard, provider, GeminiProperties.defaults(), mapper, backoff, null);
  }

  public GeminiChatAdapter(
      EgressGuard egressGuard,
      ShromikaiProperties.Provider provider,
      GeminiProperties settings,
      ObjectMapper mapper,
      Backoff backoff,
      @Nullable GeminiPacer pacer) {
    this.egressGuard = Objects.requireNonNull(egressGuard, "an egress guard is required (R-03)");
    this.provider = provider;
    this.settings = settings;
    this.pacer = pacer;
    this.mapper = mapper;
    this.backoff = backoff;
    this.httpClient = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).build();
  }

  @Override
  public String provider() {
    return "gemini";
  }

  @Override
  public ChatResponse call(ChatRequest request) {
    egressGuard.check(request);
    if (!provider.configured() || request.modelId().isBlank()) {
      throw new UpstreamUnavailableException(
          "gemini-not-configured", UpstreamUnavailableException.NOT_CONFIGURED, null);
    }
    ObjectNode body = body(request);
    JsonNode response;
    try {
      response = backoff.call(() -> post(request, body));
    } catch (GeminiPacer.Rejected rejected) {
      throw new UpstreamUnavailableException(
          rejected.reasonCode(), 429, rejected.retryAfterSeconds());
    } catch (UpstreamUnavailableException e) {
      if (e.httpStatus() == 429 && pacer != null) {
        // The retries did not help: stop calling Google for the delay it named.
        Integer delay = e.retryAfterSeconds();
        pacer.coolDown(delay == null ? null : Duration.ofSeconds(delay));
      }
      throw e;
    }
    return toResponse(request, response);
  }

  ObjectNode body(ChatRequest request) {
    ObjectNode body = mapper.createObjectNode();
    body.putObject("systemInstruction").putArray("parts").addObject().put("text", request.system());
    ObjectNode content = body.putArray("contents").addObject();
    content.put("role", "user");
    content.putArray("parts").addObject().put("text", request.user().reveal());
    ObjectNode config = body.putObject("generationConfig");
    config.put("responseMimeType", "application/json");
    config.set("responseJsonSchema", schemaForGemini(request.outputSchema()));
    config.put("temperature", request.temperature() == null ? 0.0 : request.temperature());
    int maxOutputTokens = request.maxOutputTokens();
    if (request.modelId().startsWith("gemini-2.5")) {
      // 2.5 Flash thinks by default and thinking tokens count against maxOutputTokens; a short
      // JSON verdict needs none.
      config.putObject("thinkingConfig").put("thinkingBudget", 0);
    } else {
      // Later families think by default and cannot be switched off. Their thinking tokens count
      // against maxOutputTokens, so a short verdict is given headroom instead of being cut off
      // (the answer itself stays bounded by the schema). The thinking level is configuration.
      maxOutputTokens += settings.thinkingHeadroomTokens();
      String level = settings.thinkingLevelOrNull();
      if (level != null) {
        config.putObject("thinkingConfig").put("thinkingLevel", level);
      }
    }
    config.put("maxOutputTokens", maxOutputTokens);
    return body;
  }

  /** Gemini's response schema rejects the {@code $schema} and {@code $id} keywords. */
  private static JsonNode schemaForGemini(JsonNode schema) {
    if (!(schema instanceof ObjectNode object)) {
      return schema;
    }
    ObjectNode copy = object.deepCopy();
    copy.remove("$schema");
    copy.remove("$id");
    return copy;
  }

  private JsonNode post(ChatRequest request, ObjectNode body) {
    if (pacer != null) {
      pacer.acquire();
    }
    JdkClientHttpRequestFactory factory = new JdkClientHttpRequestFactory(httpClient);
    factory.setReadTimeout(request.timeout());
    RestClient client =
        RestClient.builder().baseUrl(provider.baseUrl()).requestFactory(factory).build();
    try {
      return client
          .post()
          .uri("/v1beta/models/{model}:generateContent", request.modelId())
          .header("x-goog-api-key", provider.apiKey())
          .contentType(MediaType.APPLICATION_JSON)
          .body(body)
          .retrieve()
          .body(JsonNode.class);
    } catch (RestClientResponseException e) {
      int status = e.getStatusCode().value();
      if (ModelRequestRejectedException.applies(status)) {
        throw new ModelRequestRejectedException("gemini-http-" + status + reason(e), status);
      }
      HttpHeaders headers = e.getResponseHeaders();
      String retryAfter = headers == null ? null : headers.getFirst(HttpHeaders.RETRY_AFTER);
      Integer delay = RetryAfter.forStatus(status, retryAfter, Instant.now());
      if (delay == null && status == 429) {
        delay = retryDelay(e);
      }
      throw new UpstreamUnavailableException(
          "gemini-http-" + status, status, delay, diagnose(e, status, delay));
    } catch (ResourceAccessException e) {
      if (e.getCause() instanceof HttpTimeoutException
          || e.getCause() instanceof SocketTimeoutException) {
        throw new ModelTimeoutException("gemini-timeout");
      }
      throw new UpstreamUnavailableException("gemini-connection", 0, null);
    }
  }

  /**
   * Google's own error status and message (for example {@code PERMISSION_DENIED}), so a rejected
   * key or model can be told apart from a bad request. It is for logs and traces only; it never
   * becomes the client-facing detail (NFR-04), and Google's message never echoes the request.
   */
  private String reason(RestClientResponseException e) {
    try {
      JsonNode error = mapper.readTree(e.getResponseBodyAsString()).path("error");
      String status = error.path("status").asText("");
      String message = error.path("message").asText("").replaceAll("[\\p{Cntrl}]", " ");
      String text = (status + " " + message).strip();
      return text.isEmpty() ? "" : " " + text.substring(0, Math.min(text.length(), 160));
    } catch (IOException | RuntimeException ignored) {
      return "";
    }
  }

  private static final java.util.regex.Pattern IDENTIFIER =
      java.util.regex.Pattern.compile("[A-Za-z0-9_.:/\\-]{0,200}");

  /** Keeps a value only if it looks like an identifier, so no free text can get through. */
  private static String identifier(JsonNode node) {
    String text = node.asText("");
    return IDENTIFIER.matcher(text).matches() ? text : "";
  }

  /**
   * The provider's error status and, for a quota error, the violated quota with its limit, as
   * identifiers only (ADR-0031). The message text is never read, so nothing from the request can
   * end up in it.
   */
  private UpstreamDiagnostic diagnose(
      RestClientResponseException e, int status, @Nullable Integer retryDelay) {
    String errorStatus = "";
    java.util.List<UpstreamDiagnostic.Violation> violations = new java.util.ArrayList<>();
    try {
      JsonNode error = mapper.readTree(e.getResponseBodyAsString()).path("error");
      errorStatus = identifier(error.path("status"));
      for (JsonNode detail : error.path("details")) {
        if (detail.path("@type").asText("").endsWith("QuotaFailure")) {
          for (JsonNode v : detail.path("violations")) {
            violations.add(
                new UpstreamDiagnostic.Violation(
                    identifier(v.path("quotaMetric")),
                    identifier(v.path("quotaId")),
                    identifier(v.path("quotaValue")),
                    identifier(v.path("quotaDimensions").path("model"))));
          }
        }
      }
    } catch (IOException | RuntimeException ignored) {
      // An unreadable body leaves the status only.
    }
    return new UpstreamDiagnostic(status, errorStatus, retryDelay, violations);
  }

  /**
   * The {@code RetryInfo.retryDelay} (for example {@code "34s"}) of a 429 body, rounded up; {@code
   * null} when the body has none.
   */
  private @Nullable Integer retryDelay(RestClientResponseException e) {
    try {
      for (JsonNode detail :
          mapper.readTree(e.getResponseBodyAsString()).path("error").path("details")) {
        if (detail.path("@type").asText("").endsWith("RetryInfo")) {
          String delay = detail.path("retryDelay").asText("");
          if (delay.endsWith("s")) {
            return (int) Math.ceil(Double.parseDouble(delay.substring(0, delay.length() - 1)));
          }
        }
      }
    } catch (IOException | RuntimeException ignored) {
      // No usable delay: the default cool-down applies.
    }
    return null;
  }

  private ChatResponse toResponse(ChatRequest request, JsonNode response) {
    if (response == null) {
      throw new ModelOutputInvalidException("gemini-empty-response");
    }
    if (!response.path("promptFeedback").path("blockReason").isMissingNode()) {
      throw new ModelRefusedException("gemini-prompt-blocked");
    }
    JsonNode candidate = response.path("candidates").path(0);
    String finishReason = candidate.path("finishReason").asText("");
    if (BLOCKED_FINISH.contains(finishReason)) {
      throw new ModelRefusedException("gemini-refusal");
    }
    if ("MAX_TOKENS".equals(finishReason)) {
      throw new ModelOutputInvalidException("gemini-max-tokens");
    }
    StringBuilder text = new StringBuilder();
    candidate
        .path("content")
        .path("parts")
        .forEach(part -> text.append(part.path("text").asText()));
    JsonNode output;
    try {
      output = mapper.readTree(text.toString());
    } catch (JsonProcessingException e) {
      throw new ModelOutputInvalidException("gemini-output-not-json");
    }
    if (output == null || output.isMissingNode()) {
      throw new ModelOutputInvalidException("gemini-output-not-json");
    }
    JsonNode usage = response.path("usageMetadata");
    return new ChatResponse(
        output,
        response.path("modelVersion").asText(request.modelId()),
        new TokenUsage(
            usage.path("promptTokenCount").asLong(),
            // Thinking tokens are billed as output tokens.
            usage.path("candidatesTokenCount").asLong() + usage.path("thoughtsTokenCount").asLong(),
            usage.path("cachedContentTokenCount").asLong()),
        false,
        finishReason.isEmpty() ? null : finishReason);
  }
}
