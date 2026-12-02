package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The report of the synthetic clause dataset must cope with figures merged from two runs. */
@Tag("unit")
@Requirement("NFR-05")
class ClauseDatasetReportTest {

  @Test
  void shouldSumTheCallsOfContracts_whoseFiguresAreIntegersOrLongs() {
    // A repaired contract keeps the first run's count (read back as an Integer) and gets this
    // run's added to it (a Long).
    List<Map<String, Object>> contracts =
        List.of(Map.of("calls", 3), Map.of("calls", 5L), Map.of("calls", 2));

    assertThat(ClauseDatasetPilot.totalCalls(contracts)).isEqualTo(10);
  }
}
