# Clause-aware evaluation sets (ADR-0033)

`clause-aware-v1/` holds the dev and held-out sets for the clause-aware support check
(`verify-support-claude` v3). They are **frozen**: `MANIFEST.sha256` lists the SHA-256 of every
file, and `HeldoutSetsTest` fails when one changes. A change needs a new version directory.

| File | Content |
| --- | --- |
| `dev.jsonl` | 30 items (15 abstain, 15 verify) for iteration |
| `test.jsonl` | 36 items (15 abstain, 15 verify, 3+3 hand-built); run once per prompt version |
| `sections.json` | the cited sections' verbatim text, URL and content hash (corpus release 2026.11.11-1) |
| `hand-built.yaml` | the six hand-built items, drafted by Claude, unreviewed |
| `freeze.json` | seed, sizes, corpus release, selection rule |

`review/lawyer-review-sheet.html` is the printable sheet for a lawyer (`./gradlew heldoutSheet`).
Reviewer name, role and date and all answers are blank. `review/extra-sections.json` holds the
section texts used only by the sheet.

## What the labels are

* **Verify item:** the planting-table section, verbatim quote, and a claim that restates the planted
  limit. Expected: a verifier accepts the section (`VERIFIED`).
* **Abstain item:** a planted vague (AMBIGUITY) clause with no citable section. The cited section is
  the top-1 hit of a local search (vector and full text, no query rewrite, no graph, no topic map; no
  cloud call), and the claim restates that section's own first sentence. This reproduces the known
  failure (a verifier accepting a section because the claim restates it). Expected: not `VERIFIED`.
* Labels come from the dataset's planting specification, not from Claude's reading. The clause text
  is model-generated. **No person has reviewed any label yet.**

## Limits to state with any result

* Only four clause types with no topic-map entry can serve as abstain items (transfer,
  confidentiality, intellectual property, governing law); other abstain items use types that do have
  one.
* In the dataset every abstain item is vague and every verify item is a numeric limit. The six
  hand-built items break that link; six items cannot measure it.
* Top-1 sections are mostly plainly unrelated (for example inspector powers). The sets test "does
  not accept a restated, unrelated section", not "does not accept a plausible generic provision".
  The 63 recorded real claims cover that case.
* 15 items per class gives weak confidence (15 of 15 has a 95 % Wilson lower bound near 0.80).
