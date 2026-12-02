# Synthetic clause dataset: full report

**This dataset is synthetic. It is not real-world data.** Legal links are unreviewed: no person has checked the planted conflicts, section keys or limits as law. Nothing here is legal advice (`এটা আইনি পরামর্শ নয়`). All numbers come from `dataset-report.json`, written by the generator.

## Headline

**9880 clause texts (4940 translation pairs)**

- Specs run: 506 of 506 (1012 contract texts)
- Clause pairs requested: 5060; finally rejected: 120 (2.4 %). Rejected clauses are kept only in `clauses/clauses.jsonl`, marked rejected, and are not in the contract files.
- Setup: model `claude-haiku-5-5`, prompt `clause-gen` v3, seed 20261202, corpus release 2026.11.11-1, git `8d9318b`.

## Balance per ClauseType

Accepted clause pairs against the target (200 per substantive type, 80 for `OTHER`).

| ClauseType | Accepted pairs | Target | Met |
| --- | ---: | ---: | --- |
| APPOINTMENT_AND_ROLE | 230 | 200 | yes |
| PROBATION | 230 | 200 | yes |
| WAGES | 230 | 200 | yes |
| WAGE_PAYMENT_AND_DEDUCTIONS | 229 | 200 | yes |
| WORKING_HOURS | 216 | 200 | yes |
| OVERTIME | 222 | 200 | yes |
| REST_AND_HOLIDAYS | 211 | 200 | yes |
| LEAVE | 218 | 200 | yes |
| MATERNITY_BENEFIT | 214 | 200 | yes |
| NOTICE_AND_RESIGNATION | 206 | 200 | yes |
| TERMINATION | 207 | 200 | yes |
| DISCIPLINE_AND_MISCONDUCT | 230 | 200 | yes |
| SERVICE_BENEFITS | 230 | 200 | yes |
| TRANSFER_AND_DEPLOYMENT | 230 | 200 | yes |
| CONFIDENTIALITY | 230 | 200 | yes |
| NON_COMPETE | 230 | 200 | yes |
| INTELLECTUAL_PROPERTY | 230 | 200 | yes |
| HEALTH_AND_SAFETY | 229 | 200 | yes |
| DISPUTE_RESOLUTION | 230 | 200 | yes |
| GOVERNING_LAW | 230 | 200 | yes |
| GENERAL_PROVISIONS | 228 | 200 | yes |
| OTHER | 230 | 80 | yes |

Types below target: none

## Rejections and regeneration

| Reason | Rejection events |
| --- | ---: |
| FACT_MISSING_BN | 59 |
| FACT_MISSING_EN | 5 |
| MISSING | 12 |
| NEAR_DUPLICATE_BN | 15 |
| NEAR_DUPLICATE_EN | 22 |
| OLD_BANGLA | 174 |
| SELF_DESCRIBED_VAGUE | 13 |
| STYLE_MISMATCH | 663 |

A rejected clause pair is regenerated up to 2 times; clause regenerations made: 843.

## Dedup

- Method: 5-word shingle Jaccard overlap against every accepted clause of the same type and language; rejected at 0.8 or more.
- Near-duplicate rejection events: 37; highest overlap seen with an accepted clause: 0.789.

## Text checks

- Unit-leak rejection events (raw tokens such as `DAYS`): 0; accepted texts with any capitalised Latin word of 3+ letters (independent scan): 2 [BDT, WORDS].
- Number style, first attempt: 1404 of 1819 clause pairs followed the requested style; accepted texts compliant: 3446 of 3446.
- Vague clauses: 0 of 682 accepted English texts describe themselves as unspecified or unclear; rejection events for it: 13.

## Planting

- Modes: {NEUTRAL=2538, STATE_FACTS=1512, STATE_FACTS_QUALIFIED=328, VAGUE=682}
- Value classes planted: {AMBIGUOUS_QUALIFIED=328, COMPLIANT_AT_LIMIT=641, COMPLIANT_GENEROUS=372, VIOLATING_FAR=176, VIOLATING_NEAR=323}
- Number styles requested: {BOTH=461, DIGITS=922, WORDS=457}
- Legal status of the planting rows used: {unreviewed=1840} (all unreviewed)

## Cost

- Run spend: US$0.883039 of a run cap of US$1.5 (stop at US$1.2); dataset ledger cap US$1.5. The live-spend ledger was not used.
- Calls: 953; tokens: 2158659 in, 1640536 out.
- Per spec: US$0.0017451363636363636; per contract text: US$8.725681818181818E-4.

| Batch | Specs done | Accepted pairs | Cumulative spend (US$) |
| ---: | ---: | ---: | ---: |
| 1 | 50 | 486 | 0.084176 |
| 2 | 100 | 972 | 0.16957 |
| 3 | 150 | 1459 | 0.259127 |
| 4 | 200 | 1946 | 0.348026 |
| 5 | 250 | 2438 | 0.435766 |
| 6 | 300 | 2930 | 0.523695 |
| 7 | 350 | 3421 | 0.610209 |
| 8 | 400 | 3909 | 0.697574 |
| 9 | 450 | 4395 | 0.785345 |
| 10 | 500 | 4883 | 0.87348 |
| 11 | 506 | 4940 | 0.883039 |

## Limitations

- Synthetic, model-written text; the English is a model translation made in the same call.
- Gold risk labels are by construction. Legal links are unreviewed and some planted values may be lawful under other provisions (see `planting-table.yaml`).
- No human spot-check has been done (ADR-0029 decision 10); the checks above are automatic.
- Wording comes from one model; near-duplicate rejection limits repetition but does not prove diversity.
