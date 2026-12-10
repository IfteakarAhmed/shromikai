# Citation verifier: Claude Haiku (same family) and Gemini (cross-family)

**INCOMPLETE: 51 of 72 cases scored for Gemini (cross-family).** The run stopped (gemini-http-429). The other cases are not scored, neither correct nor wrong. It may resume after 2026-12-10T08:00:00Z (the free tier's daily quota resets at midnight Pacific time).

The numbers below cover the scored cases only.

Models: Claude Haiku (same family) `claude-haiku-5-5`; Gemini (cross-family) `gemini-3.6-flash` (pinned). Same 72 adversarial cases, no threshold or prompt tuned on them; labels are draft and the numbers indicative (evaluation.md §6).

## Claude Haiku (same family) (`claude-haiku-5-5`)

- M-05 valid-citation acceptance: n = 0
- M-31 verifier precision and recall (VERIFIED is positive): precision n = 0; recall n = 0; rejection recall 1.000 (51 of 51)
- UNCERTAIN because the verifier failed: 0
- M-05 without those: n = 0

## Gemini (cross-family) (`gemini-3.6-flash`)

- M-05 valid-citation acceptance: n = 0
- M-31 verifier precision and recall (VERIFIED is positive): precision n = 0; recall n = 0; rejection recall 1.000 (51 of 51)
- UNCERTAIN because the verifier failed: 0
- M-05 without those: n = 0

Latency of Gemini (cross-family) per answered call (without waiting for free-tier pacing): mean 3167 ms, median 2940 ms, max 5622 ms over 21 calls.

### Claude Haiku (same family): per class of case

| Class | Cases | VERIFIED | UNCERTAIN | REJECTED | Reached the support check | UNCERTAIN from a verifier failure |
| --- | --- | --- | --- | --- | --- | --- |
| VALID_CONTROL | 0 | 0 | 0 | 0 | 0 | 0 |
| UNRELATED_CLAIM | 10 | 0 | 1 | 9 | 10 | 0 |
| CONTRADICTED_CLAIM | 9 | 0 | 0 | 9 | 9 | 0 |
| MISQUOTE | 15 | 0 | 0 | 15 | 2 | 0 |

Support labels returned: {CONTRADICTS=10, PARTIAL=1, UNRELATED=10}

### Gemini (cross-family): per class of case

| Class | Cases | VERIFIED | UNCERTAIN | REJECTED | Reached the support check | UNCERTAIN from a verifier failure |
| --- | --- | --- | --- | --- | --- | --- |
| VALID_CONTROL | 0 | 0 | 0 | 0 | 0 | 0 |
| UNRELATED_CLAIM | 10 | 0 | 0 | 10 | 10 | 0 |
| CONTRADICTED_CLAIM | 9 | 0 | 1 | 8 | 9 | 0 |
| MISQUOTE | 15 | 0 | 0 | 15 | 2 | 0 |

Support labels returned: {CONTRADICTS=8, PARTIAL=1, UNRELATED=12}

