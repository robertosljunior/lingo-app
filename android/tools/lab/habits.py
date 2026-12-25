"""Finds out which typical slips of Brazilian speakers the app can hear, from which limit, and how often it is wrong.

The recordings are judged by the code and the models of the app itself (core/…/bench/Bench.kt). This
script only prepares them, sets the limits from the evidence the app wrote down, and counts.

usage: python habits.py candidates <out.json>
       python habits.py natives  <librispeech dir> <lexicon.bin> <out dir> <count> <shard> <shards>
       python habits.py swaps    <british|american> <piper dir> <british lexicon> <lexicon.bin> <sentences.bin> <out dir> <fit|check> <shard> <shards>
       python habits.py learners <speechocean762 dir> <out dir> <shard> <shards>
       python habits.py decide   <out dir> <results dir...>
       python habits.py renew    <habits.json of the app> <habits.json of decide> <out.json> <sound@place...>
       python habits.py report   <out.json> <results dir...>

A results dir has list.jsonl (written here) and heard.jsonl (written by the app).

Why not only learn from teachers: those of speechocean762 marked Chinese speakers and often gave full
marks to "sink" for "think". Here the truth is known by construction:
  natives   people reading books (LibriSpeech, CC BY 4.0), some in an echoing, noisy room, some with
            the pitch and vocal tract of a child: whatever the app complains about is a false alarm
  swaps     the same sentence from hundreds of synthetic voices, once right and once with exactly one
            sound changed the way Portuguese does it
Limits are set on some speakers and sentences and counted on others.
"""
from __future__ import annotations

import collections
import glob
import gzip
import json
import math
import os
import random
import re
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ctc_gop as G  # noqa: E402

VOWELS = set("AA AE AH AO AW AY EH ER EY IH IY OW OY UH UW".split())
# expected sound, what Portuguese puts there, where, spelling in the British voice: right -> wrong, how typical it is
HABITS = [
    # By its place in the word: judged all together, natives lost 14% of the TH at the end of "month" and 8% of those inside
    # "without", and nobody noticed, because most TH are at the beginning, where only 1.5% were doubted.
    ("TH", "S", "FIRST", "θ", "s", 1), ("TH", "F", "FIRST", "θ", "f", 1), ("TH", "T", "FIRST", "θ", "t", 1), ("DH", "D", "FIRST", "ð", "d", 1.2), ("DH", "Z", "FIRST", "ð", "z", .6),
    # Vowels are judged where the word is strong: in "because" and "decide" natives themselves vary.
    ("IH", "IY", "STRESS", "ɪ", "iː", 2), ("IY", "IH", "STRESS", "iː", "ɪ", 2), ("AE", "EH", "STRESS", "æ", "ɛ", 1.5), ("EH", "AE", "STRESS", "ɛ", "æ", 1), ("EH", "EY", "STRESS", "ɛ", "eɪ", 1),
    ("R", "HH", "FIRST", "ɹ", "h", 2), ("HH", "R", "FIRST", "h", "ɹ", 2), ("HH", "-", "FIRST", "h", "", 1), ("T", "CH", "FRONT", "t", "tʃ", 2), ("D", "JH", "FRONT", "d", "dʒ", 2),
    ("UH", "UW", "STRESS", "ʊ", "uː", 1.5), ("UW", "UH", "STRESS", "uː", "ʊ", 1), ("AH", "AA", "STRESS", "ʌ", "ɑː", 1), ("AH", "OW", "STRESS", "ʌ", "əʊ", 1), ("ER", "OW", "STRESS", "ɜː", "əʊ", 1), ("ER", "EH", "STRESS", "ɜː", "ɛ", 1),
    ("NG", "N", "LAST", "ŋ", "n", 1), ("N", "M", "LAST", "n", "m", 1), ("M", "N", "LAST", "m", "n", 1.5), ("M", "-", "LAST", "m", "", 1.5), ("N", "-", "LAST", "n", "", 1.5), ("L", "UW", "LAST", "l", "uː", 1.5), ("L", "OW", "LAST", "l", "əʊ", 1),
    ("Z", "S", "LAST", "z", "s", 1), ("SH", "CH", "ANY", "ʃ", "tʃ", 1), ("CH", "SH", "ANY", "tʃ", "ʃ", 1), ("V", "F", "LAST", "v", "f", 1), ("V", "B", "ANY", "v", "b", .5), ("OW", "AA", "STRESS", "əʊ", "ɔː", 1), ("EY", "EH", "STRESS", "eɪ", "ɛ", 1),
    ("Y", "JH", "FIRST", "j", "dʒ", .5), ("W", "-", "FIRST", "w", "", 1), ("K", "-", "LAST", "k", "", .5),
    ("S", "+", "CLUSTER", "s", "ɪs", 2), ("*", "+", "LAST", "", "i", 2),
    # "Znow", "zmall": Portuguese lends its voice to an S before M, N and L. In the hand transcriptions of the Speech Accent
    # Archive 33 Brazilians do it in 39% of the cases, and 185 natives never.
    ("S", "Z", "HUMMING", "s", "z", 2),
    ("TH", "S", "INNER", "θ", "s", .5), ("TH", "F", "INNER", "θ", "f", .5), ("TH", "T", "INNER", "θ", "t", .5), ("DH", "D", "INNER", "ð", "d", .8), ("DH", "Z", "INNER", "ð", "z", .4),
    ("TH", "S", "LAST", "θ", "s", .5), ("TH", "F", "LAST", "θ", "f", .5), ("TH", "T", "LAST", "θ", "t", .5),
]
# Rows that came later draw their own luck, so that the older ones keep their sentences and their voices.
LATER = {"S>Z@HUMMING"} | {f"{s}>{b}@{w}" for s, b in (("TH", "S"), ("TH", "F"), ("TH", "T"), ("DH", "D"), ("DH", "Z")) for w in ("INNER", "LAST")}
# The voices say "sheep" for "ship" with a long vowel; Brazilians say a short one, which is harder to tell. Those are extra
# examples of the same habit: the limits have to cope with them, and the report counts them apart, as "IH>IY@STRESS, short".
SHORT = {"IH>IY@STRESS": "i"}
LONE = {"ɪ": r"(?<![eaɔ])ɪ(?!ə)", "ʊ": r"(?<![əa])ʊ(?!ə)", "t": r"t(?!ʃ)", "d": r"d(?!ʒ)", "ʃ": r"(?<!t)ʃ", "ɛ": r"ɛ(?!ə|ː)", "i": "i"}
AMERICAN = dict(zip("AA AE AH AO AW AY EH ER EY IH IY OW OY UH UW B CH D DH F G HH JH K L M N NG P R S SH T TH V W Y Z ZH".split(),
                    "ɑː æ ə ɔː aʊ aɪ ɛ ɚ eɪ ɪ i oʊ ɔɪ ʊ uː b tʃ d ð f ɡ h dʒ k l m n ŋ p ɹ s ʃ t θ v w j z ʒ".split()))
SMALL = set("the a an and to of in on at for from with is are was were be been am do does did have has had can could will would should may might must i you he she it we they me him her us them my your his its our "
            "their this that these those as or but if so not than then there what who when where which how why all some any no up out by into about".split())
# "in the", "is there": natives let the TH melt into these, and the app does not judge it there.
MELTING = set("T D N L S Z TH DH SH CH JH".split())
# "Fresh snow", "these small ones": the two hiss as one, and the voice of the S is not judged after them.
HISSING = set("S Z SH CH JH".split())


def unjudged(place, name, before):
    """Where the app lets a habit pass whatever was heard, see Habits.kt. [place] in the word, as the bench writes it."""
    return place == "0" and (name.startswith("DH") and before in MELTING or name.endswith("@HUMMING") and before in HISSING)


SOUNDS = G.PHONES + ["AO", "ZH"]
DIMENSIONS = ("overall", "pronunciation", "fluency", "melody")


def name(h):
    return f"{h[0]}>{h[1]}@{h[2]}"


def spelled(path):
    """word -> pronunciations as [phone, stress] with the 41 sounds of the dictionary."""
    lex = {}
    for l in gzip.open(path).read().decode().splitlines():
        w, _, p = l.split("\t")
        lex[w] = []
        for s in p.split("|"):
            out = []
            for c in s:
                if c.isdigit():
                    out[-1][1] = int(c)
                else:
                    out.append([SOUNDS[ord(c) - 64], -1])
            lex[w].append(out)
    return lex


def lexicon(path):
    """The same with the 39 sounds the models know."""
    return {w: [[[G.norm_phone(p), s] for p, s in v] for v in all_] for w, all_ in spelled(path).items()}


def flat(words):
    seq, at = [], []
    for w in words:
        at.append(len(seq))
        seq += [p for p, _ in w]
    return seq, at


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
        if p != c or where == "LAST" and not last or where == "FIRST" and not first or where == "INNER" and (first or last) or where == "STRESS" and s < 1:
            continue
        if where == "FRONT" and (last or ph[i + 1][0] not in ("IY", "IH")):
            continue
        if where == "CLUSTER" and not (first and len(ph) > 2 and ph[1][0] in "T P K M N L W".split()):
            continue
        if where == "HUMMING" and not (first and len(ph) > 1 and ph[1][0] in ("M", "N", "L")):
            continue
        if where == "LAST" and h[1] == "-" and len(ph) < 3:
            continue
        out.append(i)
    return out


# ---------------------------------------------------------------------------------- recordings

def room(x, rng):
    """A phone on the table: some echo, another microphone, some noise."""
    from scipy.signal import fftconvolve

    if rng.random() < .7:
        t = np.arange(int(16000 * rng.uniform(.08, .35))) / 16000
        h = rng.standard_normal(len(t)) * np.exp(-t * rng.uniform(18, 70)) * rng.uniform(.03, .2)
        h[0] = 1
        x = fftconvolve(x, h)[:len(x)]
    f = np.fft.rfft(x)
    w = np.linspace(0, 8, len(f))
    g = rng.uniform(-6, 6) * (w / 8 - .5) + rng.uniform(-5, 5) * np.exp(-((w - rng.uniform(.3, 7)) / rng.uniform(.4, 1.5)) ** 2)
    x = np.fft.irfft(f * 10 ** (g / 20), len(x))
    white = np.fft.rfft(rng.standard_normal(len(x)))
    noise = np.fft.irfft(white / np.maximum(np.linspace(0, 8, len(white)), .06) ** rng.uniform(.2, .9), len(x))
    return x + noise / noise.std() * np.sqrt((x ** 2).mean()) * 10 ** (-rng.uniform(14, 32) / 20)


def small(x):
    """The same person with a shorter vocal tract and a higher voice, like a child of about ten."""
    from scipy.signal import resample_poly

    return resample_poly(x, 5, 6)


class Shelf:
    """One folder of recordings with its list."""

    def __init__(self, out):
        from scipy.io import wavfile

        os.makedirs(out, exist_ok=True)
        self.out, self.write, self.n = out, wavfile.write, 0
        self.list = open(os.path.join(out, "list.jsonl"), "w", encoding="utf8")

    def add(self, x, text, **truth):
        x = np.asarray(x, np.float64)
        x = x / max(1.0, np.abs(x).max() / .97)
        self.n += 1
        f = f"{self.n:05d}.wav"
        self.write(os.path.join(self.out, f), 16000, np.clip(np.round(x * 32767), -32768, 32767).astype(np.int16))
        self.list.write(json.dumps({"id": f"{os.path.basename(self.out)}-{self.n}", "wav": f, "text": text, **truth}) + "\n")

    def close(self):
        self.list.close()
        print(self.n, "recordings in", self.out)


def natives(root, lexpath, out, count, shard, shards):
    import soundfile as sf

    lex, items = lexicon(lexpath), []
    for f in sorted(glob.glob(os.path.join(root, "**", "*.trans.txt"), recursive=True)):
        for l in open(f):
            u, t = l.strip().split(" ", 1)
            w = t.lower().split()
            if 4 <= len(w) <= 30 and all(x in lex for x in w):
                items.append((os.path.join(os.path.dirname(f), u + ".flac"), t.lower()))
    random.Random(4).shuffle(items)
    shelf = Shelf(out)
    for n, (f, t) in list(enumerate(items[:count]))[shard::shards]:
        x, _ = sf.read(f, dtype="float64")
        if len(x) > 13 * 16000:
            continue
        rng = np.random.default_rng(n)
        style = ("clean", "room", "small")[n // shards % 3]
        shelf.add({"clean": lambda: x, "room": lambda: room(x, rng), "small": lambda: small(x)}[style](), t, kind="native", style=style, child=style == "small", who=os.path.basename(f).split("-")[0], session=os.path.basename(f).split("-")[1], part=re.search(r"(?:dev|test|train)-[a-z]+(?:-\d+)?", f.replace(os.path.basename(f), ""))[0])
    shelf.close()


def british(ph):
    """An R survives only before a vowel."""
    return [q for i, q in enumerate(ph) if not (q[0] == "R" and i > 0 and ph[i - 1][0] in VOWELS and (i + 1 == len(ph) or ph[i + 1][0] not in VOWELS))]


def say_american(ph, calm):
    """One spelling for each sound, in the alphabet of the American voices."""
    out = []
    for i, (p, s) in enumerate(ph):
        t = {"AH": "ʌ", "ER": "ɜː", "IY": "iː"}.get(p, AMERICAN[p]) if s > 0 else AMERICAN[p]
        if p == "T" and 0 < i < len(ph) - 1 and ph[i - 1][0] in VOWELS | {"R"} and ph[i + 1][0] in VOWELS and ph[i + 1][1] <= 0:
            t = "ɾ"
        out.append(("ˈ" if s == 1 and not calm else "ˌ" if s == 2 else "") + t)
    return out


def swaps(voice, folder, british_lexicon, lexpath, bank, out, part, shard, shards):
    import sherpa_onnx as so
    from scipy.signal import resample_poly

    full, lex = spelled(lexpath), lexicon(lexpath)
    us = voice == "american"
    say = {l.split(" || ")[0]: l.split(" || ")[1].replace(" ", "") for l in open(british_lexicon, encoding="utf8").read().splitlines()}
    if us:
        say = {w: "".join(say_american(v[0], w in SMALL)) for w, v in full.items()}
    sents = [l.split("\t")[5] for l in gzip.open(bank).read().decode().splitlines() if not l.startswith("#")]
    sents = [s for i, s in enumerate(sents) if i % 2 == (part == "check")]
    rng = random.Random(f"{voice} {part} {shard}")
    rng.shuffle(sents)
    each = 30 if part == "fit" else 24

    def change(h, q, way=None):
        """The word with its one sound changed, or None when that is not possible or still good English. way: say it like this instead."""
        ph = lex[q][0] if us else british(lex[q][0])
        p = places(h, ph)
        if len(p) != 1 or (h[0], q) in {("IH", "been"), ("DH", "with"), ("TH", "with")}:
            return None
        # "e", "yuh", "ov": these changes make another good way to say a little word.
        if q in SMALL and h[:2] in {("HH", "-"), ("AH", "AA"), ("AH", "OW"), ("UW", "UH")} or q not in SMALL and len(lex[q]) > 1:
            return None
        if h[0] == "*":
            return p[0], say[q] + "i"
        if h[2] == "CLUSTER":
            return p[0], "ɪ" + say[q]
        if us:
            parts = say_american(full[q][0], q in SMALL)
            mark = parts[p[0]][:1] if parts[p[0]][:1] in "ˈˌ" else ""
            new = way or ("" if h[1] == "-" else {"IY": "iː"}.get(h[1], AMERICAN.get(h[1], "")))
            return p[0], "".join(parts[:p[0]] + [mark + new] + parts[p[0] + 1:])
        hits = [m.start() for m in re.finditer(LONE.get(h[3], re.escape(h[3])), say[q])]
        if h[2] == "LAST":
            hits = [a for a in hits if a + len(h[3]) == len(say[q])]
        return (p[0], say[q][:hits[0]] + (way or h[4]) + say[q][hits[0] + len(h[3]):]) if len(hits) == 1 else None

    jobs, extra = [], []
    todo = [(h, l) for h in HABITS for l in (False, True)][shard::shards]
    for h, little, way in [(h, l, None) for h, l in todo] + [(h, l, SHORT[name(h)]) for h, l in todo if name(h) in SHORT]:
        got, luck = 0, random.Random(f"{name(h)} {way} {voice} {part} {shard} {little}") if way or name(h) in LATER else rng
        for s in sents:
            w = re.findall(r"[a-z]+(?:'[a-z]+)?", s.lower())
            if got >= each:
                break
            if not 4 <= len(w) <= 9 or any(x not in lex or x not in say for x in w):
                continue
            opts = []
            for k, q in enumerate(w):
                if (q in SMALL) != little or k == len(w) - 1 and h[2] == "LAST" and h[1] == "-":
                    continue
                if h[0] == "DH" and k > 0 and lex[w[k - 1]][0][-1][0] in MELTING and lex[q][0][0][0] == "DH":
                    continue
                new = change(h, q, way)
                if new:
                    opts.append((k, new))
            if opts:
                k, (i, new) = luck.choice(opts)
                fake = "zq" + "".join(chr(97 + (len(extra) // 26 ** e) % 26) for e in range(3))
                extra.append(f"{fake} || {' '.join(new)}")
                jobs.append((h, little, w, k, i, fake, way))
                got += 1
    mine = os.path.join(folder, f"lexicon-{part}-{shard}.txt")
    used = sorted({q for j in jobs for q in j[2]})
    open(mine, "w", encoding="utf8").write("\n".join([f"{q} || {' '.join(say[q])}" for q in used] + extra) + "\n")
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, vits=so.OfflineTtsVitsModelConfig(
        model=glob.glob(os.path.join(folder, "*.onnx"))[0], tokens=os.path.join(folder, "tokens.txt"), lexicon=mine))))
    speakers = [i for i in range(tts.num_speakers) if i % 2 == (part == "check")]
    shelf = Shelf(out)
    for n, (h, little, w, k, i, fake, way) in enumerate(jobs):
        sid, disturbed = rng.choice(speakers), rng.random() < .5
        for good in (True, False):
            o = tts.generate(" ".join(w if good else w[:k] + [fake] + w[k + 1:]) + ".", sid=sid, speed=rng.uniform(.85, 1.05))
            x = resample_poly(np.asarray(o.samples, np.float64), 16000 // 50, o.sample_rate // 50)
            if disturbed:
                x = room(x, np.random.default_rng(n))
            shelf.add(x, " ".join(w), kind="swap", voice=voice, good=good, habit=name(h), little=little, word=k, place=i, style="room" if disturbed else "clean", who=str(sid), part=part, **({"short": True} if way else {}))
    shelf.close()


def learners(root, out, shard, shards, part="test"):
    """The people of "train" make the ruler of the marks (spread.py), those of "test" are the exam: nobody is in both."""
    import soundfile as sf

    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    age = {k: float(v) for k, v in (l.split() for l in open(os.path.join(root, part, "spk2age")))}
    spk = dict(l.split() for l in open(os.path.join(root, part, "utt2spk")))
    shelf = Shelf(out)
    for l in open(os.path.join(root, part, "wav.scp")).read().splitlines()[shard::shards]:
        u, f = l.split()
        x, sr = sf.read(os.path.join(root, f), dtype="float64")
        s = scores[u]
        assert sr == 16000
        shelf.add(x, " ".join(w["text"].lower() for w in s["words"]), kind="learner", who=spk[u], part=part, child=age[spk[u]] <= 15, marks={"overall": s["total"], "pronunciation": s["accuracy"], "fluency": s["fluency"], "melody": s["prosodic"]},
                  truth=[[[re.sub(r"\d", "", p) for p in w["phones"]], w["phones-accuracy"], w["accuracy"]] for w in s["words"]])
    shelf.close()


# ---------------------------------------------------------------------------------- limits

def candidates(out):
    rows = [{"sound": h[0], "becomes": None if h[1] == "-" else h[1], "where": h[2], "little": l, "limit": 1e9, "sure": 1e9} for h in HABITS if h[1] != "+" for l in (False, True)]
    json.dump({"habits": rows, "vowelBefore": {"limit": 1e9, "sure": 1e9}, "vowelAfter": {"limit": 1e9, "sure": 1e9}, "ear": {"weight": 1, "floor": .02}}, open(out, "w"))


def results(folders):
    for d in folders:
        items = {}
        for l in open(os.path.join(d, "list.jsonl"), encoding="utf8"):
            r = json.loads(l)
            items[r["id"]] = r
        for l in open(os.path.join(d, "heard.jsonl"), encoding="utf8"):
            r = json.loads(l)
            yield items[r["id"]], r


def evidence(folders):
    """key -> values for natives, for natives with the voice of a child, for right synthetic speech and for slips; and how many words."""
    out = {k: collections.defaultdict(list) for k in ("native", "small", "good", "bad")}
    words = collections.Counter()
    for item, row in results(folders):
        if row.get("why") or item["kind"] == "learner":
            continue
        group = ("small" if item["style"] == "small" else "native") if item["kind"] == "native" else "good" if item["good"] else "bad"
        said = row["words"]
        if len(said) != len(item["text"].split()):
            continue
        for k, w in enumerate(said):
            if group == "bad" and k != item["word"]:
                continue
            words[group] += 1
            for s in w["slips"]:
                p, h, before, *v = s.split()
                if unjudged(p, h, before) or group == "bad" and h != item["habit"]:
                    continue
                out[group][h, w["little"]].append([float(t) for t in v])
            for h, v in (("S>+@CLUSTER", w.get("before")), ("*>+@LAST", w.get("after"))):
                if v is not None and (group != "bad" or h == item["habit"]):
                    out[group][h, False].append([v])
    return out, words


def balance(slips, calm):
    """How much the second ear counts for one habit, and under which probability it only guesses: what finds most slips
    while 0.2%, 0.5%, 1%, 2% and 5% of the calm sounds pass. One weight for all lets the habits where the first ear
    is the better judge pay for the others. values(rows, weight, floor) gives the evidence."""
    def found(w, f):
        c = values(calm, w, f)
        return np.mean([smooth(values(slips, w, f), np.quantile(c, 1 - q))[0] for q in (.002, .005, .01, .02, .05)])
    if len(slips[0]) < 3:  # a missing sound: the second ear has no say
        return None
    return max(((w, f) for w in (1, 2, 4, 8, 16) for f in (.0005, .002, .005, .02, .05)), key=lambda t: found(*t))


def values(rows, w, f):
    a = np.asarray(rows, float).reshape(len(rows), -1)
    return a[:, 0] if a.shape[1] < 3 else a[:, 0] + w * np.log((np.exp(a[:, 2]) + f) / (np.exp(a[:, 1]) + f))


# Share of the words of calm speech that all habits together may mark, counted on the safe side: every
# value could have come out one unit higher, and the worse of real and synthetic voices counts. On
# real native speakers a quarter of this is seen.
MAYBE, SURE = float(os.environ.get("MAYBE", .04)), float(os.environ.get("SURE", .01))

# And no sound of real natives may be doubted more often than this in any place of a word, however rare it is: whoever trains
# the TH of "month" says it twenty times in a lesson, and does not care how rare it is in books. All the habits of a sound
# share it: when each of the three of TH had it for itself, natives lost 7% at the end of words instead of 5% at most.
OFTEN, OFTEN_SURE = float(os.environ.get("OFTEN", .03)), float(os.environ.get("OFTEN_SURE", .01))


def smooth(v, t):
    """Share of values above t if every value could have come out one unit higher or lower."""
    return (1 / (1 + np.exp(-1.7 * np.clip(np.asarray(v)[None, :] - np.atleast_1d(t)[:, None], -30, 30)))).mean(1)


def decide(out, folders):
    ev, words = evidence(folders)
    typical = {name(h): h[5] for h in HABITS}
    keys = [k for k in ev["bad"] if len(ev["bad"][k]) >= 20 and len(ev["native"][k]) + len(ev["good"][k]) >= 40]
    print("calm words:", words["native"], "native,", words["good"], "synthetic; slips:", words["bad"], "| habits with enough examples:", len(keys), "of", len(ev["bad"]))

    def curves(w, f, own=None):
        """For each habit: possible limits, slips found and false alarms per spoken word. own: habits with a balance of their own."""
        res = {}
        for k in keys:
            mine = own[k] if own else (w, f)
            b = values(ev["bad"][k], *mine)
            t = np.quantile(b, np.linspace(.02, .9, 45))
            t = np.r_[t, t[-1] + 2, t[-1] + 5]
            alarm, often = np.zeros(len(t)), np.zeros(len(t))
            for g in ("native", "good"):
                if ev[g][k]:
                    a = smooth(values(ev[g][k], *mine), t)
                    alarm = np.maximum(alarm, a * len(ev[g][k]) / words[g])
                    if g == "native" and len(ev[g][k]) >= 40:
                        often = a
            res[k] = t, smooth(b, t), alarm, often
        return res

    def share(c, budget, most):
        """One price for every false alarm, so that all habits together stay within the budget; and none of them above its own ceiling."""
        crowd = collections.Counter((k[0].split(">")[0], k[0].split("@")[1], k[1]) for k in c)

        def buy(price):
            pick = {k: int(np.argmax(np.where(often <= most / crowd[k[0].split(">")[0], k[0].split("@")[1], k[1]], typical[k[0]] * found - price * alarm, -1e9 - often))) for k, (t, found, alarm, often) in c.items()}
            return pick, sum(c[k][2][i] for k, i in pick.items())
        lo, hi = 1e-3, 1e6
        for _ in range(50):
            price = math.sqrt(lo * hi)
            lo, hi = (price, hi) if buy(price)[1] > budget else (lo, price)
        pick, total = buy(hi)
        return pick, total, sum(typical[k[0]] * c[k][1][i] for k, i in pick.items()) / sum(typical[k[0]] for k in pick)

    best = None
    for f in (.005, .02, .05, .1):
        for w in (0, .5, 1, 1.5, 2, 3, 4):
            c = curves(w, f)
            s = share(c, MAYBE, OFTEN)[2]
            if best is None or s > best[0]:
                best = s, w, f
            if f == .02:
                print(f"second ear counts {w}: {100 * s:.1f}% of the slips found")
    s, w, f = best
    print(f"the same weight for all, {w} with floor {f}: {100 * s:.1f}% found")
    own = {k: balance(ev["bad"][k], ev["native"][k] + ev["good"][k]) for k in keys}
    trust = {k: t or (w, f) for k, t in own.items()}
    c = curves(w, f, trust)
    maybe, total, s = share(c, MAYBE, OFTEN)
    sure, total_sure, s_sure = share(c, SURE, OFTEN_SURE)
    print(f"each habit its own: {100 * s:.1f}% found with alarms in {100 * total:.2f}% of the words; sure: {100 * s_sure:.1f}% with {100 * total_sure:.2f}%")
    rows, ends = [], {k: {"limit": -2.0, "sure": 1.0} for k in ("vowelBefore", "vowelAfter")}
    print(f"{'habit':16s} {'where':7s} {'calm':>6s} {'slips':>5s} | limit  found alarms/1000 words, of the native sounds |  sure  found | weight floor")
    for h in HABITS:
        for little in (False, True):
            k = name(h), little
            if k not in c:
                continue
            t, found, alarm, often = c[k]
            i, j = maybe[k], max(sure[k], maybe[k])
            print(f"{k[0]:16s} {'little' if little else 'other':7s} {len(ev['native'][k]) + len(ev['good'][k]):6d} {len(ev['bad'][k]):5d} | {t[i]:6.2f} {100 * found[i]:4.0f}% {1000 * alarm[i]:6.2f} {100 * often[i]:5.1f}% | {t[j]:6.2f} {100 * found[j]:4.0f}% | {'%5g %g' % own[k] if own[k] else ''}")
            if h[1] == "+":
                ends["vowelBefore" if h[2] == "CLUSTER" else "vowelAfter"] = {"limit": round(float(t[i]), 2), "sure": round(float(t[j]), 2)}
            elif found[i] >= .15:
                rows.append({"sound": h[0], "becomes": None if h[1] == "-" else h[1], "where": h[2], "little": little, "limit": round(float(t[i]), 2), "sure": round(float(t[j]), 2), "found": round(float(found[i]), 3),
                             **({"ear": {"weight": own[k][0], "floor": own[k][1]}} if own[k] else {})})
    if words["small"]:
        for title, pick in (("maybe", maybe), ("sure", sure)):
            n = sum(int((values(ev["small"][k], *trust[k]) > c[k][0][i]).sum()) for k, i in pick.items() if ev["small"][k])
            print(f"with the voice of a child, {title}: alarms in {100 * n / words['small']:.2f}% of {words['small']} words")
    os.makedirs(out, exist_ok=True)
    json.dump({"habits": rows, **ends, "ear": {"weight": w, "floor": f}}, open(os.path.join(out, "habits.json"), "w"), indent=1)
    print("kept", len(rows), "rows;", ends)


def renew(today, fresh, out, *which):
    """Only some rows of the app are set again, for example TH@LAST; all the others stay as they were examined.

    Every fit draws other voices, and so it moves all the limits a little: two fits with the same code found 43% and 39% of
    the slips in little words. Whoever repairs one habit should not draw lots for the other sixty."""
    a, b = (json.load(open(p, encoding="utf8")) for p in (today, fresh))
    which = {tuple(w.split("@")) for w in which}
    for r in a["habits"]:
        # What was said of a sound anywhere in a word holds for its beginning, where nearly all of the examples were.
        if r["where"] == "ANY" and any(s == r["sound"] for s, _ in which):
            r["where"] = "FIRST"
    kept = [r for r in a["habits"] if (r["sound"], r["where"]) not in which]
    new = [{**r, **({"ear": r.get("ear") or b["ear"]} if r["becomes"] else {})} for r in b["habits"] if (r["sound"], r["where"]) in which]
    json.dump({**a, "habits": kept + new}, open(out, "w"), indent=1)
    print("kept", len(kept), "rows, set again:", ", ".join(f"{r['sound']}>{r['becomes']}@{r['where']}" for r in new))


# ---------------------------------------------------------------------------------- counting

def report(out, folders):
    R = {}
    calm = collections.defaultdict(lambda: collections.Counter())
    blame = collections.defaultdict(collections.Counter)
    slips = collections.defaultdict(collections.Counter)
    marks = collections.defaultdict(list)
    placed = collections.defaultdict(lambda: [0, 0])
    refused = collections.Counter()
    pairs = collections.defaultdict(list)
    for item, row in results(folders):
        kind = item["kind"]
        group = f"natives, {item['style']}" if kind == "native" else ("learners, children" if item["child"] else "learners, adults") if kind == "learner" else f"synthetic {item['voice']}, " + ("right" if item["good"] else "one slip")
        refused[group, row.get("why") or "judged"] += 1
        if row.get("why"):
            continue
        for k in DIMENSIONS:
            marks[group, k].append((row[k], 10 * item["marks"][k] if kind == "learner" else 0))
        w = row["words"]
        if len(w) != len(item["text"].split()):
            refused[group, "other words"] += 1
            continue
        if kind == "native" or kind == "swap" and item["good"]:
            c = calm[group]
            for q in w:
                for i, s in enumerate(q["sounds"]):
                    p = placed["natives" if kind == "native" else "synthetic", s.split()[0], "first" if i == 0 else "last" if i == len(q["sounds"]) - 1 else "inner"]
                    p[0] += 1
                    p[1] += not s.split()[2].startswith("GOOD")
                c["words"] += 1
                c["said"] += bool(q["said"])
                c["sure"] += any(s.endswith("!") for s in q["said"])
                c["hard"] += bool(q["hard"])
                for s in q["said"]:
                    blame[group][s] += 1
                for way in ("us", "uk"):
                    c[way + " words"] += q.get(way) is not None
                    c[way] += bool(q.get(way))
                    for s in q.get(way) or []:
                        blame[group, way][s.rstrip("!")] += 1
            c["sentences"] += 1
            c["clean sentences"] += not any(q["said"] for q in w)
            c["no sure alarm"] += not any(s.endswith("!") for q in w for s in q["said"])
        elif kind == "swap":
            q, h = w[item["word"]], item["habit"]
            for key in ((h + ", short", item["little"]),) if item.get("short") else ((h, item["little"]), ("all", item["little"]), ("all " + item["voice"], None)):
                c = slips[key]
                c["n"] += 1
                c["said"] += bool(q["said"])
                c["sure"] += any(s.endswith("!") for s in q["said"])
                c["hard"] += bool(q["hard"])
                to = h.split(">")[1].split("@")[0]
                sound = q["sounds"][item["place"]].split() if item["place"] < len(q["sounds"]) else ["", "", "", "-"]
                c["named"] += to not in "+-" and sound[-1] == to or to == "-" and sound[2].startswith("MISSING") or to == "+" and any(s.startswith("snd.extra") for s in q["said"])
        else:
            for q, (ph, acc, _) in zip(w, item["truth"]):
                s = [t.split() for t in q["sounds"]]
                if [t[0] for t in s] == [G.norm_phone(p) for p in ph]:
                    pairs[group] += [(a, t[2].rstrip("!") != "GOOD", t[2].endswith("!") and t[2] != "GOOD!", t[0]) for a, t in zip(acc, s)]
    pct = lambda a, b: round(100 * a / max(b, 1), 2)  # noqa: E731
    R["refused"] = {f"{g}: {w}": n for (g, w), n in sorted(refused.items())}
    R["marks"] = {}
    for (g, k), v in marks.items():
        a, b = np.asarray(v, float).T
        row = R["marks"].setdefault(g, {})
        row[k] = "p10 {:.0f}, median {:.0f}, p90 {:.0f}".format(*np.percentile(a, [10, 50, 90]))
        if b.any():
            row[k] += "; experts p10 {:.0f}, median {:.0f}, p90 {:.0f}, correlation {:.2f}".format(*np.percentile(b, [10, 50, 90]), np.corrcoef(a, b)[0, 1])
    R["false alarms"] = {g: {"words": c["words"], "words marked %": pct(c["said"], c["words"]), "words marked for sure %": pct(c["sure"], c["words"]), "words marked in advanced %": pct(c["hard"], c["words"]),
                             "sentences without any mark %": pct(c["clean sentences"], c["sentences"]), "sentences without a sure mark %": pct(c["no sure alarm"], c["sentences"]),
                             "most": dict(blame[g].most_common(8))} for g, c in calm.items()}
    # The same good recordings, judged as three learners would ask for it: a preference for one accent is not a mistake in the other.
    R["by accent asked for"] = {g: {"any": pct(c["said"], c["words"]), "american": pct(c["us"], c["us words"]), "british": pct(c["uk"], c["uk words"]),
                                    "most, american": dict(blame[g, "us"].most_common(5)), "most, british": dict(blame[g, "uk"].most_common(5))} for g, c in calm.items() if c["us words"]}
    R["slips"] = {f"{h}{'' if l is None else ' (little word)' if l else ''}": {"n": c["n"], "found %": pct(c["said"], c["n"]), "sure %": pct(c["sure"], c["n"]), "named %": pct(c["named"], c["n"]), "found in advanced %": pct(c["hard"], c["n"])}
                  for (h, l), c in sorted(slips.items(), key=lambda t: (not t[0][0].startswith("all"), str(t[0])))}
    R["experts"] = {}
    for g, v in pairs.items():
        a, said, sure, sound = (np.asarray(t) for t in zip(*v))
        bad, off = a < .75, a < 1.5
        R["experts"][g] = {"sounds": len(a), "wrong for the experts %": pct(bad.sum(), len(a)), "marked %": pct(said.sum(), len(a)), "marked and wrong %": pct((said & bad).sum(), said.sum()), "marked and not perfect %": pct((said & off).sum(), said.sum()),
                           "wrong and marked %": pct((said & bad).sum(), bad.sum()), "right but marked %": pct((said & ~bad).sum(), (~bad).sum()), "sure and wrong %": pct((sure & bad).sum(), sure.sum()), "sure and not perfect %": pct((sure & off).sum(), sure.sum())}
    R["good sounds marked, by place"] = {g: {f"{s} {w}": {"n": n, "%": pct(k, n)} for (h, s, w), (n, k) in sorted(placed.items(), key=lambda t: -t[1][1] / t[1][0]) if h == g and n >= 40 and k} for g in ("natives", "synthetic")}
    # Each sound by itself: what holds for all of them together may hold for none of them.
    R["by sound"] = {}

    def share(k, n):
        """The share and its interval of 95% (Wilson): with few cases it is wide, and says so."""
        if n == 0:
            return None
        p, z = k / n, 1.96
        c, h = (p + z * z / 2 / n) / (1 + z * z / n), z * np.sqrt(p * (1 - p) / n + z * z / 4 / n / n) / (1 + z * z / n)
        return [round(100 * float(x), 1) for x in (p, max(0, c - h), min(1, c + h))]
    for g, v in pairs.items():
        a, said, _, sound = (np.asarray(t) for t in zip(*v))
        bad = a < .75
        rows = {}
        for ph in sorted(set(sound)):
            m = sound == ph
            tp, fp, fn, tn = (int((x & m).sum()) for x in (said & bad, said & ~bad, ~said & bad, ~said & ~bad))
            rows[str(ph)] = {"n": int(m.sum()), "tp fp fn tn": [tp, fp, fn, tn], "precision %": share(tp, tp + fp), "recall %": share(tp, tp + fn), "false alarms %": share(fp, fp + tn)}
        R["by sound"][g] = rows
    json.dump(R, open(out, "w"), indent=1)
    print(json.dumps({k: v for k, v in R.items() if k not in ("by sound", "good sounds marked, by place")}, indent=1))
    for g, rows in R["good sounds marked, by place"].items():
        print(f"good sounds of {g} that were marked:", "; ".join(f"{k} {v['%']}% of {v['n']}" for k, v in list(rows.items())[:24]))
    for g, rows in R["by sound"].items():
        print(g)
        for ph, r in sorted(rows.items(), key=lambda t: -(t[1]["tp fp fn tn"][0] + t[1]["tp fp fn tn"][2])):
            print(f"  {ph:4s} n {r['n']:5d}, tp fp fn tn {r['tp fp fn tn']}, precision {r['precision %']}, recall {r['recall %']}, false alarms {r['false alarms %']}")


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "candidates":
        candidates(a[1])
    elif a[0] == "natives":
        natives(a[1], a[2], a[3], int(a[4]), int(a[5]), int(a[6]))
    elif a[0] == "swaps":
        swaps(*a[1:8], int(a[8]), int(a[9]))
    elif a[0] == "learners":
        learners(a[1], a[2], int(a[3]), int(a[4]), *a[5:6])
    elif a[0] == "decide":
        decide(a[1], a[2:])
    elif a[0] == "renew":
        renew(*a[1:])
    else:
        report(a[1], a[2:])
