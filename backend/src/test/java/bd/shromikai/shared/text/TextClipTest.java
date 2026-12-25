package bd.shromikai.shared.text;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** FR-51: shortened text ends at a whole word and says that it was shortened. */
@Tag("unit")
@Requirement("FR-51")
class TextClipTest {

  @Test
  void textWithinTheLimitIsUnchanged() {
    assertThat(TextClip.clip("short title", 11)).isEqualTo("short title");
  }

  @Test
  void aLongTextEndsAtAWholeWordWithAnEllipsisWithinTheLimit() {
    assertThat(TextClip.clip("alpha beta gamma delta", 15)).isEqualTo("alpha beta…");
    // the limit falls exactly after a word: that word is kept
    assertThat(TextClip.clip("alpha beta gamma delta", 17)).isEqualTo("alpha beta gamma…");
  }

  @Test
  void danglingPunctuationIsNotLeftBeforeTheEllipsis() {
    assertThat(TextClip.clip("alpha beta, gamma", 13)).isEqualTo("alpha beta…");
    assertThat(TextClip.clip("alpha beta (gamma delta)", 13)).isEqualTo("alpha beta…");
  }

  @Test
  void banglaTextEndsAtAWholeWord() {
    assertThat(TextClip.clip("প্রত্যেক শ্রমিক প্রতি বছরে ছুটি পাবেন", 20))
        .isEqualTo("প্রত্যেক শ্রমিক…");
  }

  @Test
  void aSingleWordLongerThanTheLimitIsCutWithoutSplittingACharacter() {
    assertThat(TextClip.clip("abcdefghij", 5)).isEqualTo("abcd…");
    assertThat(TextClip.clip("abc\uD83D\uDE00defgh", 5)).isEqualTo("abc…");
  }
}
