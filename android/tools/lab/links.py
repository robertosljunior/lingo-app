"""Did the two words touch? Measures every boundary between words in the sound itself, and counts how often that is right.

usage: python links.py read <phone model> <lexicon.bin> <librispeech dir> <alignments dir> <out.npz> <shard> <shards>
       python links.py blocks <phone model> <lexicon.bin> <voice folder> <british words> <sentences.bin> <out.npz> <fit|check> <shard> <shards>
       python links.py learners <phone model> <lexicon.bin> <speechocean762 dir> <out.npz> <shard> <shards>
       python links.py decide <out.json> <folder with fit-*.npz and check-*.npz>

"Pick it up" said by somebody fluent is one stretch of sound; said in blocks, each word begins again. The transcript
is the same both times, so only the sound can tell. What is measured between the last sound of a word and the first
of the next: how long it is quiet, how deep the sound falls, how long the voice stops, all next to the pace of that
speaker. A closed T or K is quiet too, and is not a pause.

Truth comes from two places, because natives hardly ever speak in blocks:
  * people reading books (LibriSpeech, CC BY 4.0) with the silences marked by the Montreal Forced Aligner (Lugosch
    et al., CC BY 4.0): dev-clean decides the numbers, test-clean, with other readers, judges them;
  * ready-made voices reading whole sentences, and the same sentences word by word with short silences between.
The answer has three values: joined, apart, and unsure. Kotlin port: core/speech/Linking.kt.
"""
from __future__ import annotations

import collections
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
import habits as H  # noqa: E402

SR, HOP, WIN, FRAME = 16000, 80, 160, 320
STOPS = set("P T K B D G CH JH".split())
BUZZ = set("S Z F V TH DH SH HH".split())
VOICED = H.VOWELS | set("M N NG L R W Y V Z DH B D G JH".split())
NAMES = ["quiet", "still", "dist", "gap", "dip", "mute", "pace", "a_stop", "b_stop", "a_buzz", "b_buzz", "a_vowel", "b_vowel", "voiced", "quiet_a", "quiet_b", "dist_a", "dist_b", "same"]


def envelope(x):
    """Loudness in dB every 5 ms, without the rumble under the voice."""
    c = np.cumsum(np.r_[np.zeros(1), x.astype(np.float64)])
    i = np.arange(len(x))
    lo, hi = np.maximum(0, i - 80), np.minimum(len(x), i + 81)
    y = x - (c[hi] - c[lo]) / (hi - lo)
    p = np.cumsum(np.r_[np.zeros(1), y * y])
    s = np.arange(0, max(1, len(x) - WIN + 1), HOP)
    return 10 * np.log10((p[np.minimum(len(x), s + WIN)] - p[s]) / WIN + 1e-10)


def voice(x):
    """1 where the vocal cords move, every 5 ms: the sound repeats itself after one period."""
    from prosody import track
    f0, _ = track(x.astype(np.float32))
    # The tracker looks at 40 ms from each step of 10 ms: the middle of that window is what it speaks about.
    out = np.zeros(max(1, (len(x) - WIN) // HOP + 1), bool)
    for i in range(len(out)):
        k = int(round((i * 5 + 5 - 20) / 10))
        out[i] = 0 <= k < len(f0) and f0[k] > 0
    return out


class Listener:
    def __init__(self, model):
        import onnxruntime as ort
        o = ort.SessionOptions()
        o.intra_op_num_threads = os.cpu_count() or 2
        self.s = ort.InferenceSession(model, o, providers=["CPUExecutionProvider"])

    def spans(self, x, seq):
        x = np.asarray(x, np.float32)
        lp = self.s.run(None, {"audio": ((x - x.mean()) / np.sqrt(x.var() + 1e-7)).astype(np.float32)[None]})[0][0]
        ph, bl = G.fold(lp)
        return G.viterbi(ph, bl, seq) if len(bl) >= len(seq) else None


def boundaries(x, phones, at, spans):
    """One row of NAMES for each pair of neighbouring words; None where a sound was not found."""
    e, v = envelope(x), voice(x)
    level, floor = np.percentile(e, 90), np.percentile(e, 5)
    floor = min(floor, level - 20)
    limit = floor + .35 * (level - floor)
    found = [s for s in spans if s[0] >= 0]
    pace = (found[-1][1] + 1 - found[0][0]) * 20 / len(phones)
    out = []
    for k in range(1, len(at)):
        a, b = at[k] - 1, at[k]
        if spans[a][0] < 0 or spans[b][0] < 0:
            out.append(None)
            continue
        ca, cb = ((s[0] + s[1] + 1) / 2 * FRAME / HOP for s in (spans[a], spans[b]))
        lo, hi = int(ca), max(int(ca) + 1, int(np.ceil(cb)))
        w = e[lo:hi + 1]
        q = w < limit
        run = best = 0
        for z in q:
            run = run + 1 if z else 0
            best = max(best, run)
        mute = run = 0
        for z in v[lo:hi + 1]:
            run = 0 if z else run + 1
            mute = max(mute, run)
        near = min(e[max(0, lo - 6):lo + 7].max(), e[max(0, hi - 6):hi + 7].max())
        A, B = phones[a], phones[b]
        f = {"quiet": best * 5 / 100, "still": q.sum() * 5 / 100, "dist": (cb - ca) * 5 / 100, "gap": (spans[b][0] - spans[a][1] - 1) * 20 / 100, "dip": (near - w.min()) / 20, "mute": mute * 5 / 100, "pace": pace / 100,
             "a_stop": A in STOPS, "b_stop": B in STOPS, "a_buzz": A in BUZZ, "b_buzz": B in BUZZ, "a_vowel": A in H.VOWELS, "b_vowel": B in H.VOWELS, "voiced": A in VOICED and B in VOICED, "same": A == B}
        f["quiet_a"], f["quiet_b"] = f["quiet"] * f["a_stop"], f["quiet"] * f["b_stop"]
        f["dist_a"], f["dist_b"] = f["dist"] * f["a_stop"], f["dist"] * f["b_stop"]
        out.append([float(f[n]) for n in NAMES])
    return out


def kind(A, B):
    if A == B:
        return "same"
    if A in H.VOWELS:
        return "vowel-vowel" if B in H.VOWELS else "vowel-consonant"
    if B in H.VOWELS:
        return "stop-vowel" if A in STOPS else "consonant-vowel"
    return "consonants"


class Rows:
    def __init__(self):
        self.x, self.truth, self.kind, self.who, self.more = [], [], [], [], []

    def add(self, row, truth, kind_, who, more=0.0):
        if row is not None:
            self.x.append(row)
            self.truth.append(truth)
            self.kind.append(kind_)
            self.who.append(who)
            self.more.append(more)

    def save(self, out):
        os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
        np.savez(out, x=np.asarray(self.x, np.float32), truth=np.asarray(self.truth, np.float32), kind=np.asarray(self.kind), who=np.asarray(self.who), more=np.asarray(self.more, np.float32))
        print(out, len(self.x), "boundaries", collections.Counter(self.kind), flush=True)


def silences(path):
    """[(word, begins, ends)] of the first tier of a TextGrid, without the silences."""
    t = open(path, encoding="utf8").read()
    tier = t[t.index('"words"'):]
    nxt = tier.find('class = "IntervalTier"', 10)
    tier = tier if nxt < 0 else tier[:nxt]
    got = re.findall(r'xmin = ([\d.]+)\s+xmax = ([\d.]+)\s+text = "([^"]*)"', tier)
    return [(w.lower(), float(a), float(b)) for a, b, w in got if w not in ("", "sil", "sp", "spn", "<eps>")]


def read(model, lexpath, root, marks, out, shard, shards):
    import soundfile as sf
    lex, ear, rows = H.lexicon(lexpath), Listener(model), Rows()
    grids = {os.path.basename(f)[:-9]: f for f in glob.glob(os.path.join(marks, "**", "*.TextGrid"), recursive=True)}
    items = []
    for f in sorted(glob.glob(os.path.join(root, "**", "*.trans.txt"), recursive=True)):
        for l in open(f):
            u, t = l.strip().split(" ", 1)
            w = t.lower().split()
            if u in grids and 4 <= len(w) <= 40 and all(x in lex for x in w):
                items.append((os.path.join(os.path.dirname(f), u + ".flac"), u, w))
    random.Random(7).shuffle(items)
    for n, (f, u, w) in enumerate(items[shard::shards]):
        x, _ = sf.read(f, dtype="float32")
        said = silences(grids[u])
        if len(x) > 14 * SR or [q for q, _, _ in said] != w:
            continue
        ph, at = H.flat([lex[q][0] for q in w])
        spans = ear.spans(x, [G.PIDX[p] for p in ph])
        if spans is None:
            continue
        for k, row in enumerate(boundaries(x, ph, at, spans), 1):
            rows.add(row, max(0.0, said[k][1] - said[k - 1][2]) * 1000, kind(ph[at[k] - 1], ph[at[k]]), u.split("-")[0])
        if n % 50 == 0:
            print(n, len(rows.x), flush=True)
    rows.save(out)


def blocks(model, lexpath, folder, words, bank, out, part, shard, shards):
    """The same sentence said in one breath and word by word."""
    import sherpa_onnx as so
    from scipy.signal import resample_poly
    lex, ear, rows = H.lexicon(lexpath), Listener(model), Rows()
    say = {l.split(" || ")[0] for l in open(words, encoding="utf8").read().splitlines()}
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, vits=so.OfflineTtsVitsModelConfig(
        model=glob.glob(os.path.join(folder, "*.onnx"))[0], tokens=os.path.join(folder, "tokens.txt"), lexicon=words))))
    sents = [l.split("\t")[5] for l in gzip.open(bank).read().decode().splitlines() if not l.startswith("#")]
    sents = [s for i, s in enumerate(sents) if i % 2 == (part == "check")]
    rng = random.Random(f"{part} {shard}")
    rng.shuffle(sents)
    speakers = [i for i in range(tts.num_speakers) if i % 2 == (part == "check")]

    def voice_of(text, sid, speed):
        o = tts.generate(text, sid=sid, speed=speed)
        return resample_poly(np.asarray(o.samples, np.float64), SR // 50, o.sample_rate // 50)

    def trimmed(x):
        e = envelope(x)
        on = np.flatnonzero(e > e.max() - 32)
        return x[max(0, on[0] * HOP - 80):on[-1] * HOP + WIN + 80] if len(on) else x

    done = 0
    for s in sents:
        w = re.findall(r"[a-z]+(?:'[a-z]+)?", s.lower())
        if done >= 170:
            break
        if "," in s or not 3 <= len(w) <= 9 or any(q not in lex or q not in say for q in w):
            continue
        done += 1
        sid, speed = rng.choice(speakers), rng.uniform(.8, 1.05)
        ph, at = H.flat([lex[q][0] for q in w])
        seq = [G.PIDX[p] for p in ph]
        # Said in one breath; then word by word, each word on its own, with a different silence before each.
        gaps = [rng.choice([0, 40, 80, 120, 200, 300]) for _ in w]
        slow = [voice_of(" ".join(w) + ".", sid, speed)]
        parts = [trimmed(voice_of(q + ("." if i == len(w) - 1 else ","), sid, speed)) for i, q in enumerate(w)]
        slow.append(np.concatenate([np.zeros(1600)] + [y for q, g in zip(parts, gaps) for y in (np.zeros(g * SR // 1000), q)] + [np.zeros(1600)]))
        dirty = rng.random() < .5
        for way, x in enumerate(slow):
            x = x / max(1e-3, np.abs(x).max()) * .4
            x = H.room(x, np.random.default_rng(done)) if dirty else x + np.random.default_rng(done).standard_normal(len(x)) * 3e-4
            spans = ear.spans(x, seq)
            if spans is None:
                continue
            for k, row in enumerate(boundaries(x, ph, at, spans), 1):
                rows.add(row, 0.0 if way == 0 else -1.0 if gaps[k] == 0 else float(gaps[k]), ("breath " if way == 0 else "blocks ") + kind(ph[at[k] - 1], ph[at[k]]), f"{os.path.basename(folder)}-{sid}")
    rows.save(out)


def learners(model, lexpath, root, out, shard, shards):
    """No truth here, only a question: do the people whom teachers call fluent join more words?"""
    import soundfile as sf
    ear, rows = Listener(model), Rows()
    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    spk = dict(l.split() for l in open(os.path.join(root, "test", "utt2spk")))
    age = {k: float(v) for k, v in (l.split() for l in open(os.path.join(root, "test", "spk2age")))}
    for l in open(os.path.join(root, "test", "wav.scp")).read().splitlines()[shard::shards]:
        u, f = l.split()
        x, _ = sf.read(os.path.join(root, f), dtype="float32")
        ph, at = [], []
        for w in scores[u]["words"]:
            at.append(len(ph))
            ph += [G.norm_phone(p) for p in w["phones"]]
        spans = ear.spans(x, [G.PIDX[p] for p in ph])
        if spans is None:
            continue
        for k, row in enumerate(boundaries(x, ph, at, spans), 1):
            rows.add(row, scores[u]["fluency"], kind(ph[at[k] - 1], ph[at[k]]), ("child " if age[spk[u]] <= 15 else "adult ") + u, k)
    rows.save(out)


def fit(X, y, w):
    """Logistic regression with a small penalty, on standardised columns; returned for the plain ones."""
    mu, sd = np.average(X, 0, w), np.sqrt(np.average((X - np.average(X, 0, w)) ** 2, 0, w)) + 1e-6
    Z = np.c_[(X - mu) / sd, np.ones(len(X))]
    b = np.zeros(Z.shape[1])
    for _ in range(40):
        p = 1 / (1 + np.exp(-np.clip(Z @ b, -30, 30)))
        W = w * (p * (1 - p) + 1e-6)
        g = Z.T @ (w * (y - p)) - 1e-2 * b * len(X) / 1000
        b += np.linalg.solve((Z * W[:, None]).T @ Z + 1e-2 * len(X) / 1000 * np.eye(len(b)), g)
    return np.r_[b[:-1] / sd, b[-1] - (b[:-1] * mu / sd).sum()]


def load(files):
    zs = [np.load(f, allow_pickle=False) for f in files]
    zs = [z for z in zs if len(z["x"])]
    return tuple(np.concatenate([z[k] for z in zs]) for k in ("x", "truth", "kind", "who", "more"))


def decide(out, folder):
    def of(part, what):
        fs = sorted(glob.glob(os.path.join(folder, "**", f"{part}-{what}-*.npz"), recursive=True))
        return load(fs) if fs else None
    X, y, w = [], [], []
    for what in ("natives", "voices"):
        x, t, k, *_ = of("fit", what)
        joined, apart = (t >= 0) & (t < 15), t >= (110 if what == "natives" else 35)
        keep = joined | apart
        X.append(x[keep])
        y.append(apart[keep].astype(float))
        # Both answers and both sources weigh the same: people do not say how rare blocks are for a learner.
        w.append(np.where(apart[keep], .5 / apart.sum(), .5 / joined.sum()))
        print(f"{what}: {joined.sum()} joined, {apart.sum()} apart, {(~keep).sum()} in between")
    X, y, w = np.concatenate(X), np.concatenate(y), np.concatenate(w)
    b = fit(X.astype(np.float64), y, w / w.mean())
    sure = lambda x: x @ b[:-1] + b[-1]  # noqa: E731
    # "Apart" is what the learner is told to work on: of a hundred words that natives join, it may be wrong about two.
    x, t, *_ = of("fit", "natives")
    z = sure(x)
    apart = float(np.quantile(z[(t >= 0) & (t < 15)], .98))
    x2, t2, k2, *_ = of("fit", "voices")
    z2 = sure(x2)
    # "Joined" is praise: of a hundred words said in blocks, it may be given to five.
    joined = float(min(np.quantile(z2[t2 >= 35], .05), np.quantile(z[t >= 110], .05), apart))
    print("limits: joined under", round(joined, 2), ", apart over", round(apart, 2))

    def table(title, z, groups):
        print(title)
        for name, m in groups:
            if m.sum():
                print(f"  {name:34s} {m.sum():6d}   joined {np.mean(z[m] < joined):6.1%}   unsure {np.mean((z[m] >= joined) & (z[m] <= apart)):6.1%}   apart {np.mean(z[m] > apart):6.1%}")
    report = {}
    for part in ("fit", "check"):
        got = of(part, "natives")
        if got:
            x, t, k, *_ = got
            z = sure(x)
            table(f"natives reading, {part}", z, [("no silence between the words", t < 15), ("15 to 60 ms", (t >= 15) & (t < 60)), ("60 to 110 ms", (t >= 60) & (t < 110)), ("110 to 200 ms", (t >= 110) & (t < 200)), ("more than 200 ms", t >= 200)]
                  + [(f"no silence, {q}", (t < 15) & (k == q)) for q in sorted(set(k))])
            report[f"natives {part}: false apart"] = float(np.mean(z[t < 15] > apart))
        got = of(part, "voices")
        if got:
            x, t, k, *_ = got
            z = sure(x)
            table(f"voices, {part}", z, [("in one breath", t == 0), ("word by word, no silence", t == -1)] + [(f"word by word, {g} ms", t == g) for g in (40, 80, 120, 200, 300)]
                  + [(f"{q}", (k == q) & ((t == 0) | (t >= 40))) for q in sorted(set(k))])
            report[f"voices {part}: blocks found"] = float(np.mean(z[t >= 80] > apart))
    got = of("check", "learners")
    if got:
        x, t, k, who, _ = got
        z = sure(x)
        for group in ("adult", "child"):
            us = sorted({q for q in who if q.startswith(group)})
            share, mark = [], []
            for u in us:
                m = who == u
                if m.sum() >= 4:
                    share.append(np.mean(z[m] > apart))
                    mark.append(t[m][0])
            share, mark = np.array(share), np.array(mark)
            print(f"learners, {group}: {len(share)} sentences, words apart {share.mean():.1%}; correlation with the teachers' fluency {np.corrcoef(share, mark)[0, 1]:.2f}")
            for a, c in ((0, 5), (5, 7), (7, 9), (9, 11)):
                m = (mark >= a) & (mark < c)
                if m.sum() > 10:
                    print(f"    fluency {a} to {c - 1}: apart {share[m].mean():.1%} ({m.sum()} sentences)")
    print("weights", {n: round(float(v), 3) for n, v in zip(NAMES + ["bias"], b)})
    json.dump({"version": 1, "names": NAMES, "weights": [round(float(v), 5) for v in b[:-1]], "bias": round(float(b[-1]), 5), "joined": round(joined, 4), "apart": round(apart, 4), "report": report}, open(out, "w"), indent=1)


if __name__ == "__main__":
    v = sys.argv
    {"read": lambda: read(*v[2:7], int(v[7]), int(v[8])), "blocks": lambda: blocks(*v[2:9], int(v[9]), int(v[10])), "learners": lambda: learners(*v[2:6], int(v[6]), int(v[7])), "decide": lambda: decide(*v[2:4])}[v[1]]()
