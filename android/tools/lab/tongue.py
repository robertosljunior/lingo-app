"""Is this Portuguese? A child who is stuck says "não sei", and the recogniser writes some English nobody said.

usage: python tongue.py hear <models.json of the app> <out.npz> <what> <folder or tar files ...>
       python tongue.py decide <out.json> <folder with fit-*.npz and check-*.npz>

The first half of the recogniser turns every 80 ms of sound into 1024 numbers before any word is written. Their average
over a sentence, and how much each one moves, know the language, although nobody taught it: one straight cut through them is
enough, 2048 weights in the app and no new network. Another witness is how sure the recogniser was of its English words.
What decides are pieces of one to four seconds, the length of an answer on a call:
  Portuguese   FLEURS pt_br (Google, CC BY 4.0), readers from Brazil: the train part sets the numbers, the test part judges
  English      FLEURS en_us, LibriSpeech, and learners (speechocean762): fit and check with other people
  the hard one English spoken by Brazilians (Speech Accent Archive, CC BY-NC-SA 4.0): only ever judged, never fitted
Taking somebody's accent for Portuguese would hurt more than missing a sentence, so the limit is set by the English side: of
a thousand English pieces by people the numbers were not made from, five may be taken for Portuguese. The bar for the app are
other people altogether: at most ten in a thousand, and nine of ten Portuguese pieces found.
"""
from __future__ import annotations

import collections
import glob
import io
import json
import os
import random
import sys
import tarfile

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

SR = 16000


def recordings(what, paths):
    """(name, person, sound) of every recording, from folders or straight out of tar files."""
    import soundfile as sf
    from scipy.signal import resample_poly

    def ready(x, rate):
        x = x if x.ndim == 1 else x.mean(1)
        return x.astype(np.float32) if rate == SR else resample_poly(x.astype(np.float64), SR // 25, rate // 25).astype(np.float32)
    for p in paths:
        if os.path.isdir(p):
            files = sorted(f for f in glob.glob(os.path.join(p, "**", "*"), recursive=True) if f.lower().endswith((".wav", ".flac", ".mp3")))
            for f in files:
                try:
                    x, rate = sf.read(f, dtype="float32")
                except Exception as e:  # noqa: BLE001  one broken file is not worth a failed run
                    print("unreadable", os.path.basename(f), e, flush=True)
                    continue
                yield os.path.basename(f), os.path.basename(f).split("-")[0], ready(x, rate)
            continue
        with tarfile.open(p) as t:
            for m in t:
                if m.isfile() and m.name.lower().endswith((".wav", ".flac")):
                    x, rate = sf.read(io.BytesIO(t.extractfile(m).read()), dtype="float32")
                    yield os.path.basename(m.name), os.path.basename(m.name).split("-")[0], ready(x, rate)


def hear(catalog, out, what, *paths):
    import eval_ears as E
    import habits as H
    import onnxruntime as ort
    from everyday import fetch
    from sure import hear as words_of
    fetch(next(p["files"] for p in json.load(open(catalog, encoding="utf8"))["packs"] if p["id"] == "ears"), lambda p: True)
    real = ort.InferenceSession
    ort.InferenceSession = lambda p, *a, **k: real(p.replace("encoder.slim", "encoder.int8"), *a, **k)
    ears = E.Ears("ears", E.front("nemo"))
    rng, nrng = random.Random(what), np.random.default_rng(len(what))
    items = list(recordings(what, paths))
    rng.shuffle(items)
    rows, who, long, sure = [], [], [], []
    most = int(os.environ.get("MOST", 2400))
    for name, person, x in items:
        if len(rows) >= most:
            break
        loud = np.flatnonzero(np.abs(x) > .02 * max(1e-4, np.abs(x).max()))
        x = x[loud[0]:loud[-1] + 1] if len(loud) else x
        at, taken = 0, 0
        while at + SR < len(x) and taken < 4:
            n = int(rng.uniform(1.0, 4.0) * SR)
            piece = x[at:at + n]
            at += n + SR // 2
            if len(piece) < SR or np.sqrt((piece ** 2).mean()) < 1e-3:
                continue
            piece = piece / max(1e-4, np.abs(piece).max()) * rng.uniform(.1, .7)
            if rng.random() < .5:
                piece = H.room(piece.astype(np.float64), nrng).astype(np.float32)
            piece = np.concatenate([np.zeros(SR // 5, np.float32), piece.astype(np.float32), np.zeros(SR // 5, np.float32)]) + nrng.standard_normal(len(piece) + 2 * (SR // 5)).astype(np.float32) * 2e-4
            said = words_of(ears, piece, rows)
            sure.append(np.mean([p for _, p in said]) if said else 0.0)
            who.append(person)
            long.append(n / SR)
            taken += 1
        if len(rows) % 200 < 2:
            print(what, len(rows), flush=True)
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    np.savez(out, x=np.c_[np.asarray(rows, np.float32), np.asarray(sure, np.float32)], who=np.asarray(who), long=np.asarray(long, np.float32))
    print(out, len(rows), "pieces of", len(set(who)), "recordings or people", flush=True)


def decide(out, folder):
    who = {}

    def of(part):
        got = {}
        for f in sorted(glob.glob(os.path.join(folder, "**", f"{part}-*.npz"), recursive=True)):
            z = np.load(f, allow_pickle=False)
            name = os.path.basename(f)[len(part) + 1:-4]
            got[name] = z["x"], z["long"]
            if part == "fit":
                who[name] = [str(p) for p in z["who"]]
        return got
    fit, check = of("fit"), of("check")
    X = np.concatenate([x for x, _ in fit.values()]).astype(np.float64)
    y = np.concatenate([np.full(len(x), k.startswith("portuguese")) for k, (x, _) in fit.items()]).astype(float)
    w = np.concatenate([np.full(len(x), (.5 if k.startswith("portuguese") else .5 / (len(fit) - 1)) / len(x)) for k, (x, _) in fit.items()])
    mu, sd = np.average(X, 0, w), np.sqrt(np.average((X - np.average(X, 0, w)) ** 2, 0, w)) + 1e-6
    Z = np.c_[(X - mu) / sd, np.ones(len(X))]
    W = w / w.mean()

    def cut(rows):
        b = np.zeros(Z.shape[1])
        fine = np.ones(len(b)) * 100.0
        fine[-1], fine[-2] = 1e-3, 1.0
        A, u, v = Z[rows], W[rows], y[rows]
        for _ in range(12):
            p = 1 / (1 + np.exp(-np.clip(A @ b, -30, 30)))
            b += np.linalg.solve((A * (u * (p * (1 - p) + 1e-6))[:, None]).T @ A + np.diag(fine), A.T @ (u * (v - p)) - fine * b)
        return b
    # The limit is chosen on people that the cut was not made from: on its own examples every cut looks better than it is.
    fold = np.concatenate([[sum(map(ord, p)) % 4 for p in who[k]] for k in fit])
    apart = np.zeros(len(y))
    for f in range(4):
        apart[fold == f] = Z[fold == f] @ cut(fold != f)
    part = np.concatenate([[k] * len(x) for k, (x, _) in fit.items()])
    limit = max(0.0, max(float(np.quantile(apart[part == k], .995)) for k in fit if not k.startswith("portuguese")))
    print("people the cut was not made from: Portuguese found", f"{(apart[y > 0] > limit).mean():.1%}")
    b = cut(np.ones(len(y), bool))
    weights, bias = b[:-1] / sd, b[-1] - (b[:-1] * mu / sd).sum()
    sure = lambda x: x.astype(np.float64) @ weights + bias  # noqa: E731
    print("limit", round(limit, 2), "certainty of the words weighs", round(float(b[-2]), 2))
    report = {}
    for title, part in (("fit", fit), ("check", check)):
        for k, (x, long) in part.items():
            z = sure(x) > limit
            spans = [("1 to 2 s", long < 2), ("2 to 3 s", (long >= 2) & (long < 3)), ("3 to 4 s", long >= 3)]
            print(f"  {title:5s} {k:22s} {len(x):5d} pieces, taken for Portuguese {z.mean():6.1%} | " + ", ".join(f"{n} {z[m].mean():.1%}" for n, m in spans if m.sum()))
            report[f"{title} {k}"] = round(float(z.mean()), 4)
    found = [v for k, v in report.items() if k.startswith("check portuguese")]
    false = {k: v for k, v in report.items() if k.startswith("check") and "portuguese" not in k}
    good = min(found) >= .9 and max(false.values()) <= .01
    print("GOOD ENOUGH for the app" if good else "NOT good enough for the app")
    json.dump({"version": 1, "limit": round(limit, 4), "bias": round(float(bias), 5), "weights": [round(float(v), 5) for v in weights[:-1]], "certainty": round(float(weights[-1]), 5), "report": report}, open(out, "w"))


if __name__ == "__main__":
    v = sys.argv
    hear(*v[2:]) if v[1] == "hear" else decide(*v[2:4])
