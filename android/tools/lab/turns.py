"""Has the learner finished, or are they looking for a word?

usage: python turns.py hear <models.json of the app> <what> <folder> <smart-turn.onnx> <out.json>
       python turns.py decide <folder with the json files> <out.json>
       python turns.py golden <wav of 16 kHz> <out.json>
  what: dev or test (the EdAcc conversations), learners (speechocean762), brazilians (Speech Accent Archive)

Until now the app only counts silence, and gives beginners more of it. Three witnesses can tell more after half a second:
  the melody   Smart Turn v3.2 (Daily, BSD-2), 8 MB, listens to the last eight seconds
  the words    the recogniser of the app, asked while the pause is still going on: "I went to the" is not an end, and it
               writes a full stop only where a sentence can end
  the pace     how much was said before
The exam are silences of at least half a second:
  EdAcc        video calls between friends with many first languages (Edinburgh, CC BY-SA 4.0). When the same person goes on it
               was a pause ("mid" inside a sentence, "between" two of them), when the other one speaks it was an end ("shift").
               The dev conversations set the rule, the test conversations judge it.
  learners     read sentences, so that a pause inside is a pause and the end is an end (CC BY 4.0). Only judged.
  brazilians   33 people reading one paragraph (CC BY-NC-SA 4.0). Only judged.
What leaves this file are numbers and the last words before a silence.
"""
from __future__ import annotations

import collections
import csv
import glob
import json
import math
import os
import random
import re
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

SR, HOP = 16000, 512
ASK = 500  # ms of silence after which the app would ask
VAD = os.path.join(os.path.dirname(os.path.abspath(__file__)), "../../app/src/main/assets/silero_vad.int8.onnx")
PARAGRAPH = """Please call Stella. Ask her to bring these things with her from the store: Six spoons of fresh snow peas, five thick slabs of blue
cheese, and maybe a snack for her brother Bob. We also need a small plastic snake and a big toy frog for the kids. She can scoop these things into
three red bags, and we will go meet her Wednesday at the train station."""


class Voice:
    """Probability of a voice in every 32 ms, as Listener.kt asks for it."""

    def __init__(self):
        import onnxruntime as ort
        o = ort.SessionOptions()
        o.intra_op_num_threads = 1
        self.s = ort.InferenceSession(VAD, o, providers=["CPUExecutionProvider"])

    def __call__(self, x):
        h = c = np.zeros((2, 1, 64), np.float32)
        out = np.zeros(len(x) // HOP, np.float32)
        for i in range(len(out)):
            p, h, c = self.s.run(None, {"x": x[None, i * HOP:(i + 1) * HOP], "h": h, "c": c})
            out[i] = p[0, 0]
        return out


def mel_filters(n=80, fft=400):
    """Slaney's, as Whisper uses them."""
    hz = lambda m: np.where(m >= 15, 1000 * np.exp((m - 15) * math.log(6.4) / 27), m * 200 / 3)  # noqa: E731
    top = 15 + 27 * math.log(8) / math.log(6.4)
    f = hz(np.linspace(0, top, n + 2))
    k = np.arange(fft // 2 + 1) * SR / fft
    up, down = (k[None] - f[:-2, None]) / (f[1:-1] - f[:-2])[:, None], (f[2:, None] - k[None]) / (f[2:] - f[1:-1])[:, None]
    return np.maximum(0, np.minimum(up, down)) * (2 / (f[2:] - f[:-2]))[:, None]


FILTERS = mel_filters()


def picture(x):
    """What Smart Turn looks at: the last eight seconds, silence first when there is less. The app has to draw the same."""
    n = 8 * SR
    x = x[-n:].astype(np.float64)
    x = np.concatenate([np.zeros(n - len(x)), x])
    x = (x - x.mean()) / np.sqrt(x.var() + 1e-7)
    p = np.pad(x, 200, mode="reflect")
    w = .5 - .5 * np.cos(2 * np.pi * np.arange(400) / 400)
    frames = np.lib.stride_tricks.sliding_window_view(p, 400)[::160][:800]
    power = np.abs(np.fft.rfft(frames * w, axis=1)) ** 2
    m = np.log10(np.maximum(1e-10, power @ FILTERS.T))
    return ((np.maximum(m, m.max() - 8) + 4) / 4).T.astype(np.float32)


class Melody:
    def __init__(self, path):
        import onnxruntime as ort
        o = ort.SessionOptions()
        o.intra_op_num_threads = os.cpu_count() or 2
        self.s = ort.InferenceSession(path, o, providers=["CPUExecutionProvider"])

    def __call__(self, x):
        return float(np.ravel(self.s.run(None, {"input_features": picture(x)[None]})[0])[0])


def silences(p):
    """(first quiet frame, first frame of the next voice) of every silence long enough to ask, counted as in TurnDetector."""
    out, began, last = [], False, 0
    for i, v in enumerate(p):
        if v > (.35 if began else .5):
            if began and (i - last - 1) * 32 >= ASK:
                out.append((last + 1, i))
            began, last = True, i
    return out + ([(last + 1, None)] if began else [])


def edacc(root, part):
    """Every silence of the conversations: (who, second language?, kind, sound since the turn began, silence in ms)."""
    from scipy.signal import resample_poly
    import soundfile as sf
    base = next(os.path.join(d, part) for d, _, f in os.walk(root) if os.path.isdir(os.path.join(d, part)) and os.path.exists(os.path.join(d, part, "segments")))
    home = os.path.dirname(base)
    spk = dict(l.split() for l in open(os.path.join(base, "utt2spk"), encoding="utf8"))
    text = {l.split(maxsplit=1)[0]: (l.split(maxsplit=1) + [""])[1].strip() for l in open(os.path.join(base, "text"), encoding="utf8")}
    learned = {}
    for row in csv.DictReader(open(os.path.join(home, "linguistic_background.csv"), encoding="utf8")):
        k = {re.sub(r"\W+", " ", a or "").strip().lower(): b for a, b in row.items()}
        born, began = (re.search(r"\d{4}", next((v for a, v in k.items() if w in a), "") or "") for w in ("year of birth", "start learning english"))
        # Who began at four or later has another first language.
        learned[row["PARTICIPANT_ID"]] = bool(born and began and int(began[0]) - int(born[0]) >= 4)
    print(part, "speakers", len(set(spk.values())), "of whom learned English later", sum(learned.get(s, False) for s in set(spk.values())), flush=True)
    by = collections.defaultdict(list)
    for l in open(os.path.join(base, "segments"), encoding="utf8"):
        u, rec, a, b = l.split()
        by[rec].append((float(a), float(b), spk[u], text.get(u, "")))
    voice = Voice()
    for rec in sorted(by):
        f = os.path.join(home, "data", rec + ".wav")
        if not os.path.exists(f):
            print("missing", rec)
            continue
        x, rate = sf.read(f, dtype="float32")
        x = x if x.ndim == 1 else x.mean(1)
        x = (resample_poly(x, 1, 2) if rate == 2 * SR else resample_poly(x, SR // 25, rate // 25)).astype(np.float32)
        segs = sorted(by[rec])
        for a, b in silences(voice(x)):
            if b is None:
                continue
            t0, t1 = a * HOP / SR, b * HOP / SR
            before = [s for s in segs if s[0] < t0 - .2 and s[1] > t0 - .6]
            after = [s for s in segs if s[1] > t1 + .1 and s[0] < t1 + .4]
            if len({s[2] for s in before}) != 1 or len({s[2] for s in after}) != 1 or t1 - t0 > 6:
                continue
            s, n = before[-1], after[0]
            if s[2] == n[2]:
                kind = "mid" if s[:2] == n[:2] else "between"
            else:
                kind = "shift"
                # "Mm-hm" is not an answer, it means "go on".
                if len(re.findall(r"[a-z']+", re.sub(r"<[^>]*>", " ", n[3].lower()))) < 3:
                    continue
            # The turn began after the last thing the other person said.
            began = max([q[1] for q in segs if q[2] != s[2] and q[1] < t0] + [0.0])
            mine = [q[0] for q in segs if q[2] == s[2] and q[1] > began and q[0] < t0]
            if not mine:
                continue
            began = max(began, min(mine) - .3, t0 - 20)
            if t0 - began < .5:
                continue
            yield s[2], learned.get(s[2], False), kind, x[int(began * SR):int((t0 + ASK / 1000) * SR)], round((t1 - t0) * 1000)


def floor(x, n, rng):
    """[n] samples as quiet as the quietest part of [x]."""
    e = np.sqrt((x[:len(x) // 320 * 320].reshape(-1, 320) ** 2).mean(1))
    return (rng.standard_normal(n) * max(1e-5, float(np.percentile(e, 5)))).astype(np.float32)


def readers(what, folder):
    """The same for people who read: a silence inside is a pause, the end is an end."""
    from scipy.signal import resample_poly
    import soundfile as sf
    rng, voice = np.random.default_rng(3), Voice()
    if what == "learners":
        items = [(l.split()[0], os.path.join(folder, l.split()[1])) for part in ("train", "test") for l in open(os.path.join(folder, part, "wav.scp"))]
        spk = {u: s for part in ("train", "test") for u, s in (l.split() for l in open(os.path.join(folder, part, "utt2spk")))}
    else:
        items = [(os.path.basename(f), f) for f in sorted(glob.glob(os.path.join(folder, "**", "portuguese*.mp3"), recursive=True))]
        spk = {}
    for u, f in items:
        x, rate = sf.read(f, dtype="float32")
        x = x if x.ndim == 1 else x.mean(1)
        x = x if rate == SR else resample_poly(x.astype(np.float64), SR // 25, rate // 25).astype(np.float32)
        x = np.concatenate([x, floor(x, SR, rng)])
        for a, b in silences(voice(x)):
            t = a * HOP
            if t < SR // 2 or b is not None and (b - a) * 32 > 6000:
                continue
            yield spk.get(u, u), True, "end" if b is None else "mid", x[max(0, t - 20 * SR):t + ASK * SR // 1000], 0 if b is None else (b - a) * 32


def place(said):
    """How far into the paragraph somebody is, and whether a sentence ends there."""
    import difflib
    ref = [(w, bool(re.search(r"[.]$", w))) for w in PARAGRAPH.split()]
    clean = lambda w: re.sub(r"[^a-z]", "", w.lower())  # noqa: E731
    m = [b for b in difflib.SequenceMatcher(None, [clean(w) for w, _ in ref], [clean(w) for w in said], autojunk=False).get_matching_blocks() if b.size]
    return ref[m[-1].a + m[-1].size - 1][1] if m and m[-1].b + m[-1].size == len(said) else None


def hear(catalog, what, folder, turn, out):
    import eval_ears as E
    import onnxruntime as ort
    from everyday import fetch
    from sure import hear as words_of
    fetch(next(p["files"] for p in json.load(open(catalog, encoding="utf8"))["packs"] if p["id"] == "ears"), lambda p: True)
    real = ort.InferenceSession
    ort.InferenceSession = lambda p, *a, **k: real(p.replace("encoder.slim", "encoder.int8"), *a, **k)
    ears = E.Ears("ears", E.front("nemo"))
    ort.InferenceSession = real
    melody = Melody(turn)
    try:
        from transformers import WhisperFeatureExtractor
        x = np.random.default_rng(1).standard_normal(5 * SR).astype(np.float32) * np.linspace(0, .2, 5 * SR, dtype=np.float32)
        theirs = WhisperFeatureExtractor(chunk_length=8)(np.concatenate([np.zeros(3 * SR, np.float32), x]), sampling_rate=SR, return_tensors="np", padding="max_length", max_length=8 * SR, truncation=True, do_normalize=True).input_features[0]
        print("the same picture as theirs within", float(np.abs(theirs - picture(x)).max()), flush=True)
    except ImportError:
        pass
    items = list(edacc(folder, what) if what in ("dev", "test") else readers(what, folder))
    print(what, collections.Counter(k for _, _, k, _, _ in items), flush=True)
    random.Random(5).shuffle(items)
    most, taken, rows = int(os.environ.get("MOST", 900)), collections.Counter(), []
    for who, second, kind, x, ms in items:
        # No single talker decides anything.
        if taken[kind, second] >= most or taken[who, kind] >= 60:
            continue
        taken[kind, second] += 1
        taken[who, kind] += 1
        x = x / max(1e-3, float(np.abs(x).max())) * .5
        said = words_of(ears, x[:len(x) - (ASK - 256) * SR // 1000])
        if what == "brazilians" and kind == "mid":
            end = place([w for w, _ in said])
            if end is None:
                continue
            kind = "between" if end else "mid"
        rows.append({"who": who, "second": second, "kind": kind, "ms": ms, "melody": round(melody(x), 5), "words": len(said), "last": [w for w, _ in said[-3:]], "sure": round(float(np.mean([p for _, p in said])), 3) if said else 0.0, "s": round(len(x) / SR - .5, 2)})
        if len(rows) % 200 == 0:
            print(len(rows), flush=True)
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    json.dump({"what": what, "rows": rows}, open(out, "w", encoding="utf8"), ensure_ascii=False)


# Nobody ends an answer with these, apart from questions such as "Where are you from?".
OPEN = set("the a an my your our their its and but or because if although while than as of into onto the every each very quite is are was were am be been being i'm you're we're they're he's she's it's i we he they who whose which um uh er erm uhm mm like".split())
PREPOSITIONS = set("to for in on at with from by about after before until without between under over through during".split())
WH = set("who whom whose what where which when why how".split())


def dangling(words):
    """The sentence cannot be over: "I went to the". Questions may end with a preposition, short answers with "I am"."""
    w = [re.sub(r"[^a-z']", "", v.lower()) for v in words]
    w = [v for v in w if v]
    if not w:
        return False
    if w[-1] in ("is", "are", "was", "were", "am", "i", "we", "he", "they", "be", "been"):
        # "Yes, I am." "I don't know who they are."
        return w[-1] in ("i", "we", "he", "they") or len(w) < 2 or w[-2] not in ("i", "you", "he", "she", "it", "we", "they", "there", "that", "this", "to", "have", "has", "had", "never", "always", "will", "can", "could", "would", "should", "may", "might", "must")
    return w[-1] in OPEN


def area(good, bad):
    a = np.concatenate([good, bad])
    r = np.empty(len(a))
    o = np.argsort(a, kind="stable")
    r[o] = np.arange(1, len(a) + 1)
    for v in np.unique(a):
        m = a == v
        r[m] = r[m].mean()
    return (r[:len(good)].sum() - len(good) * (len(good) + 1) / 2) / max(1, len(good) * len(bad))


def features(r):
    last = r["last"][-1] if r["last"] else ""
    p = min(max(r["melody"], 1e-4), 1 - 1e-4)
    return [math.log(p / (1 - p)), bool(re.search(r"[.?!]$", last)), last.endswith(","), dangling(r["last"]), any(re.sub(r"[^a-z]", "", w.lower()) in PREPOSITIONS for w in r["last"][-1:]), math.log(1 + r["words"]), 1.0]


def patience(level, child=False):
    return 1900 - 230 * (min(max(level, 1), 5) - 1) + (350 if child else 0)


def decide(folder, out):
    sets = {}
    for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)):
        d = json.load(open(f, encoding="utf8"))
        if "rows" in d:
            sets[d["what"]] = d["rows"]
    ends = ("shift", "end")
    for name, rows in sets.items():
        print(name, len(rows), "silences,", len({r["who"] for r in rows}), "people")
        for second in (False, True):
            part = [r for r in rows if r["second"] == second]
            over = [r for r in part if r["kind"] in ends]
            if len(over) < 10:
                continue
            for kind in ("mid", "between"):
                on = [r for r in part if r["kind"] == kind]
                if len(on) >= 10:
                    print(f"  {'later' if second else 'from birth':10s} {kind:8s} {len(on):5d} against {len(over):5d} ends: melody AUC {area([r['melody'] for r in over], [r['melody'] for r in on]):.3f}; "
                          f"full stop written {np.mean([features(r)[1] for r in on]):.0%} against {np.mean([features(r)[1] for r in over]):.0%}; dangling word {np.mean([features(r)[3] for r in on]):.0%} against {np.mean([features(r)[3] for r in over]):.1%}; "
                          f"silences {np.percentile([r['ms'] for r in on], [25, 50, 75, 90]).astype(int)} ms")
    fit = sets["dev"]
    X = np.array([features(r) for r in fit], float)
    y = np.array([r["kind"] in ends for r in fit], float)
    # Cutting somebody inside a sentence is what hurts; both sides count the same in all.
    w = np.where(y > 0, .5 / max(1, y.sum()), .5 / max(1, (1 - y).sum())) * len(y)
    w *= np.array([.4 if r["kind"] == "between" else 1.0 for r in fit])

    def learn(cols):
        Z, b = X[:, cols], np.zeros(len(cols))
        for _ in range(40):
            p = 1 / (1 + np.exp(-np.clip(Z @ b, -30, 30)))
            b += np.linalg.solve((Z * (w * (p * (1 - p) + 1e-6))[:, None]).T @ Z + np.eye(len(cols)) * .5, Z.T @ (w * (y - p)) - .5 * b)
        return b
    ways = {"melody": [0, 6], "words": [1, 2, 3, 4, 5, 6], "both": [0, 1, 2, 3, 4, 5, 6]}
    weights, report = {}, {}
    for way, cols in ways.items():
        b = weights[way] = learn(cols)
        for name, rows in sets.items():
            for r, v in zip(rows, 1 / (1 + np.exp(-np.array([features(r) for r in rows], float)[:, cols] @ b))):
                r["by " + way] = float(v)
            line = []
            for kind in ("mid", "between"):
                on, over = [r["by " + way] for r in rows if r["kind"] == kind], [r["by " + way] for r in rows if r["kind"] in ends]
                if len(on) >= 10 and len(over) >= 10:
                    line.append(f"{kind} {area(over, on):.3f}")
                    report[f"{name} {way} {kind}"] = round(float(area(over, on)), 4)
            print(f"AUC {way:7s} {name:10s}", ", ".join(line))
    print("weights", {k: np.round(v, 3).tolist() for k, v in weights.items()})

    # The rule, as the phone lives it. The melody is known 50 ms after half a second of silence: when it sounds finished, the
    # wait is short. The words take most of a second more: when they and the melody say that something is missing, it is long.
    def wait(r, rule, base):
        if rule is None:
            return base
        high, quick, low, slow = rule
        if r["by melody"] >= high:
            return max(600, base * quick)
        return base * slow if r["by both"] <= low else base

    def feel(rows, rule, level):
        base = patience(level)
        cut = {k: float(np.mean([r["ms"] >= wait(r, rule, base) for r in rows if r["kind"] == k])) if any(r["kind"] == k for r in rows) else 0.0 for k in ("mid", "between")}
        return cut["mid"], cut["between"], float(np.mean([wait(r, rule, base) for r in rows if r["kind"] in ends]))
    # Chosen on the dev conversations at the level of most learners: a third less cut inside a sentence, no more cut between two
    # sentences than today, and of all the rules that do that the one that waits least when somebody has finished.
    mid0, between0, _ = feel(fit, None, 3)
    best = None
    for high in (.5, .55, .6, .65, .7, .75, .8, .85, .9, .95, 1.1):
        for quick in (.45, .55, .65, .75, .85):
            for low in (.05, .1, .15, .2, .25, .3, .35, .4, .5):
                for slow in (1.3, 1.5, 1.8, 2.1):
                    rule = high, quick, low, slow
                    mid, between, waits = feel(fit, rule, 3)
                    if mid <= .67 * mid0 and between <= between0 + .005 and (best is None or waits < best[0]):
                        best = waits, rule
    if best is None:
        print("NOT good enough for the app: no rule cuts a third less without cutting more between sentences")
        return
    rule = best[1]
    print("rule: sounds finished from", rule[0], "waits", rule[1], "of the usual; sounds open under", rule[2], "waits", rule[3], "of the usual")
    good = True
    for name, rows in sets.items():
        for level in (2, 3, 4):
            (a0, b0, w0), (a1, b1, w1) = feel(rows, None, level), feel(rows, rule, level)
            print(f"  {name:10s} level {level}: cut inside a sentence {a0:.1%} -> {a1:.1%}, between two {b0:.1%} -> {b1:.1%}; waiting at the end {w0:.0f} -> {w1:.0f} ms")
            report[f"{name} level {level}"] = [round(v, 4) for v in (a0, a1, b0, b1, w0, w1)]
            if name in ("test", "learners"):
                # Judged on people the rule has never seen: a fifth fewer cuts inside a sentence, hardly more between two, and
                # hardly a longer wait (set on 24 December 2026, before the conversations were heard).
                good &= a1 <= .8 * a0 and b1 <= b0 + .01 and w1 <= 1.05 * w0
    print("GOOD ENOUGH for the app" if good else "NOT good enough for the app")
    json.dump({"version": 1, "melody": [round(float(v), 5) for v in weights["melody"]], "both": [round(float(v), 5) for v in weights["both"]], "high": rule[0], "quick": rule[1], "low": rule[2], "slow": rule[3], "report": report}, open(out, "w"), indent=1)


def golden(wav, out):
    """What the picture of the app is compared with, in TurnPictureTest."""
    import soundfile as sf
    x, rate = sf.read(wav, dtype="float32")
    assert rate == SR
    m = picture(x)
    json.dump({"every": 25, "rows": [[round(float(v), 4) for v in m[:, t]] for t in range(0, 800, 25)]}, open(out, "w"))


if __name__ == "__main__":
    v = sys.argv
    {"hear": lambda: hear(*v[2:7]), "decide": lambda: decide(*v[2:4]), "golden": lambda: golden(*v[2:4])}[v[1]]()
