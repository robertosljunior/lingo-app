"""Learns how expert teachers score speech and reports how well we agree with them.

usage: python calibrate.py <dataset dir> <dir with posteriors-*.npz> <out dir> [ear.onnx] [people the ear learned from]

Everything is fitted on the "train" speakers and reported on the "test" speakers, who are never
seen before. Inside "train", five groups of speakers take turns being held out: thresholds and the
word and sentence networks only ever see scores of people the sound network did not train on.
Children (<= 15) and adults are reported separately because Lingo is used by a father and his son.

With ear.onnx the sound network also gets the opinion of the second ear (see so762_features.ear_rows). An
ear is too sure of the very people it learned from: when it was taught with some of the training speakers,
name them in a text file and they are left out here. It must never have heard a test speaker.

Outputs: calibration.json (weights for core/speech/Calibration.kt) and metrics.json.
"""
from __future__ import annotations

import glob
import hashlib
import json
import os
import pickle
import sys

import numpy as np
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ctc_gop as G  # noqa: E402
from so762_features import ear_rows, ear_windows, phone_rows  # noqa: E402

FRAME = 0.02
VOWELS = {G.PIDX[p] for p in "AA AE AH AW AY EH ER EY IH IY OW OY UH UW".split()}
P = len(G.PHONES)
FOLDS = 5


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


def wide_context(X, utt_of, word_of):
    """How the whole word and the whole sentence went: one slip among clear sounds is not the same
    as one more unclear sound. Mirrors ScoringFeatures.phoneRows."""
    top, doubt = X[:, 2 * P + 1], X[:, 2 * P + 2]

    def mean(v, g):
        n = np.bincount(g)
        return (np.bincount(g, v) / np.maximum(n, 1))[g]

    worst = np.full(word_of.max() + 1, -9.0)
    np.maximum.at(worst, word_of, doubt)
    return np.concatenate([X, np.stack([mean(top, utt_of), mean(doubt, utt_of), mean(doubt, word_of), worst[word_of]], 1).astype(np.float32)], 1)


def timing_features(seg, seq, widx, n_frames, f0, db):
    """Fluency and prosody descriptors of one utterance. Mirrors ScoringFeatures.timing."""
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


def fit(X, y, w, fold, hidden, epochs=60, lr=2e-3, wd=1e-4, bs=512, repeats=1):
    """One small network per held-out group of speakers. Returns their predictions for the people
    they did not see, plus the average network for everybody else: averaging one-hidden-layer
    networks that share their input scaling gives one wider network, so the phone runs just one."""
    mu, sd = X.mean(0), X.std(0) + 1e-3
    Z = torch.from_numpy(((X - mu) / sd).astype(np.float32))
    Y = torch.from_numpy(y.astype(np.float32))
    W = torch.from_numpy(w.astype(np.float32))
    kept, oof = [], np.zeros(len(y), np.float32)
    for k in range(FOLDS):
        val = fold == k
        for rep in range(repeats):
            tr = np.flatnonzero(~val)
            torch.manual_seed(100 * rep + k)
            rng = np.random.default_rng(100 * rep + k)
            net = Net(X.shape[1], hidden)
            with torch.no_grad():
                net.b.bias.fill_(float(y[~val].mean()))
            opt = torch.optim.AdamW(net.parameters(), lr=lr, weight_decay=wd)
            bad, top, keep = 0, -1.0, None
            for _ in range(epochs):
                net.train()
                rng.shuffle(tr)
                for i in range(0, len(tr), bs):
                    j = tr[i:i + bs]
                    opt.zero_grad()
                    loss = (W[j] * (net(Z[j]) - Y[j]) ** 2).mean()
                    loss.backward()
                    opt.step()
                net.eval()
                with torch.no_grad():
                    r = pcc(net(Z[val]).numpy(), y[val])
                if r > top + 1e-4:
                    top, bad, keep = r, 0, {n: v.clone() for n, v in net.state_dict().items()}
                else:
                    bad += 1
                    if bad >= 8:
                        break
            net.load_state_dict(keep)
            net.eval()
            with torch.no_grad():
                oof[val] += net(Z[val]).numpy() / repeats
            kept.append({n: v.numpy() for n, v in keep.items()})
    cat = lambda n, axis=0: np.concatenate([s[n] for s in kept], axis)  # noqa: E731
    weights = {"mean": mu, "scale": 1 / sd, "w1": cat("a.weight"), "b1": cat("a.bias"), "w2": cat("b.weight", 1)[0] / len(kept),
               "b2": float(np.mean([s["b.bias"][0] for s in kept])), "valPcc": pcc(oof, y)}

    def predict(Q):
        h = weights["b1"] + ((Q - mu) / sd) @ weights["w1"].T
        return (np.maximum(h, 0) @ weights["w2"] + weights["b2"]).astype(np.float32)

    return oof, predict, weights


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


def rater_ceiling(root, utts):
    """How well one expert agrees with the other four: the most a scorer can be asked for."""
    d = json.load(open(os.path.join(root, "resource", "scores-detail.json"), encoding="utf8"))
    res = {}
    for key, label in (("accuracy", "accuracy"), ("fluency", "fluency"), ("prosodic", "prosody"), ("total", "overall")):
        m = np.asarray([d[u][key] for u in utts], float)
        res[label] = round(float(np.mean([pcc(m[:, i], np.delete(m, i, 1).mean(1)) for i in range(m.shape[1])])), 4)
    return res


def stress_features(sounds, seg, f0, db):
    """Prominence of the vowel that should be stressed minus the strongest other vowel of the word."""
    st = np.where(f0 > 0, 12 * np.log2(np.where(f0 > 0, f0, 1) / (np.median(f0[f0 > 0]) if (f0 > 0).any() else 1)), np.nan)
    rows = []
    for k, (p, s) in enumerate(sounds):
        if p not in VOWELS or seg[k][0] < 0:
            continue
        a, b = max(seg[k][0] * 2 - 2, 0), seg[k][1] * 2 + 8  # 20 ms frames -> 10 ms frames
        prev = seg[k - 1][1] if k > 0 and seg[k - 1][1] >= 0 else seg[k][0] - 3
        nxt = seg[k + 1][0] if k + 1 < len(sounds) and seg[k + 1][0] >= 0 else seg[k][1] + 5
        w = st[a:b]
        rows.append((s, db[a:b].max() if len(db[a:b]) else -90.0, np.nanmean(w) if len(w) and not np.isnan(w).all() else 0.0, min(nxt - prev, 30) * FRAME))
    if len(rows) < 2 or not any(r[0] == 1 for r in rows):
        return None
    e = [r for r in rows if r[0] == 1][0]
    o = [r for r in rows if r is not e]
    return [e[1] - max(r[1] for r in o), e[2] - max(r[2] for r in o), e[3] - max(r[3] for r in o)]


def auc(score, bad):
    r = np.argsort(np.argsort(score))
    n1, n0 = bad.sum(), (~bad).sum()
    return float((r[bad].sum() - n1 * (n1 - 1) / 2) / max(n1 * n0, 1))


def second_ear(path, root):
    """Gives what the second ear hears at every sound of a recording."""
    import onnxruntime as ort
    import soundfile as sf

    s = ort.InferenceSession(path, providers=["CPUExecutionProvider"])
    wav = {u: p for sp in ("train", "test") for u, p in (l.split() for l in open(os.path.join(root, sp, "wav.scp")))}

    def listen(u, seg):
        x, rate = sf.read(os.path.join(root, *wav[u].split("/")), dtype="float32")
        assert rate == 16000
        return s.run(None, {"windows": ear_windows(x, seg)})[0]
    return listen


def main():
    root, cache, out = sys.argv[1:4]
    ear = sys.argv[4] if len(sys.argv) > 4 else None
    learned = set(open(sys.argv[5], encoding="utf8").read().split()) if len(sys.argv) > 5 else set()
    listen = second_ear(ear, root) if ear else None
    os.makedirs(out, exist_ok=True)
    torch.set_num_threads(max(1, (os.cpu_count() or 2) - 1))
    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    data = {}
    memo = os.path.join(out, "features.pkl")  # only to repeat the fit quickly on one machine
    for f in [] if os.path.exists(memo) else glob.glob(os.path.join(cache, "**", "*.npz"), recursive=True):
        z = np.load(f)
        for k in z.files:
            data[k] = z[k]
    phX, phY, phU, phW, phC, wdY, wdS, wdU, utt, phE = [], [], [], [], [], [], [], [], [], []
    stress, folded = [], {}
    for split in ("train", "test"):
        u2s = dict(l.split() for l in open(os.path.join(root, split, "utt2spk")))
        age = {k: float(v) for k, v in (l.split() for l in open(os.path.join(root, split, "spk2age")))}
        assert split == "train" or not learned & set(age), "this ear has already heard people of the exam"
        for u, spk in sorted(u2s.items()):
            if "lp_" + u not in data or spk in learned:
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
            folded[ui] = (ph, bl, seq, r["can"])
            k = 0
            for w in scores[u]["words"]:
                snd = [(G.PIDX[G.norm_phone(p)], int(p[-1]) if p[-1].isdigit() else -1) for p in w["phones"]]
                x = stress_features(snd, seg[k:k + len(snd)], data["f0_" + u], data["db_" + u])
                if x is not None:
                    stress.append((ui, x, w["stress"]))
                k += len(snd)
            phX.append(context_rows(phone_rows(r, seg, ph, bl, seq), widx))
            if listen:
                phE.append(ear_rows(listen(u, seg), seg, seq, widx))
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
    if os.path.exists(memo):
        phX, phY, phU, phW, phC, wdY, wdS, wdU, utt, stress, folded, phE = pickle.load(open(memo, "rb"))
    elif os.environ.get("KEEP_FEATURES"):
        pickle.dump((phX, phY, phU, phW, phC, wdY, wdS, wdU, utt, stress, folded, phE), open(memo, "wb"))
    X = np.concatenate(phX)
    y = np.asarray(phY, np.float32)
    phU, phW, phC = map(np.asarray, (phU, phW, phC))
    wdY, wdU = np.asarray(wdY, float), np.asarray(wdU)
    U = len(utt)
    is_train = np.asarray([a["train"] for a in utt])
    child = np.asarray([a["age"] <= 15 for a in utt])
    spk = sorted({a["spk"] for a in utt if a["train"]})
    group = {s: i % FOLDS for i, s in enumerate(np.random.default_rng(11).permutation(spk))}
    fold_u = np.asarray([group.get(a["spk"], -1) for a in utt])
    X = wide_context(X, phU, phW)
    if ear:
        X = np.concatenate([X, np.concatenate(phE)], 1)
    print("utterances", U, "phones", len(y), "training speakers", len(spk))
    M = {"utterances": U, "phones": int(len(y)), "phone": {}, "word": {}, "utterance": {}}
    names = np.asarray([a["u"] for a in utt])
    M["oneExpertAgainstTheOthers"] = {"adults": rater_ceiling(root, names[~is_train & ~child]), "children": rater_ceiling(root, names[~is_train & child])}

    # -- phones ----------------------------------------------------------------
    tr = is_train[phU]
    w = np.where(y < 0.75, 3.0, np.where(y < 1.5, 2.0, 1.0))
    oof, predict, wph = fit(X[tr], y[tr], w[tr], fold_u[phU][tr], 32)
    pp = np.clip(predict(X), 0, 2)
    pp[tr] = np.clip(oof, 0, 2)
    te = ~tr
    base = -np.clip(X[:, 2 * P + 1], None, None)
    for name, m in (("all", te), ("adults", te & ~child[phU]), ("children", te & child[phU])):
        M["phone"][name] = {"pcc": round(pcc(pp[m], y[m]), 4), "rawMarginPcc": round(pcc(base[m], y[m]), 4),
                            "mse": round(float(((pp[m] - y[m]) ** 2).mean()), 4), "n": int(m.sum())}
    # "normal" flags what experts call wrong (<= 0.5 of 2); "advanced" also what they call a heavy accent.
    # "certain": the app may state what it heard instead; everything else is only "worth another try".
    kid = child[phU]
    thr = {}
    for who, vm, tm in (("adult", tr & ~kid, te & ~kid), ("child", tr & kid, te & kid)):
        T = thr[who] = {}
        for mode, cut, cap in (("normal", 0.75, 0.02 if who == "adult" else 0.015), ("advanced", 1.5, 0.05 if who == "adult" else 0.04)):
            bad = y < cut
            best = None
            for q in np.unique(np.quantile(pp[vm], np.linspace(0.003, 0.3, 240))):
                d = detection(pp[vm], bad[vm], q)
                if d["falsePositiveRate"] <= cap and (best is None or d["f1"] > best[1]):
                    best = (q, d["f1"])
            T[mode] = float(best[0])
        bad = y < 0.75
        cand = np.unique(np.quantile(pp[vm], np.linspace(0.0005, 0.05, 240)))
        good = [q for q in cand if detection(pp[vm], bad[vm], q)["precision"] >= 0.72]
        T["certain"] = min(float(max(good)) if good else float(cand[0]), T["normal"])
        for mode, cut in (("normal", 0.75), ("advanced", 1.5), ("certain", 0.75)):
            d = detection(pp[tm], y[tm] < cut, T[mode])
            f = tm & (pp < T[mode])
            d["flaggedWithAnyDefect"] = round(float((y[f] < 1.9).mean()), 4)
            d["flaggedAtLeastHeavyAccent"] = round(float((y[f] < 1.5).mean()), 4)
            M["phone"]["adults" if who == "adult" else "children"][mode] = d
    per = {}
    for k, name in enumerate(G.PHONES):
        m = te & (phC == k)
        if m.sum() >= 40:
            per[name] = {"n": int(m.sum()), "nWrong": int((y[m] < 0.75).sum()), "pcc": round(pcc(pp[m], y[m]), 3),
                         **{f"normal_{q}": detection(np.where(kid[m], pp[m] - thr["child"]["normal"], pp[m] - thr["adult"]["normal"]), y[m] < 0.75, 0.0)[q]
                            for q in ("precision", "recall", "falsePositiveRate")}}
    M["phone"]["perSound"] = per

    # -- words -----------------------------------------------------------------
    n_w = len(wdY)
    wf = np.zeros((n_w, 7), np.float32)
    order = np.argsort(phW, kind="stable")
    bounds = np.searchsorted(phW[order], np.arange(n_w + 1))
    umean = np.asarray([pp[phU == u].mean() for u in range(U)])
    for i in range(n_w):
        a = pp[order[bounds[i]:bounds[i + 1]]]
        q = X[order[bounds[i]:bounds[i + 1]], 2 * P + 2]
        wf[i] = [a.mean(), a.min(), np.sort(a)[: max(1, len(a) // 2)].mean(), len(a) / 10, q.max(), q.mean(), umean[wdU[i]]]
    wtr = is_train[wdU]
    ww = np.where(wdY < 7, 2.0, 1.0)
    oof, predw, wwd = fit(wf[wtr], wdY[wtr], ww[wtr], fold_u[wdU][wtr], 12)
    pw = np.clip(predw(wf), 0, 10)
    pw[wtr] = np.clip(oof, 0, 10)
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
        _, predu, wu = fit(uf[is_train], t[is_train], np.ones(is_train.sum()), fold_u[is_train], 8, epochs=200, bs=64, wd=1e-2, repeats=2)
        pu = np.clip(predu(uf), 0, 10)
        heads[label] = pack(wu)
        M["utterance"][label] = {n: round(pcc(pu[m], t[m]), 4) for n, m in
                                 (("all", ~is_train), ("adults", ~is_train & ~child), ("children", ~is_train & child))}
    # -- was another sentence said? -------------------------------------------------
    rng = np.random.default_rng(5)
    own, other = [], []
    te_u = np.flatnonzero(~is_train)
    for u in rng.permutation(te_u)[:900]:
        ph, bl, seq, can = folded[u]
        free = np.maximum(ph.max(1), bl).sum()
        own.append((free - can) / len(seq))
        for v in rng.permutation(te_u)[:3]:
            q = folded[v][2]
            if v != u and abs(len(q) - len(seq)) <= 6 and len(bl) > len(q):
                r = G.score(ph, bl, q)
                other.append((free - r["can"]) / len(q))
                break
    gap = float(np.quantile(own, 0.995))
    M["differentText"] = {"gapPerSoundP50": round(float(np.median(own)), 3), "gapPerSoundP995": round(gap, 3),
                          "otherTextP5": round(float(np.quantile(other, 0.05)), 3), "otherTextCaught": round(float((np.asarray(other) > gap).mean()), 4), "n": len(other)}

    # -- word stress ---------------------------------------------------------------
    sx = np.asarray([a[1] for a in stress], np.float32)
    sy = np.asarray([a[2] for a in stress], np.float32)
    su = np.asarray([a[0] for a in stress])
    str_, bad_s = is_train[su], sy <= 7.5
    M["wordStress"] = {"n": int((~str_).sum()), "nWrong": int((bad_s & ~str_).sum())}
    if (bad_s & str_).sum() >= 15:
        mu, sd = sx[str_].mean(0), sx[str_].std(0) + 1e-6
        A = np.c_[(sx - mu) / sd, np.ones(len(sx))]
        w_ = np.zeros(4)
        cw = np.where(bad_s, (~bad_s[str_]).sum() / max(bad_s[str_].sum(), 1), 1.0)
        for _ in range(400):
            p_ = 1 / (1 + np.exp(-A[str_] @ w_))
            w_ -= 0.05 * (A[str_] * ((p_ - bad_s[str_]) * cw[str_])[:, None]).mean(0) * 10
        s_ = A @ w_
        M["wordStress"].update({"auc": round(auc(s_[~str_], bad_s[~str_]), 4), "weights": [round(float(v), 4) for v in w_],
                                "mean": [round(float(v), 4) for v in mu], "scale": [round(float(1 / v), 4) for v in sd]})

    # An ear of its own, a version of its own: these marks only mean something with the very file they were fitted with.
    json.dump({"version": 5 if ear else 4, **({"ear": hashlib.sha256(open(ear, "rb").read()).hexdigest()} if ear else {}), "differentTextGap": round(gap, 4), "phones": G.PHONES, "insertable": G.INSERTABLE, "thresholds": thr,
               "phone": pack(wph), "word": pack(wwd), "utterance": heads}, open(os.path.join(out, "calibration.json"), "w"))
    json.dump(M, open(os.path.join(out, "metrics.json"), "w"), indent=1)
    print(json.dumps({k: (v if k != "phone" else {a: b for a, b in v.items() if a != "perSound"}) for k, v in M.items()}, indent=1))


if __name__ == "__main__":
    main()
