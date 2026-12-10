# ADR-0032: Clause anchoring in the verification decision table (rejected)

| Field | Value |
| --- | --- |
| Status | Rejected (gate failed in a read-only replay on 2026-12-10; nothing was implemented) |
| Date | 2026-12-10 |
| Deciders | Project owner (approved the plan and the gate on 2026-12-10), Claude (author) |
| Related | AGENTS.md R-01, R-07, R-10 and §9 item 4; PRD FR-45, FR-47; architecture §7.4 and §8.2; evaluation M-01, M-05, M-06, M-11; ADR-0002, ADR-0004, ADR-0018, ADR-0031; `docs/known-gaps.md` |

## Context

Correct abstention (M-11) was 1 of 6 in run `p10a`. Six matched gold risks have no citable section
(`acceptableSectionKeys` empty). Five of them were shown `VERIFIED`, four against `BLA-2006:3`
(transfer three times, role and obedience once) and one against `BLA-2006:148` (a wage cut at will).
Only the deposit risk ended `UNCERTAIN` (`BLA-2006:27`, `SUPPORT_PARTIAL`). The recorded verifier
reasons for `BLA-2006:3` say the section proviso, that service rules may not be less favourable
than the chapter, "matches the claim" (support 0.92 to 0.93). The section supports the claim, but the
claim restates that proviso; it does not say anything about the clause's subject (transfer).
`docs/known-gaps.md` already records this: the support check judges the claim against the section,
not the section against the clause.

The goal was a deterministic, explainable rule in the decision table, built only from corpus
structure (no legal content, R-10), that stops a generic section from verifying a specific claim,
without lowering M-05 (valid-citation acceptance, 16 of 20) or M-06 (risk recall, 29 of 36).

## Decision

Do **not** add a clause-anchoring check to the decision table. The proposal and the result that
rejects it are recorded here so that nobody has to try it again unaware.

The proposal (never implemented): an LLM-origin `SUPPORTS` citation ends `VERIFIED` only if its
section was reached by direct search (origin `SEARCH`) in the top 5 for the clause; otherwise it
ends `UNCERTAIN` with a new reason code `SECTION_NOT_ANCHORED`. Rule, mapping and reviewer origins
and checks without clause context were to be unchanged. K = 5 is the cut of M-15 hit@5 and was fixed
before the first look.

### The gate (fixed before Step 0)

A read-only replay of the four analysed contract-sides of run `p10a` (live calls off, API keys
blank, external hosts blocked, 0 refusals, 0 spend) had to show both:

1. at least 4 of the 5 `VERIFIED` empty-key M-11 cases demoted;
2. at most 2 of the 36 `VERIFIED` `CONFLICT` findings (26 LLM-origin, 10 rule-origin) wrongly
   demoted.

### Result

Generated files: `eval/reports/spikes/2026-12-10-anchoring/` (`analysis.txt`,
`distribution.txt`, replay output, SQL probes). The replay reproduced the recorded run (13, 13, 11
and 13 findings) and the same six M-11 cases.

| Criterion | Required | Result |
| --- | --- | --- |
| Empty-key `VERIFIED` cases demoted | at least 4 of 5 | **1 of 5** (only `BLA-2006:148`, which came in through the topic map) |
| `VERIFIED` `CONFLICT` findings wrongly demoted | at most 2 of 36 | **9 of 36 demoted; 8 of the 9 matched a gold risk with an acceptable key** |
| M-06 matches (29 of 36 before) | must not fall | **up to 8 of the 29 matches lost** |
| M-11 over 6 | target 0.90 (indicative, n = 6) | 1 of 6 before, 2 of 6 after |
| M-11 over 5 (the `BLA-2006:148` wage case excluded as an unadjudicated label) | target 0.90 (indicative, n = 5) | 1 of 5 before, 1 of 5 after |
| M-05, M-04, M-31 | unchanged | unchanged by construction: the 72 citation cases have no clause context |

The gate failed on both criteria, so the rule was dropped. K was not tuned after the result.

### Why it fails

- **`BLA-2006:3` ranks 1 to 2 in search.** For all four clauses it was a `SEARCH` hit at fused
  position 2, 2, 2 and 1 (vector rank 1, 2, 2 and 1; text rank 6, 4, 6 and 5). It is genuinely the
  section nearest to a clause about appointment, role or posting. Retrieval strength points the
  wrong way: the generic section is retrieved better than many correct ones.
- **The correct citations lean on the draft topic map.** Of the 50 `VERIFIED` LLM-origin citations in
  these runs, 29 sit at `SEARCH` position 5 or better, 1 at position 8, 20 were added only by the
  topic map, 0 by graph expansion. Eight of the nine demotions of `CONFLICT` findings were
  topic-map-only citations (for example non-compete to `CA-1872:27` three times, probation to
  `BLA-2006:4` twice). The topic map is itself an unreviewed draft written by Claude
  (`data/mappings/bd-topics.yaml`, `reviewed_by: null`), so it is no safer an anchor to demote on
  than it is to trust.
- **Section-level structure does not separate the cases** (read-only probes on corpus release
  2026.11.11-1, `sql/` in the spike folder):
  - Definitions: `BLA-2006:3` hosts 0 defined terms and has 0 `USES_DEFINITION` edges in; it is
    not a definitions section.
  - Embedding hubness (how many sections list it among their 10 nearest neighbours): it ranks sixth of
    563 with 32, but `BLA-2006:27` ranks first (47) and `BLA-2006:26` twelfth (29); both are
    legitimate notice sections, so a hubness cut would demote valid citations.
  - Chapter position: it opens its chapter, but so does `BLA-2006:100`, a specific rule (the eight
    hours).
  - Length: 1447 characters against 1824 for `BLA-2006:27` and 1140 for `BLA-2006:26`.
- **The defect is semantic, not structural.** The section really supports the restated claim; what is
  missing is whether it governs the clause's subject matter. Only a judgement that sees the clause
  can make that call.
- **The two M-11 views.** `BLA-2006:148` is a defensible citation for a wage clause, and the gold
  rationale itself says the clause is illegal only below the minimum wage. That label is an
  unreviewed Claude draft; it is reported both ways and not counted as a defect until a person
  adjudicates it. All eight empty-key gold risks are `AMBIGUITY`, all 34 `CONFLICT` risks have keys:
  a label convention, not evidence.

## Consequences

- No production change. M-11 stays 1 of 6 (indicative, draft labels, `p10a`) and stays in
  `docs/known-gaps.md` with this finding.
- The next attempt needs a judgement that sees the clause (a clause-aware support prompt), not a
  structural score. That is a prompt change with its own ADR (§9 items 3 and 5: the clause text
  would reach the verifier model) and a frozen held-out set. Nothing from this spike is to be tuned
  on the 72 citation cases or on the six cases above.
- The spike code is kept only as `AnchoringSpikeIT.java.txt` next to its output, so the numbers
  above can be checked (R-07).

## Alternatives

- **Hubness or defined-term score as a section-genericity rule:** does not separate the cases (see
  above); would demote `BLA-2006:26` and `BLA-2006:27`.
- **Demote findings of kind `AMBIGUITY` (no citation shown):** would move M-11 by construction,
  because the labels use `AMBIGUITY` exactly where the label author found no section. It would also
  demote defensible citations such as the minimum-wage sections. Circular; rejected.
- **Demote topic-map-only citations:** 20 of 50 correct-looking citations; wrong demotions on 8
  matched risks. Rejected.
- **Upgrade `PARTIAL` to `VERIFIED` for specific sections** to help M-05: loosens the verifier; the
  four `PARTIAL` valid controls are over-strict judgements on claims that omit a proviso, not a
  relevance problem. Out of scope and against R-01.

## Verification

- `eval/reports/spikes/2026-12-10-anchoring/analysis.txt` (gate) and `distribution.txt` (origins and
  ranks); `README.md` there lists the method, the safeguards and the files.
- No code, test or prompt changed. `docs/known-gaps.md` updated in the same commit.
