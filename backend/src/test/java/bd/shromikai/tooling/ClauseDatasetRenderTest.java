package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.util.Arrays;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * A finally rejected clause stays out of the contract files and out of the numbering (ADR-0029).
 */
@Tag("unit")
@Requirement("NFR-05")
class ClauseDatasetRenderTest {

  private static final List<ClauseDatasetRender.Entry> ENTRIES =
      List.of(
          new ClauseDatasetRender.Entry("First clause text.", true),
          new ClauseDatasetRender.Entry("Rejected clause text.", false),
          new ClauseDatasetRender.Entry("Third clause text.", true));

  @Test
  void shouldLeaveARejectedClauseOutOfTheContract_andNumberTheRestInOrder() {
    String md = ClauseDatasetRender.contract("en", ENTRIES);

    assertThat(md)
        .contains("## Clause 1", "First clause text.", "## Clause 2", "Third clause text.")
        .doesNotContain("Rejected clause text.", "## Clause 3", "(missing)");
  }

  @Test
  void shouldNumberBanglaContractsInBanglaDigits() {
    String md = ClauseDatasetRender.contract("bn", ENTRIES);

    assertThat(md).contains("## ধারা ১", "## ধারা ২").doesNotContain("Rejected clause text.");
  }

  @Test
  void shouldGiveEachClauseItsPrintedLabel_andNoneToARejectedOne() {
    assertThat(ClauseDatasetRender.labels(ENTRIES)).isEqualTo(Arrays.asList(1, null, 2));
  }
}
