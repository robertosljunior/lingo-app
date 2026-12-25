"""Does every voice of the app say words as the app teaches them? What it says wrongly it may not be the example for (V05-20).

usage: python voice_check.py lists <british.txt> <american.txt> <taught folder> <out.json>
       python voice_check.py say <voice> <folder of the models> <british.txt> <american.txt> <taught folder> <out folder>
       python voice_check.py hear <folder of say> <phone model> <lexicon.bin> <parakeet folder> <out.json>
       python voice_check.py keep <folder of say> <folder for people>
       python voice_check.py decide <lists.json> <folder with the *.json of hear> <voice-blocks.txt>
       python voice_check.py focus <voice> <folder of the models> <british.txt> <american.txt> <taught folder> <parakeet folder>

<taught folder> is written by the app itself (core/bench/SayingBench.kt): which syllable of each word its screens show as strong, and
sentences in which a word has to be read in one of two ways. A <voice> is a person of the app with the voice of Voices.kt ("olivia"),
with the new one of Timbre.kt ("phonon:olivia"), or any of the new ones ("phonon:<voice id>").

Three things are asked, by different means, because none of them may judge alone:
  * what the word lists of the voices say. They are followed to the letter, so nothing has to be heard: a strong syllable in another
    place, or "live" with the sound of the adjective where the verb is meant. This settles the voices that read lists. For what has
    two readings the app writes a word of its own (core/voice/WordList.kt), and the voices are heard with it;
  * what the sound says, for the voices that read letters by themselves: which of the two readings the phoneme recogniser finds the
    likelier, and by what the strong syllable stands out from the others: length, loudness, height, brightness, fullness;
  * which words another network understands: one that is missing, or "can" where "can't" was written.
What a wrong reading looks like in the sound of one sentence is not known beforehand. So the voices that read lists are also told to
say every sentence twice more, with its word as it should be and as it should not ("PAper", "paPER"), and the ruler learns from
these pairs. It is tried on what other such voices say by themselves, where the list tells the truth, and the table says how often
it was right. What is unsure is left alone.

A voice that reads letters is another kind of voice, so there is a control on these themselves: a common noun ("a REcord") is hardly
ever read as the verb, and a common word ("water") has its strong syllable where it belongs. What is called wrong there is mostly an
alarm of the ruler. So the limit for readings is moved until one common noun in a hundred is called wrong. Strong syllables of such
voices are only written down for people to listen to: too few of the wrong ones are found, and half of the finds are alarms. People have to listen to what is blocked as well, and to a part of what is not: this only finds where to begin.

No two exams find the same: what lies near the limit is over it today and under it tomorrow, and a voice says a sentence anew each
time. So what an earlier exam found (it is read from <voice-blocks.txt> before that is written anew) stays on the list until every take
of this one is right. It also leaves with the voice, when nobody in the app has that any more. And the list names the sound of every
voice that was examined, in the words of the app: a voice that sounds in another way since then was not examined.
"""
from __future__ import annotations

import collections
import glob
import hashlib
import json
import os
import re
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ctc_gop as G  # noqa: E402
import habits as H  # noqa: E402
import voice_audit as A  # noqa: E402

SR = 16000
TOLD = ("right", "wrong")
WORD = re.compile(r"[^\W\d_]+(?:['’][^\W\d_]+)*")
NUCLEUS = re.compile("aɪ|aʊ|eɪ|oʊ|əʊ|ɔɪ|[iuɑɔɜoeaæɛɪʊʌəɐɒᵻɚ]ː?")
# From the marks of the voices to the sounds of the dictionary; the longest first.
SOUNDS = sorted({"tʃ": "CH", "dʒ": "JH", "aɪ": "AY", "aʊ": "AW", "eɪ": "EY", "oʊ": "OW", "əʊ": "OW", "ɔɪ": "OY", "iː": "IY", "uː": "UW", "ɑː": "AA", "ɔː": "AA", "ɜː": "ER", "i": "IY", "u": "UW", "ɑ": "AA", "ɔ": "AA", "ɒ": "AA",
                 "æ": "AE", "a": "AE", "ɛ": "EH", "e": "EH", "ɪ": "IH", "ʊ": "UH", "ʌ": "AH", "ə": "AH", "ɐ": "AH", "ᵻ": "IH", "ɚ": "ER", "o": "OW", "b": "B", "d": "D", "ð": "DH", "f": "F", "ɡ": "G", "g": "G", "h": "HH", "k": "K",
                 "l": "L", "m": "M", "n": "N", "ŋ": "NG", "p": "P", "ɹ": "R", "r": "R", "s": "S", "ʃ": "SH", "t": "T", "ɾ": "T", "θ": "TH", "v": "V", "w": "W", "j": "Y", "z": "Z", "ʒ": "SH", "ʔ": "T"}.items(), key=lambda q: -len(q[0]))


def plain(w):
    return w.lower().replace("’", "'")


ONES = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split()
TENS = "twenty thirty forty fifty sixty seventy eighty ninety".split()
SHORT = {"'re": " are", "'m": " am", "'ll": " will", "'ve": " have", "'d": " would"}


def number(n):
    if n < 20:
        return ONES[n]
    if n < 100:
        return TENS[n // 10 - 2] + (" " + ONES[n % 10] if n % 10 else "")
    return ONES[n // 100] + " hundred" + (" " + number(n % 100) if n % 100 else "") if n < 1000 else str(n)


def understood(text):
    """The words of a text, whichever way they are written: 40 and forty, they're and they are."""
    t = re.sub(r"\d+", lambda m: f" {number(int(m.group()))} ", plain(text).replace("%", " percent "))
    t = re.sub(r"\b(it|he|she|that|what|where|here|there|who|how)'s\b", r"\1 is", t).replace("let's", "let us").replace("cannot", "can't")
    return A.norm(re.sub(r"'(?:re|m|ll|ve|d)\b", lambda m: SHORT[m.group()], t))


def rows(path):
    lines = open(path, encoding="utf8").read().splitlines()
    head = lines[0].split("\t")
    return [dict(zip(head, l.split("\t"))) for l in lines[1:]]


def arpabet(s):
    return [(G.norm_phone(p), int(p[-1]) if p[-1].isdigit() else -1) for p in s.split()]


# ------------------------------------------------------------------------------------------ what the word lists say

def marks(path):
    return {l.split(" || ")[0]: l.split(" || ")[1].replace(" ", "") for l in open(path, encoding="utf8").read().splitlines() if " || " in l}


def strong_in(mark):
    """How many vowels come before the main accent; None when there is not exactly one accent, as in little words."""
    if mark.count("ˈ") != 1:
        return None
    return len(NUCLEUS.findall(mark.split("ˈ")[0].replace("ˌ", " ")))


def sounds_of(mark):
    out, i, m = [], 0, mark.replace("ˈ", "").replace("ˌ", "")
    while i < len(m):
        for s, p in SOUNDS:
            if m.startswith(s, i):
                out.append(p)
                i += len(s)
                break
        else:
            i += 1
    return out


def apart(a, b):
    """How many sounds are different. Vowels that only an accent tells apart cost little."""
    near = ({"AH", "IH"}, {"AH", "ER"}, {"AH", "AA"}, {"AA", "OW"}, {"IY", "IH"}, {"AE", "AH"}, {"UW", "UH"}, {"R", "ER"})
    cost = lambda x, y: 0 if x == y else .3 if {x, y} in near else 1  # noqa: E731
    d = [k * .5 for k in range(len(b) + 1)]
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i * (.5)
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + (.3 if y in ("R",) else 1), d[j - 1] + (.3 if y == "R" else 1), p + cost(x, y))
    return d[-1]


def pinned():
    """Which lists the phones read, by the first letters of their hash."""
    packs = json.load(open(os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "models.json"), encoding="utf8"))["packs"]
    return {f"words {w}": f["sha256"][:12] for p in packs for f in p["files"] for w in ("british", "american") if f["path"] == f"voices/{w}/lexicon.txt"}


def lists(british, american, taught, out):
    words, lines = rows(os.path.join(taught, "words.tsv")), rows(os.path.join(taught, "lines.tsv"))
    found = {}
    for name, path in (("words british", british), ("words american", american)):
        assert hashlib.sha256(open(path, "rb").read()).hexdigest().startswith(pinned()[name]), f"{path} is not the list that the phones read"
        said, bad, compared = marks(path), [], 0
        for w in words:
            m = said.get(plain(w["word"]))
            k = strong_in(m) if m else None
            if k is None:
                continue
            compared += 1
            if k != int(w["strong"]):
                bad.append([w["word"], f"força em outro lugar do que em {w['shown']}: {m}"])
        turns = []
        for r in lines:
            if r["kind"] != "homograph" or not r["other"]:
                continue
            w = plain(WORD.findall(r["text"])[int(r["at"])])
            m = said.get(w)
            if not m:
                continue
            k, mine = strong_in(m), sounds_of(m)

            def far(s):
                p = arpabet(s)
                v = [q for _, q in p if q >= 0]
                here = v.index(1) if 1 in v and len(v) > 1 else None
                return apart(mine, [q for q, _ in p]) + (1.5 if here is not None and k is not None and here != k else 0)
            right, other = far(r["said"]), min(far(s) for s in r["other"].split(";"))
            turns.append({"id": r["id"], "word": w, "role": r["role"], "right": right <= other, "said": m})
        # Only who reads the bare list says these wrongly, and nobody does any more: with WordList.kt the text names the reading. They tell which readings are rare.
        bare = [[f"{t['word']}:{t['role']}", f"a lista só tem a outra leitura: {t['said']}"] for t in turns if not t["right"]]
        found[name] = {"compared": compared, "bad": bad}
        found[name.replace("words", "bare")] = {"compared": len(turns), "bad": bare}
        print(f"{name}: {compared} words compared, {len(bad)} with the force elsewhere ({len(bad) / compared:.1%}); without help {len(bare)} of {len(turns)} readings of words written the same are the other one")
        print("   ", ", ".join(b[0] for b in bad))
    json.dump(found, open(out, "w", encoding="utf8"), ensure_ascii=False, indent=0)


# ------------------------------------------------------------------------------------------ what the voices say

def voice(who, models, british, american, taught=""):
    """(its names in voice-blocks.txt, whether it is British, how to ask it): text, slowly?, which time -> sound, rate"""
    if who.startswith("phonon:"):
        import phonon as F
        vid, home, table = who.split(":", 1)[1], os.path.join(models, "phonon"), os.path.join(taught, "voices.tsv")
        # A smaller throat speaks slower and is played faster by as much, as in the app.
        pitch, natural, slowly = 1.0, .3, 1.0
        for r in rows(table) if os.path.exists(table) else ():
            if vid in (r["who"], r["voice"]):
                vid, pitch, natural, slowly = r["voice"], float(r["pitch"]), float(r["natural"]), float(r["slow"])
        F.fetch(home, [vid])
        p = F.Phonon(home, "fp32")
        info = next(json.loads(l) for l in open(os.path.join(home, "voices", "voices.jsonl"), encoding="utf8") if vid in l)
        return f"phonon {vid}", "", info["locale"] == "en-gb", lambda t, slow, n: (p(t, vid, rng=np.random.default_rng(n + 1), delta=slowly if slow else natural), round(F.RATE * pitch))
    # The app gives these voices plain letters, see Voices.speak: with the apostrophe of a book "can’t" would become "can".
    v = A.cast()[who]
    if v["kind"] == "pocket":
        import voice_rivals as R
        say = R.pocket(models, True)[{0: "us woman", 1: "us man"}[v["number"]]]
        return f"pocket {v['number']}", "", False, lambda t, slow, n: say(t.replace("’", "'"))[:2]
    pack, words = A.PACKS[v["pack"]]
    tts = A.Piper(os.path.join(models, f"vits-piper-{pack}-int8"), british if words == "british" else american, .6, .75)

    def say(text, slow, n):
        # "Slowly" comes from the voice itself, as in Voices.read.
        x, rate = tts(text.replace("’", "'"), v["sid"], v["pace"] * (.72 if slow else 1) / v["pitch"], .2)
        return x, round(rate * v["pitch"])
    return f"piper {v['pack'].lower()} {v['sid']}", f"words {words}", words == "british", say


def coined(i, told):
    """A word that is on no list, for the word of the line [i] as it should be said or as it should not."""
    return "zq" + "".join("bcdfghjklm"[int(d)] for d in str(i)) + told[0]


def coin(path, taught, which, out):
    """The word list of a voice, with the words that the app adds to it and with the coined ones of all the lines."""
    with open(out, "w", encoding="utf8", newline="\n") as o:
        o.write(open(path, encoding="utf8").read().rstrip("\n") + "\n")
        for r in rows(os.path.join(taught, "names.tsv")):
            o.write(f"{r['word']} || {r[which]}\n")
        for i, r in enumerate(rows(os.path.join(taught, "lines.tsv"))):
            for told in TOLD:
                if r[f"{told} {which}"]:
                    o.write(f"{coined(i, told)} || {r[f'{told} {which}']}\n")
    return out


def say(who, models, british, american, taught, out):
    import soundfile as sf
    os.makedirs(out, exist_ok=True)
    lines = rows(os.path.join(taught, "lines.tsv"))
    if not who.startswith("phonon:"):
        british, american = (coin(q, taught, w, os.path.join(out, w + ".txt")) for q, w in ((british, "british"), (american, "american")))
    name, words, brit, ask = voice(who, models, british, american, taught)
    clips = []

    def keep(r, text, told, n, slow):
        x, rate = ask(text, slow, n)
        f, at = f"{r['id']}-{told}{n}.flac", int(r["at"])
        sf.write(os.path.join(out, f), np.clip(np.asarray(x) / max(1e-3, np.abs(x).max()) * .7, -1, 1), int(rate), subtype="PCM_16")
        clips.append({**{k: r[k] for k in ("id", "kind", "text", "at", "role", "said", "other", "strong")}, "file": f, "told": told, "named": at >= 0 and WORD.findall(text)[at] != WORD.findall(r["text"])[at], "slow": slow, "voice": name, "words": words, "british": brit})
    ask("Good morning.", False, 0)
    for i, r in enumerate(lines):
        # Every line twice, for a voice may be right by chance. Slowly most voices speak anew; Pocket is only drawn out by the player.
        which = words.split()[1] if words else ""
        text = r[which] if which else r["text"]
        for n in range(2):
            keep(r, text, "", n, False)
            if not name.startswith("pocket") and r["kind"] != "stress":
                keep(r, text, "", n + 2, True)
            for told in TOLD if which and r[f"right {which}"] else ():
                a, b = [m.span() for m in WORD.finditer(text)][int(r["at"])]
                keep(r, text[:a] + coined(i, told) + text[b:], told, n, False)
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)
    print(name, len(clips), "clips", flush=True)


# ------------------------------------------------------------------------------------------ what is heard

def likely(ph, bl, seq):
    """How likely this row of sounds is, over all the ways it may lie in time."""
    c = np.asarray(seq)
    T, L = ph.shape[0], len(c)
    if L == 0 or T < L:
        return -1e9
    blank, sound = np.full(L + 1, G.NEG), np.full(L, G.NEG)
    blank[0], sound[0] = bl[0], ph[0, c[0]]
    same = np.r_[False, c[1:] == c[:-1]]
    for t in range(1, T):
        direct = np.where(same, G.NEG, np.r_[G.NEG, sound[:-1]])
        blank, sound = bl[t] + np.logaddexp(blank, np.r_[G.NEG, sound]), ph[t, c] + np.logaddexp(np.logaddexp(sound, blank[:-1]), direct)
    return float(np.logaddexp(blank[-1], sound[-1]))


class Ears:
    """A recogniser of sounds, a recogniser of words, and the network for strong syllables when there is one."""

    def __init__(self, folder, model, lexpath, parakeet):
        import onnxruntime as ort
        import sherpa_onnx as so
        self.folder, self.lex = folder, H.lexicon(lexpath)
        o = ort.SessionOptions()
        o.intra_op_num_threads = 1
        self.ear = ort.InferenceSession(model, o, providers=["CPUExecutionProvider"])
        self.net = ort.InferenceSession(os.environ["FORCE"], o, providers=["CPUExecutionProvider"]) if os.environ.get("FORCE") else None
        g = lambda p: glob.glob(os.path.join(parakeet, p))[0]  # noqa: E731
        self.asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"), num_threads=1, model_type="nemo_transducer")

    def words(self, x):
        s = self.asr.create_stream()
        s.accept_waveform(SR, x)
        self.asr.decode_stream(s)
        return s.result.text

    def hear(self, c):
        import soundfile as sf
        from links import envelope
        from prosody import track
        from scipy.signal import resample_poly
        x, rate = sf.read(os.path.join(self.folder, c["file"]), dtype="float32")
        q = int(np.gcd(SR, rate))
        bare = resample_poly(x, SR // q, rate // q).astype(np.float32)
        # Some voices begin at once, and an ear that is given no silence misses their first word.
        x = np.pad(bare, 4800)
        r = {k: c[k] for k in ("id", "kind", "text", "role", "told", "named", "slow", "voice", "words", "british", "strong")}
        r["at"] = int(c["at"])
        if not c["told"]:
            r["heard"] = [self.words(x), self.words(bare)]
        words = [plain(w) for w in WORD.findall(c["text"])]
        if r["at"] < 0 or any(w not in self.lex for i, w in enumerate(words) if i != r["at"]):
            return r
        lp = self.ear.run(None, {"audio": ((x - x.mean()) / np.sqrt(x.var() + 1e-7)).astype(np.float32)[None]})[0][0]
        ph, bl = G.fold(lp)

        def whole(reading, brit):
            seq = [reading if i == r["at"] else [tuple(p) for p in self.lex[w][0]] for i, w in enumerate(words)]
            return [H.british(w) if brit else w for w in seq]

        def best(reading):
            return max(likely(ph, bl, [G.PIDX[p] for w in whole(reading, b) for p, _ in w]) for b in ((False, True) if r["british"] else (False,)))
        said = arpabet(c["said"])
        if c["other"]:
            r["margin"] = round(best(said) - max(best(arpabet(s)) for s in c["other"].split(";")), 2)
        if int(c["strong"]) < 0:
            return r
        ws = whole(said, r["british"])
        flat = [p for w in ws for p, _ in w]
        spans = G.viterbi(ph, bl, [G.PIDX[p] for p in flat]) if len(bl) >= len(flat) else None
        begin = sum(len(w) for w in ws[:r["at"]])
        mine = [begin + k for k, (_, s) in enumerate(ws[r["at"]]) if s >= 0]
        if spans is None or any(spans[k][0] < 0 for k in mine):
            return r
        middle = [(a + b + 1) / 2 for a, b in spans]
        e, (f0, _) = envelope(x), track(x)
        level = np.percentile(e[60:-60], 90)
        vowels = []
        for k in mine:
            a, b = middle[k - 1] if k else middle[k] - 2, middle[k + 1] if k + 1 < len(middle) else middle[k] + 4
            m = middle[k] * 20  # milliseconds
            near = e[max(0, int(m / 5) - 8):int(m / 5) + 9]
            h, high = (q[q > 0] for q in (f0[max(0, int(m / 10) - 5):int(m / 10) + 4], f0[max(0, int(m / 10) - 5):int(m / 10) + 11]))
            z = x[max(0, int(m * 16) - 640):int(m * 16) + 640]
            z = np.square(np.abs(np.fft.rfft(z * np.hanning(len(z)), 1280)))
            here = np.exp(ph[max(0, spans[k][0] - 1):spans[k][1] + 2]).max(0)
            vowels.append([np.log(max(1, b - a)), (near.max() - level) / 10 if len(near) else -3, np.log2(np.median(h)) * 12 if len(h) > 1 else 0, np.log2(np.quantile(high, .9)) * 12 if len(high) > 1 else 0,
                           np.log10(z[80:].sum() / (z.sum() + 1e-9) + 1e-3), here[G.PIDX[flat[k]]], here[G.PIDX["AH"]] + .5 * here[G.PIDX["IH"]]])
        # A vowel without a voice is no higher than the others.
        for q in (2, 3):
            tones = [v[q] for v in vowels if v[q]]
            for v in vowels:
                v[q] = (v[q] - np.mean(tones)) / 4 if v[q] else 0
        vowels = [[round(float(q), 3) for q in v] for v in vowels]
        r["vowels"] = vowels
        if self.net:
            z = self.net.run(None, {"sound": x[None], "middle": np.array([round(middle[k] * 4) for k in mine], np.int64), "word": np.zeros(len(mine), np.int64)})[0]
            r["force"] = [round(float(v), 3) for v in z]
        return r


def begin(*a):
    global EARS
    EARS = Ears(*a)


def one(c):
    return EARS.hear(c)


def hear(folder, model, lexpath, parakeet, out):
    from concurrent.futures import ProcessPoolExecutor
    clips = json.load(open(os.path.join(folder, "clips.json")))
    with ProcessPoolExecutor(os.cpu_count() or 2, initializer=begin, initargs=(folder, model, lexpath, parakeet)) as pool:
        kept = list(pool.map(one, clips, chunksize=8))
    json.dump(kept, open(out, "w"), ensure_ascii=False, indent=0)
    print(len(kept), "heard", flush=True)


def keep(folder, out):
    """Every sentence once, as a small file, for people to listen to."""
    import soundfile as sf
    os.makedirs(out, exist_ok=True)
    for c in json.load(open(os.path.join(folder, "clips.json"))):
        if c["file"] == f"{c['id']}-0.flac":
            x, rate = sf.read(os.path.join(folder, c["file"]), dtype="float32")
            sf.write(os.path.join(out, c["id"] + ".ogg"), x, rate, format="OGG", subtype="VORBIS")


def joined(a, b):
    """The words of a, two neighbours made one where b writes them as one: all right, alright."""
    out = []
    for w in a:
        if out and out[-1] + w in b:
            out[-1] += w
        else:
            out.append(w)
    return out


def lost(r):
    """Words that nobody heard, neither with silence around the clip nor without."""
    want = understood(r["text"])
    return set.intersection(*(set(missing(joined(want, got), joined(got, want))) for got in map(understood, r["heard"])))


def missing(want, got):
    """Words that nobody heard, and nothing in their place; and a "not" that came or went."""
    d = [[0] * (len(got) + 1) for _ in range(len(want) + 1)]
    for i in range(len(want) + 1):
        for j in range(len(got) + 1):
            d[i][j] = i + j if i == 0 or j == 0 else min(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + (want[i - 1] != got[j - 1]))
    out, i, j = [], len(want), len(got)
    while i:
        if j and d[i][j] == d[i - 1][j - 1] + (want[i - 1] != got[j - 1]):
            a, b = want[i - 1], got[j - 1]
            if a != b and (a.endswith("n't") or b.endswith("n't")) and a[:2] == b[:2]:
                out.append(a)
            i, j = i - 1, j - 1
        elif d[i][j] == d[i - 1][j] + 1:
            out.append(want[i - 1])
            i -= 1
        else:
            j -= 1
    return out[::-1]


# ------------------------------------------------------------------------------------------ what may be an example

def evidence(r):
    """A clip in numbers: how much likelier the taught reading is than the other, and by what the taught syllable stands out."""
    z = np.zeros(8)
    z[0] = np.clip(r.get("margin", 0), -12, 12) / 4
    if len(r.get("vowels", ())) > 1:
        v, k = np.array(r["vowels"]), int(r["strong"])
        z[1:] = v[k] - np.delete(v, k, 0).mean(0)
    return z


class Ruler:
    """What the difference between right and wrong looks like, from voices that were told to say both: the middle between them for
    every line, for no sentence is like another, and for every kind of question one weight for every measure."""

    def __init__(self, pairs):
        by = collections.defaultdict(lambda: ([], []))
        for r in pairs:
            by[r["id"]][r["told"] == "wrong"].append(evidence(r))
        by = {i: tuple(np.array(q) for q in ab) for i, ab in by.items() if min(map(len, ab)) >= 3}
        self.middle = {i: (a.mean(0) + b.mean(0)) / 2 for i, (a, b) in by.items()}
        x = np.concatenate([np.concatenate([a, b]) - self.middle[i] for i, (a, b) in by.items()])
        y = np.concatenate([np.r_[np.ones(len(a)), np.zeros(len(b))] for a, b in by.values()])
        kinds = np.concatenate([np.repeat(kind(i), len(a) + len(b)) for i, (a, b) in by.items()])
        self.size, self.w = x.std(0) + 1e-6, {}
        for k in set(kinds):
            z, t, w = x[kinds == k] / self.size, y[kinds == k], np.zeros(x.shape[1])
            for _ in range(30):
                q = 1 / (1 + np.exp(-z @ w))
                w += np.linalg.solve((z * (q * (1 - q))[:, None]).T @ z + 3 * np.eye(len(w)), z.T @ (t - q) - 3 * w)
            self.w[k] = w
        # How far a wrong one usually is from the middle: where that is little, nobody can tell.
        self.far = {i: -float(((b - self.middle[i]) / self.size @ self.w[kind(i)]).mean()) for i, (_, b) in by.items()}

    def __call__(self, some):
        """Above 0 it sounds like the right ones, below like the wrong ones; the mean of several clips of a line."""
        return float(np.mean([(evidence(r) - self.middle[r["id"]]) / self.size @ self.w[r["kind"]] for r in some]))


def sound(v):
    """What the app calls the sound of a voice today, from its code: another network, recording or speaker is another sound."""
    code = open(A.KOTLIN, encoding="utf8").read() + open(os.path.join(HERE, "..", "..", "core", "src", "main", "kotlin", "app", "lingo", "core", "voice", "Timbre.kt"), encoding="utf8").read()
    name = lambda q: re.search(rf'"({q}[^"$]*)\$', code)[1]  # noqa: E731
    kind, *rest = v.split()
    return pinned()[v] if kind == "words" else name(kind + "-") + ("-".join([rest[0].upper(), rest[1]]) if kind == "piper" else rest[0])


def kind(i):
    """What a line asks, from its name: stress-004."""
    return i.rsplit("-", 1)[0]


def target(r):
    return plain(WORD.findall(r["text"])[r["at"]])


def decide(listed, folder, out):
    listed = json.load(open(listed, encoding="utf8"))
    heard = [{**r, "file": os.path.splitext(os.path.basename(f))[0]} for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for r in json.load(open(f, encoding="utf8"))]
    pairs, by = [r for r in heard if r["told"]], collections.defaultdict(list)
    for r in heard:
        if not r["told"]:
            by[r["voice"], r["id"]].append(r)
    print(len(heard), "clips of", len({r["voice"] for r in heard}), "voices\n")
    # What earlier exams found.
    before = collections.defaultdict(dict)
    for l in open(out, encoding="utf8").read().splitlines():
        if l and not l.startswith("#"):
            v, what, why = l.split(" | ", 2)
            before[v][what] = why

    # How good the ruler is: tried on every voice that reads a list, after learning from the others. What it was told to say is known.
    elsewhere = {(n, what) for n, q in listed.items() for what, _ in q["bad"]}
    twice, tried = collections.defaultdict(list), []
    for r in heard:
        if r["words"] and not r["slow"] and (r["told"] == "wrong" or not r["told"] and (r["named"] if r["kind"] == "homograph" else r["at"] >= 0 and (r["words"], target(r)) not in elsewhere)):
            twice[r["voice"], r["id"], r["told"] == ""].append(r)
    for v in sorted({r["voice"] for r in pairs}):
        ruler = Ruler([r for r in pairs if r["voice"] != v])
        tried += [(right, some[0]["kind"], ruler(some), ruler.far[i]) for (who, i, right), some in twice.items() if who == v and i in ruler.middle]
    ruler = Ruler(pairs)
    # So sure that one right one in two hundred is taken for a wrong one.
    limits = {}
    print(f"THE RULER, tried on {len(tried)} pairs of clips of voices it did not learn from")
    for k in ("homograph", "stress", "sense"):
        ok, no = (np.array([z for right, q, z, _ in tried if q == k and right == want]) for want in (True, False))
        limits[k] = limit = max(.5, -float(np.quantile(ok, .005)))
        print(f"  {k:10s} under {-limit:.2f} it finds {np.mean(no < -limit):5.1%} of {len(no)} wrong ones and calls {np.mean(ok < -limit):.1%} of {len(ok)} right ones wrong; it could tell in {np.mean([f > limit for i, f in ruler.far.items() if kind(i) == k]):.0%} of the lines")
        print("             weights of reading, length, loudness, height, highest, brightness, own sound, faintness:", np.round(ruler.w[k], 2))

    blocks = collections.defaultdict(dict)
    for n, q in listed.items():
        for what, why in q["bad"] if not n.startswith("bare") else ():
            blocks[n][what] = why
    # Readings that the word lists do not have: the less common ones, which a voice that guesses misses.
    rare = {what for n, q in listed.items() if n.startswith("bare") for what, _ in q["bad"]}
    def ask(r):
        """What is asked of a voice that reads letters, for the control."""
        return {"stress": "strong syllable", "sense": "meaning"}.get(r["kind"]) or ("rare reading" if f"{target(r)}:{r['role']}" in rare else "common verb" if r["role"] in ("verb", "past", "habit") else "common noun")
    nouns = [ruler(some) for (_, i), some in by.items() if not some[0]["words"] and i in ruler.middle and ask(some[0]) == "common noun"]
    if nouns:
        limits["homograph"] = max(limits["homograph"], -float(np.quantile(nouns, .01)))
        print(f"  the voices that read letters call for a limit of {-limits['homograph']:.2f} for readings: one in a hundred of {len(nouns)} common nouns is under it")
    table, verdicts, gone_in, stays = collections.defaultdict(collections.Counter), [], collections.defaultdict(list), []
    for (v, i), some in by.items():
        r, t = some[0], table[v]
        t["lines"] += 1
        sentence = '"' + r["text"] + '"'
        if not r["words"] and i in ruler.middle:
            z, limit = ruler(some), limits[r["kind"]]
            verdicts.append({"voice": v, "id": i, "file": r["file"], "british": r["british"], "score": round(z, 3), "limit": round(limit, 3), "wrong": z < -limit,
                             "ask": ask(r), "text": r["text"], "word": target(r), "takes": [round(ruler([q]), 2) for q in some]})
            t[f"{r['kind']}: asked"] += 1
            t[f"{r['kind']}: unsure"] += ruler.far[i] <= limit or abs(z) < limit
            if z < -limit:
                t[f"{r['kind']}: wrong"] += 1
                often = f"em {sum(ruler([q]) < 0 for q in some)} de {len(some)} vezes"
                if r["kind"] == "sense":
                    blocks[v][sentence] = f"soa como o contrário {often}"
                elif r["kind"] == "homograph":
                    blocks[v][f"{target(r)}:{r['role']}"] = f"soa como a outra leitura {often}"
            elif r["kind"] == "homograph" and f"{target(r)}:{r['role']}" in before[v] and min(ruler([q]) for q in some) < 0:
                blocks[v][f"{target(r)}:{r['role']}"] = f"já soou como a outra leitura, e agora em {sum(ruler([q]) < 0 for q in some)} de {len(some)} vezes"
                stays.append((v, target(r)))
        # At the natural pace or slowly: a word that is gone in one of them is gone for whoever asks for that pace.
        for slow in (False, True):
            q = [x for x in some if x["slow"] == slow]
            gone = sorted(set.intersection(*map(lost, q))) if q else []
            if gone:
                t["words lost" + (", slowly" if slow else "")] += 1
                gone_in[sentence].append((v, f"não se ouve “{gone[0]}”" + (" devagar" if slow else "") + f": {q[0]['heard'][0][:60]}"))
    some = {k: [q["wrong"] for q in verdicts if q["ask"] == k] for k in ("common noun", "common verb", "rare reading", "strong syllable", "meaning")}
    # What is lost in the same sentence of three voices or more is a habit of the ear: "I've bought" is always "I bought" to it.
    habits = [t for t, q in gone_in.items() if len({v for v, _ in q}) > 2]
    for t, q in gone_in.items():
        for v, why in q if t not in habits else ():
            blocks[v][t] = why
    for (v, _), clips in by.items():
        sentence = '"' + clips[0]["text"] + '"'
        again = [q for q in clips if lost(q)] if sentence in before[v] and sentence not in blocks[v] and sentence not in habits else ()
        if again:
            blocks[v][sentence] = f"já faltou uma palavra, e agora falta “{sorted(lost(again[0]))[0]}” em {len(again)} de {len(clips)} vezes: {again[0]['heard'][0][:60]}"
            stays.append((v, sentence))
    left = {v: sorted(set(q) - set(blocks.get(v, ())) - {w for w in q if w.startswith("=")}) for v, q in before.items()}
    print("KNOWN BEFORE, and not right every time now, so it stays:", len(stays), stays)
    print("KNOWN BEFORE, and right every time now, so it leaves:", {v: q for v, q in left.items() if q and v in table})
    print("GONE with their voices:", {v: len(q) for v, q in left.items() if q and v not in table and not v.startswith("words")})
    print("NOT HEARD in one or two voices:", len(gone_in) - len(habits), "sentences, blocked; in three or more, so left alone:", ", ".join(habits) or "none")
    print("THE CONTROL, on the voices that read letters:", "; ".join(f"{k}: {np.mean(q):.1%} of {len(q)} called wrong" for k, q in some.items() if q))
    keys = [f"{k}: {q}" for k in ("homograph", "stress", "sense") for q in ("asked", "unsure", "wrong")] + ["lines", "words lost", "words lost, slowly"]
    print("\n" + f"{'voice':26s}" + "  ".join(keys))
    for v in sorted(table):
        print(f"{v:26s}" + "  ".join(f"{table[v][k]:{len(k)}d}" for k in keys))
    head = [l for l in open(out, encoding="utf8").read().splitlines() if l.startswith("#")]
    with open(out, "w", encoding="utf8", newline="\n") as o:
        o.write("\n".join(head) + "\n")
        run = os.environ.get("GITHUB_RUN_ID", "neste computador")
        for v in sorted([*table, *(n for n in listed if n.startswith("words"))]):
            o.write(f"{v} | = {sound(v)} | {'conferida palavra por palavra' if v.startswith('words') else str(table[v]['lines']) + ' frases ouvidas'}, execução {run}\n")
        for v in sorted(blocks):
            for what in sorted(blocks[v]):
                o.write(f"{v} | {what} | {blocks[v][what].replace('|', '/')}\n")
    json.dump(verdicts, open(os.path.splitext(out)[0] + ".json", "w", encoding="utf8"), ensure_ascii=False, indent=0)
    print("\n", sum(len(b) for b in blocks.values()), "faults of", len(blocks), "voices and word lists written to", out)


def focus(who, models, british, american, taught, parakeet):
    """Can a voice be asked to make one word of a sentence stand out, by writing it in CAPITALS? The same words are said twice, each
    time with another one in capitals (V05-19). Whether they still are the same words is asked as well: "IT" may be spelled."""
    import sherpa_onnx as so
    from links import envelope
    from prosody import track
    from scipy.signal import resample_poly
    name, _, _, ask = voice(who, models, british, american)
    g = lambda p: glob.glob(os.path.join(parakeet, p))[0]  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"), num_threads=os.cpu_count() or 2, model_type="nemo_transducer")

    def stands_out(text, n, first, second):
        """By how much the first of two words stands out more than the second: loudness, height and length together."""
        x, rate = ask(text, False, n)
        q = int(np.gcd(SR, rate))
        x = resample_poly(np.asarray(x, np.float32), SR // q, rate // q).astype(np.float32)
        s = asr.create_stream()
        s.accept_waveform(SR, x)
        asr.decode_stream(s)
        begins = [t for t, k in zip(s.result.timestamps, s.result.tokens) if k[:1] in (" ", "▁")]
        words = understood(text)
        if understood(s.result.text) != words or len(begins) != len(words):
            return None
        e, (f0, _) = envelope(x), track(x)
        ends = begins[1:] + [len(x) / SR]

        def much(k):
            a, b = begins[k], min(ends[k], begins[k] + .6)
            h = f0[int(a * 100):int(b * 100)]
            h = h[h > 0]
            return e[int(a * 200):max(int(a * 200) + 1, int(b * 200))].max() / 6 + (12 * np.log2(np.quantile(h, .9)) / 4 if len(h) > 2 else np.nan) + np.log2(max(.08, b - a) / .08 / len(words[k]))
        return much(first) - much(second)

    won = {True: [], False: []}
    lost = 0
    for r in rows(os.path.join(taught, "focus.tsv")):
        a, b = int(r["first"]), int(r["second"])
        at = [m.span() for m in WORD.finditer(r["text"])]
        for capitals in (True, False):
            means = []
            for k in (a, b):
                t = r["text"][:at[k][0]] + r["text"][at[k][0]:at[k][1]].upper() + r["text"][at[k][1]:] if capitals else r["text"]
                some = [stands_out(t, n + (0 if k == a else 10), a, b) for n in range(3)]
                lost += sum(v is None for v in some) if capitals else 0
                some = [v for v in some if v is not None and np.isfinite(v)]
                means.append(np.mean(some) if some else np.nan)
            if np.isfinite(means).all():
                won[capitals].append(means[0] - means[1])
    for capitals, d in won.items():
        d = np.array(d)
        print(f"{name:28s} {'one word in capitals' if capitals else 'nothing asked for   '}: the asked one stands out more in {(d > 0).sum()} of {len(d)} pairs, by {np.median(d) if len(d) else 0:+.2f} in the middle", flush=True)
    print(f"{name:28s} words changed by the capitals in {lost} readings", flush=True)


if __name__ == "__main__":
    a = sys.argv[1:]
    {"lists": lists, "say": say, "hear": hear, "keep": keep, "decide": decide, "focus": focus}[a[0]](*a[1:])
