"""Reference pitch and loudness tracker (numpy). Kotlin port: core/speech/PitchTracker.kt.

A YIN-style difference function on 8 kHz audio proposes a few periods per 10 ms frame and a
Viterbi pass picks a smooth track, which avoids the octave jumps that would wreck an
intonation curve. Children reach ~500 Hz, hence the wide range.
"""
from __future__ import annotations

import numpy as np

SR = 8000
HOP = 80  # 10 ms
WIN = 320  # 40 ms
FMIN, FMAX = 65.0, 520.0
TAU_MIN = int(SR // FMAX)
TAU_MAX = int(SR // FMIN) + 1
CANDS = 4
UNVOICED_COST = 0.34
JUMP = 1.2  # cost per octave between neighbouring frames
SWITCH = 0.10
MAX_OCTAVES = 0.95
SILENCE_DB = 38.0  # frames this far below the loudest one are unvoiced

# 15-tap half-band low-pass (Hamming), used before dropping every other sample.
_n = np.arange(15) - 7
LOWPASS = np.sinc(_n / 2.0) * 0.5 * (0.54 + 0.46 * np.cos(np.pi * _n / 7.5))
LOWPASS = LOWPASS / LOWPASS.sum()


def halve(x16: np.ndarray) -> np.ndarray:
    pad = np.pad(x16.astype(np.float64), 7)
    y = np.convolve(pad, LOWPASS, "valid")
    return y[::2]


def track(x16: np.ndarray):
    """16 kHz mono float audio -> (f0 in Hz with 0 for unvoiced, loudness in dB), one value per 10 ms."""
    x = halve(x16)
    need = WIN + TAU_MAX
    n = max(0, 1 + (len(x) - need) // HOP)
    if n == 0:
        return np.zeros(0), np.zeros(0)
    db = np.zeros(n)
    cand_f = np.zeros((n, CANDS))
    cand_c = np.full((n, CANDS), 9.0)
    taus = np.arange(TAU_MAX + 1)
    for i in range(n):
        s = x[i * HOP:i * HOP + need]
        a = s[:WIN]
        db[i] = 10 * np.log10(np.mean(a * a) + 1e-10)
        d = np.zeros(TAU_MAX + 1)
        for t in range(1, TAU_MAX + 1):
            e = a - s[t:t + WIN]
            d[t] = np.dot(e, e)
        cum = np.cumsum(d)
        cm = np.ones(TAU_MAX + 1)
        ok = cum > 1e-12
        cm[ok] = d[ok] * taus[ok] / cum[ok]
        cm[0] = 1.0
        found = []
        for t in range(max(TAU_MIN, 2), TAU_MAX):
            if cm[t] < 0.6 and cm[t] <= cm[t - 1] and cm[t] < cm[t + 1]:
                a0, b0, c0 = cm[t - 1], cm[t], cm[t + 1]
                den = a0 - 2 * b0 + c0
                off = 0.5 * (a0 - c0) / den if den > 1e-12 else 0.0
                found.append((b0 - 0.25 * (a0 - c0) * off + 0.0006 * t, SR / (t + off)))
        found.sort()
        for k, (c, f) in enumerate(found[:CANDS]):
            cand_c[i, k], cand_f[i, k] = c, f
    loud = db.max()
    # states 0..CANDS-1 voiced, CANDS unvoiced
    cost = np.full((n, CANDS + 1), 1e9)
    back = np.zeros((n, CANDS + 1), int)
    for i in range(n):
        quiet = db[i] < loud - SILENCE_DB
        loc = np.where(cand_f[i] > 0, cand_c[i] + (5.0 if quiet else 0.0), 1e9)
        loc = np.r_[loc, 0.0 if quiet else UNVOICED_COST]
        if i == 0:
            cost[0] = loc
            continue
        for s in range(CANDS + 1):
            if loc[s] >= 1e9:
                continue
            best, bk = 1e18, 0
            for p in range(CANDS + 1):
                if cost[i - 1, p] >= 1e8:
                    continue
                if s < CANDS and p < CANDS:
                    tr = JUMP * abs(np.log2(cand_f[i, s] / cand_f[i - 1, p]))
                elif s == p:
                    tr = 0.0
                else:
                    tr = SWITCH
                v = cost[i - 1, p] + tr
                if v < best:
                    best, bk = v, p
            cost[i, s] = best + loc[s]
            back[i, s] = bk
    f0 = np.zeros(n)
    s = int(cost[-1].argmin())
    for i in range(n - 1, -1, -1):
        f0[i] = cand_f[i, s] if s < CANDS else 0.0
        s = back[i, s]
    v = f0 > 0
    if v.any():  # what survives an octave away from the speaker's median is a tracking error
        far = v & (np.abs(np.log2(np.where(v, f0, 1.0) / np.median(f0[v]))) > MAX_OCTAVES)
        f0[far] = 0.0
    return f0, db


if __name__ == "__main__":
    t = np.arange(16000) / 16000
    f = 120 + 60 * t
    ph = 2 * np.pi * np.cumsum(f) / 16000
    x = 0.3 * sum(np.sin(k * ph) / k for k in range(1, 8))
    f0, db = track(x)
    mid = (np.arange(len(f0)) * HOP + WIN / 2) / SR
    v = f0 > 0
    print("voiced", v.mean(), "max err Hz", np.abs(f0[v] - (120 + 60 * mid[v])).max())
