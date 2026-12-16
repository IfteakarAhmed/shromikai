package bd.shromikai.api;

/**
 * E-46 {@code GET /api/v1/live-status}: may the front end use the live system (ADR-0037)? It
 * carries no amount, no model name and no contract data. Anything but {@code live} makes the front
 * end show the static recorded replay, always labelled as recorded (R-12).
 */
public record LiveStatus(boolean live, Mode mode, Reason reason) {

  /** Whether the models answer live or replay recordings. */
  public enum Mode {
    LIVE,
    RECORDED
  }

  /** Why the system is, or is not, live. */
  public enum Reason {
    READY,
    WARMING_UP,
    DAILY_CAP,
    RECORDED_MODE,
    NOT_CONFIGURED,
    DEGRADED
  }

  /** State of the local-model warm-up; {@code NOT_USED} where nothing loads the models at start. */
  public enum Warmup {
    NOT_USED,
    WARMING,
    READY,
    FAILED
  }

  /**
   * Decides in a fixed order: recorded models, no API key, local models not ready, then the budget
   * (at least one per-analysis cap must remain, so an analysis that starts can finish).
   */
  public static LiveStatus of(
      boolean recordedModels,
      boolean cloudKeyConfigured,
      Warmup warmup,
      long remainingBudgetMicros,
      long perAnalysisCapMicros) {
    if (recordedModels) {
      return new LiveStatus(false, Mode.RECORDED, Reason.RECORDED_MODE);
    }
    if (!cloudKeyConfigured) {
      return new LiveStatus(false, Mode.LIVE, Reason.NOT_CONFIGURED);
    }
    if (warmup == Warmup.WARMING) {
      return new LiveStatus(false, Mode.LIVE, Reason.WARMING_UP);
    }
    if (warmup == Warmup.FAILED) {
      return new LiveStatus(false, Mode.LIVE, Reason.DEGRADED);
    }
    if (remainingBudgetMicros < perAnalysisCapMicros) {
      return new LiveStatus(false, Mode.LIVE, Reason.DAILY_CAP);
    }
    return new LiveStatus(true, Mode.LIVE, Reason.READY);
  }
}
