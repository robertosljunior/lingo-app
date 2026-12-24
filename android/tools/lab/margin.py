"""How much speech a fair mark needs.

A call is imitated with a few sentences of one learner of speechocean762 (test speakers, whom the
scorer never met). The mark the app would give those sentences is compared with what five teachers
gave the *other* sentences of the same person. The error that nine calls in ten stay under is the
margin shown next to the mark, and it decides from how many words on there is a mark at all.

usage: python margin.py <speechocean762 dir> <out json> <folder with heard.jsonl and list.jsonl> ...
       (folders in the order of their shard, as written by android-lab-hearing.yml)
"""
import json
import os
import sys

import numpy as np

WORDS = [4, 6, 8, 10, 12, 15, 18, 20, 25, 30, 40, 50, 60, 80]
DIMENSIONS = ["overall", "pronunciation", "fluency", "melody"]
TRIES = 200


def read(root, folders):
    age = {k: float(v) for k, v in (l.split() for l in open(os.path.join(root, "test", "spk2age")))}
    spk = dict(l.split() for l in open(os.path.join(root, "test", "utt2spk")))
    scp = [l.split()[0] for l in open(os.path.join(root, "test", "wav.scp")).read().splitlines()]
    people = {}
    for shard, d in enumerate(folders):
        mine = scp[shard::len(folders)]
        items = [json.loads(l) for l in open(os.path.join(d, "list.jsonl"), encoding="utf8")]
        heard = {r["id"]: r for r in map(json.loads, open(os.path.join(d, "heard.jsonl"), encoding="utf8"))}
        assert len(items) == len(mine), (d, len(items), len(mine))
        for u, it in zip(mine, items):
            h = heard[it["id"]]
            if h.get("overall") is None:
                continue
            p = people.setdefault(spk[u], {"child": age[spk[u]] <= 15, "rows": []})
            p["rows"].append((len(h["words"]), [h[k] for k in DIMENSIONS], [it["marks"][k] * 10 for k in DIMENSIONS]))
    return people


def main():
    root, out, folders = sys.argv[1], sys.argv[2], sys.argv[3:]
    rng = np.random.default_rng(7)
    people = read(root, folders)
    report = {"dimensions": DIMENSIONS, "words": WORDS, "speakers": {}, "margin90": {}, "bias": {}, "between": {}}
    for group, child in (("adults", False), ("children", True)):
        who = [p for p in people.values() if p["child"] == child and len(p["rows"]) >= 8]
        report["speakers"][group] = len(who)
        report["between"][group] = np.std([np.mean([r[2] for r in p["rows"]], 0) for p in who], 0).round(1).tolist()
        table, bias = [], []
        for w in WORDS:
            errors = []
            for p in who:
                n = np.array([r[0] for r in p["rows"]])
                ours = np.array([r[1] for r in p["rows"]], float)
                theirs = np.array([r[2] for r in p["rows"]], float)
                for _ in range(TRIES):
                    order = rng.permutation(len(n))
                    k = int(np.searchsorted(np.cumsum(n[order]), w)) + 1
                    if k >= len(n) - 2:
                        continue
                    a, b = order[:k], order[k:]
                    errors.append((ours[a] * n[a, None]).sum(0) / n[a].sum() - theirs[b].mean(0))
            e = np.array(errors)
            table.append(np.percentile(np.abs(e), 90, axis=0).round(1).tolist() if len(e) else None)
            bias.append(e.mean(0).round(1).tolist() if len(e) else None)
        report["margin90"][group] = table
        report["bias"][group] = bias
        print(f"\n{group}: {len(who)} speakers; teachers' marks differ between people by {report['between'][group]} (sd)")
        print("words  " + "  ".join(f"{d[:9]:>9}" for d in DIMENSIONS) + "     bias")
        for w, t, b in zip(WORDS, table, bias):
            print(f"{w:5}  " + ("  ".join(f"{x:9.1f}" for x in t) + "     " + " ".join(f"{x:+.1f}" for x in b) if t else "-"))
    json.dump(report, open(out, "w"), indent=1)


if __name__ == "__main__":
    main()
