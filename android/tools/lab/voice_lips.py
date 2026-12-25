"""The lips of the faces against the sounds that were said (P0-07).

usage: python voice_lips.py place <folder with clips.tsv and sounds> <texts> <phone-en.int8.onnx> <lexicon.bin> <out.json>
           where each sound of each sentence is, by the network that knows sounds, for clips at the natural pace
       python voice_lips.py learn <folder with usual.json and new.json> <folder with usual/ and new/> <out.tsv> [<app/src/main/assets/lips.tsv>]
           where the numbers of each sound lie, for core/talk/Follower.kt; from every second sentence only. The table of the app is
           replaced when it says something else: another machine places a sound a little otherwise, and the third digit changes with it
       java -cp ... app.lingo.core.bench.LipsBench <folder with sounds> <lips.tsv> <assets of the app> <plan.tsv>
           what a face does while each clip is heard, by the code of the app
       python voice_lips.py table <folder with usual.json and new.json> <name>=<folder with usual.tsv and new.tsv> [<name>=<folder> ...]
           the same clips with the lips of one version and of another; only the sentences from which nothing was learned

What was wanted, written down before the first table:
  closes   in a "p", a "b" or an "m" the lips are seen closed, in at least one picture within 60 ms of its middle
  invents  they are not seen closed where nobody closes them: in any other sound, with no p, b, m or pause within 100 ms
  opens    in a vowel the mouth is seen open
  broad, round   it is broad in "ee" and "ay", and round in "oo", "oh" and "w"
  rests    in a pause of 200 ms or more inside a sentence the mouth is closed, from 100 ms after its beginning to 50 ms before its end: who
           is about to speak opens the mouth a little earlier
  begins, ends  milliseconds from the first sound to the first open mouth, and from the last sound to the closed one
  late     by how many milliseconds the opening of the mouth follows the loudness of the voice, where both agree best
A mouth counts as closed when it is open by less than an eighth of what it can, or when the lips are pressed together. It is a computer
that looks at numbers here: how it looks is seen in the films (avatars/watch.py), and how it feels on a phone nobody can say yet.
"""
from __future__ import annotations

import json
import os
import shutil
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [HERE]
SR, PAD, FPS = 16000, .3, 30
LIPS, VOWELS = ("P", "B", "M"), set("AA AE AH AO AW AY EH ER EY IH IY OW OY UH UW".split())
BROAD, ROUND = ("IY", "EY"), ("UW", "OW", "W")
SHUT = .125


def begin(folder, model, lexpath, texts):
    global EAR, LEX, FOLDER, TEXT
    import onnxruntime as ort
    import habits as H
    import voice_check as C
    o = ort.SessionOptions()
    o.intra_op_num_threads = 1
    EAR, LEX, FOLDER = ort.InferenceSession(model, o, providers=["CPUExecutionProvider"]), H.lexicon(lexpath), folder
    TEXT = {r["id"]: r["text"] for r in C.rows(os.path.join(texts, "plan.tsv"))}


def one(c):
    import ctc_gop as G
    import habits as H
    import soundfile as sf
    import voice_check as C
    from scipy.signal import resample_poly
    words = [C.plain(w) for w in C.WORD.findall(TEXT[c["id"]])]
    if not words or any(w not in LEX for w in words):
        return None
    x, rate = sf.read(os.path.join(FOLDER, c["file"]), dtype="float32")
    q = int(np.gcd(SR, rate))
    x = resample_poly(x, SR // q, rate // q).astype(np.float32)
    # Loudness in every hundredth of a second, and where nothing is said.
    e = 10 * np.log10(np.square(x[:len(x) // 160 * 160].astype(np.float64)).reshape(-1, 160).mean(1) + 1e-10)
    limit = max(np.percentile(e, 90) - 30, np.percentile(e, 3) + 5)
    on = np.flatnonzero(e > limit)
    pauses, run = [], 0
    for k in range(on[0], on[-1] + 1):
        if e[k] <= limit:
            run += 1
            continue
        if run >= 20:
            pauses.append([(k - run) * 10, k * 10])
        run = 0
    y = np.pad(x / max(1e-3, float(np.abs(x).max())) * .7, int(PAD * SR))
    ph, bl = G.fold(EAR.run(None, {"audio": ((y - y.mean()) / np.sqrt(y.var() + 1e-7)).astype(np.float32)[None]})[0][0])
    best = None
    for brit in (False, True):
        seq = [p for w in words for p, _ in (H.british([tuple(p) for p in LEX[w][0]]) if brit else LEX[w][0])]
        if len(bl) >= len(seq):
            s = C.likely(ph, bl, [G.PIDX[p] for p in seq])
            if best is None or s > best[0]:
                best = s, seq
    if best is None:
        return None
    spans = G.viterbi(ph, bl, [G.PIDX[p] for p in best[1]])
    sounds = []
    for p, (a, b) in zip(best[1], spans):
        if a < 0:
            continue
        ms = [a * 20 - PAD * 1000, (b + 1) * 20 - PAD * 1000]
        middle = sum(ms) / 2
        if p in ("P", "B"):
            # The network hears it when it opens. The lips are together in the quietest moment just before.
            k = np.arange(max(0, int(middle / 10) - 12), min(len(e), int(middle / 10) + 4))
            if len(k):
                low = k[e[k] <= e[k].min() + 3]
                middle = float(low.mean()) * 10 + 5
        sounds.append([p, round(ms[0]), round(ms[1]), round(middle)])
    return {"file": c["file"], "who": c["who"], "id": c["id"], "sounds": sounds, "pauses": pauses, "from": int(on[0]) * 10, "to": int(on[-1] + 1) * 10, "loud": [round(float(v), 1) for v in e], "limit": round(float(limit), 1)}


def place(folder, texts, model, lexpath, out):
    from concurrent.futures import ProcessPoolExecutor
    import voice_check as C
    clips = [c for c in C.rows(os.path.join(folder, "clips.tsv")) if c["how"] == "plain" and float(c["pace"]) == 1 and int(c["reading"]) == 0]
    with ProcessPoolExecutor(os.cpu_count() or 2, initializer=begin, initargs=(folder, model, lexpath, texts)) as pool:
        kept = [r for r in pool.map(one, clips, chunksize=2) if r]
    json.dump(kept, open(out, "w"))
    print(len(kept), "of", len(clips), "clips,", sum(len(r["sounds"]) for r in kept), "sounds", flush=True)


def seen(path):
    """What a face shows of each clip: moments, how open, how far the lips are pressed together, how broad."""
    out = {}
    with open(path, encoding="utf8") as f:
        head = next(f).rstrip("\n").split("\t")
        i = {k: head.index(k) for k in ("file", "ms", "open", "press", "shape")}
        for line in f:
            v = line.rstrip("\n").split("\t")
            out.setdefault(v[i["file"]], []).append([float(v[i[k]]) for k in ("ms", "open", "press", "shape")])
    return {k: np.array(v).T for k, v in out.items()}


def look(r, m):
    """One clip."""
    t, opened, press, shape = m
    mouth = opened * (1 - press)
    shut = (mouth < SHUT) | (press > .5)
    near = lambda a, b: (t >= a - 1) & (t <= b + 1)  # noqa: E731
    out = {"closes": {p: [0, 0] for p in LIPS}, "invents": {}, "opens": [0, 0], "rests": [0, 0], "broad": [0, 0], "round": [0, 0]}
    calm = [(a, b) for a, b in r["pauses"]] + [(-1e4, r["from"]), (r["to"], 1e9)] + [(q[3], q[3]) for q in r["sounds"] if q[0] in LIPS]
    for p, a, b, middle in r["sounds"]:
        if p in LIPS:
            n = near(middle - 60, middle + 60)
            out["closes"][p][1] += 1
            out["closes"][p][0] += int(shut[n].any())
            continue
        n = near(a, b) if near(a, b).any() else near(middle - 20, middle + 20)
        if any(a - 100 < d and b + 100 > c for c, d in calm):
            continue
        q = out["invents"].setdefault(p, [0, 0])
        q[1] += 1
        q[0] += int((press[n] > .5).any())
        if p in VOWELS:
            out["opens"][1] += 1
            out["opens"][0] += int((mouth[near(a - 20, b + 20)] > .2).any())
        if p in BROAD or p in ROUND:
            q = out["broad" if p in BROAD else "round"]
            q[1] += 1
            q[0] += int((shape[near(a - 20, b + 20)] > .2).any() if p in BROAD else (shape[near(a - 20, b + 20)] < -.1).any())
    for a, b in r["pauses"]:
        out["rests"][1] += 1
        out["rests"][0] += int(shut[near(a + 100, b - 50)].all())
    first = t[(mouth > SHUT) & (t > r["from"] - 200)]
    after = t[shut & (t >= r["to"] - 40)]
    out["begins"] = float(first[0]) - r["from"] if len(first) else None
    out["ends"] = float(after[0]) - r["to"] if len(after) else None
    # The loudness as the lips read it: 28 dB from a closed to an open mouth.
    e = np.array(r["loud"])
    voice = np.clip((e - e.max() + 32) / 28, 0, 1)
    grid = np.arange(0, len(e) * 10, 10.)
    a = np.interp(grid, t, mouth)
    shifts = range(-12, 21)
    agree = [np.corrcoef(voice[max(0, -k):len(e) - max(0, k)], a[max(0, k):len(e) - max(0, -k)])[0, 1] for k in shifts]
    out["late"] = shifts[int(np.nanargmax(agree))] * 10
    return out


def table(placed, *versions):
    # The usual voices and the new ones have clips of the same names: usual.json goes with usual.tsv, and new.json with new.tsv.
    kinds = {"usual": "de sempre", "new": "nova"}
    clips = [dict(r, kind=kinds[k]) for k in kinds if os.path.exists(os.path.join(placed, k + ".json")) for r in json.load(open(os.path.join(placed, k + ".json"))) if not learning(r["id"])]
    rows = []
    for v in versions:
        name, folder = v.split("=", 1)
        faces = {(kinds[k], f): m for k in kinds if os.path.exists(os.path.join(folder, k + ".tsv")) for f, m in seen(os.path.join(folder, k + ".tsv")).items()}
        rows += [(name, r, look(r, faces[r["kind"], r["file"]])) for r in clips]

    def total(some, key):
        a = [q[key] for q in some]
        return sum(x for x, _ in a), sum(y for _, y in a)

    def share(x, n):
        return f"{x}/{n} = {100 * x / n:.1f}%" if n else "-"

    def mid(some, key):
        v = np.array([q[key] for q in some if q[key] is not None])
        return f"{np.median(v):.0f} ({np.quantile(v, .05):.0f} a {np.quantile(v, .95):.0f})" if len(v) else "-"
    names = [v.split("=", 1)[0] for v in versions]
    for kind in ("de sempre", "nova", None):
        print(f"\n== {'vozes ' + kind if kind else 'todas'}: {sum(1 for r in clips if kind in (None, r['kind']))} frases, {len({(r['who'], r['kind']) for r in clips if kind in (None, r['kind'])})} vozes")
        for name in names:
            some = [q for n, r, q in rows if n == name and kind in (None, r["kind"])]
            if not some:
                continue
            by = {p: (sum(q["closes"][p][0] for q in some), sum(q["closes"][p][1] for q in some)) for p in LIPS}
            wrong = {}
            for q in some:
                for p, (x, n) in q["invents"].items():
                    a = wrong.setdefault(p, [0, 0])
                    a[0] += x
                    a[1] += n
            print(f"{name:10s} fecha: " + "; ".join(f"{p.lower()} {share(*by[p])}" for p in LIPS) + f"; juntos {share(sum(x for x, _ in by.values()), sum(n for _, n in by.values()))}")
            print(f"{'':10s} inventa: {share(sum(x for x, _ in wrong.values()), sum(n for _, n in wrong.values()))}; mais em " + ", ".join(f"{p.lower()} {x}/{n}" for p, (x, n) in sorted(wrong.items(), key=lambda q: -q[1][0])[:7]))
            print(f"{'':10s} vogal aberta: {share(*total(some, 'opens'))}; larga em ee: {share(*total(some, 'broad'))}; redonda em oo: {share(*total(some, 'round'))}; pausa fechada: {share(*total(some, 'rests'))}; começa {mid(some, 'begins')} ms; termina {mid(some, 'ends')} ms; atraso {mid(some, 'late')} ms")
    # One line for each voice, for whoever looks for the one that is unlike the others.
    print(f"\n{'':18s}" + "".join(f"{n + ' fecha':>16s}{'inventa':>9s}{'pausa':>8s}" for n in names))
    for who, kind in sorted({(r["who"], r["kind"]) for r in clips}):
        line = f"{who:9s}{kind:9s}"
        for name in names:
            some = [q for n, r, q in rows if n == name and (r["who"], r["kind"]) == (who, kind)]
            c = [sum(q["closes"][p][i] for q in some for p in LIPS) for i in (0, 1)]
            w = [sum(v[i] for q in some for v in q["invents"].values()) for i in (0, 1)]
            z = total(some, "rests")
            line += "".join(f"{100 * x / n if n else float('nan'):{k}.1f}" for (x, n), k in ((c, 16), (w, 9), (z, 8)))
        print(line)


# ------------------------------------------------------------------------------------------ the sound of closed lips

EDGES = (80, 420, 1050, 1700, 2900, 3800, 7600)


def frames(x, rate):
    """As LipSync.kt sees a sound: every 20 ms its loudness, the loudest so far, and log10 of the energy between EDGES; and the middle of each look."""
    n, hop = 1024 if rate > 20000 else 512, rate // 50
    y = np.concatenate([np.clip(x, -1, 1).astype(np.float64), np.zeros(n + 8 * hop)])
    k = (len(y) - n) // hop + 1
    z = y[np.arange(n)[None] + hop * np.arange(k)[:, None]]
    db = 10 * np.log10(np.square(z).mean(1) + 1e-9)
    f = np.square(np.abs(np.fft.rfft(z * (.5 - .5 * np.cos(2 * np.pi * np.arange(n) / (n - 1))), axis=1)))
    b = np.stack([f[:, lo * n // rate:min(hi * n // rate, n // 2 - 1) + 1].sum(1) + 1e-9 for lo, hi in zip(EDGES, EDGES[1:])], 1)
    peak, p = np.empty(k), -30.
    for i in range(k):
        peak[i] = p = max(p - .02, db[i])
    return db, peak, np.log10(b), (np.arange(k) * hop + n / 2) / rate * 1000


def numbers(db, peak, b):
    """The nine numbers of a look, as LipSync.kt gives them to Follower.kt: how much there is above the hum in five bands, how loud it is, and what has just changed."""
    above = b[:, 1:] - b[:, :1]
    change = lambda v: np.diff(v, axis=0, prepend=v[:1])  # noqa: E731
    return np.concatenate([above, ((db - peak) / 10)[:, None], (change(db) / 10)[:, None], change(above)[:, [0, 2]]], 1)


def owners(sounds, db, peak, middle):
    """Which sound each look belongs to: the border lies halfway between two of them, and quiet that no single sound explains is a pause."""
    out = np.full(len(middle), "-", dtype="<U4")
    for n, (p, a, b, _) in enumerate(sounds):
        lo = (sounds[n - 1][2] + a) / 2 if n else a - 40
        hi = (b + sounds[n + 1][1]) / 2 if n + 1 < len(sounds) else b + 60
        out[(middle >= lo) & (middle < hi)] = p
    run = 0
    for k in range(len(out) + 1):
        if k < len(out) and db[k] < peak[k] - 30:
            run += 1
            continue
        if run >= 5:
            out[k - run:k] = "-"
        run = 0
    return out


def learning(i):
    """Half of the sentences teach where the numbers lie, and the other half judge the lips."""
    return int(i.rsplit("-", 1)[1]) % 2 == 1


def learn(placed, said, out, mine=None):
    import soundfile as sf
    x, y, long = [], [], {}
    voices = set()
    for kind in ("usual", "new"):
        path = os.path.join(placed, kind + ".json")
        for r in json.load(open(path)) if os.path.exists(path) else []:
            if not learning(r["id"]):
                continue
            voices.add((kind, r["who"]))
            pcm, rate = sf.read(os.path.join(said, kind, r["file"]), dtype="float32")
            db, peak, b, middle = frames(pcm, rate)
            own = owners(r["sounds"], db, peak, middle)
            x.append(numbers(db, peak, b))
            y.append(own)
            k = 0
            for i in range(1, len(own) + 1):
                if i == len(own) or own[i] != own[k]:
                    long.setdefault(own[k], []).append(i - k)
                    k = i
    x, y = np.concatenate(x), np.concatenate(y)
    write(x, y, long, out, f"{len(y)} looks at {len(voices)} voices")
    if mine:
        a, b = ({v[0]: np.array(v[1:], float) for v in (l.split() for l in open(p, encoding="utf8") if l.strip() and not l.startswith("#"))} for p in (out, mine))
        far = max(float(np.abs(a[p] - b[p]).max()) for p in a) if a.keys() == b.keys() else np.inf
        if far < .05:
            print(f"the table of the app says the same, no number is off by more than {far:.3f}: it is judged")
        else:
            print(f"another table than in the app ({far:.3f}): the new one is judged")
            shutil.copy(out, mine)


# None of the forty sentences has an "oy": it lies between the two sounds that it is made of, and lasts a little longer than each of them.
MADE_OF = {"OY": ("OW", "IH")}


def write(x, y, long, out, what):
    whole = x.var(0)
    rows = {}
    for p in sorted(set(y)):
        z = x[y == p]
        rows[p] = float(np.mean(long[p])), z.mean(0), (z.var(0) * len(z) + whole * 5) / (len(z) + 5) + 1e-3
    for p, (a, b) in MADE_OF.items():
        if p not in rows:
            a, b = rows[a], rows[b]
            rows[p] = .6 * (a[0] + b[0]), (a[1] + b[1]) / 2, (a[2] + b[2]) / 2 + ((a[1] - b[1]) / 2) ** 2
    with open(out, "w", encoding="utf8", newline="\n") as o:
        o.write(f"# Where the nine numbers of LipSync.kt lie for each sound, and how long it lasts, in looks of 20 ms. Written by tools/lab/voice_lips.py learn from {what}.\n"
                "# sound, looks, the middle of each number, how far each spreads (variance); - is a pause\n")
        for p, (looks, middle, spread) in sorted(rows.items()):
            o.write("\t".join([p, f"{looks:.2f}"] + [f"{v:.3f}" for v in middle] + [f"{v:.4f}" for v in spread]) + "\n")
    print(len(rows), "sounds from", what)


if __name__ == "__main__":
    a = sys.argv[1:]
    {"place": lambda: place(*a[1:6]), "table": lambda: table(*a[1:]), "learn": lambda: learn(*a[1:5])}[a[0]]()
