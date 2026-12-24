"""Turns cached acoustic posteriors for speechocean762 into scoring features.

usage: python -I so762_features.py <dataset dir> <logp dir> <out.npz> [limit]

speechocean762 (OpenSLR 101, CC BY 4.0) has 5,000 sentences read by 250 non-native speakers,
half of them children, scored by five experts per phone, per word and per sentence. Train and
test speakers never overlap, so everything fitted on "train" is judged on unseen people.
"""
from __future__ import annotations

import json
import os
import sys

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ctc_gop as G  # noqa: E402

P = len(G.PHONES)
FRAME_MS = 20.0


def phone_rows(r, seg, ph, bl, seq):
    """One feature row per canonical phone. Mirrors PhoneFeatures.kt."""
    L = len(seq)
    sub = np.clip(r["sub"], -20, 20)
    dele = np.clip(r["del"], -20, 20)
    ins = np.clip(r["ins"], -20, 20).max(1)
    rows = np.zeros((L, P + P + 8), np.float32)
    for i, c in enumerate(seq):
        s, e = seg[i]
        rows[i, c] = 1
        rows[i, P:2 * P] = sub[i] / 10
        rows[i, P + c] = 0
        comp = np.delete(sub[i], c)
        o = 2 * P
        rows[i, o] = dele[i] / 10
        rows[i, o + 1] = comp.max() / 10
        rows[i, o + 2] = np.logaddexp.reduce(np.r_[comp, dele[i], 0.0]) / 10  # -log posterior
        if s >= 0:
            rows[i, o + 3] = ph[s:e + 1, c].mean() / 10
            rows[i, o + 4] = ph[s:e + 1, c].max() / 10
            rows[i, o + 5] = min(e - s + 1, 25) / 10
        else:
            rows[i, o + 3] = rows[i, o + 4] = -4
        rows[i, o + 6] = ins[i] / 10
        rows[i, o + 7] = ins[i + 1] / 10
    return rows


def ear_windows(x, seg):
    """270 ms around every sound, cut as SecondEar.windows does: same loudness, silence beyond the ends."""
    x = x * (0.06 / (np.sqrt((x.astype(np.float64) ** 2).mean()) + 1e-6))
    w = np.zeros((len(seg), 4320), np.float32)
    for i, (s, e) in enumerate(seg):
        c = (0 if s < 0 else int((s + e + 1) / 2 * 320)) - 2160
        a, b = max(0, c), min(len(x), c + 4320)
        if b > a:
            w[i, a - c:b - c] = x[a:b]
    return w


def ear_rows(heard, seg, seq, words):
    """What the second ear adds to each row. It goes after the 90 numbers of phone_rows, context_rows and wide_context.

    heard: its log probabilities, one row of P for each sound, in the order of G.PHONES. The 41 numbers, all divided by 6:
      P  each of the sounds, not below -12
      1  the expected sound, not below -12
      1  by how much the expected sound beats the best of the others, between -12 and 12: above 0 it heard what was expected
      2  the mean of that lead in the sentence, and in the word
    A sound without a span has no place in the recording. It gets "no idea" (all sounds alike, no lead) and stays out of
    both means. In speechocean762 this never happens: each of its 94,445 sounds has a span. Mirrors ScoringFeatures.withEar."""
    heard, seq, words = np.asarray(heard, np.float32).copy(), np.asarray(seq), np.asarray(words)
    found = np.asarray([s >= 0 for s, _ in seg])
    heard[~found] = -np.log(P)
    at = np.arange(len(seq))
    own = heard[at, seq]
    others = heard.copy()
    others[at, seq] = -99
    lead = np.clip(own - others.max(1), -12, 12)

    def mean(which):
        return lead[which].mean() if which.any() else 0.0

    whole = mean(found)
    word = [mean(found & (words == w)) for w in words]
    return (np.c_[np.maximum(heard, -12), np.maximum(own, -12), lead, np.full(len(seq), whole), word] / 6).astype(np.float32)


def main():
    root, cache, out = sys.argv[1:4]
    limit = int(sys.argv[4]) if len(sys.argv) > 4 else 10 ** 9
    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    X, y, meta, words, utts = [], [], [], [], []
    for split in ("train", "test"):
        u2s = dict(l.split() for l in open(os.path.join(root, split, "utt2spk")))
        age = {k: float(v) for k, v in (l.split() for l in open(os.path.join(root, split, "spk2age")))}
        n = 0
        for u, spk in u2s.items():
            f = os.path.join(cache, u + ".npy")
            if n >= limit or not os.path.exists(f):
                continue
            seq, human, widx = [], [], []
            for wi, w in enumerate(scores[u]["words"]):
                for p, a in zip(w["phones"], w["phones-accuracy"]):
                    seq.append(G.PIDX[G.norm_phone(p)])
                    human.append(a)
                    widx.append(wi)
            ph, bl = G.fold(np.load(f))
            r = G.score(ph, bl, seq)
            if r is None:
                continue
            n += 1
            seg = G.viterbi(ph, bl, seq)
            rows = phone_rows(r, seg, ph, bl, seq)
            ui = len(utts)
            base = len(words)
            for w in scores[u]["words"]:
                words.append((ui, w["accuracy"], w["stress"]))
            for i in range(len(seq)):
                meta.append((ui, base + widx[i], seq[i], seg[i][0], seg[i][1]))
            X.append(rows)
            y += human
            s = scores[u]
            utts.append((u, split, spk, age[spk], s["accuracy"], s["fluency"], s["prosodic"], s["total"],
                         len(bl), r["can"] / len(bl)))
        print(split, n, flush=True)
    np.savez_compressed(out, X=np.concatenate(X), y=np.asarray(y, np.float32), meta=np.asarray(meta, np.int32),
                        words=np.asarray(words, np.float32), utts=np.asarray(utts, dtype=object))


if __name__ == "__main__":
    main()
