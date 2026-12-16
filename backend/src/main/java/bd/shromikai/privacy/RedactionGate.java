package bd.shromikai.privacy;

import bd.shromikai.shared.config.ShromikaiProperties;
import java.util.concurrent.Semaphore;
import java.util.function.Supplier;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * Lets only a configured number of contracts through the local PII model at once (setting {@code
 * shromikai.privacy.max-concurrent-redactions}, ADR-0037). The others wait in arrival order. On a
 * CPU-bound host every chunk of a second contract would otherwise compete with the first one and
 * time out. {@code 0} means no limit. A waiting analysis has made no cloud call (R-03); this only
 * delays the REDACT step.
 */
@Component
public final class RedactionGate {

  private final Semaphore permits;

  @Autowired
  public RedactionGate(ShromikaiProperties properties) {
    this(properties.privacy().maxConcurrentRedactions());
  }

  /**
   * @param max contracts redacted at once; 0 or less means no limit
   */
  public RedactionGate(int max) {
    this.permits = max > 0 ? new Semaphore(max, true) : null;
  }

  /** No limit. */
  public static RedactionGate unlimited() {
    return new RedactionGate(0);
  }

  /** Runs the work once a place is free and gives the place back, also when the work fails. */
  public <T> T run(Supplier<T> work) {
    if (permits == null) {
      return work.get();
    }
    try {
      permits.acquire();
    } catch (InterruptedException e) {
      Thread.currentThread().interrupt();
      throw new IllegalStateException("interrupted while waiting for the local PII model", e);
    }
    try {
      return work.get();
    } finally {
      permits.release();
    }
  }

  /** Redactions waiting for a place (always 0 without a limit). */
  public int queued() {
    return permits == null ? 0 : permits.getQueueLength();
  }
}
