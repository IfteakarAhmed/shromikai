package bd.shromikai.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.testsupport.Requirement;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** FR-49: the title of a rule finding is never cut inside a word. Fictional text, R-10. */
@Tag("unit")
@Requirement("FR-49")
class RuleFindingsTitleTest {

  @Test
  void aLongFirstSentenceIsCutAtAWordWithAnEllipsis() {
    String sentence =
        "Every member of the fictional guild must be given thirteen lantern days with full pay in"
            + " every calendar year, as amended in the corpus version.";

    String title = RuleFindings.title(sentence);

    assertThat(title).hasSizeLessThanOrEqualTo(120).endsWith("…");
    String kept = title.substring(0, title.length() - 1);
    assertThat(sentence).startsWith(kept);
    assertThat(sentence.substring(kept.length())).matches("(?s)[\\s,;:].*");
  }

  @Test
  void aShortFirstSentenceIsUnchanged() {
    assertThat(RuleFindings.title("Lantern days are missing. More detail follows."))
        .isEqualTo("Lantern days are missing");
  }
}
