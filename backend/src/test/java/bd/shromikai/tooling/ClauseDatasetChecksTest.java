package bd.shromikai.tooling;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * The checks of the synthetic clause dataset generator (ADR-0029): the fact checker (digits and
 * number words in Bangla and English), the plain-Bangla check and near-duplicate detection.
 */
@Tag("unit")
@Requirement("NFR-05")
class ClauseDatasetChecksTest {

  @Test
  void shouldFindANumberWrittenInDigits_inEitherScript() {
    assertThat(ClauseDatasetChecks.factPresent("Leave of 10 days a year.", 10)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("প্রতি বছর ১০ (দশ) দিন ছুটি", 10)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("pay at 1.5 times the rate", 1.5)).isTrue();
  }

  @Test
  void shouldNotMatchADifferentNumber_orPartOfALargerOne() {
    assertThat(ClauseDatasetChecks.factPresent("Leave of 10 days.", 7)).isFalse();
    assertThat(ClauseDatasetChecks.factPresent("Leave of 110 days.", 10)).isFalse();
    assertThat(ClauseDatasetChecks.factPresent("Leave of 10.5 days.", 10)).isFalse();
    assertThat(ClauseDatasetChecks.factPresent("পাঁচ দিন ছুটি", 7)).isFalse();
  }

  @Test
  void shouldAcceptEnglishNumberWords() {
    assertThat(ClauseDatasetChecks.factPresent("ten days of leave", 10)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("forty-five days of notice", 45)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("Forty five days of notice", 45)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("one hundred and twenty days", 120)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("one hundred twenty days", 120)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("half a day of rest", 0.5)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("one and a half times the rate", 1.5)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("zero days", 0)).isTrue();
  }

  @Test
  void shouldAcceptBanglaNumberWords_withSpellingVariants() {
    assertThat(ClauseDatasetChecks.factPresent("দশ দিনের নৈমিত্তিক ছুটি", 10)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("দশদিনের ছুটি", 10)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("পঁয়তাল্লিশ দিনের নোটিশ", 45)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("একশত বিশ দিন", 120)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("একশো বিশ দিন", 120)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("সাত কর্মদিবসের মধ্যে", 7)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("তেরো দিন", 13)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("তের দিন", 13)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("স্বাভাবিক হারের দেড়গুণ হারে", 1.5)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("আড়াই গুণ", 2.5)).isTrue();
    assertThat(ClauseDatasetChecks.factPresent("আধা দিন বিশ্রাম", 0.5)).isTrue();
  }

  @Test
  void shouldNotTakeAWordInsideAnotherWordForANumber() {
    assertThat(ClauseDatasetChecks.factPresent("এক দশমিক সাত", 10)).isFalse();
    assertThat(ClauseDatasetChecks.factPresent("একটি ছুটি", 1)).isFalse();
    assertThat(ClauseDatasetChecks.factPresent("tenant rights", 10)).isFalse();
    assertThat(ClauseDatasetChecks.factPresent("one day", 1)).isTrue();
  }

  @Test
  void shouldCheckEveryValueOfAClause() {
    assertThat(ClauseDatasetChecks.factsPresent("8 hours and ten days", java.util.List.of(8, 10)))
        .isTrue();
    assertThat(ClauseDatasetChecks.factsPresent("8 hours and ten days", java.util.List.of(8, 12)))
        .isFalse();
  }

  @Test
  void shouldFlagFormalOldBangla_andAcceptPlainModernBangla() {
    assertThat(ClauseDatasetChecks.isPlainModernBangla("কর্মচারী ছুটি পাবেন এবং কাজ করবেন।"))
        .isTrue();
    assertThat(ClauseDatasetChecks.isPlainModernBangla("কর্মচারী ছুটি পাইবেন।")).isFalse();
    assertThat(ClauseDatasetChecks.isPlainModernBangla("নিয়োগকর্তা তাহাকে জানাইবেন।")).isFalse();
    assertThat(ClauseDatasetChecks.isPlainModernBangla("চাকরি হইতে অবসান করিলে")).isFalse();
  }

  @Test
  void shouldRejectANearDuplicate_inTheSameGroupOnly() {
    var pool = new ClauseDatasetChecks.NearDuplicatePool(0.8);
    String text = "The Employee shall work eight hours a day from Sunday to Thursday each week.";

    assertThat(pool.accept("WORKING_HOURS|en", text)).isTrue();
    assertThat(pool.accept("WORKING_HOURS|en", text)).isFalse();
    assertThat(pool.accept("LEAVE|en", text)).isTrue();
    assertThat(pool.maxSeen()).isEqualTo(1.0);
  }

  @Test
  void shouldAcceptClausesWithDifferentWording() {
    var pool = new ClauseDatasetChecks.NearDuplicatePool(0.8);

    assertThat(
            pool.accept(
                "LEAVE|en",
                "The Employee may take ten days of casual leave on full wages each year."))
        .isTrue();
    assertThat(
            pool.accept(
                "LEAVE|en",
                "Each calendar year the Company grants casual leave, paid in full, for ten days."))
        .isTrue();
    assertThat(pool.maxSeen()).isLessThan(0.8);
  }

  @Test
  void shouldShingleShortTextAsOneUnit() {
    assertThat(ClauseDatasetChecks.shingles("Too short")).hasSize(1);
    assertThat(ClauseDatasetChecks.jaccard(java.util.Set.of("a", "b"), java.util.Set.of("b", "c")))
        .isEqualTo(1.0 / 3.0);
  }

  @Test
  void shouldFindARawUnitToken_butNotNaturalUnitWords() {
    java.util.List<String> units = java.util.List.of("DAYS", "WORKING_DAYS");
    assertThat(ClauseDatasetChecks.unitLeak("paid rest of 0.5 DAYS (half a day)", units)).isTrue();
    assertThat(ClauseDatasetChecks.unitLeak("within 7 WORKING_DAYS", units)).isTrue();
    assertThat(ClauseDatasetChecks.unitLeak("a rate of TIMES_ORDINARY_RATE", java.util.List.of()))
        .isTrue();
    assertThat(ClauseDatasetChecks.unitLeak("0.5 days of paid rest", units)).isFalse();
    assertThat(ClauseDatasetChecks.unitLeak("৭ কার্যদিবসের মধ্যে", units)).isFalse();
    assertThat(ClauseDatasetChecks.unitLeak("the CCTV policy applies", units)).isFalse();
  }

  @Test
  void shouldFlagAClauseThatDescribesItselfAsVague() {
    assertThat(
            ClauseDatasetChecks.describesItselfAsVague(
                "This agreement does not specify what the decision will be."))
        .isTrue();
    assertThat(
            ClauseDatasetChecks.describesItselfAsVague(
                "The procedure is not defined in this contract."))
        .isTrue();
    assertThat(ClauseDatasetChecks.describesItselfAsVague("The meaning of the term is unclear."))
        .isTrue();
    assertThat(ClauseDatasetChecks.describesItselfAsVague("The details are left open.")).isTrue();
    assertThat(ClauseDatasetChecks.describesItselfAsVague("এই চুক্তিতে তা নির্দিষ্ট করা নেই।"))
        .isTrue();
    assertThat(ClauseDatasetChecks.describesItselfAsVague("বিষয়টি স্পষ্টভাবে উল্লেখ করা হয়নি।"))
        .isTrue();
    assertThat(
            ClauseDatasetChecks.describesItselfAsVague(
                "The Employer may transfer the Employee as the work requires."))
        .isFalse();
    assertThat(
            ClauseDatasetChecks.describesItselfAsVague(
                "The notice period shall be specified in the offer letter."))
        .isFalse();
    assertThat(
            ClauseDatasetChecks.describesItselfAsVague(
                "নিয়োগকর্তা প্রয়োজনে কর্মচারীকে বদলি করতে পারবেন।"))
        .isFalse();
  }

  @Test
  void shouldCheckTheNumberStyle_digitsOnly_wordsOnly_orBoth() {
    assertThat(ClauseDatasetChecks.numberStyleFollowed("The day is 9 hours.", 9, "DIGITS"))
        .isTrue();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("The day is nine (9) hours.", 9, "DIGITS"))
        .isFalse();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("The day is nine hours.", 9, "WORDS"))
        .isTrue();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("The day is nine (9) hours.", 9, "WORDS"))
        .isFalse();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("The day is 9 (nine) hours.", 9, "BOTH"))
        .isTrue();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("The day is 9 hours.", 9, "BOTH")).isFalse();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("প্রতি বছর ১৩ (তেরো) দিন", 13, "DIGITS"))
        .isFalse();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("প্রতি বছর ১৩ দিন", 13, "DIGITS")).isTrue();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("প্রতি বছর তেরো দিন", 13, "WORDS")).isTrue();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("আধা দিন বিশ্রাম", 0.5, "WORDS")).isTrue();
    assertThat(ClauseDatasetChecks.numberStyleFollowed("rest of 0.5 days", 0.5, "DIGITS")).isTrue();
    assertThat(
            ClauseDatasetChecks.numberStyleFollowed("pay at 1.75 times the rate", 1.75, "DIGITS"))
        .isTrue();
  }
}
