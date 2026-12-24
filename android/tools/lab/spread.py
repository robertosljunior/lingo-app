"""Puts the marks of the app where the experts put theirs.

usage: python spread.py <calibration.json> <results dirs of the learners...>

The networks of calibrate.py know who speaks better than whom, but they are shy: a native speaker got
86 and nobody ever got 100. This matches ranks: the best tenth of the learners gets what the experts
gave to their best tenth, and so on. The order, and so the correlation with the experts, stays.
The results must come from an app without a spread (the bench writes them; see habits.py), and from learners who are not
in the exam: until December 2026 they were the same people, and that the marks looked alike proved nothing.
"""
from __future__ import annotations

import json
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from habits import DIMENSIONS, results  # noqa: E402

BINS = 8


def curve(ours, experts):
    # The experts only gave whole numbers: an 8 stands for anything from 7.5 to 8.5.
    rng = np.random.default_rng(1)
    a, b = np.sort(ours) / 10, np.sort(np.clip(experts / 10 + rng.uniform(-.5, .5, len(experts)), 0, 10))
    pts = [[0.0, 0.0]]
    for x, y in zip(np.array_split(a, BINS), np.array_split(b, BINS)):
        # Never down, and never standing still: a better reading has to show.
        pts.append([max(float(x.mean()), pts[-1][0] + .05), max(float(y.mean()), pts[-1][1] + .05)])
    # Better than nearly every learner is as good as it gets.
    pts.append([max(float(np.percentile(a, 99)), pts[-1][0] + .1), 10.0])
    return [[round(x, 3), round(min(y, 10.0), 3)] for x, y in pts]


def main():
    path, folders = sys.argv[1], sys.argv[2:]
    pairs = {k: [] for k in DIMENSIONS}
    for item, row in results(folders):
        if item["kind"] == "learner" and not row.get("why"):
            for k in DIMENSIONS:
                pairs[k].append((row[k], 10 * item["marks"][k]))
    cal = json.load(open(path))
    assert "spread" not in cal, "the results were already spread"
    cal["spread"] = {k: curve(*np.asarray(v, float).T) for k, v in pairs.items()}
    json.dump(cal, open(path, "w"), separators=(",", ":"))
    for k, v in cal["spread"].items():
        print(k, len(pairs[k]), v)


if __name__ == "__main__":
    main()
