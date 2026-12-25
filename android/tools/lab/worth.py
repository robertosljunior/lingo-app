"""Which alarms of the judge are worth telling a Brazilian, and which are nearly always wrong?

usage: python worth.py kinds <out.tsv> <results...>        every kind of alarm: how often it is there when the mistake is, how often when nothing is wrong, and what that means
                                                           for somebody who makes the mistake as often as Brazilians do
       python worth.py rule  <kinds.tsv> <out.json>        the kinds that are not told any more, by the rule below
       python worth.py check <rule.json> [--even] <results...>    what the rule would have changed; of the accents only the people who had no say in it

A kind of alarm is: the sound of the text; what was heard instead, when the judge says so; whether it is sure; and whether the word is one of the little
ones of grammar. The mistakes are those that phoneticians marked in L2-ARCTIC and EpaDB (marked.py); what is fine are the other sounds of the same
learners, and natives reading (LibriSpeech dev-clean, and the readers of VCTK who may be looked at, see accents.py). The teachers of speechocean762 have no
say here: they let many a "sink" for "think" pass (P1-01), and would call a good warning false.

How often Brazilians make a mistake comes from the studies in docs/android-next/pos-0.5/erros-de-brasileiros.md (PRIOR below), not from these learners: an
Argentine hardly ever says "znow", and a Brazilian does so every other time.

The rule, written before the numbers were read
  1. A kind of alarm is worth telling when, for a Brazilian, it is right at least half of the time: more warnings of a kind that are wrong than right teach
     something false. The share is  p*hit / (p*hit + (1-p)*false), with the lower end of the interval of [hit] and the upper end of that of [false], people drawn.
  2. Where fewer than 20 marked mistakes of a sound are there, nothing changes.
  3. A mistake that makes another word or is among those that listeners do not get over (impact of 1.1 or more in Skill.kt) is told from 40 of 100 on.
  4. The rule only takes warnings away. It adds none.
  5. (Added after the first look, which silenced 443 kinds, most of them heard once or twice.) A kind with fewer than 12 warnings says nothing about itself,
     and stays as it is.
"""
from __future__ import annotations

import collections
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import habits as H  # noqa: E402
import judge as J  # noqa: E402

# Of 100 times a Brazilian below the advanced level meets it, how often the mistake is made: (sound, what comes) -> share. Sound alone: any other mistake of it.
# The middle of the studies for sentences and free talk, natives' habits taken off where the study has them.
PRIOR = {
    ("TH", "T"): .30, ("TH", "F"): .20, ("TH", "S"): .12, "TH": .60, ("DH", "D"): .80, ("DH", "Z"): .05, "DH": .85, ("Z", "S"): .60, "Z": .62, ("S", "Z"): .08, "S": .10, ("IH", "IY"): .45, "IH": .47, ("IY", "IH"): .30, "IY": .32,
    ("AE", "EH"): .60, "AE": .65, ("EH", "EY"): .05, ("EH", "AE"): .10, "EH": .15, ("AH", "AA"): .15, ("AH", "OW"): .10, "AH": .30, ("UW", "UH"): .40, "UW": .42, ("UH", "UW"): .35, "UH": .38, "AA": .40, ("OW", "AA"): .15, "OW": .25,
    ("EY", "EH"): .12, "EY": .15, "ER": .40, ("R", "HH"): .12, "R": .15, ("HH", "R"): .10, "HH": .20, ("L", "UW"): .55, ("L", "OW"): .10, "L": .60, "M": .30, "N": .25, "NG": .60, ("T", "CH"): .20, "T": .25, ("D", "JH"): .10, "D": .20,
    ("SH", "CH"): .05, "SH": .08, ("CH", "SH"): .13, "CH": .15, ("V", "F"): .20, ("V", "B"): .02, "V": .25, "B": .15, "G": .20, "K": .12, "P": .10, "F": .05, "W": .10, "Y": .10, "JH": .20, "AW": .10, "AY": .05, "OY": .05,
}
# What costs the word, by Skill.kt: there a warning may be wrong a little more often.
DEAR = {"R", "HH", "IH", "IY", "AE", "ER"} | {(c, "-") for c in "TDKPVB"}


def prior(sound, named):
    return PRIOR.get((sound, named)) or PRIOR.get(sound, .1) * (1.0 if named == "?" else .15)


Seen = collections.namedtuple("Seen", "who sound named sure little wrong real alarm source")


def everything(folders, odd=None):
    """Every sound about which somebody knows the truth: what the judge said, and whether it was a mistake. @param odd of the accents only this half"""
    at_home = J.usual(folders)
    for item, row in H.results(folders):
        if row.get("why") or item["kind"] == "swap" or item.get("style") in ("room", "small"):
            continue
        if odd is not None and item["kind"] in ("vctk", "archive") and item["odd"] != odd:
            continue
        who = f"{item['kind']} {item.get('source', '')} {item.get('who')}"
        source = item.get("source") or {"learner": "teachers", "native": "natives", "archive": "archive", "vctk": "natives"}[item["kind"]]
        if item["kind"] == "vctk" or item["kind"] == "archive" and "truth" not in item:
            for w in row["words"]:
                for s in w["sounds"]:
                    p, _, v, named = s.split()
                    yield Seen(who, p, named, v.endswith("!"), w["little"], False, p, not v.startswith("GOOD"), "natives, " + item["accent"])
            continue
        for c in J.cases(item, row, at_home):
            if c.spot is None or c.wrong is None or c.misheard:
                continue
            w = row["words"][c.word]
            _, _, v, named = w["sounds"][c.spot].split()
            yield Seen(who, c.sound, named, v.endswith("!"), w["little"], bool(c.wrong), c.truth, not v.startswith("GOOD"), source)


def shares(rows, draws=2000):
    """Hits among the wrong ones and false alarms among the fine ones for each kind, with intervals that draw people."""
    rows = list(rows)
    people = sorted({r.who for r in rows})
    at = {p: i for i, p in enumerate(people)}
    w = np.random.default_rng(4).multinomial(len(people), np.full(len(people), 1 / len(people)), draws).astype(float)
    wrong, fine = collections.defaultdict(lambda: np.zeros(len(people))), collections.defaultdict(lambda: np.zeros(len(people)))
    told_w, told_f = collections.defaultdict(lambda: np.zeros(len(people))), collections.defaultdict(lambda: np.zeros(len(people)))
    for r in rows:
        k = (r.sound, r.little)
        i = at[r.who]
        (wrong if r.wrong else fine)[k][i] += 1
        if r.alarm:
            (told_w if r.wrong else told_f)[r.sound, r.named if r.named != "-" else "?", r.sure, r.little][i] += 1
    out = []
    for k in sorted(set(told_w) | set(told_f), key=str):
        s = (k[0], k[3])
        a, n, b, m = told_w[k], wrong[s], told_f[k], fine[s]
        if n.sum() < 1 or m.sum() < 1:
            continue
        hit, false = (w @ a) / np.maximum(w @ n, 1), (w @ b) / np.maximum(w @ m, 1)
        out.append({"sound": k[0], "as": k[1], "sure": k[2], "little": k[3], "wrong": int(n.sum()), "told of them": int(a.sum()), "fine": int(m.sum()), "false": int(b.sum()),
                    "hit": a.sum() / n.sum(), "hit low": float(np.quantile(hit, .025)), "false share": b.sum() / m.sum(), "false high": float(np.quantile(false, .975))})
    return out


def right_for(k, p):
    """How often this kind of alarm would be right for somebody who makes the mistake with probability [p]: the middle and the careful end."""
    f = lambda h, x: p * h / max(p * h + (1 - p) * x, 1e-12)  # noqa: E731
    return f(k["hit"], k["false share"]), f(k["hit low"], k["false high"])


def kinds(out, folders):
    ks = shares(everything(folders, odd=True))
    for k in ks:
        # An alarm that names nothing answers for every mistake of the sound; one that names a sound mostly for that one.
        k["prior"] = PRIOR.get(k["sound"], .1)
        k["right"], k["right low"] = right_for(k, k["prior"])
    ks.sort(key=lambda k: -(k["told of them"] + k["false"]))
    with open(out, "w", encoding="utf8", newline="\n") as f:
        cols = ["sound", "as", "sure", "little", "wrong", "told of them", "fine", "false", "hit", "hit low", "false share", "false high", "prior", "right", "right low"]
        f.write("\t".join(cols) + "\n")
        for k in ks:
            f.write("\t".join(f"{k[c]:.5f}" if isinstance(k[c], float) else str(int(k[c]) if isinstance(k[c], bool) else k[c]) for c in cols) + "\n")
    print(f"{'sound':6s}{'as':5s}{'sure':6s}{'little':7s}{'told/wrong':>13s}{'hit':>7s}{'false/fine':>14s}{'false':>8s}{'Brazilians':>11s}{'right':>7s}{'careful':>8s}")
    for k in ks:
        if k["told of them"] + k["false"] < 12:
            continue
        print(f"{k['sound']:6s}{k['as']:5s}{'sure' if k['sure'] else '':6s}{'little' if k['little'] else '':7s}{k['told of them']:6d}/{k['wrong']:<6d}{100 * k['hit']:6.1f}%{k['false']:7d}/{k['fine']:<6d}{100 * k['false share']:7.2f}%{100 * k['prior']:9.0f}%{100 * k['right']:7.0f}%{100 * k['right low']:7.0f}%")


def rule(path, out):
    lines = open(path, encoding="utf8").read().splitlines()
    cols = lines[0].split("\t")
    quiet = []
    for l in lines[1:]:
        k = dict(zip(cols, l.split("\t")))
        if int(k["wrong"]) < 20 or int(k["told of them"]) + int(k["false"]) < 12:
            continue
        least = .4 if k["sound"] in DEAR or (k["sound"], k["as"]) in DEAR else .5
        if float(k["right low"]) < least:
            quiet.append({"sound": k["sound"], "as": None if k["as"] == "?" else k["as"], "sure": k["sure"] == "1", "little": k["little"] == "1", "right": round(float(k["right"]), 3), "careful": round(float(k["right low"]), 3)})
    json.dump({"version": 1, "quiet": quiet}, open(out, "w", encoding="utf8"), indent=1)
    print(len(quiet), "kinds are not told any more")
    for q in quiet:
        print("  ", q)


def check(path, folders, odd=None):
    quiet = {(q["sound"], q["as"] or "?", q["sure"], q["little"]) for q in json.load(open(path, encoding="utf8"))["quiet"]}
    n = collections.defaultdict(lambda: np.zeros(6, int))
    for r in everything(folders, odd):
        g = r.source
        silent = (r.sound, r.named if r.named != "-" else "?", r.sure, r.little) in quiet
        n[g] += np.array([r.wrong, r.wrong and r.alarm, r.wrong and r.alarm and not silent, not r.wrong, not r.wrong and r.alarm, not r.wrong and r.alarm and not silent], int)
    print(f"{'':30s}  wrong   found today      with the rule   |    fine   false today       with the rule    | right of 100: today, with the rule")
    for g, (w, a, b, f, x, y) in sorted(n.items()):
        print(f"{g:30s}{w:7d}{a:7d} {100 * a / max(w, 1):5.1f}%{b:9d} {100 * b / max(w, 1):5.1f}%   |{f:8d}{x:7d} {100 * x / max(f, 1):5.2f}%{y:8d} {100 * y / max(f, 1):5.2f}%   | {100 * a / max(a + x, 1):5.1f}  {100 * b / max(b + y, 1):5.1f}")


if __name__ == "__main__":
    a = sys.argv[1:]
    {"kinds": lambda o, *f: kinds(o, f), "rule": rule, "check": lambda r, *f: check(r, f[1:], False) if f[0] == "--even" else check(r, f)}[a[0]](*a[1:])
