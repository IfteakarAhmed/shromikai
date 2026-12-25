import type { AnalysisResult } from '../api/analyses'

/**
 * The contract's own number for each clause id, or null for the unnumbered opening of a numbered
 * contract. The ids ("c3") count the pipeline's parts, which is not the contract's numbering when the
 * document opens with a title or preamble.
 */
export function clauseNumbers(clauses: AnalysisResult['clauses']): Map<string, string | null> {
  const numbered = clauses.some((clause) => Boolean(clause.label))
  return new Map(
    clauses.map((clause) => {
      if (clause.label) {
        const label = clause.label.trim()
        return [clause.id, label.startsWith('(') ? label : label.replace(/[.)]$/, '')]
      }
      return [clause.id, numbered ? null : clause.id.replace('c', '')]
    }),
  )
}
