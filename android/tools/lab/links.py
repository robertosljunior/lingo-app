"""Did the two words touch? Measures every boundary between words in the sound itself, and counts how often that is right.

usage: python links.py read <phone model> <lexicon.bin> <librispeech dir> <alignments dir> <out.npz> <shard> <shards>
       python links.py blocks <phone model> <lexicon.bin> <voice folder> <british words> <sentences.bin> <out.npz> <fit|check> <shard> <shards>
       python links.py learners <phone model> <lexicon.bin> <speechocean762 dir> <out.npz> <shard> <shards>
       NET=<links.onnx> python links.py golden <out.json>      (several networks, with commas between them, may sit the exam together)
       python links.py decide <out.json> <folder with fit-*.npz and check-*.npz>

"Pick it up" said by somebody fluent is one stretch of sound; said in blocks, each word begins again. The transcript
is the same both times, so only the sound can tell. What is measured between the last sound of a word and the first
of the next: how long it is quiet, how deep the sound falls, how long the voice stops, all next to the pace of that
speaker. A closed T or K is quiet too, and is not a pause.

Truth comes from two places, because natives hardly ever speak in blocks:
  * people reading books (LibriSpeech, CC BY 4.0) with the silences marked by the Montreal Forced Aligner (Lugosch
    et al., CC BY 4.0): dev-clean decides the numbers, test-clean, with other readers, judges them;
  * ready-made voices reading whole sentences, and the same sentences word by word with short silences between.
The answer has three values: joined, apart, and unsure.

Measured by hand (NAMES) this finds few gaps once slow speech is judged by itself, so with NET=<links.onnx> in the
environment the small network of links_gpu.py is asked instead, on the same boundaries. It learned from other people:
readers of train-clean-100, never from the ready-made voices or the learners. The app uses the network: core/speech/Linking.kt.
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


class Network:
    """links.onnx, asked as the app asks it."""

    def __init__(self, model):
        import onnxruntime as ort
        self.s = ort.InferenceSession(model, providers=["CPUExecutionProvider"])

    def __call__(self, x, phones, at, spans):
        k = [i for i in range(1, len(at)) if spans[at[i] - 1][0] >= 0 and spans[at[i]][0] >= 0]
        if not k:
            return {}
        middle = lambda j: (spans[j][0] + spans[j][1] + 1) * 2  # noqa: E731  steps of 5 ms
        whole = lambda v: np.array(v, np.int64)  # noqa: E731
        z = self.s.run(None, {"sound": np.asarray(x, np.float32)[None], "a": whole([middle(at[i] - 1) for i in k]), "b": whole([middle(at[i]) for i in k]),
                              "first": whole([G.PIDX[phones[at[i] - 1]] for i in k]), "second": whole([G.PIDX[phones[at[i]]] for i in k])})[0]
        return dict(zip(k, z))


# Several candidates may sit the same exam at once: "one.onnx,two.onnx". The part that sets the limits also chooses among them.
NETS = [Network(p) for p in os.environ.get("NET", "").split(",") if p]
NET = NETS[0] if NETS else None


def boundaries(x, phones, at, spans):
    """One row of NAMES for each pair of neighbouring words, and what the network says; None where a sound was not found."""
    heard = [n(x, phones, at, spans) for n in NETS]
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
        out.append([float(f[n]) for n in NAMES] + [float(h[k]) for h in heard])
    return out


def golden(out):
    """A few made-up sentences, where their words meet, and what the network says: the Kotlin port must say the same."""
    def sound(n, f):
        s = np.arange(n) / SR
        return sum(np.sin(2 * np.pi * f * k * s) / k for k in range(1, 20)) * .1 if f else np.zeros(n)

    def hiss(n, seed, loud):
        v, z = np.zeros(n), seed
        for i in range(n):
            z = (z * 1103515245 + 12345) % 2 ** 31
            v[i] = (z / 2 ** 30 - 1) * loud
        return v
    cases = []
    for name, phones, words, lengths, tones in (
            ("joined", ["K", "AE", "N", "AY"], [0, 0, 0, 1], [60, 160, 80, 200], [0, 130, 118, 122]),
            ("apart", ["K", "AE", "N", "AY"], [0, 0, 0, 1], [60, 160, 80, 200], [0, 130, 118, 122]),
            ("closed", ["P", "IH", "K", "IH", "T"], [0, 0, 0, 1, 1], [60, 100, 60, 120, 60], [0, 210, 0, 220, 0]),
            ("three words", ["AY", "S", "IY", "Y", "UW"], [0, 1, 1, 2, 2], [180, 90, 150, 70, 220], [120, 0, 150, 140, 110])):
        x, spans, at = [np.zeros(3200)], [], 10
        for i, (n, f) in enumerate(zip(lengths, tones)):
            if name == "apart" and i == 3:
                x.append(np.zeros(140 * 16))
                at += 7
            x.append(sound(n * 16, f))
            spans.append((at, at + n // 20 - 1))
            at += n // 20
        x.append(np.zeros(3200))
        x = np.concatenate(x)
        x = (x + hiss(len(x), 7 + len(phones), 4e-4)).astype(np.float32)
        starts = [words.index(w) for w in range(words[-1] + 1)]
        said = NET(x, phones, starts, spans)
        cases.append({"name": name, "phones": phones, "words": words, "lengths": lengths, "tones": tones, "silence": 140 if name == "apart" else 0, "spans": spans, "open": [round(float(said[k]), 4) for k in range(1, len(starts))]})
    json.dump(cases, open(out, "w"), indent=1)


# The kinds of boundary where the app may promise a link.
CAN = ("consonant-vowel", "stop-vowel", "vowel-vowel", "same")
PACES = [70, 80, 90, 100, 110, 120, 135, 160]
# In each of the four parts. With 220 the limit for slow speech hung on the nine strangest of 470 boundaries.
SENTENCES = 700
SLOW = 110  # ms a sound, pauses included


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
        if done >= SENTENCES:
            break
        if "," in s or not 3 <= len(w) <= 9 or any(q not in lex or q not in say for q in w):
            continue
        done += 1
        # Slow is not the same as in blocks. Both are made at every pace: when the links were all fast and the blocks all
        # slow, the pace alone decided, and whoever speaks slowly was told that nothing touched.
        sid, breath, each = rng.choice(speakers), rng.uniform(.38, 1.1), rng.uniform(.75, 1.8)
        ph, at = H.flat([lex[q][0] for q in w])
        seq = [G.PIDX[p] for p in ph]
        # Said in one breath; then word by word, each word on its own, with a different silence before each.
        gaps = [rng.choice([0, 40, 80, 120, 200, 300]) for _ in w]
        slow = [voice_of(" ".join(w) + ".", sid, breath)]
        parts = [trimmed(voice_of(q + ("." if i == len(w) - 1 else ","), sid, each)) for i, q in enumerate(w)]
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
    kept = {}

    def of(part, what):
        if (part, what) not in kept:
            fs = sorted(glob.glob(os.path.join(folder, "**", f"{part}-{what}-*.npz"), recursive=True))
            kept[part, what] = load(fs) if fs else None
        return kept[part, what]

    # A ready-made voice that is told to speak very slowly pauses between words by itself, also "in one breath". Where it
    # stays quiet for longer, next to its pace, than 99 in 100 boundaries of natives without a silence do, nobody can say
    # that it joined the words: those are neither joined nor apart. This looks at the sound alone, never at the network.
    x, t, *_ = of("fit", "natives")
    calm = lambda x: x[:, NAMES.index("quiet")] / np.maximum(x[:, NAMES.index("pace")], .4)  # noqa: E731
    shut = lambda x: (x[:, NAMES.index("a_stop")] + x[:, NAMES.index("b_stop")]) > 0  # noqa: E731
    most = {q: float(np.quantile(calm(x)[(t < 15) & (shut(x) == q)], .99)) for q in (False, True)}
    for part in ("fit", "check"):
        if of(part, "voices"):
            x, t, *rest = of(part, "voices")
            alone = (t == 0) & (calm(x) > np.where(shut(x), most[True], most[False]))
            print(f"{part}: {alone.sum()} of {(t == 0).sum()} boundaries of voices in one breath are pauses of the voice itself: quiet for {np.median(x[alone, NAMES.index('quiet')]) * 100:.0f} ms, the others for {np.median(x[(t == 0) & ~alone, NAMES.index('quiet')]) * 100:.0f} ms")
            kept[part, "voices"] = (x, np.where(alone, -2, t), *rest)
    print("quieter than this, in sounds of that speaker, is a pause:", {("with a closed sound" if q else "without one"): round(v, 2) for q, v in most.items()})
    PACE = NAMES.index("pace")
    X, y, w = [], [], []
    for what in ("natives", "voices"):
        x, t, k, *_ = of("fit", what)
        joined, apart = (t >= 0) & (t < 15), t >= (110 if what == "natives" else 35)
        print(f"{what}: {joined.sum()} joined, {apart.sum()} apart, {(~(joined | apart)).sum()} in between")
        # Both answers and both sources weigh the same, and so does every pace: people do not say how rare blocks are for
        # a learner, and speaking slowly is no proof of anything.
        step = np.digitize(x[:, PACE] * 100, PACES)
        g = np.zeros(len(x))
        for q in np.unique(step):
            for side in (joined, apart):
                m = side & (step == q)
                if m.sum():
                    g[m] = min(m.sum(), 300) / 300 / m.sum()
        keep = joined | apart
        X.append(x[keep])
        y.append(apart[keep].astype(float))
        w.append(g[keep] / g.sum())
    X, y, w = np.concatenate(X), np.concatenate(y), np.concatenate(w)
    nets = X.shape[1] - len(NAMES)
    if nets:
        # The networks have learned elsewhere: here only their limits are set.
        opinions = [lambda x, j=j: x[:, len(NAMES) + j].astype(np.float64) for j in range(nets)]
    else:
        b = fit(X.astype(np.float64), y, w / w.mean())
        opinions = [lambda x: x @ b[:-1] + b[-1]]
    # "Apart" is what the learner is told to work on. Of a hundred words that natives join it may be wrong about three, in
    # each kind of link by itself, and also in slow speech; new readers always do a little worse, so here it is set at one.
    # Slow and quick speech have limits of their own: with a single one, a slow voice with its long closed sounds decided
    # for everybody, and in quick speech nothing was gained by it.
    x, t, k, *_ = of("fit", "natives")
    x2, t2, k2, *_ = of("fit", "voices")
    slow, slow2 = x[:, PACE] * 100 >= SLOW, x2[:, PACE] * 100 >= SLOW
    ok = (t < 15) & np.isin(k, CAN)

    def limits(sure):
        z, z2 = sure(x), sure(x2)
        apart, joined = [], []
        for late in (False, True):
            m, m2 = slow == late, slow2 == late
            apart.append(max([float(np.quantile(z[ok & m & (k == q)], .99)) for q in CAN if (ok & m & (k == q)).sum() > 200] + [float(np.quantile(z[ok & m], .98 if late else .99)), float(np.quantile(z2[(t2 == 0) & m2], .98))]))
            # "Joined" is praise: of a hundred words said in blocks, it may be given to five.
            joined.append(float(min(np.quantile(z2[(t2 >= 35) & m2], .04), np.quantile(z[(t >= 110) & m], .04), apart[-1])))
        found = [float(np.mean(z2[(t2 == 80) & (slow2 == late)] > apart[late])) for late in (False, True)]
        return apart, joined, found

    options = [limits(f) for f in opinions]
    for j, (a, j2, f) in enumerate(options):
        print(f"candidate {j + 1}: apart over {a[0]:.2f}, slow {a[1]:.2f}; joined under {j2[0]:.2f}, slow {j2[1]:.2f}; gaps of 80 ms found where the limits are set: quick {f[0]:.1%}, slow {f[1]:.1%}")
    # Chosen by the part that sets the limits, never by the exam.
    best = int(np.argmax([min(f) for *_, f in options]))
    sure, (apart, joined, _) = opinions[best], options[best]
    print("candidate", best + 1, "goes to the exam")

    def said(x):
        late = (x[:, PACE] * 100 >= SLOW).astype(int)
        z = sure(x)
        return np.where(z > np.array(apart)[late], 1, np.where(z < np.array(joined)[late], -1, 0))

    def table(title, z, groups):
        print(title)
        for name, m in groups:
            if m.sum():
                print(f"  {name:34s} {m.sum():6d}   joined {np.mean(z[m] < 0):6.1%}   unsure {np.mean(z[m] == 0):6.1%}   apart {np.mean(z[m] > 0):6.1%}")
    report = {}
    for part in ("fit", "check"):
        got = of(part, "natives")
        if got:
            x, t, k, *_ = got
            z = said(x)
            table(f"natives reading, {part}", z, [("no silence between the words", t < 15), ("15 to 60 ms", (t >= 15) & (t < 60)), ("60 to 110 ms", (t >= 60) & (t < 110)), ("110 to 200 ms", (t >= 110) & (t < 200)), ("more than 200 ms", t >= 200)]
                  + [(f"no silence, {q}", (t < 15) & (k == q)) for q in sorted(set(k))])
            pace, ok = x[:, PACE] * 100, (t < 15) & np.isin(k, CAN)
            report[f"natives {part}: false apart"] = {q: round(float(np.mean(z[(t < 15) & (k == q)] > 0)), 4) for q in CAN} | {
                f"{a} to {c} ms a sound": round(float(np.mean(z[ok & (pace >= a) & (pace < c)] > 0)), 4) for a, c in ((0, 85), (85, SLOW), (SLOW, 999))}
        got = of(part, "voices")
        if got:
            x, t, k, *_ = got
            z = said(x)
            table(f"voices, {part}", z, [("in one breath", t == 0), ("pausing by themselves", t == -2), ("word by word, no silence", t == -1)] + [(f"word by word, {g} ms", t == g) for g in (40, 80, 120, 200, 300)]
                  + [(f"{q}", (k == q) & ((t == 0) | (t >= 40))) for q in sorted(set(k))])
            pace = x[:, PACE] * 100
            report[f"voices {part}: slow but joined, called apart"] = round(float(np.mean(z[(t == 0) & (pace >= SLOW)] > 0)), 4)
            report[f"voices {part}: quick but joined, called apart"] = round(float(np.mean(z[(t == 0) & (pace < SLOW)] > 0)), 4)
            report[f"voices {part}: blocks of 80 ms found"] = {"quick": round(float(np.mean(z[(t == 80) & (pace < SLOW)] > 0)), 4), "slow": round(float(np.mean(z[(t == 80) & (pace >= SLOW)] > 0)), 4)}
            report[f"voices {part}: blocks called joined"] = round(float(np.mean(z[t >= 40] < 0)), 4)
    got = of("check", "learners")
    if got:
        x, t, k, who, _ = got
        z = said(x)
        for group in ("adult", "child"):
            us = sorted({q for q in who if q.startswith(group)})
            share, mark = [], []
            for u in us:
                m = who == u
                if m.sum() >= 4:
                    share.append(np.mean(z[m] > 0))
                    mark.append(t[m][0])
            share, mark = np.array(share), np.array(mark)
            print(f"learners, {group}: {len(share)} sentences, words apart {share.mean():.1%}; correlation with the teachers' fluency {np.corrcoef(share, mark)[0, 1]:.2f}")
            for a, c in ((0, 5), (5, 7), (7, 9), (9, 11)):
                m = (mark >= a) & (mark < c)
                if m.sum() > 10:
                    print(f"    fluency {a} to {c - 1}: apart {share[m].mean():.1%} ({m.sum()} sentences)")
            pace, mine = x[:, PACE] * 100, np.char.startswith(who.astype(str), group)
            print("    by pace and fluency:", ", ".join(f"{a}-{c} ms, {f}: {np.mean(z[m] > 0):.0%} of {m.sum()}" for a, c in ((0, 85), (85, SLOW), (SLOW, 150), (150, 999)) for f, lo, hi in (("under 7", 0, 7), ("7 and 8", 7, 9), ("9 and 10", 9, 11))
                                                               for m in [mine & (pace >= a) & (pace < c) & (t >= lo) & (t < hi)] if m.sum() > 30))
    good = max(report["natives check: false apart"].values()) <= .03 and report["voices check: slow but joined, called apart"] <= .03 and report["voices check: quick but joined, called apart"] <= .03 and min(report["voices check: blocks of 80 ms found"].values()) >= .8 and report["voices check: blocks called joined"] <= .05
    print("report", json.dumps(report))
    print("GOOD ENOUGH for the app" if good else "NOT good enough for the app")
    found = {"slow": SLOW, "joined": [round(v, 4) for v in joined], "apart": [round(v, 4) for v in apart], "report": report}
    if nets:
        json.dump({"version": 3, "candidate": best + 1, **found}, open(out, "w"), indent=1)
        return
    print("weights", {n: round(float(v), 3) for n, v in zip(NAMES + ["bias"], b)})
    json.dump({"version": 1, "names": NAMES, "weights": [round(float(v), 5) for v in b[:-1]], "bias": round(float(b[-1]), 5), **found}, open(out, "w"), indent=1)


if __name__ == "__main__":
    v = sys.argv
    {"read": lambda: read(*v[2:7], int(v[7]), int(v[8])), "blocks": lambda: blocks(*v[2:9], int(v[9]), int(v[10])), "learners": lambda: learners(*v[2:6], int(v[6]), int(v[7])), "golden": lambda: golden(v[2]), "decide": lambda: decide(*v[2:4])}[v[1]]()
