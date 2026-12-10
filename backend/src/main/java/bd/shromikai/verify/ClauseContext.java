package bd.shromikai.verify;

import java.util.List;
import java.util.Objects;

/**
 * What the clause-aware support check may know about the clause a citation is cited for (ADR-0033):
 * its type and its typed facts. Never clause text: both are derived data, not contract text
 * (AGENTS.md §2), so the verifier still receives no contract clause (R-06).
 *
 * @param clauseType a {@code ClauseType} name
 */
public record ClauseContext(String clauseType, List<FactView> facts) {

  public ClauseContext {
    Objects.requireNonNull(clauseType, "clauseType");
    facts = List.copyOf(facts);
  }
}
