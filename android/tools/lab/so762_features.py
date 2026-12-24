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
