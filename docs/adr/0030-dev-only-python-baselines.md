# ADR-0030: Dev-only Python tooling for evaluation baselines

| Field | Value |
| --- | --- |
| Status | Proposed |
| Date | 2026-12-09 |
| Deciders | Project owner (approved the scope on 2026-12-09), Claude (author) |
| Related | AGENTS.md R-02, R-03, R-07, R-12 and §9 item 1; `docs/spec/evaluation.md` §2.3 and M-36; ADR-0029 (dev-time tooling precedent) |

## Context

The synthetic clause dataset (ADR-0029) has 10,044 clause texts (5,022 translation pairs) over all
22 `ClauseType` values. A cheap local reference point for clause-type classification, a TF-IDF
character n-gram plus logistic-regression model, helps judge whether the LLM classifier adds value
and how separable the generated types are. The usual tools for it (scikit-learn, NumPy, pandas,
Matplotlib) are Python libraries; the repository is otherwise Java and TypeScript.

AGENTS.md §9 item 1 requires an ADR when a change adds a runtime dependency, container or external
service. These libraries are not runtime dependencies of the service, but the first Python
toolchain in the repository sets a precedent, so this ADR fixes its scope.

## Decision

1. **Location.** Python code lives only in `eval/baselines/`, with a pinned `requirements.txt`, a
   README and a virtual environment at `eval/baselines/.venv` (git-ignored). Generated outputs go to
   `eval/reports/baselines/`.
2. **Never runtime, never CI-blocking.** Nothing under `backend/` or `frontend/` imports, calls or
   packages it. `./gradlew check`, the frontend scripts and CI do not run it, and no gate depends on
   its output. If CI ever runs it, a new ADR is needed.
3. **No cloud and no network.** The scripts read only repository files, make no network call, read
   no API key and call no model. Libraries are installed once by the developer; the run itself is
   offline.
4. **Synthetic data only, flagged.** The only input is the `clauses` dataset (ADR-0029). Every
   output carries the banner "Synthetic and circular" and records the git SHA, the dataset manifest
   hash, split seed, library versions, random seeds and counts per split (R-07). R-02 is unaffected:
   no contract text from users exists in the experiment.
5. **No baseline number is quoted as product accuracy.** Figures from it do not appear in the
   README, the pitch, `/docs` or a submission form, and are not compared with M-30 or M-33. They may
   be cited in the dev log and in `eval/reports/baselines/` with counts, labelled dev tooling (R-12).
6. **Splits are taken, not made.** The experiment uses the `split` column of the dataset's CSV
   (80/10/10 by pair). The test split is read once.
7. **No new runtime dependency, container or service.** The module matrix (AGENTS.md §4) and the
   data-flow rules are unchanged.

## Consequences

- Contributors need Python 3.10 or newer to reproduce the baseline; the build does not.
- A second language adds review and formatting overhead; the README states the commands and the
  scripts are small and typed where practical.
- High baseline scores can be read as proof the task is easy. The banner, the README and
  `evaluation.md` §2.3 name the circularity to counter that.
- Library versions drift; the pinned file and the recorded versions make a rerun comparable.

## Alternatives

- **Write it in Java** (Smile or Tribuo). Rejected: new JVM dependencies in the build for a one-off
  experiment, and weaker plotting and reporting support.
- **A notebook outside the repository.** Rejected: unreproducible and unreviewed (R-07).
- **No baseline.** Rejected: the dataset's main risk is that it is too easy; a lexical baseline
  measures that directly.
- **README-only exception instead of an ADR.** Not chosen: the first Python toolchain is
  precedent-setting, and the boundary is cheaper to record now.

## Verification

- `grep -rn "baselines" backend frontend .github` finds no reference that runs or packages the
  tooling; `ArchitectureTest` is unchanged.
- The scripts contain no network imports; a test asserts that the runner refuses to start when a
  `pair_id` occurs in two splits, and that the outputs carry the banner and provenance fields.
- `docs/spec/evaluation.md` §2.3 and M-36 match this ADR.
- Before any release, an independent review (Prompt R) in a fresh session.
