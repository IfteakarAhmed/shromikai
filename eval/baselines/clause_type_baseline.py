"""Clause-type baseline: TF-IDF character n-grams plus logistic regression (ADR-0030, M-36).

Dev tooling only. It reads the synthetic clause dataset (ADR-0029), trains on the ``train`` split,
tunes one hyperparameter on ``dev`` and reads ``test`` exactly once. It makes no network call and no
model call. Its numbers measure how separable the generator's clause types are; they are not product
accuracy (the data is synthetic and the labels come from the generation spec: circular).

Usage (from eval/baselines, after ``pip install -r requirements.txt`` into .venv):
    .venv/bin/python clause_type_baseline.py
"""

from __future__ import annotations

import argparse
import csv
import datetime as dt
import hashlib
import json
import math
import platform
import re
import socket
import subprocess
import sys
import warnings
from collections import Counter, defaultdict
from dataclasses import dataclass, field
from pathlib import Path

import matplotlib

matplotlib.use("Agg")
import matplotlib.pyplot as plt  # noqa: E402
import numpy as np  # noqa: E402
import scipy  # noqa: E402
import sklearn  # noqa: E402
from scipy.stats import rankdata  # noqa: E402
from sklearn.feature_extraction.text import TfidfVectorizer  # noqa: E402
from sklearn.linear_model import LogisticRegression  # noqa: E402
from sklearn.metrics import confusion_matrix, precision_recall_fscore_support  # noqa: E402
from sklearn.pipeline import Pipeline  # noqa: E402

BANNER = "Synthetic and circular"
NOTE = (
    "Dev-tooling output (ADR-0030, evaluation.md M-36). The clauses were written by a model from a "
    "specification and the labels come from that specification, so a high score measures how "
    "consistently the generator wrote each type, not how well real contracts are classified. The "
    "English text is a translation of the Bangla clause from the same call. Not product accuracy; "
    "not legal advice (এটা আইনি পরামর্শ নয়)."
)
REPO = Path(__file__).resolve().parents[2]
DATASET = REPO / "eval/datasets/synthetic-clauses-v1"


class DatasetError(Exception):
    """The dataset breaks a rule the experiment relies on."""


class NetworkBlockedError(Exception):
    """A network call was attempted; this tool is offline by design."""


def block_network() -> None:
    """Make every socket connection raise, so the run cannot reach a network by accident."""

    class _Blocked(socket.socket):
        def connect(self, *args, **kwargs):
            raise NetworkBlockedError("network access is blocked (ADR-0030)")

        def connect_ex(self, *args, **kwargs):
            raise NetworkBlockedError("network access is blocked (ADR-0030)")

    socket.socket = _Blocked  # type: ignore[misc]


@dataclass(frozen=True)
class Config:
    c_grid: tuple = (1.0, 3.0, 10.0, 30.0)
    fractions: tuple = (0.1, 0.25, 0.5, 1.0)
    curve_seeds: tuple = (1, 2, 3)
    bootstrap: int = 2000
    bootstrap_seed: int = 42
    model_seed: int = 20261202
    ngram: tuple = (2, 5)
    min_df: int = 2
    max_iter: int = 300

    @staticmethod
    def fast() -> "Config":
        return Config(c_grid=(1.0, 10.0), bootstrap=30, min_df=1, max_iter=100)


@dataclass
class Dataset:
    rows: dict = field(default_factory=dict)  # split -> list of row dicts
    _test_reads: int = 0

    def train(self):
        return self.rows["train"]

    def dev(self):
        return self.rows["dev"]

    def test(self):
        """The test split. It can be read once; a second read is a bug in the experiment."""
        if self._test_reads:
            raise DatasetError("the test split was already read; it is touched once")
        self._test_reads += 1
        return self.rows["test"]

    def counts(self):
        out = {}
        for split, rows in self.rows.items():
            langs = Counter(r["language"] for r in rows)
            out[split] = {
                "clauses": len(rows),
                "pairs": len({r["pair_id"] for r in rows}),
                "byLanguage": dict(sorted(langs.items())),
                "byClassType": dict(sorted(Counter(r["clause_type"] for r in rows).items())),
            }
        return out


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for chunk in iter(lambda: f.read(1 << 20), b""):
            h.update(chunk)
    return h.hexdigest()


def load_dataset(csv_path: Path, manifest_path, manifest_key: str) -> Dataset:
    """Read clauses.csv; check the manifest hash and that no pair spans two splits."""
    csv_path = Path(csv_path)
    if manifest_path is not None:
        digest = sha256_file(csv_path)
        entry = None
        for line in Path(manifest_path).read_text(encoding="utf-8").splitlines():
            parts = line.split(None, 1)
            if len(parts) == 2 and parts[1].strip() == manifest_key:
                entry = parts[0]
        if entry is None:
            raise DatasetError(f"{manifest_key} is not listed in the manifest")
        if entry != digest:
            raise DatasetError(
                f"the CSV does not match the manifest ({manifest_key}: {digest} != {entry})"
            )
    with open(csv_path, encoding="utf-8-sig", newline="") as f:
        rows = list(csv.DictReader(f))
    split_of = {}
    for r in rows:
        previous = split_of.setdefault(r["pair_id"], r["split"])
        if previous != r["split"]:
            raise DatasetError(f"pair {r['pair_id']} occurs in both {previous} and {r['split']}")
    data = Dataset()
    for split in ("train", "dev", "test"):
        data.rows[split] = [r for r in rows if r["split"] == split]
        if not data.rows[split]:
            raise DatasetError(f"the {split} split is empty")
    return data


# ----------------------------------------------------------------------------------------------
# Model and metrics
# ----------------------------------------------------------------------------------------------


def make_model(c: float, cfg: Config) -> Pipeline:
    return Pipeline(
        [
            (
                "tfidf",
                TfidfVectorizer(
                    analyzer="char_wb",
                    ngram_range=cfg.ngram,
                    sublinear_tf=True,
                    min_df=cfg.min_df,
                    dtype=np.float32,
                ),
            ),
            ("lr", LogisticRegression(C=c, max_iter=cfg.max_iter, random_state=cfg.model_seed)),
        ]
    )


def texts(rows):
    return [r["text"] for r in rows]


def labels(rows):
    return np.array([r["clause_type"] for r in rows])


def fit(rows, c, cfg):
    with warnings.catch_warnings():
        warnings.simplefilter("ignore")  # lbfgs convergence notes; max_iter is in the report
        return make_model(c, cfg).fit(texts(rows), labels(rows))


def accuracy(y, pred):
    return float(np.mean(y == pred)) if len(y) else float("nan")


def macro_f1(y, pred):
    """Macro F1 over the classes present in ``y`` (a class absent from the truth has no F1)."""
    present = sorted(set(y))
    _, _, f1, _ = precision_recall_fscore_support(
        y, pred, labels=present, average=None, zero_division=0
    )
    return float(np.mean(f1))


def auc_binary(positive, score):
    """Area under the ROC curve by the rank (Mann-Whitney) method; NaN if a class is empty."""
    n_pos = int(positive.sum())
    n_neg = len(positive) - n_pos
    if n_pos == 0 or n_neg == 0:
        return float("nan")
    ranks = rankdata(score)
    return float((ranks[positive].sum() - n_pos * (n_pos + 1) / 2) / (n_pos * n_neg))


def per_class_auc(y, proba, classes):
    return np.array([auc_binary(y == c, proba[:, i]) for i, c in enumerate(classes)])


def macro_auc(y, proba, classes):
    values = per_class_auc(y, proba, classes)
    return float(np.nanmean(values)) if np.any(~np.isnan(values)) else float("nan")


def percentile_ci(values):
    arr = np.array([v for v in values if not math.isnan(v)])
    if len(arr) == 0:
        return [None, None]
    return [float(np.percentile(arr, 2.5)), float(np.percentile(arr, 97.5))]


def bootstrap_over_pairs(y, pred, proba, classes, pair_ids, cfg):
    """Percentile bootstrap resampling whole pairs (a pair's bn and en clauses stay together)."""
    rng = np.random.RandomState(cfg.bootstrap_seed)
    pairs = sorted(set(pair_ids))
    index = defaultdict(list)
    for i, p in enumerate(pair_ids):
        index[p].append(i)
    acc, f1s, aucs = [], [], []
    class_aucs = [[] for _ in classes]
    for _ in range(cfg.bootstrap):
        chosen = rng.choice(len(pairs), size=len(pairs), replace=True)
        idx = np.concatenate([index[pairs[k]] for k in chosen])
        yb, pb, sb = y[idx], pred[idx], proba[idx]
        acc.append(accuracy(yb, pb))
        f1s.append(macro_f1(yb, pb))
        per = per_class_auc(yb, sb, classes)
        aucs.append(float(np.nanmean(per)) if np.any(~np.isnan(per)) else float("nan"))
        for k, v in enumerate(per):
            class_aucs[k].append(float(v))
    return {
        "accuracy": percentile_ci(acc),
        "macroF1": percentile_ci(f1s),
        "macroAuc": percentile_ci(aucs),
        "perClassAuc": {c: percentile_ci(class_aucs[k]) for k, c in enumerate(classes)},
    }


# ----------------------------------------------------------------------------------------------
# Provenance
# ----------------------------------------------------------------------------------------------


def git(*args):
    try:
        out = subprocess.run(
            ["git", *args], cwd=REPO, capture_output=True, text=True, timeout=20, check=True
        )
        return out.stdout.strip()
    except Exception:  # noqa: BLE001 - provenance only
        return None


def provenance(csv_path, manifest_path, manifest_key, splits_path, data, cfg):
    seed = None
    if splits_path and Path(splits_path).exists():
        m = re.search(r"^seed:\s*(\d+)", Path(splits_path).read_text(encoding="utf-8"), re.M)
        seed = int(m.group(1)) if m else None
    status = git("status", "--porcelain", "--", ".", ":(exclude)eval/reports/baselines")
    return {
        "gitSha": git("rev-parse", "--short", "HEAD") or "unknown",
        "gitDirty": bool(status) if status is not None else None,
        "generatedAt": dt.datetime.now(dt.timezone.utc).isoformat(),
        "datasetCsv": str(manifest_key),
        "datasetCsvSha256": sha256_file(Path(csv_path)),
        "manifestChecked": manifest_path is not None,
        "splitSeed": seed,
        "splitRule": "split column of the CSV, by pair_id (splits.yaml)",
        "pythonVersion": platform.python_version(),
        "libraryVersions": {
            "scikit-learn": sklearn.__version__,
            "numpy": np.__version__,
            "scipy": scipy.__version__,
            "matplotlib": matplotlib.__version__,
        },
        "randomSeeds": {
            "learningCurveSubsampling": list(cfg.curve_seeds),
            "bootstrap": cfg.bootstrap_seed,
            "model": cfg.model_seed,
        },
        "config": {
            "vectorizer": f"TfidfVectorizer(analyzer=char_wb, ngram_range={list(cfg.ngram)}, "
            f"sublinear_tf=True, min_df={cfg.min_df})",
            "classifier": f"LogisticRegression(C chosen on dev from {list(cfg.c_grid)}, "
            f"max_iter={cfg.max_iter})",
            "bootstrapResamples": cfg.bootstrap,
        },
        "counts": data.counts(),
        "network": "blocked",
    }


# ----------------------------------------------------------------------------------------------
# The experiment
# ----------------------------------------------------------------------------------------------


def choose_c(train, dev, cfg):
    results, best = [], None
    y_dev = labels(dev)
    for c in cfg.c_grid:
        model = fit(train, c, cfg)
        row = {
            "C": c,
            "trainAccuracy": accuracy(labels(train), model.predict(texts(train))),
            "devAccuracy": accuracy(y_dev, model.predict(texts(dev))),
        }
        results.append(row)
        if best is None or row["devAccuracy"] > best[1]["devAccuracy"]:
            best = (model, row)
    return best[1]["C"], best[0], results


def learning_curve(train, dev, c, full_model, full_train_acc, cfg):
    pairs = sorted({r["pair_id"] for r in train})
    by_pair = defaultdict(list)
    for r in train:
        by_pair[r["pair_id"]].append(r)
    y_dev, x_dev = labels(dev), texts(dev)
    points = []
    for f in cfg.fractions:
        k = len(pairs) if f >= 1.0 else max(1, int(math.ceil(f * len(pairs))))
        seeds = []
        for s in cfg.curve_seeds:
            if f >= 1.0:
                subset = train
                model, tr_acc = full_model, full_train_acc
            else:
                rng = np.random.RandomState(s)
                chosen = [pairs[i] for i in rng.permutation(len(pairs))[:k]]
                subset = [r for p in chosen for r in by_pair[p]]
                model = fit(subset, c, cfg)
                tr_acc = accuracy(labels(subset), model.predict(texts(subset)))
            seeds.append(
                {
                    "seed": s,
                    "trainClauses": len(subset),
                    "trainAccuracy": tr_acc,
                    "devAccuracy": accuracy(y_dev, model.predict(x_dev)),
                }
            )
        tr = np.array([x["trainAccuracy"] for x in seeds])
        dv = np.array([x["devAccuracy"] for x in seeds])
        points.append(
            {
                "fraction": f,
                "trainPairs": k,
                "trainClauses": seeds[0]["trainClauses"],
                "seeds": seeds,
                "trainAccuracyMean": float(tr.mean()),
                "trainAccuracySd": float(tr.std(ddof=1)) if len(tr) > 1 else 0.0,
                "devAccuracyMean": float(dv.mean()),
                "devAccuracySd": float(dv.std(ddof=1)) if len(dv) > 1 else 0.0,
                "note": "all seeds use the same full training set" if f >= 1.0 else "",
            }
        )
    return points


def sanity_checks(train, dev, test, cfg, c):
    """Controls that guard against a result that is too good to be true (dev and test texts only).

    * exact-duplicate texts between train and dev or test (a leak would show here);
    * a shuffled-label control: the same model trained on randomly permuted train labels must score
      near chance on dev.
    """
    train_texts = {r["text"] for r in train}
    dup = {
        name: {"duplicates": sum(r["text"] in train_texts for r in rows), "total": len(rows)}
        for name, rows in (("dev", dev), ("test", test))
    }
    rng = np.random.RandomState(cfg.model_seed)
    perm = rng.permutation(len(train))
    shuffled = [dict(r, clause_type=train[j]["clause_type"]) for r, j in zip(train, perm)]
    model = fit(shuffled, c, cfg)
    y_dev = labels(dev)
    n_classes = len(set(labels(train)))
    return {
        "exactDuplicatesWithTrain": dup,
        "shuffledLabelDevAccuracy": {
            "value": accuracy(y_dev, model.predict(texts(dev))),
            "n": len(y_dev),
            "classes": n_classes,
            "chance": 1 / n_classes,
            "note": "train labels randomly permuted; should be near chance",
        },
    }


def subgroup(y, pred):
    n = len(y)
    correct = int(np.sum(y == pred))
    return {
        "n": n,
        "correct": correct,
        "accuracy": correct / n if n else None,
        "macroF1": macro_f1(y, pred) if n else None,
    }


def evaluate_test(model, test, train_labels, cfg):
    y = labels(test)
    x = texts(test)
    pair_ids = [r["pair_id"] for r in test]
    classes = list(model.named_steps["lr"].classes_)
    proba = model.predict_proba(x)
    pred = np.array(classes)[proba.argmax(axis=1)]
    ci = bootstrap_over_pairs(y, pred, proba, classes, pair_ids, cfg)
    prec, rec, f1, sup = precision_recall_fscore_support(
        y, pred, labels=classes, average=None, zero_division=0
    )
    aucs = per_class_auc(y, proba, classes)
    per_class = {
        c: {
            "precision": float(prec[i]),
            "recall": float(rec[i]),
            "f1": float(f1[i]),
            "support": int(sup[i]),
            "auc": None if math.isnan(aucs[i]) else float(aucs[i]),
            "aucCi95": ci["perClassAuc"][c],
        }
        for i, c in enumerate(classes)
    }
    cm = confusion_matrix(y, pred, labels=classes)
    confusions = sorted(
        (
            {"true": classes[i], "predicted": classes[j], "count": int(cm[i, j])}
            for i in range(len(classes))
            for j in range(len(classes))
            if i != j and cm[i, j] > 0
        ),
        key=lambda d: -d["count"],
    )[:10]
    majority = Counter(train_labels).most_common(1)[0][0]
    correct = int(np.sum(y == pred))
    langs = np.array([r["language"] for r in test])
    by_lang = {
        lang: subgroup(y[langs == lang], pred[langs == lang]) for lang in sorted(set(langs))
    }
    planted = np.array([r["has_planted_risk"] == "true" for r in test])
    by_risk = {
        "true": subgroup(y[planted], pred[planted]),
        "false": subgroup(y[~planted], pred[~planted]),
    }
    report = {
        "clauses": len(test),
        "pairs": len(set(pair_ids)),
        "accuracy": {
            "value": correct / len(y),
            "correct": correct,
            "n": len(y),
            "ci95": ci["accuracy"],
        },
        "macroF1": {"value": macro_f1(y, pred), "ci95": ci["macroF1"]},
        "macroAuc": {
            "value": macro_auc(y, proba, classes),
            "classesScored": int(np.sum(~np.isnan(aucs))),
            "ci95": ci["macroAuc"],
        },
        "majorityClassBaseline": {
            "class": majority,
            "accuracy": float(np.mean(y == majority)),
            "correct": int(np.sum(y == majority)),
            "n": len(y),
        },
        "ciMethod": f"percentile bootstrap over test pairs, {cfg.bootstrap} resamples, seed "
        f"{cfg.bootstrap_seed}; macro F1 and AUC average the classes present in each resample",
        "perClass": per_class,
        "byLanguage": by_lang,
        "byPlantedRisk": by_risk,
        "topConfusions": confusions,
    }
    arrays = {"y": y, "proba": proba, "classes": classes, "cm": cm}
    return report, arrays


# ----------------------------------------------------------------------------------------------
# Outputs
# ----------------------------------------------------------------------------------------------


def prov_line(prov):
    return (
        f"git {prov['gitSha']}{'+dirty' if prov['gitDirty'] else ''} | dataset sha256 "
        f"{prov['datasetCsvSha256'][:12]} | split seed {prov['splitSeed']} | "
        f"sklearn {prov['libraryVersions']['scikit-learn']} | {prov['generatedAt'][:10]}"
    )


def csv_header(prov):
    return [f"# {BANNER}", f"# provenance (gitSha etc.): {prov_line(prov)}", f"# {NOTE}"]


def write_csv(path, prov, fieldnames, rows):
    with open(path, "w", encoding="utf-8", newline="") as f:
        for line in csv_header(prov):
            f.write(line + "\n")
        w = csv.DictWriter(f, fieldnames=fieldnames)
        w.writeheader()
        w.writerows(rows)


def finish_figure(fig, path, title, prov):
    fig.suptitle(f"{title}\n{BANNER}", fontsize=10)
    fig.text(0.01, 0.005, prov_line(prov), fontsize=6, ha="left", va="bottom")
    fig.savefig(
        path,
        dpi=130,
        metadata={"Title": f"{title} ({BANNER})", "Description": f"{BANNER}. {prov_line(prov)}"},
    )
    plt.close(fig)


def plot_learning_curve(points, path, prov):
    fig, ax = plt.subplots(figsize=(7, 5))
    x = [p["trainClauses"] for p in points]
    for key, label in (("train", "train accuracy"), ("dev", "dev accuracy")):
        m = np.array([p[f"{key}AccuracyMean"] for p in points])
        s = np.array([p[f"{key}AccuracySd"] for p in points])
        ax.plot(x, m, marker="o", label=label)
        ax.fill_between(x, m - s, m + s, alpha=0.2)
    ax.set_xscale("log")
    ax.set_xlabel("training clauses (10, 25, 50, 100 % of train pairs; mean ± sd over 3 seeds)")
    ax.set_ylabel("accuracy")
    ax.set_ylim(0, 1.02)
    ax.grid(alpha=0.3)
    ax.legend(loc="lower right")
    fig.tight_layout(rect=(0, 0.03, 1, 0.92))
    finish_figure(fig, path, "Clause-type baseline: learning curve", prov)


def plot_roc(arrays, report, path, prov):
    y, proba, classes = arrays["y"], arrays["proba"], arrays["classes"]
    grid = np.linspace(0, 1, 201)
    fig, ax = plt.subplots(figsize=(7.5, 6.5))
    tprs = []
    for i, c in enumerate(classes):
        pos = y == c
        if pos.sum() == 0 or pos.sum() == len(pos):
            continue
        order = np.argsort(-proba[:, i], kind="mergesort")
        t = pos[order]
        tpr = np.concatenate([[0], np.cumsum(t) / t.sum()])
        fpr = np.concatenate([[0], np.cumsum(~t) / (~t).sum()])
        ax.plot(fpr, tpr, color="#7a8aa0", alpha=0.35, linewidth=0.8)
        tprs.append(np.interp(grid, fpr, tpr))
    ax.plot(
        grid,
        np.mean(tprs, axis=0),
        color="#d1495b",
        linewidth=2.2,
        label=f"macro mean of {len(tprs)} one-vs-rest curves "
        f"(macro AUC {report['macroAuc']['value']:.3f})",
    )
    ax.plot([0, 1], [0, 1], "k--", linewidth=0.8, label="chance")
    ax.set_xlabel("false-positive rate")
    ax.set_ylabel("true-positive rate")
    ax.grid(alpha=0.3)
    ax.legend(loc="lower right", fontsize=8)
    fig.tight_layout(rect=(0, 0.03, 1, 0.92))
    finish_figure(fig, path, "Clause-type baseline: one-vs-rest ROC on the test split", prov)


def plot_confusion(arrays, path, prov):
    cm, classes = arrays["cm"], arrays["classes"]
    norm = cm / np.maximum(cm.sum(axis=1, keepdims=True), 1)
    fig, ax = plt.subplots(figsize=(11, 9.5))
    im = ax.imshow(norm, cmap="Blues", vmin=0, vmax=1)
    ax.set_xticks(range(len(classes)))
    ax.set_yticks(range(len(classes)))
    ax.set_xticklabels(classes, rotation=90, fontsize=6)
    ax.set_yticklabels(classes, fontsize=6)
    for i in range(len(classes)):
        for j in range(len(classes)):
            if cm[i, j]:
                ax.text(
                    j,
                    i,
                    str(cm[i, j]),
                    ha="center",
                    va="center",
                    fontsize=5,
                    color="white" if norm[i, j] > 0.5 else "black",
                )
    ax.set_xlabel("predicted")
    ax.set_ylabel("true (colour: share of the true class; numbers: clause counts)")
    fig.colorbar(im, ax=ax, fraction=0.03)
    fig.tight_layout(rect=(0, 0.03, 1, 0.94))
    finish_figure(fig, path, "Clause-type baseline: confusion matrix on the test split", prov)


def fmt(v, digits=3):
    return "n/a" if v is None else f"{v:.{digits}f}"


def ci_text(ci):
    return "n/a" if ci[0] is None else f"{ci[0]:.3f} to {ci[1]:.3f}"


def markdown(report):
    prov, t = report["provenance"], report["test"]
    c = prov["counts"]
    md = ["# Clause-type baseline (M-36)\n", f"**{BANNER}.** {NOTE}\n", "## Provenance\n"]
    md.append(
        f"- Run: {prov['generatedAt']} at git {prov['gitSha']}"
        f"{' (working tree had uncommitted changes)' if prov['gitDirty'] else ''}"
    )
    md.append(
        f"- Dataset: `{prov['datasetCsv']}`, sha256 `{prov['datasetCsvSha256']}`; manifest checked: "
        f"{prov['manifestChecked']}; split seed {prov['splitSeed']}; {prov['splitRule']}"
    )
    md.append(
        f"- Python {prov['pythonVersion']}; "
        + ", ".join(f"{k} {v}" for k, v in prov["libraryVersions"].items())
    )
    md.append(f"- Model: {prov['config']['vectorizer']}; {prov['config']['classifier']}")
    md.append(
        f"- Seeds: {json.dumps(prov['randomSeeds'])}; network: {prov['network']} "
        "(no cloud call, no model call)"
    )
    md.append("\n| Split | Clauses | Pairs | bn | en |\n| --- | ---: | ---: | ---: | ---: |")
    for s in ("train", "dev", "test"):
        md.append(
            f"| {s} | {c[s]['clauses']} | {c[s]['pairs']} | {c[s]['byLanguage'].get('bn', 0)} | "
            f"{c[s]['byLanguage'].get('en', 0)} |"
        )
    md.append("\n## Hyperparameter (dev only)\n")
    md.append("| C | train accuracy | dev accuracy |\n| ---: | ---: | ---: |")
    for r in report["cSelection"]["results"]:
        mark = " (chosen)" if r["C"] == report["cSelection"]["chosen"] else ""
        md.append(f"| {r['C']}{mark} | {fmt(r['trainAccuracy'])} | {fmt(r['devAccuracy'])} |")
    md.append("\n## Learning curve\n")
    md.append(
        "Training on a share of the train **pairs**; mean ± sd over 3 subsampling seeds (the 100 % "
        "row uses the same data every time). C was chosen on dev, so dev accuracy is slightly "
        "optimistic. Figure: `learning_curve.png`.\n"
    )
    md.append(
        "| Train pairs (share) | Train clauses | Train accuracy | Dev accuracy "
        f"(of {c['dev']['clauses']} clauses) |\n| --- | ---: | ---: | ---: |"
    )
    for p in report["learningCurve"]:
        md.append(
            f"| {p['trainPairs']} ({p['fraction']:.0%}) | {p['trainClauses']} | "
            f"{p['trainAccuracyMean']:.3f} ± {p['trainAccuracySd']:.3f} | "
            f"{p['devAccuracyMean']:.3f} ± {p['devAccuracySd']:.3f} |"
        )
    md.append("\n## Test split (read once)\n")
    a = t["accuracy"]
    md.append(
        f"- Accuracy: {a['value']:.3f} ({a['correct']} of {a['n']}); "
        f"95 % interval {ci_text(a['ci95'])}"
    )
    md.append(f"- Macro F1: {t['macroF1']['value']:.3f}; 95 % interval {ci_text(t['macroF1']['ci95'])}")
    md.append(
        f"- Macro one-vs-rest AUC: {t['macroAuc']['value']:.3f} over "
        f"{t['macroAuc']['classesScored']} classes; 95 % interval {ci_text(t['macroAuc']['ci95'])}"
    )
    mb = t["majorityClassBaseline"]
    md.append(
        f"- Majority-class reference: {mb['accuracy']:.3f} ({mb['correct']} of {mb['n']}), "
        f"class {mb['class']}"
    )
    md.append(f"- Intervals: {t['ciMethod']}. Test set: {t['clauses']} clauses in {t['pairs']} pairs.")
    sc = report["sanity"]
    sd = sc["shuffledLabelDevAccuracy"]
    md.append(
        f"- Controls: exact duplicates of a train text: dev {sc['exactDuplicatesWithTrain']['dev']['duplicates']} "
        f"of {sc['exactDuplicatesWithTrain']['dev']['total']}, test "
        f"{sc['exactDuplicatesWithTrain']['test']['duplicates']} of "
        f"{sc['exactDuplicatesWithTrain']['test']['total']}; train labels shuffled, dev accuracy "
        f"{sd['value']:.3f} (chance {sd['chance']:.3f}, {sd['classes']} classes, {sd['n']} clauses)"
    )
    if a["correct"] == a["n"]:
        md.append(
            "- **Ceiling.** Every test clause is classified correctly, so the intervals collapse to "
            "1.000 to 1.000 and the ROC curves are at the corner: the test split cannot rank "
            "methods. With the controls above (no duplicate texts, chance-level shuffled control), "
            "this reads as the generator writing each type with distinctive wording, which is the "
            "circularity this report is flagged for."
        )
    md.append("\n### Per class\n")
    md.append(
        "| Class | Precision | Recall | F1 | Support | AUC | AUC 95 % interval |\n"
        "| --- | ---: | ---: | ---: | ---: | ---: | --- |"
    )
    for name, r in t["perClass"].items():
        md.append(
            f"| {name} | {r['precision']:.3f} | {r['recall']:.3f} | {r['f1']:.3f} | {r['support']} | "
            f"{fmt(r['auc'])} | {ci_text(r['aucCi95'])} |"
        )
    md.append("\n### By language and by planted risk\n")
    md.append("| Group | Clauses | Correct | Accuracy | Macro F1 |\n| --- | ---: | ---: | ---: | ---: |")
    for lang, g in t["byLanguage"].items():
        md.append(
            f"| language {lang} | {g['n']} | {g['correct']} | {fmt(g['accuracy'])} | {fmt(g['macroF1'])} |"
        )
    for risk, g in t["byPlantedRisk"].items():
        md.append(
            f"| planted risk {risk} | {g['n']} | {g['correct']} | {fmt(g['accuracy'])} | "
            f"{fmt(g['macroF1'])} |"
        )
    md.append("\n### Most frequent confusions\n")
    md.append("| True | Predicted | Clauses |\n| --- | --- | ---: |")
    for d in t["topConfusions"]:
        md.append(f"| {d['true']} | {d['predicted']} | {d['count']} |")
    if not t["topConfusions"]:
        md.append("| none | | |")
    md.append(
        "\nFigures: `roc_ovr.png`, `confusion_matrix.png` (counts in `confusion_matrix.csv`).\n"
    )
    md.append("## Limitations\n")
    md.append("- Circular: labels come from the generation spec and the same model wrote the text.")
    md.append(
        "- Bangla and English clauses of one pair are near-translations; pair-level splits and a "
        "pair-level bootstrap keep them together, but they are not independent evidence."
    )
    md.append("- Not comparable with M-30 or M-33 (different data) and not product accuracy.")
    md.append(f"\n{BANNER}.\n")
    return "\n".join(md)


def run(csv_path, manifest_path, manifest_key, splits_path, out_dir, cfg=Config()):
    block_network()
    out = Path(out_dir)
    out.mkdir(parents=True, exist_ok=True)
    data = load_dataset(csv_path, manifest_path, manifest_key)
    prov = provenance(csv_path, manifest_path, manifest_key, splits_path, data, cfg)
    train, dev = data.train(), data.dev()

    chosen_c, full_model, c_results = choose_c(train, dev, cfg)
    full_train_acc = next(r["trainAccuracy"] for r in c_results if r["C"] == chosen_c)
    curve = learning_curve(train, dev, chosen_c, full_model, full_train_acc, cfg)

    test = data.test()  # the one and only read of the test split
    test_report, arrays = evaluate_test(full_model, test, labels(train), cfg)
    sanity = sanity_checks(train, dev, test, cfg, chosen_c)

    report = {
        "banner": BANNER,
        "note": NOTE,
        "provenance": prov,
        "cSelection": {"chosen": chosen_c, "results": c_results, "selectedOn": "dev accuracy"},
        "learningCurve": curve,
        "test": test_report,
        "sanity": sanity,
    }
    (out / "report.json").write_text(
        json.dumps(report, indent=2, ensure_ascii=False) + "\n", encoding="utf-8"
    )
    (out / "report.md").write_text(markdown(report), encoding="utf-8")

    classes = arrays["classes"]
    write_csv(
        out / "per_class.csv",
        prov,
        ["class", "precision", "recall", "f1", "support", "auc", "auc_ci95_low", "auc_ci95_high"],
        [
            {
                "class": k,
                "precision": v["precision"],
                "recall": v["recall"],
                "f1": v["f1"],
                "support": v["support"],
                "auc": v["auc"],
                "auc_ci95_low": v["aucCi95"][0],
                "auc_ci95_high": v["aucCi95"][1],
            }
            for k, v in test_report["perClass"].items()
        ],
    )
    write_csv(
        out / "learning_curve.csv",
        prov,
        [
            "fraction",
            "train_pairs",
            "train_clauses",
            "train_accuracy_mean",
            "train_accuracy_sd",
            "dev_accuracy_mean",
            "dev_accuracy_sd",
            "dev_clauses",
        ],
        [
            {
                "fraction": p["fraction"],
                "train_pairs": p["trainPairs"],
                "train_clauses": p["trainClauses"],
                "train_accuracy_mean": p["trainAccuracyMean"],
                "train_accuracy_sd": p["trainAccuracySd"],
                "dev_accuracy_mean": p["devAccuracyMean"],
                "dev_accuracy_sd": p["devAccuracySd"],
                "dev_clauses": prov["counts"]["dev"]["clauses"],
            }
            for p in curve
        ],
    )
    write_csv(
        out / "confusion_matrix.csv",
        prov,
        ["true"] + list(classes),
        [
            dict({"true": c}, **{p: int(arrays["cm"][i, j]) for j, p in enumerate(classes)})
            for i, c in enumerate(classes)
        ],
    )
    plot_learning_curve(curve, out / "learning_curve.png", prov)
    plot_roc(arrays, test_report, out / "roc_ovr.png", prov)
    plot_confusion(arrays, out / "confusion_matrix.png", prov)
    return report


def main(argv=None):
    ap = argparse.ArgumentParser(description=__doc__.split("\n")[0])
    ap.add_argument("--csv", type=Path, default=DATASET / "export/clauses.csv")
    ap.add_argument("--manifest", type=Path, default=DATASET / "MANIFEST.sha256")
    ap.add_argument("--splits", type=Path, default=DATASET / "splits.yaml")
    ap.add_argument("--out", type=Path, default=REPO / "eval/reports/baselines/clause-type")
    args = ap.parse_args(argv)
    report = run(args.csv, args.manifest, "export/clauses.csv", args.splits, args.out)
    t = report["test"]
    print(
        f"{BANNER}. test accuracy {t['accuracy']['correct']} of {t['accuracy']['n']}; "
        f"macro F1 {t['macroF1']['value']:.3f}; macro AUC {t['macroAuc']['value']:.3f}; "
        f"wrote {args.out}"
    )
    return 0


if __name__ == "__main__":
    sys.exit(main())
