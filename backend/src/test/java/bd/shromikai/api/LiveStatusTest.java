package bd.shromikai.api;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.api.LiveStatus.Mode;
import bd.shromikai.api.LiveStatus.Reason;
import bd.shromikai.testsupport.Requirement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, R-12, ADR-0037: {@code GET /api/v1/live-status} tells the front end whether it may use the
 * live system. {@code live} is true only with real models, a configured key, both local models
 * answered and at least one analysis' worth of budget left today; every other case names its reason
 * and the front end then shows the labelled recorded replay.
 */
@Tag("unit")
@Requirement("FR-85")
class LiveStatusTest {

  private static final long JOB_CAP = 600_000L; // US$0.60 in micro-dollars

  private static LiveStatus status(
      boolean recorded, boolean keyConfigured, LiveStatus.Warmup warmup, long remaining) {
    return LiveStatus.of(recorded, keyConfigured, warmup, remaining, JOB_CAP);
  }

  @Test
  void shouldBeLive_whenEverythingIsReady() {
    LiveStatus s = status(false, true, LiveStatus.Warmup.READY, 1_500_000L);

    assertThat(s.live()).isTrue();
    assertThat(s.mode()).isEqualTo(Mode.LIVE);
    assertThat(s.reason()).isEqualTo(Reason.READY);
  }

  @Test
  void shouldNeverBeLive_whenTheModelsAreRecorded() {
    LiveStatus s = status(true, true, LiveStatus.Warmup.NOT_USED, 9_000_000L);

    assertThat(s.live()).isFalse();
    assertThat(s.mode()).isEqualTo(Mode.RECORDED);
    assertThat(s.reason()).isEqualTo(Reason.RECORDED_MODE);
  }

  @Test
  void shouldNotBeLive_withoutAnApiKey() {
    LiveStatus s = status(false, false, LiveStatus.Warmup.READY, 1_500_000L);

    assertThat(s.live()).isFalse();
    assertThat(s.reason()).isEqualTo(Reason.NOT_CONFIGURED);
  }

  @Test
  void shouldNotBeLive_whileTheLocalModelsWarmUp() {
    LiveStatus s = status(false, true, LiveStatus.Warmup.WARMING, 1_500_000L);

    assertThat(s.live()).isFalse();
    assertThat(s.reason()).isEqualTo(Reason.WARMING_UP);
  }

  @Test
  void shouldBeDegraded_whenTheWarmUpFailed() {
    LiveStatus s = status(false, true, LiveStatus.Warmup.FAILED, 1_500_000L);

    assertThat(s.live()).isFalse();
    assertThat(s.reason()).isEqualTo(Reason.DEGRADED);
  }

  @Test
  void shouldCloseBelowOneAnalysisWorthOfBudget() {
    assertThat(status(false, true, LiveStatus.Warmup.READY, JOB_CAP - 1).reason())
        .isEqualTo(Reason.DAILY_CAP);
    assertThat(status(false, true, LiveStatus.Warmup.READY, 0).live()).isFalse();
    assertThat(status(false, true, LiveStatus.Warmup.READY, JOB_CAP).live()).isTrue();
  }

  @Test
  void shouldTreatAHostWithoutLocalWarmUpAsReady() {
    // dev profile: nothing loads models at start-up, so there is nothing to wait for
    assertThat(status(false, true, LiveStatus.Warmup.NOT_USED, 1_500_000L).live()).isTrue();
  }

  @Test
  void shouldReportTheMostBasicReasonFirst() {
    // recorded beats a missing key, a missing key beats warm-up, warm-up beats the cap
    assertThat(status(true, false, LiveStatus.Warmup.WARMING, 0).reason())
        .isEqualTo(Reason.RECORDED_MODE);
    assertThat(status(false, false, LiveStatus.Warmup.WARMING, 0).reason())
        .isEqualTo(Reason.NOT_CONFIGURED);
    assertThat(status(false, true, LiveStatus.Warmup.WARMING, 0).reason())
        .isEqualTo(Reason.WARMING_UP);
  }
}
