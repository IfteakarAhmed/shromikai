package bd.shromikai.verify.internal;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.shared.ai.EgressContext;
import bd.shromikai.shared.ai.ModelException;
import bd.shromikai.shared.ai.ModelGateway;
import bd.shromikai.shared.ai.ModelOutputInvalidException;
import bd.shromikai.shared.ai.ModelRefusedException;
import bd.shromikai.shared.ai.ModelRequestRejectedException;
import bd.shromikai.shared.ai.ModelTimeoutException;
import bd.shromikai.shared.ai.TokenUsage;
import bd.shromikai.shared.ai.UpstreamUnavailableException;
import bd.shromikai.shared.config.GeminiProperties;
import bd.shromikai.shared.config.ShromikaiProperties;
import bd.shromikai.shared.text.OverlapChecker;
import bd.shromikai.verify.ClauseContext;
import bd.shromikai.verify.FactView;
import bd.shromikai.verify.Governs;
import bd.shromikai.verify.SupportLabel;
import bd.shromikai.verify.VerifierIndependence;
import com.fasterxml.jackson.databind.JsonNode;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Check (c), the independent support judgement (architecture §7.3, FR-44): Gemini Flash through
 * {@code verify-support} when a Gemini model is configured ({@code DIFFERENT_FAMILY}); when it
 * cannot answer (HTTP error after the adapter's retries, a cool-down or daily limit of the free
 * tier, timeout, refusal, or output that is invalid after the gateway's one repair), the separate
 * Claude prompt {@code verify-support-claude} (flagged {@code SAME_FAMILY}). If neither verifier
 * can answer, or the Claude fallback is switched off (evaluation without Anthropic spend) and
 * Gemini could not, the result is {@link Unavailable}, which the decision table maps to {@code
 * UNCERTAIN}, never to {@code VERIFIED}. Malformed output of Claude as the only verifier counts as
 * {@code UNRELATED}. The verifier receives the claim, the quote and statute text only, never a
 * contract clause (R-06, {@code VerifierInputTest}); the claim passes the egress guard (R-03). With
 * a clause context (type and typed facts, ADR-0033) the Claude prompt v3 runs instead and also says
 * whether the section governs the clause.
 */
@Component
public final class SupportVerifier {

  static final String PRIMARY = "verify-support";
  static final String FALLBACK = "verify-support-claude";

  /** The version without clause context, pinned so that a newer version never changes it. */
  static final int FALLBACK_NO_CONTEXT_VERSION = 2;

  /** The clause-aware version (ADR-0033); Claude only, used when a clause context exists. */
  static final int CLAUSE_AWARE_VERSION = 3;

  /** The result of the support check. */
  public sealed interface Outcome {}

  /** A model judged the claim. */
  public record Judged(
      SupportLabel label,
      double confidence,
      String reason,
      VerifierIndependence independence,
      String modelId,
      TokenUsage usage,
      @Nullable Governs governs)
      implements Outcome {

    public Judged(
        SupportLabel label,
        double confidence,
        String reason,
        VerifierIndependence independence,
        String modelId,
        TokenUsage usage) {
      this(label, confidence, reason, independence, modelId, usage, null);
    }
  }

  /** No verifier could be reached. */
  public record Unavailable(TokenUsage usage) implements Outcome {}

  private final ModelGateway gateway;
  private final ShromikaiProperties.Models models;
  private final boolean claudeFallback;

  @Autowired
  public SupportVerifier(
      ModelGateway gateway, ShromikaiProperties properties, GeminiProperties gemini) {
    this(gateway, properties.models(), gemini.claudeFallbackEnabled());
  }

  public SupportVerifier(ModelGateway gateway, ShromikaiProperties.Models models) {
    this(gateway, models, true);
  }

  public SupportVerifier(
      ModelGateway gateway, ShromikaiProperties.Models models, boolean claudeFallback) {
    this.gateway = gateway;
    this.models = models;
    this.claudeFallback = claudeFallback;
  }

  /**
   * @param egress the job's egress context; the claim is model-written and could hold a protected
   *     value, so the guard must see it (R-03)
   * @param document index of the redacted document; a claim sharing 8 tokens with it is contract
   *     text and is not sent, the result is {@link Unavailable} and the finding stays {@code
   *     UNCERTAIN} (R-02)
   */
  public Outcome verify(
      SensitiveText claim,
      String sectionText,
      @Nullable String translation,
      String quote,
      EgressContext egress,
      OverlapChecker document) {
    return verify(claim, sectionText, translation, quote, egress, document, null);
  }

  /**
   * As above; with a {@code clause} the clause-aware prompt v3 runs on Claude only and also answers
   * whether the section governs the clause (ADR-0033). The context is a clause type and typed
   * facts, never clause text. Without one the request is that of prompt v2, unchanged.
   */
  public Outcome verify(
      SensitiveText claim,
      String sectionText,
      @Nullable String translation,
      String quote,
      EgressContext egress,
      OverlapChecker document,
      @Nullable ClauseContext clause) {
    if (document.overlaps(claim.reveal())) {
      return new Unavailable(TokenUsage.NONE);
    }
    if (clause != null) {
      return clauseAware(claim, sectionText, translation, quote, egress, clause);
    }
    Map<String, String> variables =
        Map.of(
            "claim",
            claim.reveal(),
            "quote",
            quote,
            "section_text",
            sectionText,
            "translation_text",
            translation == null || translation.isBlank() ? "none" : translation);
    boolean geminiTried = false;
    if (models.verifierOrNull() != null) {
      geminiTried = true;
      try {
        return judged(
            gateway.call(PRIMARY, variables, egress), VerifierIndependence.DIFFERENT_FAMILY);
      } catch (ModelOutputInvalidException
          | UpstreamUnavailableException
          | ModelTimeoutException
          | ModelRefusedException
          | ModelRequestRejectedException e) {
        // Gemini could not give a usable verdict (a 429 or outage, a closed model, invalid output
        // even after the gateway's repair): ask the Claude prompt instead. A policy failure such
        // as an egress block is not caught here and stops the analysis.
        if (!claudeFallback) {
          return new Unavailable(TokenUsage.NONE);
        }
      }
    }
    try {
      return judged(
          gateway.call(FALLBACK, FALLBACK_NO_CONTEXT_VERSION, variables, egress),
          VerifierIndependence.SAME_FAMILY);
    } catch (ModelOutputInvalidException e) {
      // Both verifiers failed after Gemini: no verdict, so the finding stays UNCERTAIN. Claude as
      // the only verifier keeps its documented rule: unusable output counts as UNRELATED.
      return geminiTried
          ? new Unavailable(TokenUsage.NONE)
          : malformed(VerifierIndependence.SAME_FAMILY, models.verifierFallback());
    } catch (UpstreamUnavailableException
        | ModelTimeoutException
        | ModelRefusedException
        | ModelRequestRejectedException e) {
      return new Unavailable(TokenUsage.NONE);
    } catch (ModelException other) {
      // An egress block or any other policy failure must stop the analysis, not be absorbed.
      throw other;
    }
  }

  /**
   * Prompt v3 of the Claude verifier. No Gemini mirror exists (ADR-0033), so Gemini is not asked
   * even when configured. Any failure leaves the citation {@code UNCERTAIN}; falling back to the
   * clause-blind prompt would be more permissive.
   */
  private Outcome clauseAware(
      SensitiveText claim,
      String sectionText,
      @Nullable String translation,
      String quote,
      EgressContext egress,
      ClauseContext clause) {
    List<Map<String, Object>> facts = new ArrayList<>();
    for (FactView fact : clause.facts()) {
      Map<String, Object> item = new LinkedHashMap<>();
      item.put("parameter", fact.parameter());
      item.put("value", fact.value());
      item.put("unit", fact.unit());
      facts.add(item);
    }
    Map<String, Object> variables = new LinkedHashMap<>();
    variables.put("claim", claim.reveal());
    variables.put("quote", quote);
    variables.put("section_text", sectionText);
    variables.put(
        "translation_text", translation == null || translation.isBlank() ? "none" : translation);
    variables.put("clause_type", clause.clauseType());
    variables.put("clause_facts", facts);
    try {
      return judged(
          gateway.call(FALLBACK, CLAUSE_AWARE_VERSION, variables, egress),
          VerifierIndependence.SAME_FAMILY);
    } catch (ModelOutputInvalidException
        | UpstreamUnavailableException
        | ModelTimeoutException
        | ModelRefusedException
        | ModelRequestRejectedException e) {
      return new Unavailable(TokenUsage.NONE);
    }
  }

  private static Judged judged(ModelGateway.Result result, VerifierIndependence independence) {
    JsonNode out = result.output();
    SupportLabel label = SupportLabel.valueOf(out.path("label").asText());
    double confidence = Math.max(0.0, Math.min(1.0, out.path("confidence").asDouble(0)));
    String reason = out.path("reason").asText("");
    if (reason.length() > 200) {
      reason = reason.substring(0, 200);
    }
    Governs governs =
        out.hasNonNull("governs") ? Governs.valueOf(out.path("governs").asText()) : null;
    return new Judged(
        label, confidence, reason, independence, result.modelId(), result.usage(), governs);
  }

  private static Judged malformed(VerifierIndependence independence, @Nullable String modelId) {
    return new Judged(
        SupportLabel.UNRELATED,
        0.0,
        "malformed verifier output",
        independence,
        modelId == null ? "unknown" : modelId,
        TokenUsage.NONE);
  }
}
