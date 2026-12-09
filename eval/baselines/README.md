# Clause-type baseline (dev tooling)

**Synthetic and circular.** This folder holds dev-only Python tooling (ADR-0030). It is never part of
the service, never run by `./gradlew check` or CI, makes no network call and no model call, and no
number from it is quoted as product accuracy (evaluation.md §2.3, M-36).

## What it does

Trains a TF-IDF (character n-grams, `char_wb`, 2 to 5) plus logistic-regression classifier of
`ClauseType` on the `train` split of `eval/datasets/synthetic-clauses-v1/export/clauses.csv`, chooses
C on `dev`, draws a learning curve (10, 25, 50 and 100 % of the train **pairs**, 3 seeds), then reads
`test` once and reports accuracy, macro F1, a per-class report, a confusion matrix, one-vs-rest ROC
(per-class and macro AUC) with 95 % bootstrap intervals over **pairs**, and breakdowns by language and
by planted risk. The split is taken from the CSV (80/10/10 by pair), never re-drawn.

## Run

```bash
python3 -m venv .venv && .venv/bin/pip install -r requirements.txt   # once; needs a network for the install only
.venv/bin/python -m unittest discover -s tests -v                      # offline unit tests on fictional data
.venv/bin/python clause_type_baseline.py                               # offline; writes eval/reports/baselines/clause-type/
```

The run refuses to start if the CSV does not match `MANIFEST.sha256` or a `pair_id` occurs in more
than one split, and it blocks socket connections for the whole run.

## Outputs (`eval/reports/baselines/clause-type/`)

`report.json`, `report.md`, `per_class.csv`, `learning_curve.csv`, `confusion_matrix.csv`,
`learning_curve.png`, `roc_ovr.png`, `confusion_matrix.png`. Every file carries the banner and the
provenance (git SHA, dataset hash, split seed, library versions, seeds, counts). CSV files start with
`#` comment lines (read them with `comment="#"`); images carry the same text in their metadata.

## Reading the numbers

The labels come from the generation spec and the same model family wrote the clauses, so a high score
shows how consistently the generator wrote each type. It says little about real contracts. Bangla
and English clauses of a pair are near-translations. Do not compare with M-30 or M-33.
