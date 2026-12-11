package bd.shromikai.eval;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.eval.PiiBenchMetrics.Contract;
import bd.shromikai.eval.PiiBenchMetrics.Counts;
import bd.shromikai.eval.PiiBenchMetrics.Gold;
import bd.shromikai.eval.PiiBenchMetrics.Scores;
import bd.shromikai.privacy.LocalEntities;
import bd.shromikai.testsupport.Requirement;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * FR-80, M-25: recall and precision of the local PII model on toy data with answers worked out by
 * hand. All values are invented.
 */
@Tag("unit")
@Requirement("FR-80")
class PiiBenchMetricsTest {

  private static final Set<String> ROLE_WORDS = Set.of("মালিক", "কর্মচারী");

  private static Scores score(List<Contract> contracts) {
    return PiiBenchMetrics.score(contracts, ROLE_WORDS::contains);
  }

  @Test
  void shouldCountAGoldValueAsRecalledEndToEndOnlyIfItIsGoneFromTheRedactedText() {
    Contract c =
        new Contract(
            "c1",
            List.of(
                new Gold("PERSON", "রহিম নমুনা সরকার"),
                new Gold("PERSON", "করিমা নমুনা খাতুন"),
                new Gold("NID", "১২৩৪৫৬৭৮৯০১২৩")),
            LocalEntities.NONE,
            "চুক্তি [PERSON_1] এবং করিমা নমুনা খাতুন, NID [NID_1]");

    Scores s = score(List.of(c));

    assertThat(s.endToEnd("PERSON")).isEqualTo(new Counts(1, 2));
    assertThat(s.endToEnd("NID")).isEqualTo(new Counts(1, 1));
    assertThat(s.endToEndOverall()).isEqualTo(new Counts(2, 3));
  }

  @Test
  void shouldMatchLeakedValuesAfterUnicodeNormalisationAndIgnoreCase() {
    Contract c =
        new Contract(
            "c1",
            List.of(new Gold("EMAIL", "Namuna@Example.org")),
            LocalEntities.NONE,
            "write to namuna@example.org");

    assertThat(score(List.of(c)).endToEnd("EMAIL")).isEqualTo(new Counts(0, 1));
  }

  @Test
  void shouldCountExtractionRecallOnExactStringsOfTheRightKindOnly() {
    Contract c =
        new Contract(
            "c1",
            List.of(
                new Gold("PERSON", "রহিম নমুনা সরকার"),
                new Gold("ORG", "উদাহরণ গার্মেন্টস লিমিটেড"),
                new Gold("ADDRESS", "প্লট ১২, কাল্পনিকপুর")),
            new LocalEntities(
                List.of("রহিম নমুনা সরকার", "উদাহরণ গার্মেন্টস লিমিটেড"), // org filed as person
                List.of(),
                List.of("প্লট ১২, কাল্পনিকপুর"),
                List.of()),
            "");

    Scores s = score(List.of(c));

    assertThat(s.extractionRecall("PERSON")).isEqualTo(new Counts(1, 1));
    assertThat(s.extractionRecall("ORG")).isEqualTo(new Counts(0, 1));
    assertThat(s.extractionRecall("ADDRESS")).isEqualTo(new Counts(1, 1));
    assertThat(s.extractionRecallOverall()).isEqualTo(new Counts(2, 3));
  }

  @Test
  void shouldCountAReturnedStringAsCorrectIfItIsAGoldValueOrAWholeWordPartOfOne() {
    Contract c =
        new Contract(
            "c1",
            List.of(new Gold("PERSON", "রহিম নমুনা সরকার")),
            new LocalEntities(
                List.of(
                    "রহিম নমুনা সরকার", // exact: correct
                    "নমুনা সরকার", // whole-word part: correct
                    "রহিম নমু", // a fragment of a word: wrong
                    "কর্মচারী", // role word: wrong
                    "অজানা ব্যক্তি"), // not in the gold list: wrong
                List.of(),
                List.of(),
                List.of()),
            "");

    Scores s = score(List.of(c));

    assertThat(s.precision("PERSON")).isEqualTo(new Counts(2, 5));
    assertThat(s.roleWordFalsePositives()).isEqualTo(1);
  }

  @Test
  void shouldCountEachReturnedStringOncePerContractAndKind() {
    Contract c =
        new Contract(
            "c1",
            List.of(new Gold("ORG", "উদাহরণ লিমিটেড")),
            new LocalEntities(
                List.of(), List.of("উদাহরণ লিমিটেড", "উদাহরণ লিমিটেড"), List.of(), List.of()),
            "");

    assertThat(score(List.of(c)).precision("ORG")).isEqualTo(new Counts(1, 1));
  }

  @Test
  void shouldHaveNoPrecisionForTypesOnlyTheDetectorsFind() {
    Contract c = new Contract("c1", List.of(new Gold("NID", "১২৩")), LocalEntities.NONE, "[NID_1]");

    assertThat(score(List.of(c)).precision("NID")).isEqualTo(new Counts(0, 0));
  }

  @Test
  void shouldGiveAWilsonIntervalNextToEveryCount() {
    Counts c = new Counts(23, 25);

    assertThat(c.rate()).isEqualTo(0.92);
    assertThat(c.wilson()[0]).isBetween(0.7502, 0.7504);
    assertThat(c.wilson()[1]).isBetween(0.9777, 0.9779);
    assertThat(new Counts(0, 0).wilson()).isNull();
    assertThat(new Counts(0, 0).format()).isEqualTo("n/a (0)");
    assertThat(c.format()).isEqualTo("92.0% (23/25) [75.0, 97.8]");
  }

  @Test
  void shouldTellWhenTwoIntervalsOverlapSoTheSampleCannotSeparateThem() {
    assertThat(PiiBenchMetrics.separable(new Counts(36, 36), new Counts(30, 36))).isFalse();
    assertThat(PiiBenchMetrics.separable(new Counts(100, 100), new Counts(50, 100))).isTrue();
    assertThat(PiiBenchMetrics.separable(new Counts(0, 0), new Counts(5, 5))).isFalse();
  }
}
