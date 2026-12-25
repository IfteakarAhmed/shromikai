package bd.shromikai.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.shared.SensitiveText;
import bd.shromikai.testsupport.Requirement;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.function.UnaryOperator;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** FR-54: readers see the contract's own clause numbers, never the pipeline's ids. */
@Tag("unit")
@Requirement("FR-54")
class ClauseReferencesTest {

  private static Clause clause(int n, String label, String text) {
    return new Clause(
        "c" + n, label, List.of("p" + n), SensitiveText.of(text), Set.of(), null, 0.9);
  }

  /**
   * A title block (c1, unnumbered) and then clauses "1." to "9.": c8 is the contract's clause 7.
   */
  private static List<Clause> contract() {
    List<Clause> clauses = new ArrayList<>();
    clauses.add(clause(1, null, "SERVICE CONTRACT between two parties."));
    for (int n = 2; n <= 10; n++) {
      clauses.add(clause(n, (n - 1) + ".", (n - 1) + ". Some term."));
    }
    return clauses;
  }

  private static final UnaryOperator<String> EN = ClauseReferences.in(contract(), "en");
  private static final UnaryOperator<String> BN = ClauseReferences.in(contract(), "bn");

  @Test
  void aBareIdBecomesTheContractsClauseNumber() {
    assertThat(EN.apply("c8 lets the employer end the contract."))
        .isEqualTo("Clause 7 lets the employer end the contract.");
    assertThat(EN.apply("The notice is one-sided. c8 and c10 together."))
        .isEqualTo("The notice is one-sided. Clause 7 and clause 9 together.");
    assertThat(EN.apply("It is one-sided (c8, c10)."))
        .isEqualTo("It is one-sided (clause 7, clause 9).");
  }

  @Test
  void theWordClauseIsNotRepeated() {
    assertThat(EN.apply("Under clause c8 nothing is paid."))
        .isEqualTo("Under clause 7 nothing is paid.");
    assertThat(EN.apply("Clauses c8 and c10 conflict; see clauses c7–c9."))
        .isEqualTo("Clauses 7 and 9 conflict; see clauses 6–8.");
  }

  @Test
  void theUnnumberedOpeningIsNamedAsSuch() {
    assertThat(EN.apply("c1 names the parties.")).isEqualTo("The preamble names the parties.");
    assertThat(EN.apply("See clause c1.")).isEqualTo("See the preamble.");
  }

  @Test
  void banglaTextUsesBanglaDigitsAndDoesNotRepeatTheWord() {
    assertThat(BN.apply("c8 অনুযায়ী নোটিশ নেই।")).isEqualTo("শর্ত ৭ অনুযায়ী নোটিশ নেই।");
    assertThat(BN.apply("ধারা c8-এ নোটিশ নেই।")).isEqualTo("ধারা ৭-এ নোটিশ নেই।");
    assertThat(BN.apply("c8 ধারায় নোটিশ নেই।")).isEqualTo("৭ ধারায় নোটিশ নেই।");
  }

  @Test
  void aContractWithoutNumbersUsesTheOrderOfItsClauses() {
    var plain = ClauseReferences.in(List.of(clause(1, null, "a"), clause(2, null, "b")), "en");

    assertThat(plain.apply("See c2.")).isEqualTo("See clause 2.");
  }

  @Test
  void otherTextIsLeftAlone() {
    assertThat(EN.apply("Section 348C, form Rc4 and unit c99 stay."))
        .isEqualTo("Section 348C, form Rc4 and unit c99 stay.");
    var graded =
        ClauseReferences.in(List.of(clause(1, "1.", "a"), clause(2, "2.", "Grade C2 pay.")), "en");
    assertThat(graded.apply("The c2 grade has no pay scale."))
        .isEqualTo("The c2 grade has no pay scale.");
  }
}
