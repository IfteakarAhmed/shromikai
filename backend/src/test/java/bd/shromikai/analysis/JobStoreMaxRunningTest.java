package bd.shromikai.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import bd.shromikai.shared.problem.ProblemException;
import bd.shromikai.shared.problem.ProblemType;
import bd.shromikai.testsupport.Requirement;
import java.time.Clock;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-85, NFR-03, ADR-0037: {@code shromikai.analysis.max-running} limits the jobs that are still
 * running, not the finished ones kept for 30 minutes ({@code max-jobs} counts those too). On a
 * CPU-only host a third analysis would only queue behind the local model and time out.
 */
@Tag("unit")
@Requirement("FR-85")
class JobStoreMaxRunningTest {

  @Test
  void refusesANewJobWhenTheRunningJobsReachTheLimit() {
    var store = new JobStore(Clock.systemUTC(), 200, 2);
    store.create();
    store.create();

    assertThatThrownBy(store::create)
        .isInstanceOfSatisfying(
            ProblemException.class,
            e -> assertThat(e.type()).isEqualTo(ProblemType.CAPACITY_EXHAUSTED));
  }

  @Test
  void aFinishedJobDoesNotCountAsRunning() {
    var store = new JobStore(Clock.systemUTC(), 200, 1);
    AnalysisJob first = store.create();
    first.fail(new ProblemException(ProblemType.ANALYSIS_TIMEOUT)); // completes the job

    assertThat(store.create()).isNotNull();
    assertThat(store.size()).isEqualTo(2); // the finished job is still kept for 30 minutes
  }

  @Test
  void zeroMeansNoLimitOnRunningJobs() {
    var store = new JobStore(Clock.systemUTC(), 200, 0);
    for (int i = 0; i < 50; i++) {
      store.create();
    }

    assertThat(store.size()).isEqualTo(50);
  }

  @Test
  void theTotalLimitStillApplies() {
    var store = new JobStore(Clock.systemUTC(), 2, 0);
    store.create();
    store.create();

    assertThatThrownBy(store::create)
        .isInstanceOfSatisfying(
            ProblemException.class,
            e -> assertThat(e.type()).isEqualTo(ProblemType.CAPACITY_EXHAUSTED));
  }
}
