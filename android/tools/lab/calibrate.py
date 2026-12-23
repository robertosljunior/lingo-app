"""Learns how expert teachers score speech and reports how well we agree with them.

usage: python calibrate.py <dataset dir> <dir with posteriors-*.npz> <out dir>

Everything is fitted on the "train" speakers (a fifth of them held out to pick thresholds) and
reported on the "test" speakers, who are never seen before. Children (<= 15) and adults are
reported separately because Lingo is used by a father and his son.

Outputs: calibration.json (weights for core/speech/Calibration.kt) and metrics.json.
"""
from __future__ import annotations

import glob
import json
import os
import sys

import numpy as np
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ctc_gop as G  # noqa: E402
from so762_features import phone_rows  # noqa: E402

FRAME = 0.02
VOWELS = {G.PIDX[p] for p in "AA AE AH AW AY EH ER EY IH IY OW OY UH UW".split()}
P = len(G.PHONES)


def context_rows(rows, words):
    """Adds the neighbours' margins inside the same word (coarticulation, slips of alignment)."""
    o = 2 * P
    m = np.stack([rows[:, o + 1], rows[:, o]], 1)
    L = len(rows)
    ctx = np.zeros((L, 4), np.float32)
    for i in range(L):
        if i > 0 and words[i - 1] == words[i]:
            ctx[i, :2] = m[i - 1]
        else:
            ctx[i, :2] = -2
        if i + 1 < L and words[i + 1] == words[i]:
            ctx[i, 2:] = m[i + 1]
        else:
            ctx[i, 2:] = -2
    return np.concatenate([rows, ctx], 1)


def timing_features(seg, seq, widx, n_frames, f0, db):
    """Fluency and prosody descriptors of one utterance. Mirrors FluencyAnalyzer.kt."""
    on = [s for s, _ in seg if s >= 0]
    off = [e for _, e in seg if e >= 0]
    first, last = (min(on), max(off) + 1) if on else (0, n_frames)
    span = max((last - first) * FRAME, 0.1)
    gaps = []
    for i in range(1, len(seg)):
        if widx[i] != widx[i - 1] and seg[i][0] >= 0 and seg[i - 1][1] >= 0:
            gaps.append(max(0.0, (seg[i][0] - seg[i - 1][1] - 1) * FRAME))
    gaps = np.asarray(gaps or [0.0])
    pauses = gaps[gaps >= 0.25]
    speech = max(span - pauses.sum(), 0.1)
    nv = sum(1 for p in seq if p in VOWELS)
    centers = np.asarray([(s + e) / 2 * FRAME for s, e in seg if s >= 0])
    ioi = np.diff(centers) if len(centers) > 2 else np.asarray([0.1])
    v = f0 > 0
    if v.sum() >= 8:
        st = 12 * np.log2(f0[v] / np.median(f0[v]))
        rng = np.percentile(st, 90) - np.percentile(st, 10)
        std = st.std()
        move = np.abs(np.diff(st)).mean()
        tail = st[-min(25, len(st)):]
        slope = np.polyfit(np.arange(len(tail)), tail, 1)[0] * 10 if len(tail) > 4 else 0.0
    else:
        rng = std = move = slope = 0.0
    lo = db.max() - 38 if len(db) else 0
    act = db[db > lo] if len(db) else np.zeros(1)
    return [
        nv / span, nv / speech, len(seq) / speech, len(pauses) / max(len(set(widx)), 1), pauses.sum() / span,
        gaps.max(), gaps.mean(), np.std(ioi) / max(np.mean(ioi), 1e-3), np.percentile(ioi, 90),
        rng, std, move, slope, act.std() if len(act) else 0.0, v.mean() if len(v) else 0.0,
        np.log(span), len(set(widx)),
    ]


def pcc(a, b):
    return float(np.corrcoef(a, b)[0, 1]) if len(a) > 2 and np.std(a) > 0 and np.std(b) > 0 else 0.0


class Net(torch.nn.Module):
    def __init__(self, d, h):
        super().__init__()
        self.a = torch.nn.Linear(d, h)
        self.b = torch.nn.Linear(h, 1)

    def forward(self, x):
        return self.b(torch.relu(self.a(x)))[:, 0]


def fit(X, y, w, val, hidden, seeds=3, epochs=60, lr=2e-3, wd=1e-4, bs=512):
    mu, sd = X[~val].mean(0), X[~val].std(0) + 1e-3
    Z = torch.from_numpy(((X - mu) / sd).astype(np.float32))
    Y = torch.from_numpy(y.astype(np.float32))
    W = torch.from_numpy(w.astype(np.float32))
    tr = np.flatnonzero(~val)
    best = None
    for seed in range(seeds):
        torch.manual_seed(seed)
        rng = np.random.default_rng(seed)
        net = Net(X.shape[1], hidden)
        with torch.no_grad():
            net.b.bias.fill_(float(y[~val].mean()))
        opt = torch.optim.AdamW(net.parameters(), lr=lr, weight_decay=wd)
        bad, top, keep = 0, -1.0, None
        for _ in range(epochs):
            net.train()
            rng.shuffle(tr)
            for k in range(0, len(tr), bs):
                j = tr[k:k + bs]
                opt.zero_grad()
                loss = (W[j] * (net(Z[j]) - Y[j]) ** 2).mean()
                loss.backward()
                opt.step()
            net.eval()
            with torch.no_grad():
                r = pcc(net(Z[val]).numpy(), y[val])
            if r > top + 1e-4:
                top, bad, keep = r, 0, {k: v.clone() for k, v in net.state_dict().items()}
            else:
                bad += 1
                if bad >= 8:
                    break
        if best is None or top > best[0]:
            best = (top, keep)
    net = Net(X.shape[1], hidden)
    net.load_state_dict(best[1])
    net.eval()

    def predict(Q):
        with torch.no_grad():
            return net(torch.from_numpy(((Q - mu) / sd).astype(np.float32))).numpy()

    s = best[1]
    weights = {"mean": mu, "scale": 1 / sd, "w1": s["a.weight"].numpy(), "b1": s["a.bias"].numpy(),
               "w2": s["b.weight"].numpy()[0], "b2": float(s["b.bias"][0]), "valPcc": best[0]}
    return predict, weights


def pack(w):
    f = lambda a: [float(f"{x:.5g}") for x in np.asarray(a).ravel()]  # noqa: E731
    return {"inputs": len(w["mean"]), "hidden": len(w["b1"]), "mean": f(w["mean"]), "scale": f(w["scale"]),
            "w1": f(w["w1"]), "b1": f(w["b1"]), "w2": f(w["w2"]), "b2": float(f"{w['b2']:.6g}")}


def detection(pred, human_bad, thr):
    f = pred < thr
    tp, fp = int((f & human_bad).sum()), int((f & ~human_bad).sum())
    fn, tn = int((~f & human_bad).sum()), int((~f & ~human_bad).sum())
    pr, rc = tp / max(tp + fp, 1), tp / max(tp + fn, 1)
    return {"threshold": round(float(thr), 4), "precision": round(pr, 4), "recall": round(rc, 4),
            "f1": round(2 * pr * rc / max(pr + rc, 1e-9), 4), "falsePositiveRate": round(fp / max(fp + tn, 1), 4),
            "n": int(len(pred)), "nBad": int(human_bad.sum())}


def main():
    root, cache, out = sys.argv[1:4]
    os.makedirs(out, exist_ok=True)
    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    data = {}
    for f in glob.glob(os.path.join(cache, "**", "*.npz"), recursive=True):
        z = np.load(f)
        for k in z.files:
            data[k] = z[k]
    phX, phY, phU, phW, phC, wdY, wdS, wdU, utt = [], [], [], [], [], [], [], [], []
    for split in ("train", "test"):
        u2s = dict(l.split() for l in open(os.path.join(root, split, "utt2spk")))
        age = {k: float(v) for k, v in (l.split() for l in open(os.path.join(root, split, "spk2age")))}
        for u, spk in sorted(u2s.items()):
            if "lp_" + u not in data:
                continue
            seq, human, widx = [], [], []
            for wi, w in enumerate(scores[u]["words"]):
                for p, a in zip(w["phones"], w["phones-accuracy"]):
                    seq.append(G.PIDX[G.norm_phone(p)])
                    human.append(a)
                    widx.append(wi)
            ph, bl = G.fold(data["lp_" + u])
            r = G.score(ph, bl, seq)
            if r is None:
                continue
            seg = G.viterbi(ph, bl, seq)
            base, ui = len(wdY), len(utt)
            phX.append(context_rows(phone_rows(r, seg, ph, bl, seq), widx))
            phY += human
            phU += [ui] * len(seq)
            phW += [base + w for w in widx]
            phC += seq
            for w in scores[u]["words"]:
                wdY.append(w["accuracy"])
                wdS.append(w["stress"])
                wdU.append(ui)
            s = scores[u]
            utt.append(dict(u=u, train=split == "train", spk=spk, age=age[spk], acc=s["accuracy"], flu=s["fluency"],
                            pro=s["prosodic"], tot=s["total"], can=r["can"] / len(bl),
                            tim=timing_features(seg, seq, widx, len(bl), data["f0_" + u], data["db_" + u])))
    X = np.concatenate(phX)
    y = np.asarray(phY, np.float32)
    phU, phW, phC = map(np.asarray, (phU, phW, phC))
    wdY, wdU = np.asarray(wdY, float), np.asarray(wdU)
    U = len(utt)
    is_train = np.asarray([a["train"] for a in utt])
    child = np.asarray([a["age"] <= 15 for a in utt])
    spk = sorted({a["spk"] for a in utt if a["train"]})
    held = set(np.random.default_rng(11).permutation(spk)[: len(spk) // 5])
    val_u = np.asarray([a["spk"] in held for a in utt])
    print("utterances", U, "phones", len(y), "held-out speakers", len(held))
    M = {"utterances": U, "phones": int(len(y)), "phone": {}, "word": {}, "utterance": {}}

    # -- phones ----------------------------------------------------------------
    tr = is_train[phU]
    w = np.where(y < 0.75, 3.0, np.where(y < 1.5, 2.0, 1.0))
    predict, wph = fit(X[tr], y[tr], w[tr], val_u[phU][tr], 48)
    pp = np.clip(predict(X), 0, 2)
    te = ~tr
    base = -np.clip(X[:, 2 * P + 1], None, None)
    for name, m in (("all", te), ("adults", te & ~child[phU]), ("children", te & child[phU])):
        M["phone"][name] = {"pcc": round(pcc(pp[m], y[m]), 4), "rawMarginPcc": round(pcc(base[m], y[m]), 4),
                            "mse": round(float(((pp[m] - y[m]) ** 2).mean()), 4), "n": int(m.sum())}
    # "normal" flags what experts call wrong (<= 0.5 of 2); "advanced" also what they call a heavy accent.
    vm = tr & val_u[phU]
    thr = {}
    for mode, cut in (("normal", 0.75), ("advanced", 1.5)):
        bad = y < cut
        cand = np.unique(np.quantile(pp[vm], np.linspace(0.005, 0.5, 200)))
        best = None
        for t in cand:
            d = detection(pp[vm], bad[vm], t)
            if d["falsePositiveRate"] <= (0.03 if mode == "normal" else 0.08) and (best is None or d["f1"] > best[1]):
                best = (t, d["f1"])
        thr[mode] = float(best[0])
        for name, m in (("all", te), ("adults", te & ~child[phU]), ("children", te & child[phU])):
            M["phone"][name][mode] = detection(pp[m], bad[m], thr[mode])
    per = {}
    for k, name in enumerate(G.PHONES):
        m = te & (phC == k)
        if m.sum() >= 40:
            per[name] = {"n": int(m.sum()), "nWrong": int((y[m] < 0.75).sum()), "pcc": round(pcc(pp[m], y[m]), 3),
                         **{f"normal_{q}": detection(pp[m], y[m] < 0.75, thr["normal"])[q]
                            for q in ("precision", "recall", "falsePositiveRate")}}
    M["phone"]["perSound"] = per

    # -- words -----------------------------------------------------------------
    n_w = len(wdY)
    wf = np.zeros((n_w, 7), np.float32)
    for i in range(n_w):
        pass
    order = np.argsort(phW, kind="stable")
    bounds = np.searchsorted(phW[order], np.arange(n_w + 1))
    umean = np.asarray([pp[phU == u].mean() for u in range(U)])
    for i in range(n_w):
        a = pp[order[bounds[i]:bounds[i + 1]]]
        q = X[order[bounds[i]:bounds[i + 1]], 2 * P + 2]
        wf[i] = [a.mean(), a.min(), np.sort(a)[: max(1, len(a) // 2)].mean(), len(a) / 10, q.max(), q.mean(), umean[wdU[i]]]
    wtr = is_train[wdU]
    ww = np.where(wdY < 7, 2.0, 1.0)
    predw, wwd = fit(wf[wtr], wdY[wtr], ww[wtr], val_u[wdU][wtr], 16)
    pw = np.clip(predw(wf), 0, 10)
    for name, m in (("all", ~wtr), ("adults", ~wtr & ~child[wdU]), ("children", ~wtr & child[wdU])):
        M["word"][name] = {"pcc": round(pcc(pw[m], wdY[m]), 4), "n": int(m.sum())}

    # -- sentences ---------------------------------------------------------------
    uf = np.zeros((U, 8 + len(utt[0]["tim"])), np.float32)
    for u in range(U):
        a = pp[phU == u]
        b = pw[wdU == u]
        uf[u] = np.r_[a.mean(), np.percentile(a, 10), (a < 0.75).mean(), (a < 1.5).mean(), b.mean(), b.min(), b.std(),
                      utt[u]["can"], utt[u]["tim"]]
    heads = {}
    for key, label in (("acc", "accuracy"), ("flu", "fluency"), ("pro", "prosody"), ("tot", "overall")):
        t = np.asarray([a[key] for a in utt], np.float32)
        predu, wu = fit(uf[is_train], t[is_train], np.ones(is_train.sum()), val_u[is_train], 16, seeds=5, epochs=200, bs=64, wd=1e-2)
        pu = np.clip(predu(uf), 0, 10)
        heads[label] = pack(wu)
        M["utterance"][label] = {n: round(pcc(pu[m], t[m]), 4) for n, m in
                                 (("all", ~is_train), ("adults", ~is_train & ~child), ("children", ~is_train & child))}
    json.dump({"version": 1, "phones": G.PHONES, "insertable": G.INSERTABLE, "thresholds": thr,
               "phone": pack(wph), "word": pack(wwd), "utterance": heads}, open(os.path.join(out, "calibration.json"), "w"))
    json.dump(M, open(os.path.join(out, "metrics.json"), "w"), indent=1)
    print(json.dumps({k: (v if k != "phone" else {a: b for a, b in v.items() if a != "perSound"}) for k, v in M.items()}, indent=1))


if __name__ == "__main__":
    main()
