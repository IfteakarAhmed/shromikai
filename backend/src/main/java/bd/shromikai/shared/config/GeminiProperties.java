package bd.shromikai.shared.config;

import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Gemini settings that are not the endpoint or the model ID (those stay in {@code
 * shromikai.providers.gemini} and {@code shromikai.models.*}): the data policy of the account the
 * key belongs to, the request limits of its tier and thinking settings (ADR-0031).
 *
 * @param dataPolicy what Google may do with submitted content. {@link DataPolicy#FREE_TIER}: Google
 *     may use prompts and answers to improve its products and human reviewers may read them, so
 *     only synthetic demo and evaluation contracts are acceptable; {@link DataPolicy#PAID}: the
 *     paid-tier terms, no such use
 * @param requestsPerMinute the free-tier limit of the chosen model; the client paces itself below
 *     it. The default is deliberately conservative
 * @param requestsPerDay the daily limit (resets at midnight Pacific time); a call over it is not
 *     sent
 * @param maxPacingWait the longest the client waits for a free minute slot; beyond it the call is
 *     rejected and the verifier falls back
 * @param coolDown how long Gemini is skipped after a 429 that survived its retries and gave no
 *     delay of its own
 * @param thinkingLevel the {@code thinkingLevel} sent to models that think by default (Gemini 3 and
 *     later); empty leaves the provider default
 * @param thinkingHeadroomTokens extra output tokens allowed for thinking, because thinking tokens
 *     count against {@code maxOutputTokens} and would otherwise cut a short verdict off
 * @param claudeFallbackEnabled whether the support check may fall back to the Claude prompt when
 *     Gemini cannot answer; switched off only for a Gemini-only evaluation run (no Anthropic
 *     spend), where a Gemini failure leaves the finding {@code UNCERTAIN}
 */
@Validated
@ConfigurationProperties("shromikai.gemini")
public record GeminiProperties(
    @DefaultValue("FREE_TIER") @NotNull DataPolicy dataPolicy,
    @DefaultValue("5") @Min(1) int requestsPerMinute,
    @DefaultValue("100") @Min(1) int requestsPerDay,
    @DefaultValue("10s") @NotNull Duration maxPacingWait,
    @DefaultValue("60s") @NotNull Duration coolDown,
    @Nullable String thinkingLevel,
    @DefaultValue("1024") @Min(0) int thinkingHeadroomTokens,
    @DefaultValue("true") boolean claudeFallbackEnabled) {

  /** The account's data terms, as configured by the operator. */
  public enum DataPolicy {
    FREE_TIER,
    PAID
  }

  public static GeminiProperties defaults() {
    return new GeminiProperties(
        DataPolicy.FREE_TIER,
        5,
        100,
        Duration.ofSeconds(10),
        Duration.ofSeconds(60),
        null,
        1024,
        true);
  }

  public @Nullable String thinkingLevelOrNull() {
    return thinkingLevel == null || thinkingLevel.isBlank() ? null : thinkingLevel.strip();
  }
}
