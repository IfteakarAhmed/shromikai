"""Tests for the clause-type baseline (ADR-0030, evaluation.md M-36).

They run on a tiny fictional dataset built in a temporary folder; no repository data and no network.
Run from eval/baselines:  .venv/bin/python -m unittest discover -s tests -v
"""

import csv
import hashlib
import json
import os
import socket
import sys
import tempfile
import unittest
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent.parent))

import clause_type_baseline as ctb  # noqa: E402

TYPES = {
    "WAGES": ["salary", "monthly", "pay", "amount"],
    "LEAVE": ["holiday", "absence", "days", "annual"],
    "PROBATION": ["trial", "probation", "months", "confirm"],
}
FIELDS = ["clause_id", "pair_id", "language", "split", "clause_type", "text", "has_planted_risk"]


def make_rows(straddle=False):
    rows = []
    for p in range(20):
        split = "train" if p < 16 else ("dev" if p < 18 else "test")
        for t, words in TYPES.items():
            for lang in ("bn", "en"):
                text = " ".join(words[(p + i) % 4] for i in range(6)) + f" xx{p}{lang}"
                rows.append(
                    {
                        "clause_id": f"p{p}-{lang}-{t}",
                        "pair_id": f"p{p}",
                        "language": lang,
                        "split": split,
                        "clause_type": t,
                        "text": text,
                        "has_planted_risk": "true" if p % 2 == 0 else "false",
                    }
                )
    if straddle:
        rows[0]["split"] = "test"  # pair p0 now appears in train and test
    return rows


def write_csv(path, rows):
    with open(path, "w", encoding="utf-8-sig", newline="") as f:
        w = csv.DictWriter(f, fieldnames=FIELDS)
        w.writeheader()
        w.writerows(rows)


class BaselineTest(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        self.dir = Path(self.tmp.name)
        self.csv = self.dir / "clauses.csv"
        write_csv(self.csv, make_rows())
        self.manifest = self.dir / "MANIFEST.sha256"
        digest = hashlib.sha256(self.csv.read_bytes()).hexdigest()
        self.manifest.write_text(f"{digest}  export/clauses.csv\n", encoding="utf-8")
        self.splits = self.dir / "splits.yaml"
        self.splits.write_text("seed: 123\n", encoding="utf-8")

    def tearDown(self):
        self.tmp.cleanup()

    def test_should_refuse_a_pair_that_occurs_in_two_splits(self):
        write_csv(self.csv, make_rows(straddle=True))
        with self.assertRaises(ctb.DatasetError) as err:
            ctb.load_dataset(self.csv, None, "export/clauses.csv")
        self.assertIn("p0", str(err.exception))

    def test_should_refuse_a_csv_whose_hash_is_not_in_the_manifest(self):
        with open(self.csv, "a", encoding="utf-8") as f:
            f.write("extra\n")
        with self.assertRaises(ctb.DatasetError) as err:
            ctb.load_dataset(self.csv, self.manifest, "export/clauses.csv")
        self.assertIn("manifest", str(err.exception).lower())

    def test_should_read_the_test_split_only_once(self):
        data = ctb.load_dataset(self.csv, self.manifest, "export/clauses.csv")
        data.test()
        with self.assertRaises(ctb.DatasetError):
            data.test()

    def test_should_block_network_access(self):
        ctb.block_network()
        sock = socket.socket(socket.AF_INET, socket.SOCK_STREAM)
        self.addCleanup(sock.close)
        with self.assertRaises(ctb.NetworkBlockedError):
            sock.connect(("127.0.0.1", 9))

    def test_should_write_every_output_with_the_banner_and_provenance(self):
        out = self.dir / "out"
        ctb.run(self.csv, self.manifest, "export/clauses.csv", self.splits, out, ctb.Config.fast())
        names = {p.name for p in out.iterdir()}
        self.assertEqual(
            names,
            {
                "report.json",
                "report.md",
                "per_class.csv",
                "learning_curve.csv",
                "learning_curve.png",
                "roc_ovr.png",
                "confusion_matrix.png",
                "confusion_matrix.csv",
            },
        )
        report = json.loads((out / "report.json").read_text(encoding="utf-8"))
        self.assertEqual(report["banner"], ctb.BANNER)
        prov = report["provenance"]
        for key in (
            "gitSha",
            "datasetCsvSha256",
            "manifestChecked",
            "splitSeed",
            "pythonVersion",
            "libraryVersions",
            "randomSeeds",
            "counts",
            "generatedAt",
            "network",
        ):
            self.assertIn(key, prov)
        self.assertEqual(prov["counts"]["test"]["pairs"], 2)
        self.assertEqual(prov["counts"]["test"]["clauses"], 12)
        self.assertEqual(prov["network"], "blocked")
        self.assertIn(ctb.BANNER, (out / "report.md").read_text(encoding="utf-8"))
        for csv_name in ("per_class.csv", "learning_curve.csv", "confusion_matrix.csv"):
            head = (out / csv_name).read_text(encoding="utf-8").splitlines()[:3]
            self.assertTrue(head[0].startswith("# " + ctb.BANNER), csv_name)
            self.assertTrue(any("gitSha" in h for h in head), csv_name)
        for png in ("learning_curve.png", "roc_ovr.png", "confusion_matrix.png"):
            self.assertTrue((out / png).read_bytes().startswith(b"\x89PNG"))

    def test_should_report_learning_curve_sizes_with_counts(self):
        out = self.dir / "out2"
        ctb.run(self.csv, self.manifest, "export/clauses.csv", self.splits, out, ctb.Config.fast())
        report = json.loads((out / "report.json").read_text(encoding="utf-8"))
        sizes = [p["fraction"] for p in report["learningCurve"]]
        self.assertEqual(sizes, [0.1, 0.25, 0.5, 1.0])
        for point in report["learningCurve"]:
            self.assertEqual(len(point["seeds"]), 3)
            self.assertGreater(point["trainClauses"], 0)
            self.assertGreater(point["trainPairs"], 0)
        self.assertEqual(report["learningCurve"][-1]["trainPairs"], 16)
        self.assertEqual(report["test"]["clauses"], 12)
        self.assertIn("macroAuc", report["test"])
        sanity = report["sanity"]
        self.assertEqual(sanity["exactDuplicatesWithTrain"]["dev"]["total"], 12)
        self.assertEqual(sanity["exactDuplicatesWithTrain"]["test"]["total"], 12)
        self.assertEqual(sanity["exactDuplicatesWithTrain"]["test"]["duplicates"], 0)
        self.assertLess(sanity["shuffledLabelDevAccuracy"]["value"], 0.8)
        self.assertEqual(sanity["shuffledLabelDevAccuracy"]["classes"], 3)
        self.assertIn("ci95", report["test"]["accuracy"])
        self.assertEqual({"bn", "en"}, set(report["test"]["byLanguage"]))
        self.assertEqual({"true", "false"}, set(report["test"]["byPlantedRisk"]))


if __name__ == "__main__":
    unittest.main()
