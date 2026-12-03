package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The train, dev and test split of the synthetic clause dataset (ADR-0029), by specification. */
@Tag("unit")
@Requirement("NFR-05")
class ClauseDatasetSplitsTest {

  private static List<String> ids(int n) {
    List<String> out = new ArrayList<>();
    for (int i = 1; i <= n; i++) {
      out.add(String.format("scl-%04d", i));
    }
    return out;
  }

  @Test
  void shouldGiveEveryPairExactlyOneSplit() {
    Map<String, String> split = ClauseDatasetSplits.assign(ids(515), 7L);

    assertThat(split).hasSize(515);
    assertThat(split.values()).containsOnly("train", "dev", "test");
  }

  @Test
  void shouldSplitEightyTenTen() {
    Map<String, String> split = ClauseDatasetSplits.assign(ids(515), 7L);

    assertThat(split.values().stream().filter("train"::equals).count()).isEqualTo(412);
    assertThat(split.values().stream().filter("dev"::equals).count()).isEqualTo(52);
    assertThat(split.values().stream().filter("test"::equals).count()).isEqualTo(51);
  }

  @Test
  void shouldBeDeterministic_whateverTheOrderOfTheInput() {
    List<String> shuffled = new ArrayList<>(ids(100));
    Collections.shuffle(shuffled, new java.util.Random(3));

    assertThat(ClauseDatasetSplits.assign(shuffled, 7L))
        .isEqualTo(ClauseDatasetSplits.assign(ids(100), 7L));
    assertThat(ClauseDatasetSplits.assign(ids(100), 8L))
        .isNotEqualTo(ClauseDatasetSplits.assign(ids(100), 7L));
  }

  @Test
  void shouldWorkForAVerySmallSet() {
    assertThat(ClauseDatasetSplits.assign(ids(3), 7L).values())
        .containsOnly("train", "dev", "test");
    assertThat(ClauseDatasetSplits.assign(List.of(), 7L)).isEmpty();
  }

  @Test
  void shouldWriteAndReadBackTheSplitFile() {
    Map<String, String> split = ClauseDatasetSplits.assign(ids(40), 7L);

    assertThat(ClauseDatasetSplits.parse(ClauseDatasetSplits.yaml(split, 7L))).isEqualTo(split);
  }
}
