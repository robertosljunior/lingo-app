"""How sure must the recogniser be of a word before the app acts as if it had understood it?

usage: python sure.py <parakeet dir> <speechocean762 dir> <train|test> <how many> <out.json>

For every word heard: the lowest probability among its pieces, and whether the learner was really
reading that word. The limit is chosen on the training speakers and judged on the others.
"""
import json
import os
import random
import sys

import numpy as np
import soundfile as sf

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import eval_ears as E  # noqa: E402


def hear(self, x, seen=None):
    """Like Ears.__call__, but each word comes with how sure the network was. [seen] takes what the first half wrote: the average of each number, and how much it moves."""
    m = self.front(x)
    out, _ = self.enc.run(None, {"audio_signal": m.T[None].astype(np.float32), "length": np.array([len(m)], np.int64)})
    if seen is not None:
        seen.append(np.r_[out[0].mean(1), out[0].std(1)])
    blank = len(self.tokens) - 1

    def step(y, a, b):
        r = self.dec.run(None, dict(zip(self.names, (np.array([[y]], np.int32), np.array([1], np.int32), a, b))))
        return r[0], r[2], r[3]
    g, a, b = step(blank, *[np.zeros((2, 1, 640), np.float32) for _ in range(2)])
    t, here, words = 0, 0, []
    while t < out.shape[2]:
        l = self.joi.run(None, {"encoder_outputs": out[:, :, t:t + 1], "decoder_outputs": g})[0].ravel()
        y, skip = int(l[:blank + 1].argmax()), int(l[blank + 1:].argmax())
        if y != blank:
            z = l[:blank + 1] - l[:blank + 1].max()
            p = float(1 / np.exp(z).sum())
            piece = self.tokens[y]
            if piece.startswith("▁") or not words:
                words.append([piece.strip("▁"), p])
            else:
                words[-1] = [words[-1][0] + piece, min(words[-1][1], p)]
            g, a, b = step(y, a, b)
        here = here + 1 if skip == 0 else 0
        if (y == blank and skip == 0) or here >= 10:
            skip, here = max(1, skip), 0
        t += skip
    return words


def right(ref, hyp):
    """Which words of hyp are in the best alignment with ref."""
    n, m = len(ref), len(hyp)
    d = np.zeros((n + 1, m + 1), int)
    d[:, 0], d[0] = np.arange(n + 1), np.arange(m + 1)
    for i in range(1, n + 1):
        for j in range(1, m + 1):
            d[i, j] = min(d[i - 1, j] + 1, d[i, j - 1] + 1, d[i - 1, j - 1] + (ref[i - 1] != hyp[j - 1]))
    ok, i, j = [False] * m, n, m
    while i and j:
        if d[i, j] == d[i - 1, j - 1] + (ref[i - 1] != hyp[j - 1]):
            ok[j - 1] = ref[i - 1] == hyp[j - 1]
            i, j = i - 1, j - 1
        elif d[i, j] == d[i, j - 1] + 1:
            j -= 1
        else:
            i -= 1
    return ok


def main():
    model, root, split, many, out = sys.argv[1:6]
    if not os.path.exists(os.path.join(model, "encoder.slim.onnx")):
        import onnxruntime as ort
        real = ort.InferenceSession
        ort.InferenceSession = lambda p, *a, **k: real(p.replace("encoder.slim", "encoder.int8"), *a, **k)
    ears = E.Ears(model, E.front("nemo"))
    text = {l.split(maxsplit=1)[0]: l.split(maxsplit=1)[1].strip() for l in open(os.path.join(root, split, "text"))}
    items = [l.split() for l in open(os.path.join(root, split, "wav.scp"))]
    random.Random(4).shuffle(items)
    rows = []
    for u, f in items[:int(many)]:
        x, _ = sf.read(os.path.join(root, f), dtype="float32")
        said = [(w, p) for raw, p in hear(ears, x) for w in E.norm(raw)]
        ref = E.norm(text[u])
        ok = right(ref, [w for w, _ in said])
        rows.append({"u": u, "missing": len(ref) - sum(ok), "of": len(ref), "words": [[w, round(p, 4), o] for (w, p), o in zip(said, ok)]})
    json.dump(rows, open(out, "w"))
    w = [(p, o) for r in rows for _, p, o in r["words"]]
    p, o = np.array([a for a, _ in w]), np.array([b for _, b in w])
    print(split, len(rows), "sentences", len(w), "words heard,", f"{1 - o.mean():.1%} wrong")
    for limit in (.3, .4, .5, .6, .7, .8, .9):
        low = p < limit
        print(f"  under {limit}: {low.mean():.1%} of the words; wrong among them {1 - o[low].mean():.0%}; wrong words caught {low[~o].mean():.0%}; good words doubted {low[o].mean():.1%}")
    # A sentence as a whole: when to ask "could you say it again?"
    mean = np.array([np.mean([p for _, p, _ in r["words"]]) if r["words"] else 0 for r in rows])
    bad = np.array([r["missing"] / r["of"] for r in rows]) >= .5
    print(f"  sentences with half of the words lost: {bad.mean():.1%}")
    for limit in (.5, .6, .65, .7, .75, .8, .85):
        low = mean < limit
        print(f"  mean under {limit}: {low.mean():.1%} of the sentences; lost ones caught {low[bad].mean() if bad.any() else 0:.0%}; good ones doubted {low[~bad].mean():.1%}")


if __name__ == "__main__":
    main()
