# Synthetic clause-level dataset (v1)

**This dataset is synthetic. It is not real-world data.** Every contract and clause in it was
written by a model from a specification made by the team. It contains no real contract, no real
person and no real company. Nothing in it is legal advice (`এটা আইনি পরামর্শ নয়`).

Status: **full run plus one repair and top-up** (515 specifications, 1,030 contract texts; 10,050
clause texts, i.e. 5,025 translation pairs, 125 of 5,150 requested pairs finally rejected).
Figures: `reports/dataset-report.json`. Labels are by construction and not human-reviewed.
Defined by
[ADR-0029](../../../docs/adr/0029-synthetic-clause-dataset.md) and `docs/spec/evaluation.md` §2.2.
It is a separate set: it does not touch the frozen `eval/contracts` splits or any reported metric.

## Known limits of the text

- **Latin digits inside Bangla clauses.** Some Bangla clauses write a number in Latin digits
  (for example "2 গুণ") instead of Bangla digits; the report counts them (`banglaTextsWithLatinDigits`).
  They are left as generated.
- **Reversed meaning is not checked automatically.** A Bangla clause can say "at most" where the
  English says "at least" or nothing (seen once in a 10-pair read, `scl-0004-bn-c01`). The number
  checks compare numbers only, and leave out the number 1; the direction of a limit is judged only in
  the human spot-check, which has not been done.
- **Pair checks.** Besides the fact, style, unit, vagueness, plain-Bangla and near-duplicate checks,
  three pair checks run on every clause pair: a leaked instruction word such as `(WORDS)`, different
  numbers in the Bangla and the English clause (digit scripts and number words are normalised), and
  a number or short phrase echoed in brackets or a Latin or Bangla word in the wrong script. They
  were added after the first run; the whole set was scanned, only the flagged pairs were
  regenerated, and the report records each repair run.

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
