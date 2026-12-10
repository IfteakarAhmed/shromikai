package bd.shromikai.shared.ai.gemini;

import bd.shromikai.shared.ai.internal.Backoff;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import org.jspecify.annotations.Nullable;

/**
 * Client-side pacing for the Gemini free tier, which allows few requests per minute and per day
 * (limits are configuration, not code). A call takes a slot before it is sent: it waits for the
 * per-minute window when the wait is short, and is rejected, so the caller can fall back to the
 * other verifier, when the wait would be long, when the daily limit is used or while a cool-down
 * after an exhausted 429 lasts. A rejected call sends nothing and costs nothing. Google resets
 * daily quotas at midnight Pacific time.
 */
public final class GeminiPacer {

  private static final ZoneId PACIFIC = ZoneId.of("America/Los_Angeles");
  private static final Duration WINDOW = Duration.ofMinutes(1);

  /** The pacer refused a call; nothing was sent to Google. */
  public static final class Rejected extends RuntimeException {

    private final String reasonCode;
    private final int retryAfterSeconds;

    Rejected(String reasonCode, int retryAfterSeconds) {
      super(reasonCode);
      this.reasonCode = reasonCode;
      this.retryAfterSeconds = retryAfterSeconds;
    }

    public String reasonCode() {
      return reasonCode;
    }

    public int retryAfterSeconds() {
      return retryAfterSeconds;
    }
  }

  private final int requestsPerMinute;
  private final int requestsPerDay;
  private final Duration maxWait;
  private final Duration defaultCoolDown;
  private final Clock clock;
  private final Backoff.Sleeper sleeper;
  private final ReentrantLock lock = new ReentrantLock();

  /** Start times of accepted calls, oldest first; a start may lie in the near future. */
  private final List<Instant> scheduled = new ArrayList<>();

  private final AtomicLong waitedMillis = new AtomicLong();
  private Instant coolDownUntil = Instant.MIN;
  private LocalDate day = LocalDate.MIN;
  private int usedToday;

  public GeminiPacer(
      int requestsPerMinute,
      int requestsPerDay,
      Duration maxWait,
      Duration defaultCoolDown,
      Clock clock,
      Backoff.Sleeper sleeper) {
    this.requestsPerMinute = requestsPerMinute;
    this.requestsPerDay = requestsPerDay;
    this.maxWait = maxWait;
    this.defaultCoolDown = defaultCoolDown;
    this.clock = clock;
    this.sleeper = sleeper;
  }

  /** Takes a slot, waiting for it if the wait is short; throws {@link Rejected} otherwise. */
  public void acquire() {
    Instant start;
    Instant now = clock.instant();
    lock.lock();
    try {
      if (now.isBefore(coolDownUntil)) {
        throw new Rejected("gemini-cooling-down", secondsUntil(coolDownUntil, now));
      }
      rollDay(now);
      if (usedToday >= requestsPerDay) {
        throw new Rejected("gemini-daily-limit", secondsUntil(nextMidnight(now), now));
      }
      scheduled.removeIf(at -> at.isBefore(now.minus(WINDOW)));
      start = now;
      if (scheduled.size() >= requestsPerMinute) {
        Instant free = scheduled.get(scheduled.size() - requestsPerMinute).plus(WINDOW);
        if (free.isAfter(start)) {
          start = free;
        }
      }
      if (Duration.between(now, start).compareTo(maxWait) > 0) {
        throw new Rejected("gemini-paced-out", (int) WINDOW.toSeconds());
      }
      scheduled.add(start);
      usedToday++;
    } finally {
      lock.unlock();
    }
    Duration wait = Duration.between(now, start);
    if (!wait.isNegative() && !wait.isZero()) {
      try {
        sleeper.sleep(wait.toMillis());
        waitedMillis.addAndGet(wait.toMillis());
      } catch (InterruptedException e) {
        Thread.currentThread().interrupt();
        throw new Rejected("gemini-interrupted", 1);
      }
    }
  }

  /**
   * Stops new calls for the delay Google named, or for the default when it named none. Called after
   * a 429 that survived its retries.
   */
  public void coolDown(@Nullable Duration delay) {
    Duration effective = delay == null || delay.isNegative() ? defaultCoolDown : delay;
    lock.lock();
    try {
      Instant until = clock.instant().plus(effective);
      if (until.isAfter(coolDownUntil)) {
        coolDownUntil = until;
      }
    } finally {
      lock.unlock();
    }
  }

  /** Milliseconds spent waiting for minute slots so far, so a caller can time a call without it. */
  public long totalWaitMillis() {
    return waitedMillis.get();
  }

  /** Calls accepted so far on the current Pacific day. */
  /** The per-minute limit this pacer enforces. */
  public int requestsPerMinute() {
    return requestsPerMinute;
  }

  public int usedToday() {
    lock.lock();
    try {
      rollDay(clock.instant());
      return usedToday;
    } finally {
      lock.unlock();
    }
  }

  private void rollDay(Instant now) {
    LocalDate today = now.atZone(PACIFIC).toLocalDate();
    if (!today.equals(day)) {
      day = today;
      usedToday = 0;
    }
  }

  private static Instant nextMidnight(Instant now) {
    return now.atZone(PACIFIC).toLocalDate().plusDays(1).atStartOfDay(PACIFIC).toInstant();
  }

  private static int secondsUntil(Instant at, Instant now) {
    long millis = Duration.between(now, at).toMillis();
    return (int) Math.max(1, Math.min((millis + 999) / 1000, Integer.MAX_VALUE));
  }
}
