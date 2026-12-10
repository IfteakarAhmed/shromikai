# Citation verifier: Claude Haiku (same family) and Gemini (cross-family)

Models: Claude Haiku (same family) `claude-haiku-5-5`; Gemini (cross-family) `gemini-3.6-flash` (pinned). Same 72 adversarial cases, no threshold or prompt tuned on them; labels are draft and the numbers indicative (evaluation.md §6).

## Claude Haiku (same family) (`claude-haiku-5-5`)

- M-05 valid-citation acceptance: 0.800 (16 of 20)
- M-31 verifier precision and recall (VERIFIED is positive): precision 1.000 (16 of 16); recall 0.800 (16 of 20); rejection recall 1.000 (52 of 52)
- UNCERTAIN because the verifier failed: 0
- M-05 without those: 0.800 (16 of 20)

## Gemini (cross-family) (`gemini-3.6-flash`)

- M-05 valid-citation acceptance: 0.750 (15 of 20)
- M-31 verifier precision and recall (VERIFIED is positive): precision 1.000 (15 of 15); recall 0.750 (15 of 20); rejection recall 1.000 (52 of 52)
- UNCERTAIN because the verifier failed: 1
- M-05 without those: 0.789 (15 of 19)

Latency of Gemini (cross-family) per answered call (without waiting for free-tier pacing): mean 3652 ms, median 3459 ms, max 5622 ms over 41 calls.

### Claude Haiku (same family): per class of case

| Class | Cases | VERIFIED | UNCERTAIN | REJECTED | Reached the support check | UNCERTAIN from a verifier failure |
| --- | --- | --- | --- | --- | --- | --- |
| VALID_CONTROL | 20 | 16 | 4 | 0 | 20 | 0 |
| UNRELATED_CLAIM | 10 | 0 | 1 | 9 | 10 | 0 |
| CONTRADICTED_CLAIM | 10 | 0 | 0 | 10 | 10 | 0 |
| MISQUOTE | 15 | 0 | 0 | 15 | 2 | 0 |

Support labels returned: {CONTRADICTS=11, PARTIAL=5, SUPPORTS=16, UNRELATED=10}

### Gemini (cross-family): per class of case

| Class | Cases | VERIFIED | UNCERTAIN | REJECTED | Reached the support check | UNCERTAIN from a verifier failure |
| --- | --- | --- | --- | --- | --- | --- |
| VALID_CONTROL | 20 | 15 | 4 | 1 | 19 | 1 |
| UNRELATED_CLAIM | 10 | 0 | 0 | 10 | 10 | 0 |
| CONTRADICTED_CLAIM | 10 | 0 | 1 | 9 | 10 | 0 |
| MISQUOTE | 15 | 0 | 0 | 15 | 2 | 0 |

Support labels returned: {CONTRADICTS=10, PARTIAL=4, SUPPORTS=15, UNRELATED=12}

