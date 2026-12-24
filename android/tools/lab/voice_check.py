"""Does every voice of the app say words as the app teaches them? What it says wrongly it may not be the example for (V05-20).

usage: python voice_check.py lists <british.txt> <american.txt> <taught folder> <out.json>
       python voice_check.py say <voice> <folder of the models> <british.txt> <american.txt> <taught folder> <out folder>
       python voice_check.py hear <folder of say> <phone model> <lexicon.bin> <parakeet folder> <out.json>
       python voice_check.py decide <lists.json> <folder with the *.json of hear> <voice-blocks.txt>

<taught folder> is written by the app itself (core/bench/SayingBench.kt): which syllable of each word its screens show as strong, and
sentences in which a word has to be read in one of two ways. A <voice> is a person of the app ("olivia") or "phonon:<voice id>".

Three things are asked, by different means, because none of them may judge alone:
  * what the word lists of the voices say. They are followed to the letter, so nothing has to be heard: a strong syllable in another
    place, or "live" with the sound of the adjective where the verb is meant. This settles the voices that read lists;
  * what the sound says, for the voices that read letters by themselves: which of the two readings the phoneme recogniser finds the
    likelier, and which vowel of the word stands out by length, loudness, height and fullness;
  * which words another network understands: one that is missing, or "can" where "can't" was written.
The second is first tried on the voices whose word lists are known, and the table says how often it was right there. What is
unsure is left alone. People have to listen to what is blocked, and to a part of what is not: this only finds where to begin.
"""
from __future__ import annotations

import collections
import glob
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
SLOW = .72
WORD = re.compile(r"[^\W\d_]+(?:['’][^\W\d_]+)*")
NUCLEUS = re.compile("aɪ|aʊ|eɪ|oʊ|əʊ|ɔɪ|[iuɑɔɜoeaæɛɪʊʌəɐɒᵻɚ]ː?")
# From the marks of the voices to the sounds of the dictionary; the longest first.
SOUNDS = sorted({"tʃ": "CH", "dʒ": "JH", "aɪ": "AY", "aʊ": "AW", "eɪ": "EY", "oʊ": "OW", "əʊ": "OW", "ɔɪ": "OY", "iː": "IY", "uː": "UW", "ɑː": "AA", "ɔː": "AA", "ɜː": "ER", "i": "IY", "u": "UW", "ɑ": "AA", "ɔ": "AA", "ɒ": "AA",
                 "æ": "AE", "a": "AE", "ɛ": "EH", "e": "EH", "ɪ": "IH", "ʊ": "UH", "ʌ": "AH", "ə": "AH", "ɐ": "AH", "ᵻ": "IH", "ɚ": "ER", "o": "OW", "b": "B", "d": "D", "ð": "DH", "f": "F", "ɡ": "G", "g": "G", "h": "HH", "k": "K",
                 "l": "L", "m": "M", "n": "N", "ŋ": "NG", "p": "P", "ɹ": "R", "r": "R", "s": "S", "ʃ": "SH", "t": "T", "ɾ": "T", "θ": "TH", "v": "V", "w": "W", "j": "Y", "z": "Z", "ʒ": "SH", "ʔ": "T"}.items(), key=lambda q: -len(q[0]))


def plain(w):
    return w.lower().replace("’", "'")


DIGITS = dict(zip("0 1 2 3 4 5 6 7 8 9 10 11 12".split(), "zero one two three four five six seven eight nine ten eleven twelve".split()))


def understood(text):
    return A.norm(re.sub(r"\d+", lambda m: DIGITS.get(m.group(), m.group()), text))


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


def lists(british, american, taught, out):
    words, lines = rows(os.path.join(taught, "words.tsv")), rows(os.path.join(taught, "lines.tsv"))
    found = {}
    for name, path in (("words british", british), ("words american", american)):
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
            if right > other:
                bad.append([f"{w}:{r['role']}", f"lida com o som da outra: {m}"])
        found[name] = {"compared": compared, "homographs": turns, "bad": bad}
        moved = sum(":" not in b[0] for b in bad)
        print(f"{name}: {compared} words compared, {moved} with the force elsewhere ({moved / compared:.1%}); {sum(not t['right'] for t in turns)} of {len(turns)} readings of words written the same are the other one")
        print("   ", ", ".join(b[0] for b in bad[:60]))
    json.dump(found, open(out, "w", encoding="utf8"), ensure_ascii=False, indent=0)


# ------------------------------------------------------------------------------------------ what the voices say

def voice(who, models, british, american):
    """(its names in voice-blocks.txt, whether it is British, how to ask it): text, slowly?, which time -> sound, rate"""
    if who.startswith("phonon:"):
        import phonon as F
        vid, home = who.split(":", 1)[1], os.path.join(models, "phonon")
        F.fetch(home, [vid])
        p = F.Phonon(home, "fp32")
        info = next(json.loads(l) for l in open(os.path.join(home, "voices", "voices.jsonl"), encoding="utf8") if vid in l)
        return f"phonon {vid}", "", info["locale"] == "en-gb", lambda t, slow, n: (p(t, vid, rng=np.random.default_rng(n + 1), delta=1.0 if slow else .3), F.RATE)
    v = A.cast()[who]
    if v["kind"] == "pocket":
        import voice_rivals as R
        say = R.pocket(models, False)[{0: "us woman", 1: "us man"}[v["number"]]]
        return f"pocket {v['number']}", "", False, lambda t, slow, n: say(t)[:2]
    pack, words = A.PACKS[v["pack"]]
    tts = A.Piper(os.path.join(models, f"vits-piper-{pack}-int8"), british if words == "british" else american, .6, .75)

    def say(text, slow, n):
        x, rate = tts(text, v["sid"], v["pace"] * (SLOW if slow else 1) / v["pitch"], .2)
        return x, round(rate * v["pitch"])
    return f"piper {v['pack'].lower()} {v['sid']}", f"words {words}", words == "british", say


def say(who, models, british, american, taught, out):
    import soundfile as sf
    os.makedirs(out, exist_ok=True)
    name, words, brit, ask = voice(who, models, british, american)
    clips = []
    ask("Good morning.", False, 0)
    for i, r in enumerate(rows(os.path.join(taught, "lines.tsv"))):
        # Every line twice, for a voice may be right by chance; and slowly, for whoever asks for that.
        for n, slow in ((0, False), (1, False), (2, True)):
            if slow and (r["kind"] == "stress" and i % 3 or name.startswith("pocket")):
                continue
            x, rate = ask(r["text"], slow, n)
            f = f"{r['id']}-{n}.flac"
            sf.write(os.path.join(out, f), np.clip(np.asarray(x) / max(1e-3, np.abs(x).max()) * .7, -1, 1), int(rate), subtype="PCM_16")
            clips.append({**r, "file": f, "slow": slow, "voice": name, "words": words, "british": brit})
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


def hear(folder, model, lexpath, parakeet, out):
    import onnxruntime as ort
    import sherpa_onnx as so
    import soundfile as sf
    from links import envelope
    from prosody import track
    from scipy.signal import resample_poly
    lex = H.lexicon(lexpath)
    o = ort.SessionOptions()
    o.intra_op_num_threads = os.cpu_count() or 2
    ear = ort.InferenceSession(model, o, providers=["CPUExecutionProvider"])
    net = ort.InferenceSession(os.environ["FORCE"], providers=["CPUExecutionProvider"]) if os.environ.get("FORCE") else None
    g = lambda p: glob.glob(os.path.join(parakeet, p))[0]  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"), num_threads=os.cpu_count() or 2, model_type="nemo_transducer")
    clips, kept = json.load(open(os.path.join(folder, "clips.json"))), []
    for c in clips:
        x, rate = sf.read(os.path.join(folder, c["file"]), dtype="float32")
        q = int(np.gcd(SR, rate))
        x = resample_poly(x, SR // q, rate // q).astype(np.float32)
        s = asr.create_stream()
        s.accept_waveform(SR, x)
        asr.decode_stream(s)
        r = {k: c[k] for k in ("id", "kind", "text", "role", "slow", "voice", "words", "british", "strong")}
        r["at"], r["heard"] = int(c["at"]), s.result.text
        words = [plain(w) for w in WORD.findall(c["text"])]
        r["missing"] = missing(words, understood(r["heard"]))
        kept.append(r)
        if r["at"] < 0 or any(w not in lex for i, w in enumerate(words) if i != r["at"]):
            continue
        lp = ear.run(None, {"audio": ((x - x.mean()) / np.sqrt(x.var() + 1e-7)).astype(np.float32)[None]})[0][0]
        ph, bl = G.fold(lp)

        def whole(reading, brit):
            seq = [reading if i == r["at"] else [tuple(p) for p in lex[w][0]] for i, w in enumerate(words)]
            return [H.british(w) if brit else w for w in seq]

        def best(reading):
            return max(likely(ph, bl, [G.PIDX[p] for w in whole(reading, b) for p, _ in w]) for b in ((False, True) if r["british"] else (False,)))
        said = arpabet(c["said"])
        if c["other"]:
            r["margin"] = round(best(said) - max(best(arpabet(s)) for s in c["other"].split(";")), 2)
        if int(c["strong"]) < 0:
            continue
        ws = whole(said, r["british"])
        flat = [p for w in ws for p, _ in w]
        spans = G.viterbi(ph, bl, [G.PIDX[p] for p in flat]) if len(bl) >= len(flat) else None
        begin = sum(len(w) for w in ws[:r["at"]])
        mine = [begin + k for k, (_, s) in enumerate(ws[r["at"]]) if s >= 0]
        if spans is None or any(spans[k][0] < 0 for k in mine):
            continue
        middle = [(a + b + 1) / 2 for a, b in spans]
        e, (f0, _) = envelope(x), track(x)
        level = np.percentile(e, 90)
        vowels = []
        for k in mine:
            a, b = middle[k - 1] if k else middle[k] - 2, middle[k + 1] if k + 1 < len(middle) else middle[k] + 4
            m = middle[k] * 20  # milliseconds
            near = e[max(0, int(m / 5) - 8):int(m / 5) + 9]
            h = f0[max(0, int(m / 10) - 5):int(m / 10) + 4]
            h = h[h > 0]
            here = np.exp(ph[max(0, spans[k][0] - 1):spans[k][1] + 2]).max(0)
            faint = here[G.PIDX["AH"]] + .5 * here[G.PIDX["IH"]]
            vowels.append([round(float(v), 3) for v in (np.log(max(1, b - a)), (near.max() - level) / 10 if len(near) else -3, np.log2(np.median(h)) * 12 if len(h) > 1 else 0, faint, flat[k] in ("AH", "IH", "ER", "UH", "EH"))])
        # A vowel without a voice is no higher than the others.
        tones = [v[2] for v in vowels if v[2]]
        for v in vowels:
            v[2] = round((v[2] - np.mean(tones)) / 4, 3) if v[2] else 0
        r["vowels"] = vowels
        if net:
            z = net.run(None, {"sound": x[None], "middle": np.array([round(middle[k] * 4) for k in mine], np.int64), "word": np.zeros(len(mine), np.int64)})[0]
            r["force"] = [round(float(v), 3) for v in z]
    json.dump(kept, open(out, "w"), ensure_ascii=False, indent=0)
    print(len(kept), "heard", flush=True)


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

def share(z):
    z = np.asarray(z, float)
    z = np.exp(z - z.max())
    return z / z.sum()


def ruler(some, truth, steps=400):
    """Weights of the measures, so that the vowel which was told to be the strong one stands out in its word."""
    w = np.zeros(5)
    X = [np.array(r["vowels"], float) for r in some]
    for _ in range(steps):
        d = np.zeros(5)
        for x, k in zip(X, truth):
            d += x[k] - share(x @ w) @ x
        w += .3 * (d / len(X) - .002 * w)
    return w


def decide(listed, folder, out):
    listed = json.load(open(listed, encoding="utf8"))
    heard = [r for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for r in json.load(open(f, encoding="utf8"))]
    said = {(n, t["id"]): t["right"] for n, q in listed.items() for t in q["homographs"]}
    print(len(heard), "clips of", len({r["voice"] for r in heard}), "voices\n")
    # How good the means are, tried on the voices whose word lists are known. Lists say nothing about which clip it was.
    known = [(r["margin"], said[r["words"], r["id"]]) for r in heard if r["words"] and "margin" in r and r["kind"] == "homograph" and (r["words"], r["id"]) in said]
    m, ok = np.array([k[0] for k in known]), np.array([k[1] for k in known])
    limit = -1.5
    if len(m):
        # So sure that hardly any right reading is taken for the wrong one.
        limit = min(limit, float(np.quantile(m[ok], .01))) if ok.any() else limit
        print(f"READINGS: tried on {len(m)} clips whose word list is known. The ear finds the reading that the list gives in {((m > 0) == ok).mean():.1%}; under {limit:.1f} it calls {(m[~ok] < limit).mean():.1%} of the wrong ones wrong, and {(m[ok] < limit).mean():.1%} of the right ones")
    told = marks_of(listed)
    strong = [r for r in heard if "vowels" in r and len(r["vowels"]) > 1]
    elsewhere = {(n, what) for n, q in listed.items() for what, _ in q["bad"] if ":" not in what}
    piper = [r for r in strong if r["words"] and (r["words"], r["id"]) not in told and (r["words"], plain(WORD.findall(r["text"])[r["at"]])) not in elsewhere]
    truth = [int(r["strong"]) for r in piper]
    net = piper and all("force" in r for r in piper)
    right = lambda r, w: share(r["force"] if net else np.array(r["vowels"]) @ w)  # noqa: E731
    cut = .1
    w = np.zeros(5)
    if len(piper) > 50:
        voices, hit, low = sorted({r["voice"] for r in piper}), [], []
        for v in voices if not net else voices[:0]:
            q = ruler([r for r in piper if r["voice"] != v], [k for r, k in zip(piper, truth) if r["voice"] != v])
            for r, k in zip(piper, truth):
                if r["voice"] == v:
                    p = right(r, q)
                    hit.append(p.argmax() == k)
                    low.append(p[k])
        if net:
            p = [right(r, None)[k] for r, k in zip(piper, truth)]
            hit, low = [right(r, None).argmax() == k for r, k in zip(piper, truth)], p
        else:
            w = ruler(piper, truth)
        cut = min(cut, float(np.quantile(low, .01)))
        print(f"STRONG SYLLABLES: {'the network' if net else 'length, loudness, height, fullness'} finds the one that the list gives in {np.mean(hit):.1%} of {len(hit)} clips of voices it did not learn from; {np.mean(np.array(low) < cut):.1%} of the right ones fall under {cut:.2f}", "" if net else np.round(w, 2))

    blocks = collections.defaultdict(dict)
    for n, q in listed.items():
        for what, why in q["bad"]:
            blocks[n][what] = why
    by = collections.defaultdict(list)
    for r in heard:
        by[r["voice"], r["id"]].append(r)
    table = collections.defaultdict(collections.Counter)
    for (v, i), some in by.items():
        r, t = some[0], table[v]
        t["lines"] += 1
        words = WORD.findall(r["text"])
        target = plain(words[r["at"]]) if r["at"] >= 0 else ""
        letters = not r["words"]
        margins = [q["margin"] for q in some if "margin" in q]
        if r["kind"] == "homograph" and margins:
            t["readings"] += 1
            if letters and (min(margins) < limit and np.mean(margins) < 0):
                t["read as the other"] += 1
                blocks[v][f"{target}:{r['role']}"] = f"lida com o som da outra em {sum(m < 0 for m in margins)} de {len(margins)} vezes"
        forces = [right(q, w)[int(q["strong"])] for q in some if "vowels" in q and len(q["vowels"]) > 1]
        if forces:
            t["strong syllables"] += 1
            if letters and min(forces) < cut and np.mean(forces) < .35:
                t["strong elsewhere"] += 1
                blocks[v][f"{target}:{r['role']}" if r["role"] and r["kind"] == "homograph" else target] = f"força em outra sílaba em {sum(f < .5 for f in forces)} de {len(forces)} vezes"
        # At the natural pace or slowly: a word that is gone in one of them is gone for whoever asks for that pace.
        for slow in (False, True):
            q = [x for x in some if x["slow"] == slow]
            lost = collections.Counter(w for x in q for w in set(x["missing"]))
            gone = [w for w, k in lost.items() if k == len(q)] if q else []
            if gone:
                t["words lost" + (", slowly" if slow else "")] += 1
                blocks[v]['"' + r["text"] + '"'] = f"não se ouve “{gone[0]}”" + (" devagar" if slow else "") + f": {q[0]['heard'][:60]}"
            t["words" + (", slowly" if slow else "")] += bool(q)
        if r["kind"] == "sense" and margins and max(margins) < limit:
            blocks[v]['"' + r["text"] + '"'] = "soa como o contrário"
            t["means the opposite"] += 1
    keys = ["lines", "readings", "read as the other", "strong syllables", "strong elsewhere", "words", "words lost", "words, slowly", "words lost, slowly", "means the opposite"]
    print("\n" + f"{'voice':26s}" + "  ".join(f"{k:>12s}" for k in keys))
    for v in sorted(table):
        print(f"{v:26s}" + "  ".join(f"{table[v][k]:12d}" for k in keys))
    head = [l for l in open(out, encoding="utf8").read().splitlines() if l.startswith("#")]
    with open(out, "w", encoding="utf8", newline="\n") as o:
        o.write("\n".join(head) + "\n")
        for v in sorted(blocks):
            for what in sorted(blocks[v]):
                o.write(f"{v} | {what} | {blocks[v][what].replace('|', '/')}\n")
    print("\n", sum(len(b) for b in blocks.values()), "faults of", len(blocks), "voices and word lists written to", out)


def marks_of(listed):
    """Lines whose word the list says with the force elsewhere, or as the other word: there the taught syllable is not the truth."""
    out = set()
    for n, q in listed.items():
        out |= {(n, t["id"]) for t in q["homographs"] if not t["right"]}
    return out


if __name__ == "__main__":
    a = sys.argv[1:]
    {"lists": lists, "say": say, "hear": hear, "decide": decide}[a[0]](*a[1:])
