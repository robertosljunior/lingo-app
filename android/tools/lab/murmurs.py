"""The short sounds of whoever listens, chosen from many tries: "mm-hmm", "right", a little laugh (P3-04, P3-08). Processor only.

usage: python murmurs.py choose <folder with the judged tries> <out folder>     the best of each kind for each person, and why
       python murmurs.py take <out folder> <approved.txt> <assets/murmurs>      only what people have listened to and found right goes into the app

The tries come from acted.py signs. Networks that tell people apart were made for sentences: of half a second of humming they know nothing, and an
honest "mm-hmm" gets the marks of a stranger. A hum is therefore judged by its height, which has to be that of the person, by what is heard in it and by
how long it lasts. Whether it sounds like somebody who listens is for people to say, and nothing is in the app before they have said it.
"""
import collections
import glob
import json
import math
import os
import shutil
import statistics
import sys

import numpy as np

HUMS = {"Mm-hmm.": ("mmhmm", "mhmm", "mhm", "mmhm"), "Uh-huh.": ("uhhuh", "ahha", "aha"), "Hmm.": ("hmm", "mm", "hm", "mmm"), "Aww.": ("aww", "aw", "oh", "ooh")}
LAUGHS = {"Ha ha!": ("haha", "hahaha", "hahahaha", "ha", "heh", "hehe", "huhhuh"), "[laugh]": ("haha", "hahaha", "hahahaha", "ha", "hehe"), "[chuckle]": ("haha", "ha", "heh", "hehe", "hm", "hmm")}
# How long each kind may last, in seconds: a sign lies in a pause, a cheer stands by itself.
LONGEST = {"LISTEN": .62, "LAUGH": 1.1, "CHEER": .9, "SUPPORT": 1.2, "DOUBT": .7, "SURPRISE": .7}
KINDS = {"LISTEN": 3, "LAUGH": 2, "CHEER": 2, "SUPPORT": 1, "DOUBT": 1, "SURPRISE": 1}
# What the rules of the talk have a moment for (core/floor). The others wait until somebody has found theirs.
USED = ("LISTEN", "LAUGH", "CHEER")
PLAIN = ("Right.", "I see.", "Okay.", "Nice!", "Oh, I'm sorry.")
RATE, LOUD = 24000, -24.


def letters(text):
    return "".join(c for c in text.lower() if c.isalpha())


def sound(path):
    """Without the silence at both ends, at the loudness of everybody else, and with soft edges."""
    import soundfile as sf
    from scipy.signal import resample_poly
    x, rate = sf.read(path, dtype="float32")
    x = x if x.ndim == 1 else x.mean(1)
    if rate != RATE:
        x = resample_poly(x, RATE, rate).astype(np.float32)
    hop = RATE // 100
    v = np.sqrt((x[:len(x) // hop * hop].reshape(-1, hop) ** 2).mean(1) + 1e-12)
    on = np.flatnonzero(v > v.max() * .06)
    a, b = max(0, on[0] - 2) * hop, min(len(v), on[-1] + 4) * hop
    x, v = x[a:b], v[on[0]:on[-1] + 1]
    level = 20 * math.log10(math.sqrt(float((v[v > v.max() * .2] ** 2).mean())))
    x = x * 10 ** ((LOUD - level) / 20)
    x = x * min(1., .7 / max(1e-6, float(np.abs(x).max())))
    e = int(.008 * RATE)
    x[:e] *= np.linspace(0, 1, e)
    x[-e:] *= np.linspace(1, 0, e)
    return x


def choose(folder, out):
    import soundfile as sf
    rows = [{**c, "from": os.path.dirname(f)} for f in sorted(glob.glob(os.path.join(folder, "**", "judged.json"), recursive=True)) for c in json.load(open(f)) if "act" in c]
    os.makedirs(out, exist_ok=True)
    height = {w: statistics.median([c["hz"] for c in rows if c["who"] == w and c["arm"] in PLAIN and c["hz"]]) for w in {c["who"] for c in rows}}
    good = collections.defaultdict(list)
    lost = collections.Counter()
    for c in rows:
        said, arm = letters(c["heard"]), c["arm"]
        x = sound(os.path.join(c["from"], c["file"]))
        c["lasts"], c["x"] = len(x) / RATE, x
        c["off"] = 12 * math.log2(c["hz"] / height[c["who"]]) if c["hz"] else None
        hum = arm in HUMS or arm in LAUGHS
        right = said in {**HUMS, **LAUGHS}[arm] if hum else said == letters(arm)
        why = "says something else" if not right else "too long" if not .2 <= c["lasts"] <= LONGEST[c["act"]] else "another height" if hum and (c["off"] is None or abs(c["off"]) > (4 if arm in HUMS else 7)) \
            else "another person" if not hum and c["same"] < .3 else None
        if why:
            lost[c["act"], why] += 1
            continue
        # A hum near the height of the person, not too long; a word that is that person and sounds natural.
        c["worth"] = -abs(c["off"]) / 4 - abs(c["lasts"] - .42) + .3 * c["same"] if hum else c["same"] + .1 * c["natural"] - .3 * max(0, c["lasts"] - .45)
        good[c["who"], c["act"]].append(c)
    table = []
    for (who, act), r in sorted(good.items()):
        # The best try of each kind, hums before words: "right" may be taken for a yes.
        best = {}
        for c in sorted(r, key=lambda c: -c["worth"]):
            best.setdefault(c["arm"], c)
        order = sorted(best.values(), key=lambda c: (c["arm"] not in HUMS, -c["worth"]))[:KINDS[act]]
        for k, c in enumerate(order, 1):
            name = f"{who}-{act.lower()}-{k}"
            sf.write(os.path.join(out, name + ".ogg"), c["x"], RATE, format="OGG", subtype="VORBIS")
            table.append((who, act, name, str(round(c["lasts"] * 1000)), c["arm"], "" if c["off"] is None else f"{c['off']:+.1f}", f"{c['same']:.2f}", f"{c['natural']:.1f}"))
    with open(os.path.join(out, "all.tsv"), "w", encoding="utf8", newline="\n") as f:
        f.writelines("\t".join(t) + "\n" for t in table)
    print(len(rows), "tries of", len(height), "people;", len(table), "sounds chosen,", sum(os.path.getsize(f) for f in glob.glob(os.path.join(out, "*.ogg"))) // 1000, "kB")
    for w in sorted({t[0] for t in table}):
        print(f"{w:8} {height[w]:.0f} Hz  " + ", ".join(f"{t[4]} {t[3]}" for t in table if t[0] == w))
    print("left out:", ", ".join(f"{a} {w} {n}" for (a, w), n in sorted(lost.items())))


def take(folder, approved, assets):
    """[approved]: one name in each line, of those that nobody found strange."""
    names = {l.strip() for l in open(approved, encoding="utf8") if l.strip()}
    os.makedirs(assets, exist_ok=True)
    rows = [l.rstrip("\n").split("\t") for l in open(os.path.join(folder, "all.tsv"), encoding="utf8")]
    assert names <= {r[2] for r in rows}, names - {r[2] for r in rows}
    left = [r[2] for r in rows if r[2] in names and r[1] not in USED]
    names -= set(left)
    with open(os.path.join(assets, "list.tsv"), "w", encoding="utf8", newline="\n") as f:
        for r in rows:
            if r[2] in names:
                shutil.copy(os.path.join(folder, r[2] + ".ogg"), assets)
                # Its words as well: they stand under the face, and nobody opens the mouth for a hum.
                f.write("\t".join(r[:5]) + "\n")
    print(len(names), "sounds in the app;", len(left), "that it has no moment for stay out")


if __name__ == "__main__":
    {"choose": choose, "take": take}[sys.argv[1]](*sys.argv[2:])
