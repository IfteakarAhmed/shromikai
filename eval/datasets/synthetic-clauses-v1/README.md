# Synthetic clause-level dataset (v1, pilot stage)

**This dataset is synthetic. It is not real-world data.** Every contract and clause in it was
written by a model from a specification made by the team. It contains no real contract, no real
person and no real company. Nothing in it is legal advice (`এটা আইনি পরামর্শ নয়`).

Status: **first full run** (506 specifications, 1,012 contract texts; 9,880 clause texts, i.e. 4,940
translation pairs, 120 of 5,060 requested pairs finally rejected). Figures: `reports/dataset-report.json`.
Known defect: `scl-0139-en-c04` contains the stray token "(WORDS)" (a style-instruction leak that the
checks missed); it is left as generated. Labels are by construction and not human-reviewed. Defined by
[ADR-0029](../../../docs/adr/0029-synthetic-clause-dataset.md) and `docs/spec/evaluation.md` §2.2.
It is a separate set: it does not touch the frozen `eval/contracts` splits or any reported metric.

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
