package bd.shromikai.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.shared.problem.ProblemException;
import bd.shromikai.shared.problem.ProblemType;
import bd.shromikai.testsupport.Requirement;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.Clock;
import java.util.UUID;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-58, ADR-0034: the final {@code failed} event carries the extension members of the problem
 * (here the limit of {@code text-too-long}), so a client that follows the event stream can explain
 * the failure with the same numbers as one that reads the problem document.
 */
@Tag("unit")
@Requirement("FR-58")
class AnalysisEventsFailureTest {

  @Test
  void shouldCarryTheLimitInTheFailedEvent_whenTheTextWasTooLong() {
    AnalysisJob job =
        new AnalysisJob(UUID.randomUUID(), Clock.systemUTC().instant(), Clock.systemUTC());
    job.fail(
        new ProblemException(ProblemType.TEXT_TOO_LONG, "Too long.")
            .with("maxCharacters", 5_000)
            .with("characters", 6_100));

    var events = new AnalysisEvents(new ObjectMapper()).of(job, true);

    var last = events.getLast();
    assertThat(last.name()).isEqualTo("failed");
    assertThat(last.data().get("code").asText()).isEqualTo("text-too-long");
    assertThat(last.data().get("maxCharacters").asInt()).isEqualTo(5_000);
    assertThat(last.data().get("characters").asInt()).isEqualTo(6_100);
  }

  @Test
  void shouldAddNothingElse_whenTheProblemHasNoExtensions() {
    AnalysisJob job =
        new AnalysisJob(UUID.randomUUID(), Clock.systemUTC().instant(), Clock.systemUTC());
    job.fail(new ProblemException(ProblemType.LOCAL_MODEL_UNAVAILABLE));

    var last = new AnalysisEvents(new ObjectMapper()).of(job, true).getLast();

    assertThat(last.data().fieldNames())
        .toIterable()
        .containsExactlyInAnyOrder("type", "title", "status", "code");
  }
}
