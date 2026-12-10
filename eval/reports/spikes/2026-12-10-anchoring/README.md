# Spike: clause anchoring (ADR-0032, rejected)

Step 0 of the plan to stop a generic section from verifying a specific claim. A read-only replay of
the four analysed contracts of run `2026-11-17-p10a`. No model was called and nothing was spent.

## What was run

- Test `AnchoringSpikeIT.java.txt` (renamed so it is not compiled; it was copied into
  `backend/src/test/java/bd/shromikai/spike/`, run with `./gradlew integrationTest --rerun --tests
  'bd.shromikai.spike.AnchoringSpikeIT'`, and removed again). It runs the real pipeline on the
  profile `dev` with the recorded model answers of `fixtures/llm-eval/`, the local PII model and
  the local embedding model (Ollama), and the development database with corpus release
  2026.11.11-1.
- Live calls were off (`EvalWrapping.Run.liveAllowed = false`), the Anthropic and Gemini API keys
  were set blank, and the Gradle task blocks external hosts. A missing recording would have been
  refused before any model. Refusals: 0 in all four runs.
- A wrapper around `CandidateSource` recorded, for each clause, the retrieved sections with their
  origin (`SEARCH`, `GRAPH`, `TOPIC_MAP`), search position, vector rank and text rank.
- Fidelity check: the replay gives the same finding counts as the recorded run (13, 13, 11 and 13
  for syn-en-02, syn-en-01, syn-bn-02 and syn-bn-01) and the same six M-11 cases.
- The test reads its output path from a file in the session scratchpad; to run it again, change
  that path.

## Files

| File | What it is |
| --- | --- |
| `replay-syn-en-02.json`, `replay-syn-en-01-bn-02-bn-01.json` | Content-free replay output: clause labels and types, finding IDs, kinds, statuses, section keys, retrieval origin and ranks. No contract text. |
| `analyze.py` | Applies the pre-registered gate and recomputes the six M-11 cases. Output: `analysis.txt`. |
| `distribution.py` | Origin and rank of the 50 LLM-origin `VERIFIED` citations. Output: `distribution.txt`. |
| `sql/*.sql`, `sql/*.out` | Read-only queries on the corpus: section structure, embedding hubness, chapter position. |

## Pre-registered rule and gate

An LLM-origin citation stays `VERIFIED` only if its section is in the top 5 of the clause's direct
search (`SEARCH` origin, position 5 or better; the cut of M-15 hit@5, not fitted). A finding is
demoted when none of its citations is anchored and none comes from a rule. Gate: at least 4 of the
5 `VERIFIED` empty-key M-11 cases demoted, and at most 2 of the 36 `VERIFIED` `CONFLICT` findings
wrongly demoted. K was not changed after the first look.

## Result

See `analysis.txt` and `distribution.txt`. The gate failed on both criteria.
