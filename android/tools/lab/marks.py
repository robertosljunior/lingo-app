"""Do the marks of whole sentences still agree with the teachers after a change, and whom did it change? (P1-05)

usage: python marks.py <out.json> <name>...        with <name>/before/{list,heard}.jsonl and <name>/after/{list,heard}.jsonl

The same recordings, judged by the app before and after. Only people who may teach are looked at while something is still being decided; the exam is
android-lab-judge.yml. Two questions: do the marks follow five teachers as well as before (correlation, with its interval by people), and what became of
natives, whose pauses were blamed on their pronunciation?
"""
from __future__ import annotations

import collections
import json
import os
import sys

import numpy as np

MARKS = ("overall", "pronunciation", "fluency", "melody")


def rows(path):
    with open(path, encoding="utf8") as f:
        return [json.loads(l) for l in f if l.strip()]


def verdicts(row):
    """What is said about each word and sound, without any mark."""
    return [(w["w"], w["said"], [s.split()[2:] for s in w["sounds"]], w.get("added")) for w in row.get("words", [])] or row.get("why")


def follow(a, b, who, rng, draws=1000):
    """Correlation, drawn by people."""
    people, back = np.unique(who, return_inverse=True)
    at = [np.flatnonzero(back == k) for k in range(len(people))]
    drawn = []
    for _ in range(draws):
        i = np.concatenate([at[k] for k in rng.integers(0, len(people), len(people))])
        drawn.append([np.corrcoef(x[i], b[i])[0, 1] for x in a])
    d = np.array(drawn)
    return [round(float(np.corrcoef(x, b)[0, 1]), 3) for x in a], [round(float(v), 3) for v in np.quantile(d[:, 1] - d[:, 0], (.025, .975))]


def main(out, names):
    rng = np.random.default_rng(5)
    by, other, example, blamed = collections.defaultdict(list), collections.Counter(), [], [collections.Counter(), collections.Counter()]
    choice = collections.defaultdict(list)
    for n in names:
        old, new = ({r["id"]: r for r in rows(os.path.join(n, x, "heard.jsonl"))} for x in ("before", "after"))
        for i in rows(os.path.join(n, "after", "list.jsonl")):
            a, b = old[i["id"]], new[i["id"]]
            group = "natives" if i["kind"] == "native" else "children" if i["child"] else "adults"
            other[group, "sentences"] += 1
            if verdicts(a) != verdicts(b):
                other[group, "other verdicts"] += 1
                example.append((group, i["text"], [(x, y) for x, y in zip(verdicts(a), verdicts(b)) if x != y][:3] if isinstance(verdicts(a), list) and isinstance(verdicts(b), list) else (verdicts(a), verdicts(b))))
            if a.get("why") or b.get("why"):
                continue
            # Whatever a native is blamed for is a way of saying it that nobody had thought of.
            if group == "natives":
                for x, count in zip((a, b), blamed):
                    for w in x["words"]:
                        for k, t in enumerate(w["sounds"]):
                            p, _, v, heard = t.split()
                            if not v.startswith("GOOD"):
                                count[w["w"].lower(), k, p, v, heard] += 1
            by[group].append((str(i.get("who")), [a[k] for k in MARKS], [b[k] for k in MARKS], [10 * i["marks"][k] for k in MARKS] if i.get("marks") else None))
            if b.get("forgiven"):
                choice[group].append((str(i.get("who")), {**b["forgiven"], "ideas and searches": b["pronunciation"]}, 10 * i["marks"]["pronunciation"] if i.get("marks") else None))
    R = {"verdicts": {f"{g}, {k}": v for (g, k), v in sorted(other.items())}, "marks": {}}
    print(R["verdicts"])
    for g, some in by.items():
        who, a, b = np.array([s[0] for s in some]), np.array([s[1] for s in some], float), np.array([s[2] for s in some], float)
        for k, m in enumerate(MARKS):
            moved = np.abs(a[:, k] - b[:, k]) >= 1
            r = {"sentences": len(some), "moved": int(moved.sum()), "mean before and after": [round(float(x[:, k].mean()), 1) for x in (a, b)], "of those that moved": [round(float(x[moved, k].mean()), 1) for x in (a, b)] if moved.any() else None,
                 "lower by 3 or more": int((b[:, k] <= a[:, k] - 3).sum()), "higher by 3 or more": int((b[:, k] >= a[:, k] + 3).sum())}
            if some[0][3]:
                t = np.array([s[3][k] for s in some])
                r["follows the teachers"], r["difference, 95%"] = follow([a[:, k], b[:, k]], t, who, rng)
                if moved.sum() >= 30:
                    r["those that moved: teachers"], r["those that moved: difference, 95%"] = follow([a[moved, k], b[moved, k]], t[moved], who[moved], rng)
            R["marks"][f"{g}, {m}"] = r
            print(f"{g:9s} {m:14s} " + ", ".join(f"{x}: {y}" for x, y in r.items()))
    # Which silences should cost nothing in the mark of the sounds: none, those between ideas, a single search as well, or all.
    for g, some in choice.items():
        who = np.array([w for w, _, _ in some])
        marks = {k: np.array([m[k] for _, m, _ in some], float) for k in ("none", "ideas", "ideas and searches", "all")}
        r = {k: {"mean": round(float(v.mean()), 1), "lower than without any pause, by 3 or more": int((v <= marks["all"] - 3).sum())} for k, v in marks.items()}
        if some[0][2] is not None:
            t = np.array([x for _, _, x in some], float)
            for k in ("ideas", "ideas and searches", "all"):
                both, r[k]["difference to none, 95%"] = follow([marks["none"], marks[k]], t, who, rng)
                r["none"]["follows the teachers"], r[k]["follows the teachers"] = both
        R.setdefault("forgiven", {})[g] = r
        print(f"forgiven, {g}, {len(some)} sentences: " + "; ".join(f"{k}: {v}" for k, v in r.items()))
    print("\nsounds that natives are blamed for:", [sum(c.values()) for c in blamed], "before and after")
    for k, n in blamed[1].most_common(70):
        print("  ", n, *k)
    R["natives blamed for"] = [[*k, blamed[0][k], blamed[1][k]] for k in sorted({*blamed[0], *blamed[1]}, key=lambda k: -blamed[1][k])]
    print("\nother verdicts, for example:")
    for e in example[:60]:
        print("  ", *e)
    R["examples"] = [str(e) for e in example[:200]]
    with open(out, "w", encoding="utf8") as f:
        json.dump(R, f, indent=1, ensure_ascii=False)


if __name__ == "__main__":
    main(sys.argv[1], sys.argv[2:])
