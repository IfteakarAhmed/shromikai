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

  // ---------------------------------------------------------------- stray style tokens

  @Test
  void shouldFindAStrayStyleToken_inTheShapeTheModelLeaks() {
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("within seven (WORDS) working days"))
        .isTrue();
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("within 7 (DIGITS) working days")).isTrue();
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("7 (BOTH) days")).isTrue();
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("সাত (words) কর্মদিবসের মধ্যে")).isTrue();
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("a STATE_FACTS clause")).isTrue();
  }

  @Test
  void shouldNotTakeOrdinaryWordsForAStyleToken() {
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("In other words, the Employer decides."))
        .isFalse();
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("within seven (7) working days")).isFalse();
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("Both parties shall sign.")).isFalse();
    assertThat(ClauseDatasetChecks.hasStrayStyleToken("সাত (৭) কর্মদিবস")).isFalse();
  }

  // ---------------------------------------------------------------- numbers in a clause

  @Test
  void shouldListTheNumbersOfAClause_inDigitsAndInWords_inEitherLanguage() {
    assertThat(ClauseDatasetChecks.numbersIn("Leave of 10 days.")).containsExactly(10.0);
    assertThat(ClauseDatasetChecks.numbersIn("ষাট (৬০) ঘণ্টা")).containsExactly(60.0);
    assertThat(ClauseDatasetChecks.numbersIn("one hundred and twenty days")).containsExactly(120.0);
    assertThat(ClauseDatasetChecks.numbersIn("একশত বিশ দিন")).containsExactly(120.0);
    assertThat(ClauseDatasetChecks.numbersIn("seven (7) working days")).containsExactly(7.0);
    assertThat(ClauseDatasetChecks.numbersIn("সাত কর্মদিবসের মধ্যে")).containsExactly(7.0);
    assertThat(ClauseDatasetChecks.numbersIn("twelve months")).containsExactly(12.0);
    assertThat(ClauseDatasetChecks.numbersIn("বারো মাস")).containsExactly(12.0);
    assertThat(ClauseDatasetChecks.numbersIn("one and a half times")).containsExactly(1.5);
    assertThat(ClauseDatasetChecks.numbersIn("স্বাভাবিক হারের দেড় গুণ")).containsExactly(1.5);
    assertThat(ClauseDatasetChecks.numbersIn("half a day of rest")).containsExactly(0.5);
    assertThat(ClauseDatasetChecks.numbersIn("1,000 taka")).containsExactly(1000.0);
    assertThat(ClauseDatasetChecks.numbersIn("a rate of 1.75 times")).containsExactly(1.75);
  }

  @Test
  void shouldFindANumberWord_withWordsBetweenItAndItsUnit_orADecimalInWords() {
    assertThat(ClauseDatasetChecks.numbersIn("thirteen paid festival holidays"))
        .containsExactly(13.0);
    assertThat(ClauseDatasetChecks.numbersIn("ten casual leave days")).containsExactly(10.0);
    assertThat(ClauseDatasetChecks.numbersIn("one point five times the rate")).containsExactly(1.5);
    assertThat(ClauseDatasetChecks.numbersIn("এক দশমিক পাঁচ গুণ")).containsExactly(1.5);
    assertThat(ClauseDatasetChecks.numbersIn("আড়াই (দুই দশমিক পাঁচ) গুণ হারে"))
        .containsExactly(2.5);
  }

  @Test
  void shouldNotTakeAnOrdinaryWordForANumber() {
    assertThat(ClauseDatasetChecks.numbersIn("no one may enter; any one of the parties")).isEmpty();
    assertThat(ClauseDatasetChecks.numbersIn("both parties of the two sides")).isEmpty();
    assertThat(ClauseDatasetChecks.numbersIn("এক পক্ষ অন্য পক্ষকে জানাবে")).isEmpty();
  }

  // ---------------------------------------------------------------- bn and en agree

  @Test
  void shouldAcceptAPairThatStatesTheSameNumbers_whateverTheScriptOrForm() {
    assertThat(ClauseDatasetChecks.numbersConsistent("৬০ (ষাট) ঘণ্টা", "60 (sixty) hours"))
        .isTrue();
    assertThat(ClauseDatasetChecks.numbersConsistent("সাত দিন", "seven days")).isTrue();
    assertThat(
            ClauseDatasetChecks.numbersConsistent(
                "স্বাভাবিক হারের 2 গুণ হারে", "at 2 times the ordinary rate"))
        .isTrue();
    assertThat(ClauseDatasetChecks.numbersConsistent("দেড় গুণ", "1.5 times")).isTrue();
    assertThat(ClauseDatasetChecks.numbersConsistent("কোনো সংখ্যা নেই", "no figure")).isTrue();
  }

  @Test
  void shouldFlagAPairWhoseNumbersDiffer() {
    assertThat(ClauseDatasetChecks.numbersConsistent("৭ দিন", "10 days")).isFalse();
    assertThat(ClauseDatasetChecks.numbersConsistent("৩০ দিনের নোটিশ", "30 days notice or 60 days"))
        .isFalse();
    assertThat(ClauseDatasetChecks.numbersConsistent("সাত দিন", "two days")).isFalse();
  }

  @Test
  void shouldNotJudgeTheNumberOne_whichIsTooCommonAsAWord() {
    assertThat(ClauseDatasetChecks.numbersConsistent("একদিন বিশ্রাম", "once a week")).isTrue();
    assertThat(ClauseDatasetChecks.numbersConsistent("একদিন বিশ্রাম", "two days")).isFalse();
  }

  @Test
  void shouldReportTheFirstProblemOfAPair_orNone() {
    assertThat(ClauseDatasetChecks.pairProblem("সাত দিন", "seven (WORDS) days"))
        .isEqualTo("STRAY_STYLE_TOKEN");
    assertThat(ClauseDatasetChecks.pairProblem("৭ দিন", "10 days")).isEqualTo("NUMBER_MISMATCH");
    assertThat(ClauseDatasetChecks.pairProblem("৭ দিন", "7 days")).isNull();
  }

  // ---------------------------------------------------------------- echoed and foreign brackets

  @Test
  void shouldFindANumberWordEchoedInBrackets_orWrittenInTheOtherScript() {
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("ten (ten) days", "ten days")).isTrue();
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("পনেরো (পনেরো) দিন", "fifteen days"))
        .isTrue();
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("পঞ্চাশ চার (fifty-four) দিন", "x")).isTrue();
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("দ্বিগুণ (two) হারে", "x")).isTrue();
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("x", "seven (সাত) working days")).isTrue();
  }

  @Test
  void shouldFindAPhraseOrANumberEchoedInBrackets() {
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("সাধারণ হারের দুই গুণ (দুই গুণ) হারে", "x"))
        .isTrue();
    assertThat(
            ClauseDatasetChecks.hasEchoOrScriptMix(
                "x", "The Employee will get 13 days (13 days) of leave"))
        .isTrue();
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("x", "notice 45 (45) days in advance"))
        .isTrue();
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("আট ঘণ্টা (আট ঘণ্টা) হবে", "x")).isTrue();
  }

  @Test
  void shouldAcceptAnOrdinaryBracketedNumber_andALatinWordInBangla() {
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("ষাট (৬০) ঘণ্টা", "sixty (60) hours"))
        .isFalse();
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("ওভারটাইম ভাতা পাবেন", "overtime pay"))
        .isFalse();
    assertThat(ClauseDatasetChecks.hasEchoOrScriptMix("৬০ (ষাট) ঘণ্টা", "60 (sixty) hours"))
        .isFalse();
  }

  @Test
  void shouldReportAnEchoOrScriptMixAsAProblem() {
    assertThat(ClauseDatasetChecks.pairProblem("দশ (দশ) দিন", "ten days"))
        .isEqualTo("ECHO_OR_SCRIPT_MIX");
  }

  // ---------------------------------------------------------------- direction of a limit

  @Test
  void shouldFindTheDirectionWordsOfAClause_inBothLanguages() {
    assertThat(ClauseDatasetChecks.directionsIn("at most 8 hours")).containsExactly("MAX");
    assertThat(ClauseDatasetChecks.directionsIn("up to 60 hours a week")).containsExactly("MAX");
    assertThat(ClauseDatasetChecks.directionsIn("shall not exceed 10 hours"))
        .containsExactly("MAX");
    assertThat(ClauseDatasetChecks.directionsIn("not less than 120 days")).containsExactly("MIN");
    assertThat(ClauseDatasetChecks.directionsIn("a minimum of 7 days")).containsExactly("MIN");
    assertThat(ClauseDatasetChecks.directionsIn("সর্বোচ্চ ১২০ দিন")).containsExactly("MAX");
    assertThat(ClauseDatasetChecks.directionsIn("৮ ঘণ্টার বেশি হবে না")).containsExactly("MAX");
    assertThat(ClauseDatasetChecks.directionsIn("কমপক্ষে সাত দিন")).containsExactly("MIN");
    assertThat(ClauseDatasetChecks.directionsIn("ন্যূনতম ১০ দিন")).containsExactly("MIN");
    assertThat(ClauseDatasetChecks.directionsIn("১০ দিনের কম হবে না")).containsExactly("MIN");
    assertThat(ClauseDatasetChecks.directionsIn("ten days of leave")).isEmpty();
  }

  @Test
  void shouldNotTakeOrdinaryWordingForADirection() {
    assertThat(ClauseDatasetChecks.directionsIn("overtime exceeding eight hours")).isEmpty();
    assertThat(ClauseDatasetChecks.directionsIn("kept up to date")).isEmpty();
    assertThat(ClauseDatasetChecks.directionsIn("paid not less than the minimum wage"))
        .containsExactly("MIN");
    assertThat(ClauseDatasetChecks.directionsIn("the minimum wage applies")).isEmpty();
    assertThat(ClauseDatasetChecks.directionsIn("ন্যূনতম মজুরি আইন অনুযায়ী")).isEmpty();
    assertThat(ClauseDatasetChecks.directionsIn("on the shop floor")).isEmpty();
  }

  @Test
  void shouldFlagADirectionThatContradictsTheSpec_inEitherText() {
    // The spec says the law sets a maximum (hours): "at least" contradicts it.
    assertThat(ClauseDatasetChecks.directionProblem("সর্বনিম্ন ৮ ঘণ্টা", "8 hours", "MAX"))
        .isTrue();
    assertThat(ClauseDatasetChecks.directionProblem("৮ ঘণ্টা", "at least 8 hours", "MAX")).isTrue();
    // The spec says minimum (leave): "at most" and "up to" contradict it, the case seen in the
    // data.
    assertThat(ClauseDatasetChecks.directionProblem("সর্বোচ্চ ১২০ দিন", "120 days", "MIN"))
        .isTrue();
    assertThat(ClauseDatasetChecks.directionProblem("১২০ দিন", "up to 120 days", "MIN")).isTrue();
  }

  @Test
  void shouldAcceptADirectionThatMatchesTheSpec_orNone() {
    assertThat(ClauseDatasetChecks.directionProblem("সর্বোচ্চ ৮ ঘণ্টা", "at most 8 hours", "MAX"))
        .isFalse();
    assertThat(ClauseDatasetChecks.directionProblem("৮ ঘণ্টা", "8 hours", "MAX")).isFalse();
    assertThat(
            ClauseDatasetChecks.directionProblem(
                "কমপক্ষে ১২০ দিন", "not less than 120 days", "MIN"))
        .isFalse();
    assertThat(ClauseDatasetChecks.directionProblem("১২০ দিন", "120 days", "MIN")).isFalse();
  }

  @Test
  void shouldFlagBanglaAndEnglishThatPointOppositeWays_whateverTheSpec() {
    assertThat(ClauseDatasetChecks.directionProblem("সর্বোচ্চ ১০ দিন", "at least 10 days", null))
        .isTrue();
    assertThat(ClauseDatasetChecks.directionProblem("সর্বোচ্চ ১০ দিন", "at most 10 days", null))
        .isFalse();
    assertThat(ClauseDatasetChecks.directionProblem("১০ দিন", "at least 10 days", null)).isFalse();
  }

  @Test
  void shouldReportADirectionMismatchAsAPairProblem() {
    assertThat(ClauseDatasetChecks.pairProblem("সর্বোচ্চ ১২০ দিন", "120 days", "MIN"))
        .isEqualTo("DIRECTION_MISMATCH");
    assertThat(ClauseDatasetChecks.pairProblem("১২০ দিন", "120 days", "MIN")).isNull();
    assertThat(ClauseDatasetChecks.pairProblem("১২০ দিন", "120 days")).isNull();
  }

  // ---------------------------------------------------------------- direction basis

  @Test
  void shouldUseTheSpecDirectionOnlyWhereItIsTextual() {
    assertThat(ClauseDatasetChecks.specDirection("MAX", "textual")).isEqualTo("MAX");
    assertThat(ClauseDatasetChecks.specDirection("MIN", "textual")).isEqualTo("MIN");
    assertThat(ClauseDatasetChecks.specDirection("MAX", "interpretive")).isNull();
    assertThat(ClauseDatasetChecks.specDirection(null, "textual")).isNull();
    // A label written before the field existed is still held to its direction.
    assertThat(ClauseDatasetChecks.specDirection("MIN", null)).isEqualTo("MIN");
  }

  @Test
  void shouldNotHoldAnInterpretiveRowToTheSpecDirection_butStillCheckThePairAgrees() {
    String interpretive = ClauseDatasetChecks.specDirection("MAX", "interpretive");
    // "at least 60 days" against a MAX that is only our reading: not a problem for the spec ...
    assertThat(ClauseDatasetChecks.pairProblem("কমপক্ষে ৬০ দিন", "at least 60 days", interpretive))
        .isNull();
    // ... but Bangla and English pointing opposite ways still is.
    assertThat(ClauseDatasetChecks.pairProblem("সর্বোচ্চ ৬০ দিন", "at least 60 days", interpretive))
        .isEqualTo("DIRECTION_MISMATCH");
    // A textual row keeps the check.
    String textual = ClauseDatasetChecks.specDirection("MAX", "textual");
    assertThat(ClauseDatasetChecks.pairProblem("কমপক্ষে ৮ ঘণ্টা", "at least 8 hours", textual))
        .isEqualTo("DIRECTION_MISMATCH");
    // The stray-token, number and echo checks do not depend on the basis.
    assertThat(ClauseDatasetChecks.pairProblem("৭ দিন", "10 days", interpretive))
        .isEqualTo("NUMBER_MISMATCH");
  }
}
