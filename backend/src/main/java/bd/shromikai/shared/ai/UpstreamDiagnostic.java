package bd.shromikai.shared.ai;

import java.util.List;
import org.jspecify.annotations.Nullable;

/**
 * Why a provider refused a call, in identifiers only (ADR-0031): HTTP status, the provider's error
 * status (for example {@code RESOURCE_EXHAUSTED}), the retry delay and, for a quota error, which
 * quota was hit and its limit. It never holds the provider's free-text message, which could echo
 * request text, so it is safe for ledgers, run records and logs.
 *
 * @param errorStatus the provider's status code string; empty when the body had none
 * @param retryDelaySeconds the provider's retry delay, if it gave one
 */
public record UpstreamDiagnostic(
    int httpStatus,
    String errorStatus,
    @Nullable Integer retryDelaySeconds,
    List<Violation> violations) {

  /**
   * One violated quota.
   *
   * @param quotaValue the limit, as the provider reports it (a string such as {@code "5"})
   */
  public record Violation(String quotaMetric, String quotaId, String quotaValue, String model) {}

  public UpstreamDiagnostic {
    violations = List.copyOf(violations);
  }

  /** A one-line form for notes: status, quota IDs with their limits and the retry delay. */
  public String summary() {
    StringBuilder sb = new StringBuilder().append(httpStatus);
    if (!errorStatus.isEmpty()) {
      sb.append(' ').append(errorStatus);
    }
    for (Violation v : violations) {
      sb.append(' ').append(v.quotaId()).append(" limit=").append(v.quotaValue());
      if (!v.model().isEmpty()) {
        sb.append(" model=").append(v.model());
      }
    }
    if (retryDelaySeconds != null) {
      sb.append(" retryDelay=").append(retryDelaySeconds).append('s');
    }
    return sb.toString();
  }
}
