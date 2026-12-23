"""Reference implementation of Lingo's phoneme scoring (numpy).

The Kotlin runtime (core/speech/CtcScorer.kt) reproduces these numbers; the golden
fixtures under core/src/test/resources are produced from this file.

Given frame log-posteriors from a CTC phoneme model and the phones a speaker was
expected to say, we ask, for every position, how much better or worse the audio is
explained when that phone is
  * replaced by any other phone      -> sub[i, q]
  * left out                         -> dele[i]
  * preceded by an extra vowel       -> ins[i, v]   (i == L means "after the last phone")
Each number is a log-likelihood ratio against the canonical sequence, summed over all
CTC alignments, so no hard segmentation is needed to score a sound.
"""
from __future__ import annotations

import numpy as np

# Order is part of the contract with the Kotlin side.
PHONES = ("AA AE AH AW AY B CH D DH EH ER EY F G HH IH IY JH K L M N NG OW OY P R S "
          "SH T TH UH UW V W Y Z").split()
PIDX = {p: i for i, p in enumerate(PHONES)}
MERGE = {"AO": "AA", "ZH": "SH", "DX": "T", "AX": "AH"}  # not separated by the acoustic model
INSERTABLE = ["IY", "IH", "EH", "AH"]  # epenthetic vowels typical of Brazilian speakers

# Token ids of mouthfool/wav2vec2-xls-r-300m-english-phoneme.
LARGE_VOCAB = {
    "AA": 1, "AE": 2, "AH": 3, "AW": 4, "AY": 5, "B": 6, "CH": 7, "D": 8, "DH": 9, "EH": 11,
    "ER": 12, "EY": 13, "F": 14, "G": 15, "HH": 17, "IH": 18, "IY": 19, "JH": 20, "K": 21,
    "L": 22, "M": 23, "N": 24, "NG": 25, "OW": 26, "OY": 27, "P": 28, "R": 29, "S": 30,
    "SH": 31, "T": 32, "TH": 33, "UH": 34, "UW": 35, "V": 36, "W": 37, "Y": 38, "Z": 39,
}
LARGE_BLANKS = [0, 10, 16, 40, 41]
NEG = -1e9


def norm_phone(p: str) -> str:
    p = p.rstrip("012")
    return MERGE.get(p, p)


def fold(logp: np.ndarray, vocab=LARGE_VOCAB, blanks=LARGE_BLANKS):
    """Raw model output -> (T, P) phone log-probs and (T,) blank log-probs, renormalised."""
    lp = logp.astype(np.float64)
    ph = lp[:, [vocab[p] for p in PHONES]]
    bl = np.logaddexp.reduce(lp[:, blanks], axis=1)
    z = np.logaddexp(np.logaddexp.reduce(ph, axis=1), bl)
    return np.maximum(ph - z[:, None], -40.0), np.maximum(bl - z, -40.0)


def _lae(*xs):
    out = xs[0]
    for x in xs[1:]:
        out = np.logaddexp(out, x)
    return out


def score(ph: np.ndarray, bl: np.ndarray, seq: list[int]):
    """All ratios for one utterance. Requires at least one frame per phone."""
    T, P = ph.shape
    L = len(seq)
    c = np.asarray(seq)
    if L == 0 or T < L:
        return None
    # forward ------------------------------------------------------------------
    aB = np.full((T, L + 1), NEG)
    aP = np.full((T, L), NEG)
    aB[0, 0] = bl[0]
    aP[0, 0] = ph[0, c[0]]
    same = np.r_[False, c[1:] == c[:-1]]  # same[i]: c[i] == c[i-1]
    for t in range(1, T):
        prev_p = np.r_[NEG, aP[t - 1]]
        aB[t] = bl[t] + np.logaddexp(aB[t - 1], prev_p)
        direct = np.where(same, NEG, np.r_[NEG, aP[t - 1, :-1]])
        aP[t] = ph[t, c] + _lae(aP[t - 1], aB[t - 1, :-1], direct)
    # backward (emission at t included) -----------------------------------------
    bB = np.full((T, L + 1), NEG)
    bP = np.full((T, L), NEG)
    bB[-1, L] = bl[-1]
    bP[-1, L - 1] = ph[-1, c[-1]]
    for t in range(T - 2, -1, -1):
        bB[t] = bl[t] + np.logaddexp(bB[t + 1], np.r_[bP[t + 1], NEG])
        nxt = np.r_[np.where(same[1:], NEG, bP[t + 1, 1:]), NEG]
        bP[t] = ph[t, c] + _lae(bP[t + 1], bB[t + 1, 1:], nxt)
    can = float(np.logaddexp(aB[-1, L], aP[-1, L - 1]))

    # substitutions, vectorised over positions and phones -------------------------
    q = np.arange(P)
    prev_c = np.r_[-1, c[:-1]]
    next_c = np.r_[c[1:], -1]
    ok_prev = (prev_c[:, None] != q[None]) & (prev_c[:, None] >= 0)
    ok_next = (next_c[:, None] != q[None]) & (next_c[:, None] >= 0)
    S = np.full((L, P), NEG)
    total = np.full((L, P), NEG)
    for t in range(T):
        if t == 0:
            entry = np.full((L, P), NEG)
            entry[0] = 0.0
        else:
            pp = np.r_[NEG, aP[t - 1, :-1]]
            entry = np.logaddexp(aB[t - 1, :-1][:, None], np.where(ok_prev, pp[:, None], NEG))
        S = ph[t][None] + np.logaddexp(S, entry)
        if t == T - 1:
            ex = np.full((L, P), NEG)
            ex[L - 1] = 0.0
        else:
            np_ = np.r_[bP[t + 1, 1:], NEG]
            ex = np.logaddexp(bB[t + 1, 1:][:, None], np.where(ok_next, np_[:, None], NEG))
        total = np.logaddexp(total, S + ex)
    sub = total - can

    # deletions ------------------------------------------------------------------
    dele = np.full(L, NEG)
    for i in range(L):
        if i == L - 1:
            v = aB[-1, i]
            if i > 0:
                v = np.logaddexp(v, aP[-1, i - 1])
        else:
            e = aB[:-1, i].copy()
            if i > 0 and c[i - 1] != c[i + 1]:
                e = np.logaddexp(e, aP[:-1, i - 1])
            v = np.logaddexp.reduce(e + bP[1:, i + 1])
            if i == 0:
                v = np.logaddexp(v, bP[0, 1])
        dele[i] = v - can

    # insertions of a vowel before position i (i == L: after the last phone) -------
    V = np.array([PIDX[v] for v in INSERTABLE])
    ins = np.full((L + 1, len(V)), NEG)
    prev_all = np.r_[-1, c]
    next_all = np.r_[c, -1]
    okp = (prev_all[:, None] != V[None]) & (prev_all[:, None] >= 0)
    okn = (next_all[:, None] != V[None]) & (next_all[:, None] >= 0)
    S = np.full((L + 1, len(V)), NEG)
    for t in range(T):
        if t == 0:
            entry = np.full_like(S, NEG)
            entry[0] = 0.0
        else:
            pp = np.r_[NEG, aP[t - 1]]
            entry = np.logaddexp(aB[t - 1][:, None], np.where(okp, pp[:, None], NEG))
        S = ph[t, V][None] + np.logaddexp(S, entry)
        if t == T - 1:
            ex = np.full_like(S, NEG)
            ex[L] = 0.0
        else:
            nn = np.r_[bP[t + 1], NEG]
            ex = np.logaddexp(bB[t + 1][:, None], np.where(okn, nn[:, None], NEG))
        ins = np.logaddexp(ins, S + ex)
    ins = ins - can
    return {"can": can, "sub": sub, "del": dele, "ins": ins}


def viterbi(ph: np.ndarray, bl: np.ndarray, seq: list[int]):
    """Best path; returns inclusive (start, end) frames for every phone."""
    T, L = ph.shape[0], len(seq)
    states = np.full(2 * L + 1, -1)
    states[1::2] = seq
    N = 2 * L + 1
    em = np.where(states[None] < 0, bl[:, None], ph[:, np.maximum(states, 0)])
    d = np.full(N, NEG)
    d[0], d[1] = em[0, 0], em[0, 1]
    bp = np.zeros((T, N), np.int8)
    for t in range(1, T):
        a = d
        b = np.r_[NEG, d[:-1]]
        skip = np.r_[NEG, NEG, d[:-2]].copy()
        skip[0::2] = NEG  # blanks cannot be reached by skipping
        eq = np.r_[False, False, states[2:] == states[:-2]]
        skip[eq] = NEG
        m = np.stack([a, b, skip])
        k = m.argmax(0)
        bp[t] = k
        d = m.max(0) + em[t]
    s = N - 1 if d[N - 1] >= d[N - 2] else N - 2
    path = np.zeros(T, int)
    for t in range(T - 1, -1, -1):
        path[t] = s
        s -= int(bp[t, s]) if t else 0  # int8 arithmetic would overflow in long sentences
    seg = []
    for i in range(L):
        f = np.flatnonzero(path == 2 * i + 1)
        seg.append((int(f[0]), int(f[-1])) if len(f) else (-1, -1))
    return seg


def _brute(ph, bl, seq):
    """Total CTC likelihood by enumerating every frame labelling (tiny cases only)."""
    import itertools

    T, P = ph.shape
    tot = NEG
    for lab in itertools.product(range(P + 1), repeat=T):
        out, prev = [], None
        for s in lab:
            if s != prev and s != P:
                out.append(s)
            prev = s
        if out == list(seq):
            tot = np.logaddexp(tot, sum(bl[t] if s == P else ph[t, s] for t, s in enumerate(lab)))
    return tot


def self_test():
    global PHONES, PIDX, INSERTABLE
    keep = PHONES, PIDX, INSERTABLE
    rng = np.random.default_rng(1)
    INSERTABLE = ["b", "c"]
    PIDX = {"a": 0, "b": 1, "c": 2}
    worst = 0.0
    for seq in ([0], [0, 1], [0, 0], [1, 0, 1], [2, 2, 0]):
        T = 5
        x = np.log(rng.dirichlet(np.ones(4) * 0.5, T))
        ph, bl = x[:, :3], x[:, 3]
        r = score(ph, bl, seq)
        can = _brute(ph, bl, seq)
        errs = [abs(r["can"] - can)]
        for i in range(len(seq)):
            for q in range(3):
                b = _brute(ph, bl, seq[:i] + [q] + seq[i + 1:]) - can
                if b > -1e6:
                    errs.append(abs(r["sub"][i, q] - b))
            b = _brute(ph, bl, seq[:i] + seq[i + 1:]) - can
            if b > -1e6:
                errs.append(abs(r["del"][i] - b))
        for i in range(len(seq) + 1):
            for k, v in enumerate((1, 2)):
                b = _brute(ph, bl, seq[:i] + [v] + seq[i:]) - can
                if b > -1e6:
                    errs.append(abs(r["ins"][i, k] - b))
        worst = max(worst, max(errs))
    PHONES, PIDX, INSERTABLE = keep
    return worst


if __name__ == "__main__":
    print("max |error| against brute force:", self_test())
