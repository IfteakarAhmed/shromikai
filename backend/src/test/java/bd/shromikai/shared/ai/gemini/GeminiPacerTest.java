package bd.shromikai.shared.ai.gemini;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.ai.gemini.GeminiPacer.Rejected;
import bd.shromikai.testsupport.Requirement;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Client-side pacing of the Gemini free tier: per-minute window, daily cap and cool-down. */
@Tag("unit")
@Requirement("NFR-06")
class GeminiPacerTest {

  private final MutableClock clock = new MutableClock(Instant.parse("2026-12-10T10:00:00Z"));
  private final List<Long> slept = new ArrayList<>();

  private GeminiPacer pacer(int rpm, int rpd, Duration maxWait) {
    return new GeminiPacer(
        rpm,
        rpd,
        maxWait,
        Duration.ofSeconds(60),
        clock,
        millis -> {
          slept.add(millis);
          clock.advance(Duration.ofMillis(millis));
        });
  }

  @Test
  void shouldNotWait_whileUnderThePerMinuteLimit() {
    GeminiPacer pacer = pacer(3, 100, Duration.ofSeconds(30));

    pacer.acquire();
    pacer.acquire();
    pacer.acquire();

    assertThat(slept).isEmpty();
  }

  @Test
  void shouldWaitForTheWindowToFree_whenTheMinuteLimitIsReached() {
    GeminiPacer pacer = pacer(2, 100, Duration.ofSeconds(90));
    pacer.acquire();
    clock.advance(Duration.ofSeconds(10));
    pacer.acquire();

    pacer.acquire(); // the third call must wait until the first is 60 s old

    assertThat(slept).containsExactly(50_000L);
  }

  @Test
  void shouldReportTheTimeSpentWaitingForSlots() {
    GeminiPacer pacer = pacer(1, 100, Duration.ofSeconds(90));
    pacer.acquire();
    assertThat(pacer.totalWaitMillis()).isZero();

    pacer.acquire();

    assertThat(pacer.totalWaitMillis()).isEqualTo(60_000L);
    assertThat(pacer.requestsPerMinute()).isEqualTo(1);
  }

  @Test
  void shouldRejectInsteadOfWaiting_whenTheWaitExceedsTheMaximum() {
    GeminiPacer pacer = pacer(1, 100, Duration.ofSeconds(10));
    pacer.acquire();

    assertThatThrownBy(pacer::acquire)
        .isInstanceOfSatisfying(
            Rejected.class,
            e -> {
              assertThat(e.reasonCode()).isEqualTo("gemini-paced-out");
              assertThat(e.retryAfterSeconds()).isEqualTo(60);
            });
    assertThat(slept).isEmpty();
  }

  @Test
  void shouldRejectOnceTheDailyLimitIsUsed_andResetAtMidnightPacific() {
    GeminiPacer pacer = pacer(100, 2, Duration.ofSeconds(30));
    pacer.acquire();
    pacer.acquire();

    assertThatThrownBy(pacer::acquire)
        .isInstanceOfSatisfying(
            Rejected.class, e -> assertThat(e.reasonCode()).isEqualTo("gemini-daily-limit"));

    // 2026-12-10 10:00Z is 02:00 in Los Angeles; the next midnight there is 08:00Z on 11 December.
    clock.advance(Duration.ofHours(21));
    assertThatThrownBy(pacer::acquire).isInstanceOf(Rejected.class);
    clock.advance(Duration.ofHours(1).plusSeconds(1));
    pacer.acquire();
  }

  @Test
  void shouldRejectDuringCoolDown_andAcceptAgainAfterIt() {
    GeminiPacer pacer = pacer(100, 100, Duration.ofSeconds(30));
    pacer.coolDown(Duration.ofSeconds(45));

    assertThatThrownBy(pacer::acquire)
        .isInstanceOfSatisfying(
            Rejected.class,
            e -> {
              assertThat(e.reasonCode()).isEqualTo("gemini-cooling-down");
              assertThat(e.retryAfterSeconds()).isEqualTo(45);
            });

    clock.advance(Duration.ofSeconds(46));
    pacer.acquire();
  }

  @Test
  void shouldUseTheDefaultCoolDown_whenTheProviderGaveNoDelay() {
    GeminiPacer pacer = pacer(100, 100, Duration.ofSeconds(30));
    pacer.coolDown(null);

    assertThatThrownBy(pacer::acquire)
        .isInstanceOfSatisfying(
            Rejected.class, e -> assertThat(e.retryAfterSeconds()).isEqualTo(60));
  }

  @Test
  void shouldNotCountARejectedCallAgainstTheDay() {
    GeminiPacer pacer = pacer(100, 3, Duration.ofSeconds(5));
    pacer.acquire();
    pacer.coolDown(Duration.ofSeconds(10));
    assertThatThrownBy(pacer::acquire).isInstanceOf(Rejected.class);
    clock.advance(Duration.ofSeconds(11));

    pacer.acquire();
    pacer.acquire(); // the third accepted call of the day: the rejected one cost nothing

    assertThat(pacer.usedToday()).isEqualTo(3);
  }

  /** A clock the test moves by hand. */
  static final class MutableClock extends java.time.Clock {
    private Instant now;

    MutableClock(Instant start) {
      this.now = start;
    }

    void advance(Duration by) {
      now = now.plus(by);
    }

    @Override
    public java.time.ZoneId getZone() {
      return ZoneOffset.UTC;
    }

    @Override
    public java.time.Clock withZone(java.time.ZoneId zone) {
      return this;
    }

    @Override
    public Instant instant() {
      return now;
    }
  }
}
