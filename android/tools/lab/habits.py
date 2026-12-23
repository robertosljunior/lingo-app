"""Finds out which typical slips of Brazilian speakers can be heard, and from which limit.

The second ear (second_ear.py), when given in the EAR variable, judges the same places without
knowing the word; both opinions are kept so that merge can weigh them.

usage: python habits.py real  <phone model> <lexicon.bin> <librispeech dir> <out.json> <shard> <shards>
       python habits.py spoken <phone model> <lexicon.bin> <piper vctk dir> <british lexicon> <sentences.bin> <out.json> <shard> <shards>
       python habits.py merge <out dir> <json files...>

The teachers of speechocean762 marked Chinese speakers and often gave full marks to "sink" for
"think", so their marks cannot say when that swap happened. Here the truth is known by construction:
  real     native speakers reading books (LibriSpeech, CC BY 4.0): any swap we "hear" is a false alarm
  spoken   the same sentence from 109 synthetic British voices, once right and once with exactly one
           sound swapped the way Portuguese does it
A limit may be crossed by at most 2% of native speech and 5% of correct synthetic speech; "sure" is
stricter. Then we count how many swaps each finds, and keep only the slips that are really heard.
"""
from __future__ import annotations

import glob
import gzip
import json
import os
import random
import re
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ctc_gop as G  # noqa: E402

VOWELS = set("AA AE AH AW AY EH ER EY IH IY OW OY UH UW".split())
# expected sound, what Portuguese puts there, where, spelling in the voice's phonemes: right -> wrong
HABITS = [
    ("TH", "S", "any", "θ", "s"), ("TH", "F", "any", "θ", "f"), ("TH", "T", "any", "θ", "t"), ("DH", "D", "any", "ð", "d"), ("DH", "Z", "any", "ð", "z"),
    ("IH", "IY", "any", "ɪ", "iː"), ("IY", "IH", "any", "iː", "ɪ"), ("AE", "EH", "any", "æ", "ɛ"), ("EH", "AE", "any", "ɛ", "æ"), ("EH", "EY", "any", "ɛ", "eɪ"),
    ("R", "HH", "first", "ɹ", "h"), ("HH", "R", "first", "h", "ɹ"), ("HH", "-", "first", "h", ""), ("T", "CH", "front", "t", "tʃ"), ("D", "JH", "front", "d", "dʒ"),
    ("UH", "UW", "any", "ʊ", "uː"), ("UW", "UH", "any", "uː", "ʊ"), ("AH", "AA", "stress", "ʌ", "ɑː"), ("AH", "OW", "stress", "ʌ", "əʊ"), ("ER", "OW", "stress", "ɜː", "əʊ"), ("ER", "EH", "stress", "ɜː", "ɛ"),
    ("NG", "N", "last", "ŋ", "n"), ("N", "M", "last", "n", "m"), ("M", "N", "last", "m", "n"), ("M", "-", "last", "m", ""), ("N", "-", "last", "n", ""), ("L", "UW", "last", "l", "uː"), ("L", "OW", "last", "l", "əʊ"),
    ("Z", "S", "last", "z", "s"), ("SH", "CH", "any", "ʃ", "tʃ"), ("CH", "SH", "any", "tʃ", "ʃ"), ("V", "F", "last", "v", "f"), ("V", "B", "any", "v", "b"), ("OW", "AA", "any", "əʊ", "ɔː"), ("EY", "EH", "any", "eɪ", "ɛ"),
    ("Y", "JH", "first", "j", "dʒ"), ("W", "-", "first", "w", ""), ("T", "-", "last", "t", ""), ("D", "-", "last", "d", ""), ("K", "-", "last", "k", ""), ("S", "+", "cluster", "s", "ɪs"), ("*", "+", "last", "", "i"),
]
LONE = {"ɪ": r"(?<![eaɔ])ɪ(?!ə)", "ʊ": r"(?<![əa])ʊ(?!ə)", "t": r"t(?!ʃ)", "d": r"d(?!ʒ)", "ʃ": r"(?<!t)ʃ", "ɛ": r"ɛ(?!ə|ː)", "i": "i"}
SMALL = set("the a an and to of in on at for from with is are was were be been am do does did have has had can could will would should may might must i you he she it we they me him her us them my your his its our "
            "their this that these those as or but if so not than then there what who when where which how why all some any no up out by into about".split())


def name(h):
    return f"{h[0]}>{h[1]}" + ("" if h[2] == "any" else "@" + h[2])


def lexicon(path):
    lex = {}
    for l in gzip.open(path).read().decode().splitlines():
        w, z, p = l.split("\t")
        lex[w] = [parse(q) for q in p.split("|")]
    return lex


SOUNDS = G.PHONES + ["AO", "ZH"]


def parse(s):
    out = []
    for c in s:
        if c.isdigit():
            out[-1][1] = int(c)
        else:
            out.append([G.norm_phone(SOUNDS[ord(c) - 64]), -1])
    return out


def places(h, ph):
    """Positions of a word where the habit applies."""
    c, _, where = h[:3]
    out = []
    for i, (p, s) in enumerate(ph):
        last, first = i == len(ph) - 1, i == 0
        if c == "*":
            if last and p in "B D G K P T F V CH JH S Z".split() and len(ph) > 2:
                out.append(i)
            continue
        if p != c or where == "last" and not last or where == "first" and not first or where == "stress" and s < 1:
            continue
        if where == "front" and (last or ph[i + 1][0] not in ("IY", "IH")):
            continue
        if where == "cluster" and not (first and len(ph) > 2 and ph[1][0] in "T P K M N L W".split()):
            continue
        if where == "last" and h[1] == "-" and (len(ph) < 3 or p in "TDK" and ph[i - 1][0] not in VOWELS and h[1] != "-"):
            continue
        out.append(i)
    return out


class Judge:
    def __init__(self, model):
        import onnxruntime as ort

        o = ort.SessionOptions()
        o.intra_op_num_threads = os.cpu_count() or 2
        self.s = ort.InferenceSession(model, o, providers=["CPUExecutionProvider"])
        self.ear = ort.InferenceSession(os.environ["EAR"], o, providers=["CPUExecutionProvider"]) if os.environ.get("EAR") else None

    def ratios(self, x, seq):
        x = np.asarray(x, np.float32)
        lp = self.s.run(None, {"audio": ((x - x.mean()) / np.sqrt(x.var() + 1e-7)).astype(np.float32)[None]})[0][0]
        ph, bl = G.fold(lp)
        ids = [G.PIDX[p] for p in seq]
        r = G.score(ph, bl, ids)
        if r is not None and self.ear is not None:
            y = x / (np.sqrt((x ** 2).mean()) + 1e-6) * 0.06
            y = np.pad(y, 2160)
            at = [int((s + e + 1) / 2 * 320) if s >= 0 else 0 for s, e in G.viterbi(ph, bl, ids)]
            r["ear"] = self.ear.run(None, {"windows": np.stack([y[c:c + 4320] if c + 4320 <= len(y) else np.pad(y[c:], (0, c + 4320 - len(y))) for c in at]).astype(np.float32)})[0]
        return r


def value(h, r, i):
    if h[1] == "-":
        return float(r["del"][i])
    if h[1] == "+":
        return float(np.max(r["ins"][i if h[2] == "cluster" else i + 1]))
    v = float(r["sub"][i][G.PIDX[h[1]]])
    if "ear" not in r:
        return v
    return [round(v, 3), round(float(r["ear"][i][G.PIDX[h[1]]] - r["ear"][i][G.PIDX[h[0]]]), 3)]


def flat(words):
    seq, at = [], []
    for w in words:
        at.append(len(seq))
        seq += [p for p, _ in w]
    return seq, at


def british(ph):
    """The voices are British: an R survives only before a vowel."""
    return [q for i, q in enumerate(ph) if not (q[0] == "R" and i > 0 and ph[i - 1][0] in VOWELS and (i + 1 == len(ph) or ph[i + 1][0] not in VOWELS))]


def real(model, lexpath, root, out, shard, shards):
    import soundfile as sf

    lex, judge, res = lexicon(lexpath), Judge(model), {}
    items = []
    for f in sorted(glob.glob(os.path.join(root, "**", "*.trans.txt"), recursive=True)):
        for l in open(f):
            u, t = l.strip().split(" ", 1)
            w = t.lower().split()
            if 5 <= len(w) <= 26 and all(x in lex for x in w):
                items.append((os.path.join(os.path.dirname(f), u + ".flac"), w))
    random.Random(4).shuffle(items)
    for n, (f, w) in enumerate(items[shard::shards][:170]):
        x, _ = sf.read(f, dtype="float32")
        if len(x) > 14 * 16000:
            continue
        seq, at = flat([lex[q][0] for q in w])
        r = judge.ratios(x, seq)
        if r is None:
            continue
        for k, q in enumerate(w):
            # Little words have weak forms and many words have two pronunciations: neither is a swap.
            if q in SMALL or len(lex[q]) > 1:
                continue
            for h in HABITS:
                for i in places(h, lex[q][0]):
                    res.setdefault(name(h), []).append(value(h, r, at[k] + i))
        if n % 20 == 0:
            print(n, "utterances", flush=True)
    json.dump({"real": res}, open(out, "w"))


def spoken(model, lexpath, voices, british_lexicon, bank, out, shard, shards):
    import sherpa_onnx as so
    from scipy.signal import resample_poly

    lex, judge, rng = lexicon(lexpath), Judge(model), random.Random(100 + shard)
    say = {l.split(" || ")[0]: l.split(" || ")[1].replace(" ", "") for l in open(british_lexicon, encoding="utf8").read().splitlines()}
    sents = [l.split("\t")[5] for l in gzip.open(bank).read().decode().splitlines() if not l.startswith("#")]
    rng.shuffle(sents)
    jobs, extra = [], []
    for h in HABITS[shard::shards]:
        got = 0
        for s in sents:
            w = re.findall(r"[a-z]+(?:'[a-z]+)?", s.lower())
            if got >= 46 or not 4 <= len(w) <= 9 or any(x not in lex or x not in say for x in w):
                if got >= 46:
                    break
                continue
            opts = []
            for k, q in enumerate(w):
                if q in SMALL or len(lex[q]) > 1 or k == len(w) - 1 and h[2] == "last" and h[1] == "-":
                    continue
                ph = british(lex[q][0])
                p = places(h, ph)
                right, wrong = h[3], h[4]
                form = say[q]
                if len(p) != 1:
                    continue
                if h[0] == "*":
                    new = form + wrong
                elif h[2] == "cluster":
                    new = "ɪ" + form if form.lstrip("ˈˌ").startswith("s") else None
                else:
                    hits = [m.start() for m in re.finditer(LONE.get(right, re.escape(right)), form)]
                    if h[2] == "last":
                        hits = [a for a in hits if a + len(right) == len(form)]
                    if len(hits) != 1:
                        continue
                    new = form[:hits[0]] + wrong + form[hits[0] + len(right):]
                if new:
                    opts.append((k, p[0], new))
            if not opts:
                continue
            k, i, new = rng.choice(opts)
            fake = "zq" + "".join(chr(97 + (len(extra) // 26 ** e) % 26) for e in range(3))
            extra.append(f"{fake} || {' '.join(new)}")
            jobs.append((h, w, k, i, fake))
            got += 1
    mine = out + ".lexicon.txt"
    open(mine, "w", encoding="utf8").write(open(british_lexicon, encoding="utf8").read() + "\n".join(extra) + "\n")
    m = glob.glob(os.path.join(voices, "*.onnx"))[0]
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, vits=so.OfflineTtsVitsModelConfig(
        model=m, tokens=os.path.join(voices, "tokens.txt"), lexicon=mine))))
    good, bad = {}, {}
    for n, (h, w, k, i, fake) in enumerate(jobs):
        sid = rng.randrange(tts.num_speakers)
        seq, at = flat([british(lex[q][0]) for q in w])
        for store, words in ((good, w), (bad, w[:k] + [fake] + w[k + 1:])):
            o = tts.generate(" ".join(words) + ".", sid=sid, speed=0.95)
            x = resample_poly(np.asarray(o.samples, np.float64), 320, 441)
            r = judge.ratios(x, seq)
            if r is not None:
                store.setdefault(name(h), []).append(value(h, r, at[k] + i))
        if n % 25 == 0:
            print(n, "of", len(jobs), flush=True)
    json.dump({"good": good, "bad": bad}, open(out, "w"))


def merge(out, files):
    al = {"real": {}, "good": {}, "bad": {}}
    for f in files:
        for k, v in json.load(open(f)).items():
            for h, x in v.items():
                al[k].setdefault(h, []).extend(x)
    # How much the second ear weighs is one number for all swaps, chosen on all of them together.
    weights = {}
    if any(isinstance(v, list) for x in al["bad"].values() for v in x):
        def found(w):
            out = []
            for h, b in al["bad"].items():
                if not isinstance(b[0], list):
                    continue
                n, g, b = (np.asarray(al[k].get(h, [[-9, -9]]), float) @ np.array([1, w]) for k in ("real", "good", "bad"))
                out.append((b > max(np.percentile(n, 98), np.percentile(g, 95))).mean())
            return float(np.mean(out))
        for w in (0, .25, .5, .75, 1, 1.5, 2, 3, 5):
            weights[w] = round(found(w), 3)
        best = max(weights, key=weights.get)
        print("mean share of swaps found by weight of the second ear", weights, "best", best)
        for k in al:
            al[k] = {h: [v[0] + best * v[1] if isinstance(v, list) else v for v in x] for h, x in al[k].items()}
    else:
        best = 0
    table = {}
    print(f"{'habit':14s} {'native n':>8s} {'limit':>6s} | alarms native  synthetic | found   sure: limit found")
    for h in map(name, HABITS):
        n, g, b = (np.asarray(al[k].get(h, []), float) for k in ("real", "good", "bad"))
        if len(b) < 15 or len(n) + len(g) < 40:
            print(h, "too few examples", len(n), len(g), len(b))
            continue
        calm = np.concatenate([n, g])
        # Phones hear more noise than a laboratory, hence the floor.
        lim = max(float(np.percentile(n, 98)) if len(n) >= 60 else -9.0, float(np.percentile(g, 95)), -2.0)
        sure = max(lim, 1.0, float(np.percentile(calm, 99.3)))
        row = {"limit": round(lim, 2), "sure": round(sure, 2), "found": round(float((b > lim).mean()), 3), "foundSure": round(float((b > sure).mean()), 3),
               "alarmsNative": round(float((n > lim).mean()), 4) if len(n) else None, "alarmsSynthetic": round(float((g > lim).mean()), 4), "nNative": len(n), "nSwapped": len(b)}
        table[h] = row
        print(f"{h:14s} {len(n):8d} {lim:6.2f} | {100 * (row['alarmsNative'] or 0):8.1f}% {100 * row['alarmsSynthetic']:9.1f}% | {100 * row['found']:4.0f}%   {sure:6.2f} {100 * row['foundSure']:4.0f}%")
    keep = []
    for (c, q, where, _, _), h in zip(HABITS, map(name, HABITS)):
        r = table.get(h)
        # Little words lose their last t or d all the time in good English, so those are left out.
        if r and r["found"] >= 0.4 and q != "+" and h not in ("T>-@last", "D>-@last"):
            keep.append({"sound": c, "becomes": None if q == "-" else q, "where": {"first": "FIRST", "last": "LAST", "front": "FRONT", "stress": "STRESS"}.get(where, "ANY"),
                         "limit": r["limit"], "sure": r["sure"], "found": r["found"]})
    ends = {k: {"limit": table[h]["limit"], "sure": table[h]["sure"]} for k, h in (("vowelBefore", "S>+@cluster"), ("vowelAfter", "*>+@last"))}
    json.dump({"earWeight": best, "habits": keep, **ends}, open(os.path.join(out, "habits.json"), "w"), indent=1)
    json.dump(table, open(os.path.join(out, "habits-table.json"), "w"), indent=1)
    print("kept", len(keep), "habits;", ends)


if __name__ == "__main__":
    a = sys.argv
    if a[1] == "real":
        real(*a[2:6], int(a[6]), int(a[7]))
    elif a[1] == "spoken":
        spoken(*a[2:8], int(a[8]), int(a[9]))
    else:
        merge(a[2], a[3:])
