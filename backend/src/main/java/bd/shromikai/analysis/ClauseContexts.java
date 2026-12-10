package bd.shromikai.analysis;

import bd.shromikai.rules.ClauseFact;
import bd.shromikai.verify.CitationOrigin;
import bd.shromikai.verify.ClaimedCitation;
import bd.shromikai.verify.ClauseContext;
import bd.shromikai.verify.FactView;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.jspecify.annotations.Nullable;

/**
 * Builds the clause context that the clause-aware support check may see (ADR-0033): the clause type
 * and the typed facts of the clauses a finding is about. Typed facts are derived data, not contract
 * text (AGENTS.md §2), so no clause text is ever passed on.
 */
final class ClauseContexts {

  private ClauseContexts() {}

  static ClauseContext of(
      String clauseType, List<String> clauseIds, Map<String, List<ClauseFact>> factsByClause) {
    List<FactView> views = new ArrayList<>();
    for (String id : clauseIds) {
      for (ClauseFact fact : factsByClause.getOrDefault(id, List.of())) {
        views.add(new FactView(fact.parameter().name(), fact.value(), fact.unit().name()));
      }
    }
    return new ClauseContext(clauseType, views);
  }

  /** Model-written claims get the context; rule, mapping and reviewer claims do not need one. */
  static List<ClaimedCitation> attach(List<ClaimedCitation> claims, ClauseContext context) {
    List<ClaimedCitation> out = new ArrayList<>();
    for (ClaimedCitation claim : claims) {
      out.add(claim.origin() == CitationOrigin.LLM ? claim.withClauseContext(context) : claim);
    }
    return out;
  }

  /** The context of the claims a repaired claim replaces, or {@code null} when there was none. */
  static @Nullable ClauseContext inherited(List<ClaimedCitation> failed) {
    for (ClaimedCitation claim : failed) {
      if (claim.clauseContext() != null) {
        return claim.clauseContext();
      }
    }
    return null;
  }
}
