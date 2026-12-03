# Synthetic clause dataset: CSV export

**This dataset is synthetic. It is not real-world data.** Every clause was written by a model from a specification made by the team; no clause comes from a real contract, person or company. Nothing in it is legal advice (`এটা আইনি পরামর্শ নয়`).

## What this file is

`clauses.csv` has one row per accepted clause text: **10,044 clause texts (5,022 translation pairs)**. A Bangla clause and its English translation are one pair (`pair_id`); count a pair once, not twice. Clauses the generator rejected after regeneration are not in this file. The file is made from `../clauses/clauses.jsonl` by `./gradlew datasetExport` (no model call) and is the same every time. Rows are in file order: by specification, by clause, Bangla before English.

Rows by language: {bn=5022, en=5022}. Rows by split: {dev=1010, test=992, train=8042}.

## Opening it in Excel

The file is UTF-8 with a byte order mark, so Excel shows Bangla correctly when you open it. Fields with commas, quotes or line breaks are quoted (RFC 4180); records end with CRLF. Fields that do not apply are empty, never the word `null`.

## Columns

| Column | Meaning |
| --- | --- |
| `clause_id` | ID of this clause text: `{pair_id}-{language}-{clause}`, for example `scl-0001-bn-c01`. |
| `contract_id` | The contract it belongs to: `{pair_id}-bn` or `{pair_id}-en`. |
| `pair_id` | The specification both languages were made from. The Bangla and English text of one clause share it. |
| `language` | `bn` (written from the specification) or `en` (a model translation of the Bangla clause, made in the same call). |
| `split` | `train`, `dev` or `test`, from `../splits.yaml`. The split is by `pair_id`, so a clause and its translation, and all clauses of a contract, are in the same split. |
| `clause_type` | One of the 22 `ClauseType` values, from the specification (not re-read from the text). |
| `text` | The clause text. |
| `has_planted_risk` | `true` when the specification planted a risk in this clause (a value that conflicts with the law, an ambiguous qualified value, or a deliberately vague clause). |
| `risk_kind` | `CONFLICT` or `AMBIGUITY` for a planted risk; empty otherwise. |
| `parameter` | The legal parameter the clause states, for example `DAILY_HOURS`; empty when the clause has no limit. |
| `limit_value` | The limit in the corpus for that parameter (not the value written in the clause); empty when there is no limit. |
| `limit_unit` | Unit of the limit, for example `HOURS` or `DAYS`; empty when there is no limit. |
| `limit_kind` | `MAX` (a larger value conflicts) or `MIN` (a smaller value conflicts); empty when there is no limit. |
| `direction_basis` | `textual` or `interpretive` (see limitations); empty when there is no limit. |
| `section_key` | The statute section the limit comes from, in the form `{act}:{section}@{version}`, also for a compliant clause; empty when there is no limit. |
| `requires_citation` | `true` when a correct analysis must cite that section (a planted risk with a supporting section). |
| `sector` | Sector of the contract. |
| `style_register` | Style register of the contract (for example formal legal drafting). |
| `provenance` | Always `synthetic`. |
| `generator_model` | The model that wrote the text. |
| `generation_date` | Date of the first generation of the contract; a repaired clause keeps the contract's date (the sidecar records the repair). |

## Limitations

- **Synthetic, not real-world.** Model-written text from a specification; it is not a sample of real contracts and results on it say little about real documents.
- **Not human-reviewed** (the data is not human-reviewed: no person has read these clauses or labels). Labels come from construction. No human spot-check has been done; the checks are automatic. The English text is a model translation and may drift from the Bangla.
- **Legal links are unreviewed.** `section_key`, `limit_value` and the planted conflicts have not been checked as law by a person; some planted values may be lawful under other provisions (see `../planting-table.yaml`).
- **`direction_basis` = `interpretive`.** For the planting rows [PT08, PT10, PT11] the quote has no direction word (it states a fixed term), so `limit_kind` is our reading, legal review pending. `textual` means the quote has a direction word or states a plain entitlement we read as a minimum.
- **Pairs are not independent.** A Bangla and an English clause of one pair carry the same content and the same label.
- **Wording from one model.** Near-duplicate rejection limits repetition but does not prove diversity.

Full figures, checks and costs: `../reports/dataset-report.md`.
