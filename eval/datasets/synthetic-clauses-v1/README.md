# Synthetic clause-level dataset (v1)

**This dataset is synthetic. It is not real-world data.** Every contract and clause in it was
written by a model from a specification made by the team. It contains no real contract, no real
person and no real company. Nothing in it is legal advice (`এটা আইনি পরামর্শ নয়`).

Status: **full run plus three repair runs and one top-up** (515 specifications, 1,030 contract
texts; 10,044 clause texts, i.e. 5,022 translation pairs, 128 of 5,150 requested pairs finally
rejected).
Figures: `reports/dataset-report.json`. Labels are by construction and not human-reviewed.
Defined by
[ADR-0029](../../../docs/adr/0029-synthetic-clause-dataset.md) and `docs/spec/evaluation.md` §2.2.
It is a separate set: it does not touch the frozen `eval/contracts` splits or any reported metric.

## Known limits of the text

- **Latin digits inside Bangla clauses.** Some Bangla clauses write a number in Latin digits
  (for example "2 গুণ") instead of Bangla digits; the report counts them (`banglaTextsWithLatinDigits`).
  They are left as generated.
- **Direction of a limit is checked only by a word list, and for three rows the direction is our
  reading.** Every planting row now has `directionBasis`. `textual` means the quote itself has a
  direction word (PT01, PT02, PT09: "not more than", "within") or states a plain entitlement we read
  as a minimum (PT03 to PT07). `interpretive` (PT08, PT10, PT11) means the quote has no direction
  word and the MAX or MIN is our reading; legal review is pending. The field is on every limit row
  of `clauses.jsonl` (top level and in `gold`), in the specs and in the report, so it can be used
  as a filter. For a `textual` row, a direction word that contradicts the limit ("at most", "up to"
  for a minimum; "at least", "minimum" for a maximum) in either text is flagged, and so is a Bangla
  and an English text that point opposite ways. For an `interpretive` row only the second part runs.
  The check does not see other wordings ("or more", "no later than"), a direction word in only one of
  the two texts is not flagged, and a clause without a limit in the spec is checked only for the two
  texts disagreeing. The 40 pairs regenerated for direction (22 from PT11 and 6 from PT08 among them)
  were regenerated under the earlier, stricter rule; no text was changed when the field was added.
  The number checks compare numbers only and leave out the number 1. Whether a clause means what its
  label says is judged only in the human spot-check, which has not been done.
- **Pair checks.** Besides the fact, style, unit, vagueness, plain-Bangla and near-duplicate checks,
  four pair checks run on every clause pair: a leaked instruction word such as `(WORDS)`, different
  numbers in the Bangla and the English clause (digit scripts and number words are normalised), a
  number or short phrase echoed in brackets or a word in the wrong script, and the direction check
  above (against the spec for `textual` rows only). They were added after the first run; the whole set was scanned each time, only the flagged
  pairs were regenerated, and the report records each repair run.

## What it is

- One specification (`specs/{id}.spec.yaml`) per contract pair. A pair is a Bangla contract and
  its English translation, written in one model call; the English is a model translation, not a
  human one.
- Headline size is always written "N clause texts (N/2 translation pairs)"; the numbers come from
  `reports/dataset-report.json`, never from this README. A Bangla clause and its English
  translation are one pair, not two independent examples.
- `clauses/clauses.jsonl`: one row per clause text with its gold clause type, facts and planted
  risk. Gold labels come from the specification (planted by construction), not from re-reading the
  generated text.

## Limits you should know

- **Legal links are unreviewed.** Planted risks are by construction. Legal facts (limits, section
  keys, quotes) come only from `planting-table.yaml`, read from the ingested statute corpus. Every
  row is `status: draft` and `legalStatus: unreviewed`: no person has checked that a planted value
  really conflicts with the law, and some values may be lawful under another provision (each row's
  `caveat` and `mayBeLawfulUnder` say where). `legallyReviewed` is `false` in every source record,
  and `reports/dataset-report.json` repeats that the legal links are unreviewed. A gold risk label
  is a construction label, not a legal finding.
- Clause types without a numeric statutory limit carry planted ambiguities with no citation.
- Wording from one model can be uniform. Near-duplicates are rejected, and the report states what
  was rejected, but diversity is not proven by this README.
- A human spot-check (ADR-0029 decision 10) has not been done for the pilot. The quality notes in
  the dataset report are one reader's, not a review.

## Layout

```
README.md  planting-table.yaml  MANIFEST.sha256
specs/{id}.spec.yaml
contracts/{bn,en}/{id}.md + {id}.meta.yml     # one source record per file
clauses/clauses.jsonl
prompts/clause-gen/v{n}.md + v{n}.schema.json  # dev-time tooling, not a runtime prompt (v2 is current)
reports/dataset-report.json
```

`./gradlew checkFixtures` scans this folder (provenance, hashes, PII outside `canaries.yml`).
