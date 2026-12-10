package bd.shromikai.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import bd.shromikai.rules.ClauseFact;
import bd.shromikai.rules.FactParameter;
import bd.shromikai.rules.Unit;
import bd.shromikai.shared.SensitiveText;
import bd.shromikai.testsupport.Requirement;
import bd.shromikai.verify.CitationOrigin;
import bd.shromikai.verify.ClaimedCitation;
import bd.shromikai.verify.ClauseContext;
import bd.shromikai.verify.FactView;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * ADR-0033: the clause context of a claim is the clause type and the typed facts of the clauses its
 * finding is about, never their text.
 */
@Tag("unit")
@Requirement("FR-44")
class ClauseContextsTest {

  private static ClaimedCitation claim(CitationOrigin origin) {
    return origin == CitationOrigin.LLM
        ? ClaimedCitation.llm(
            "XX-1:1@original", "quote text long enough", SensitiveText.of("claim"), "en")
        : ClaimedCitation.of(
            "XX-1:1@original",
            "quote text long enough",
            SensitiveText.of("claim"),
            "en",
            CitationOrigin.REVIEWER,
            null,
            null);
  }

  @Test
  void shouldBuildTheContextFromTheFindingsClauseTypeAndTheFactsOfItsClauses() {
    Map<String, List<ClauseFact>> facts =
        Map.of(
            "c1",
            List.of(new ClauseFact(FactParameter.NOTICE_BY_WORKER, 30.0, Unit.DAYS, 0.9, true)),
            "c2",
            List.of(new ClauseFact(FactParameter.PROBATION_LENGTH, 6.0, Unit.MONTHS, 0.9, null)),
            "c3",
            List.of(new ClauseFact(FactParameter.CASUAL_LEAVE, 10.0, Unit.DAYS, 0.9, null)));

    ClauseContext context = ClauseContexts.of("NOTICE_AND_RESIGNATION", List.of("c1", "c2"), facts);

    assertThat(context.clauseType()).isEqualTo("NOTICE_AND_RESIGNATION");
    assertThat(context.facts())
        .containsExactly(
            new FactView("NOTICE_BY_WORKER", 30.0, "DAYS"),
            new FactView("PROBATION_LENGTH", 6.0, "MONTHS"));
  }

  @Test
  void shouldHaveNoFactsForAClauseWithoutAny() {
    assertThat(ClauseContexts.of("WAGES", List.of("c9"), Map.of()).facts()).isEmpty();
  }

  @Test
  void shouldAttachTheContextToLlmClaimsOnly() {
    ClauseContext context = new ClauseContext("WAGES", List.of());

    List<ClaimedCitation> out =
        ClauseContexts.attach(
            List.of(claim(CitationOrigin.LLM), claim(CitationOrigin.REVIEWER)), context);

    assertThat(out.get(0).clauseContext()).isEqualTo(context);
    assertThat(out.get(1).clauseContext()).isNull();
  }

  @Test
  void shouldKeepTheClaimsOtherwiseUnchanged() {
    ClaimedCitation original = claim(CitationOrigin.LLM);

    ClaimedCitation changed =
        ClauseContexts.attach(List.of(original), new ClauseContext("WAGES", List.of())).getFirst();

    assertThat(changed.citationId()).isEqualTo(original.citationId());
    assertThat(changed.sectionKey()).isEqualTo(original.sectionKey());
    assertThat(changed.quote()).isEqualTo(original.quote());
    assertThat(changed.claim().reveal()).isEqualTo(original.claim().reveal());
  }

  @Test
  void shouldLetARepairedClaimInheritTheContextOfTheClaimsItReplaces() {
    ClauseContext context = new ClauseContext("LEAVE", List.of());
    List<ClaimedCitation> failed =
        ClauseContexts.attach(List.of(claim(CitationOrigin.LLM)), context);

    assertThat(ClauseContexts.inherited(failed)).isEqualTo(context);
    assertThat(ClauseContexts.inherited(List.of())).isNull();
  }
}
