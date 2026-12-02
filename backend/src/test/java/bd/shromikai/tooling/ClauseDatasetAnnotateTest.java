package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Adding {@code directionBasis} to the rows of an existing dataset, without regenerating text. */
@Tag("unit")
@Requirement("NFR-05")
class ClauseDatasetAnnotateTest {

  private static final Map<String, String> BASIS = Map.of("PT1", "textual", "PT2", "interpretive");

  private static Map<String, Object> row(String plantingRow, String text) {
    Map<String, Object> gold = new LinkedHashMap<>();
    gold.put("plantingRow", plantingRow);
    gold.put("limitKind", "MAX");
    Map<String, Object> row = new LinkedHashMap<>();
    row.put("clauseId", "scl-0001-bn-c01");
    row.put("status", "ACCEPTED");
    row.put("gold", gold);
    row.put("text", text);
    return row;
  }

  @SuppressWarnings("unchecked")
  private static Map<String, Object> gold(Map<String, Object> row) {
    return (Map<String, Object>) row.get("gold");
  }

  @Test
  void shouldTakeTheBasisOfTheRowFromItsPlantingRow_inTheGoldLabelAndAtTopLevel() {
    Map<String, Object> a = ClauseDatasetAnnotate.annotateRow(row("PT2", "t"), BASIS);

    assertThat(a.get("directionBasis")).isEqualTo("interpretive");
    assertThat(gold(a).get("directionBasis")).isEqualTo("interpretive");
    assertThat(ClauseDatasetAnnotate.annotateRow(row("PT1", "t"), BASIS).get("directionBasis"))
        .isEqualTo("textual");
  }

  @Test
  void shouldGiveARowWithoutALimitNoBasis_andLeaveTheTextAlone() {
    Map<String, Object> a = ClauseDatasetAnnotate.annotateRow(row(null, "unchanged text"), BASIS);

    assertThat(a.get("directionBasis")).isNull();
    assertThat(gold(a).get("directionBasis")).isNull();
    assertThat(a.get("text")).isEqualTo("unchanged text");
    assertThat(a.get("status")).isEqualTo("ACCEPTED");
  }

  @Test
  void shouldBeIdempotent_andRefuseAnUnknownPlantingRow() {
    Map<String, Object> once = ClauseDatasetAnnotate.annotateRow(row("PT2", "t"), BASIS);

    assertThat(ClauseDatasetAnnotate.annotateRow(once, BASIS)).isEqualTo(once);
    org.assertj.core.api.Assertions.assertThatThrownBy(
            () -> ClauseDatasetAnnotate.annotateRow(row("PT9", "t"), BASIS))
        .isInstanceOf(IllegalStateException.class);
  }

  @Test
  void shouldCountRowsAndPairsByBasis() {
    Map<String, Object> bn = ClauseDatasetAnnotate.annotateRow(row("PT2", "t"), BASIS);
    Map<String, Object> en = new LinkedHashMap<>(bn);
    en.put("clauseId", "scl-0001-en-c01");
    en.put("language", "en");
    bn.put("language", "bn");
    Map<String, Object> rejected = ClauseDatasetAnnotate.annotateRow(row("PT1", "t"), BASIS);
    rejected.put("status", "REJECTED_X");
    rejected.put("language", "bn");
    Map<String, Object> none = ClauseDatasetAnnotate.annotateRow(row(null, "t"), BASIS);
    none.put("language", "bn");

    Map<String, Map<String, Integer>> counts =
        ClauseDatasetAnnotate.countByBasis(List.of(bn, en, rejected, none));

    assertThat(counts.get("interpretive")).containsEntry("rows", 2).containsEntry("pairs", 1);
    assertThat(counts.get("textual")).containsEntry("rows", 0).containsEntry("pairs", 0);
    assertThat(counts.get("none")).containsEntry("rows", 1).containsEntry("pairs", 1);
  }
}
