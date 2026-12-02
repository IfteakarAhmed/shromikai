# Synthetic clause dataset: full+repair report

**This dataset is synthetic. It is not real-world data.** Legal links are unreviewed: no person has checked the planted conflicts, section keys or limits as law. Nothing here is legal advice (`এটা আইনি পরামর্শ নয়`). All numbers come from `dataset-report.json`, written by the generator.

## Headline

**10044 clause texts (5022 translation pairs)**

- Specs run: 515 of 515 (1030 contract texts)
- Clause pairs requested: 5150; finally rejected: 128 (2.5 %). Rejected clauses are kept only in `clauses/clauses.jsonl`, marked rejected, and are not in the contract files.
- Setup: model `claude-haiku-5-5`, prompt `clause-gen` v3, seed 20261202, corpus release 2026.11.11-1, git `1e99d7d`.

## Balance per ClauseType

Accepted clause pairs against the target (200 per substantive type, 80 for `OTHER`).

| ClauseType | Accepted pairs | Target | Met |
| --- | ---: | ---: | --- |
| APPOINTMENT_AND_ROLE | 235 | 200 | yes |
| PROBATION | 235 | 200 | yes |
| WAGES | 234 | 200 | yes |
| WAGE_PAYMENT_AND_DEDUCTIONS | 233 | 200 | yes |
| WORKING_HOURS | 220 | 200 | yes |
| OVERTIME | 225 | 200 | yes |
| REST_AND_HOLIDAYS | 214 | 200 | yes |
| LEAVE | 221 | 200 | yes |
| MATERNITY_BENEFIT | 217 | 200 | yes |
| NOTICE_AND_RESIGNATION | 206 | 200 | yes |
| TERMINATION | 211 | 200 | yes |
| DISCIPLINE_AND_MISCONDUCT | 234 | 200 | yes |
| SERVICE_BENEFITS | 234 | 200 | yes |
| TRANSFER_AND_DEPLOYMENT | 234 | 200 | yes |
| CONFIDENTIALITY | 234 | 200 | yes |
| NON_COMPETE | 234 | 200 | yes |
| INTELLECTUAL_PROPERTY | 234 | 200 | yes |
| HEALTH_AND_SAFETY | 233 | 200 | yes |
| DISPUTE_RESOLUTION | 234 | 200 | yes |
| GOVERNING_LAW | 234 | 200 | yes |
| GENERAL_PROVISIONS | 232 | 200 | yes |
| OTHER | 234 | 80 | yes |

Types below target: none

## Rejections and regeneration

| Reason | Rejection events |
| --- | ---: |
| DIRECTION_MISMATCH | 2 |
| ECHO_OR_SCRIPT_MIX | 7 |
| FACT_MISSING_BN | 62 |
| FACT_MISSING_EN | 6 |
| MISSING | 12 |
| NEAR_DUPLICATE_BN | 18 |
| NEAR_DUPLICATE_EN | 29 |
| OLD_BANGLA | 179 |
| SELF_DESCRIBED_VAGUE | 13 |
| STRAY_STYLE_TOKEN | 1 |
| STYLE_MISMATCH | 679 |

A rejected clause pair is regenerated up to 2 times; clause regenerations made: 964.

## Dedup

- Method: 5-word shingle Jaccard overlap against every accepted clause of the same type and language; rejected at 0.8 or more.
- Near-duplicate rejection events: 47; highest overlap seen with an accepted clause: 0.789.

## Text checks

- Unit-leak rejection events (raw tokens such as `DAYS`): 0; accepted texts with any capitalised Latin word of 3+ letters (independent scan): 1 [BDT].
- Number style, first attempt: 1431 of 1851 clause pairs followed the requested style; accepted texts compliant: 3494 of 3494.
- Vague clauses: 0 of 695 accepted English texts describe themselves as unspecified or unclear; rejection events for it: 13.

- Accepted Bangla clause texts that contain Latin digits (0-9): 714 of 5022.

## Planting

- Modes: {NEUTRAL=2583, STATE_FACTS=1539, STATE_FACTS_QUALIFIED=333, VAGUE=695}
- Value classes planted: {AMBIGUOUS_QUALIFIED=333, COMPLIANT_AT_LIMIT=652, COMPLIANT_GENEROUS=380, VIOLATING_FAR=179, VIOLATING_NEAR=328}
- Number styles requested: {BOTH=470, DIGITS=937, WORDS=465}
- Legal status of the planting rows used: {unreviewed=1872} (all unreviewed)
- Direction basis of the limit rows (accepted rows and pairs; `textual`: the quote has a direction word, `interpretive`: the direction is our reading, legal review pending): {textual={rows=2226, pairs=1113}, interpretive={rows=1268, pairs=634}, none={rows=6550, pairs=3275}}; planting rows: {textual=[PT01, PT02, PT03, PT04, PT05, PT06, PT07, PT09], interpretive=[PT08, PT10, PT11]}. Interpretive rows are not held to the spec direction by the direction check; the Bangla and English texts must still agree. Filter on `directionBasis` in `clauses.jsonl`.

## Cost

- Run spend: US$0.917223 of a run cap of US$1.5 (stop at US$1.2); dataset ledger cap US$1.5. The live-spend ledger was not used.
- Calls: 1066; tokens: 2388439 in, 1697617 out.
- Per spec: US$0.0017810155339805826; per contract text: US$8.905077669902913E-4.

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
| 12 | 506 | 4936 | 0.890088 |
| 13 | 515 | 5025 | 0.905776 |
| 14 | 515 | 5025 | 0.908109 |
| 15 | 515 | 5022 | 0.917223 |

## Repair and top-up

After the first run, pair checks were added (`STRAY_STYLE_TOKEN`: a leaked instruction word such as `(WORDS)`; `NUMBER_MISMATCH`: the Bangla and English clause do not state the same numbers; `ECHO_OR_SCRIPT_MIX`: a number or short phrase echoed in brackets, a Latin word in brackets in Bangla text or Bangla letters in English text; `DIRECTION_MISMATCH`: a direction word such as at most / at least that contradicts the direction of the limit in the spec, in either language, or points opposite ways in the two texts). Each repair run scans the whole dataset, regenerates only the flagged pairs (at most twice each) and, if the dataset has fewer than 5,000 accepted pairs, adds new specifications after the existing ones.

**Repair run 1**

- Accepted pairs before: 4940; flagged: 31 {ECHO_OR_SCRIPT_MIX=28, NUMBER_MISMATCH=2, STRAY_STYLE_TOKEN=1}; regenerated and accepted: 27; still rejected after regeneration: 4.
- Top-up: 9 new specification(s) in 1 round(s) [scl-0507, scl-0515].
- Spend of this run: US$0.022737 of a cap of US$0.3 (stop at US$0.24); dataset ledger at its start US$0.975155, at its end US$0.997892 (the ledger also holds the pilots and any run that stopped before writing its report).

**Repair run 2**

- Accepted pairs before: 5025; flagged: 13 {ECHO_OR_SCRIPT_MIX=13}; regenerated and accepted: 13; still rejected after regeneration: 0.
- Top-up: 0 new specification(s) in 0 round(s) [].
- Spend of this run: US$0.002333 of a cap of US$0.3 (stop at US$0.24); dataset ledger at its start US$0.997892, at its end US$1.000225 (the ledger also holds the pilots and any run that stopped before writing its report).

**Repair run 3**

- Accepted pairs before: 5025; flagged: 40 {DIRECTION_MISMATCH=40}; regenerated and accepted: 37; still rejected after regeneration: 3.
- Top-up: 0 new specification(s) in 0 round(s) [].
- Spend of this run: US$0.009114 of a cap of US$0.3 (stop at US$0.24); dataset ledger at its start US$1.000225, at its end US$1.009339 (the ledger also holds the pilots and any run that stopped before writing its report).

The run spend in the cost section is the total of the first run and all repair runs.

## Limitations

- Synthetic, model-written text; the English is a model translation made in the same call.
- Gold risk labels are by construction. Legal links are unreviewed and some planted values may be lawful under other provisions (see `planting-table.yaml`).
- Latin digits appear inside some Bangla clauses (counted above); this is left as generated.
- A reversed meaning between the Bangla and the English clause (for example "at most" against "at least") is not checked automatically; the number checks compare numbers only, and leave out the number 1.
- No human spot-check has been done (ADR-0029 decision 10); the checks above are automatic.
- Wording comes from one model; near-duplicate rejection limits repetition but does not prove diversity.
