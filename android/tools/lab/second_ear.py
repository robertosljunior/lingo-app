"""A second ear that cannot guess: tells English sounds apart from a quarter of a second of audio.

usage: python second_ear.py align <phone model> <lexicon.bin> <librispeech dir> <out.json> <shard> <shards>
       python second_ear.py train <librispeech dirs, comma separated> <dev librispeech dir> <out.onnx> <align json...>

The phoneme recogniser listens to whole sentences and, like people, hears what makes sense: "I sink
it is a good idea" often sounds like "think" to it. This small network only gets 270 ms around one
sound, so it has no idea which word it is in. It learns from native speakers reading books
(LibriSpeech, CC BY 4.0; more than 270 of them), with noise, echo, other microphones and higher
voices mixed in.
"""
from __future__ import annotations

import glob
import json
import os
import random
import sys
import time

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ctc_gop as G  # noqa: E402
import habits as H  # noqa: E402

WINDOW = 4320  # samples at 16 kHz
FRAME = 320


def corpus(root):
    for f in sorted(glob.glob(os.path.join(root, "**", "*.trans.txt"), recursive=True)):
        for l in open(f):
            u, t = l.strip().split(" ", 1)
            x = os.path.join(os.path.dirname(f), u + ".flac")
            if os.path.exists(x):  # each machine gets a slice of the recordings, but all the texts
                yield x, t.lower().split()


def align(model, lexpath, root, out, shard, shards):
    """Where each sound of the training speech is. Only sounds both the text and the recogniser agree on."""
    import onnxruntime as ort
    import soundfile as sf

    o = ort.SessionOptions()
    o.intra_op_num_threads = os.cpu_count() or 2
    listen = ort.InferenceSession(model, o, providers=["CPUExecutionProvider"])
    lex, res = H.lexicon(lexpath), {}
    items = [(f, w) for f, w in corpus(root) if all(x in lex for x in w)]
    random.Random(1).shuffle(items)
    for n, (f, w) in enumerate(items[shard::shards]):
        x, _ = sf.read(f, dtype="float32")
        if len(x) > 17 * 16000:
            continue
        seq, at = H.flat([lex[q][0] for q in w])
        lp = listen.run(None, {"audio": ((x - x.mean()) / np.sqrt(x.var() + 1e-7)).astype(np.float32)[None]})[0][0]
        ph, bl = G.fold(lp)
        ids = [G.PIDX[p] for p in seq]
        r = G.score(ph, bl, ids)
        if r is None:
            continue
        seg = G.viterbi(ph, bl, ids)
        keep = []
        for k, q in enumerate(w):
            for i, (p, _) in enumerate(lex[q][0]):
                # Vowels of little words are blurred, and some words have two pronunciations.
                if q in H.SMALL and p in H.VOWELS or any(len(v) != len(lex[q][0]) or v[i][0] != p for v in lex[q]):
                    continue
                j = at[k] + i
                rival = np.delete(r["sub"][j], ids[j]).max()
                if seg[j][0] >= 0 and rival < -2 and r["del"][j] < -2:
                    keep.append([int((seg[j][0] + seg[j][1] + 1) / 2 * FRAME), ids[j]])
        res[os.path.basename(f)] = keep
        if n % 50 == 0:
            print(n, "utterances", flush=True)
    json.dump(res, open(out, "w"))


def train(root, dev, out, files):
    import soundfile as sf
    import torch
    from scipy.signal import fftconvolve, resample_poly

    torch.manual_seed(0)
    rng = np.random.default_rng(0)
    torch.set_num_threads(os.cpu_count() or 2)
    marks = {}
    for f in files:
        marks.update(json.load(open(f)))

    def load(folder):
        sounds, spots = [], []
        for f, _ in corpus(folder):
            m = marks.get(os.path.basename(f))
            if m:
                x, _ = sf.read(f, dtype="float32")
                k = len(sounds)
                x = x / (np.sqrt((x ** 2).mean()) + 1e-6) * 0.06
                sounds.append(np.clip(np.round(x * 32767), -32768, 32767).astype(np.int16))  # a day of speech has to fit in memory
                spots += [(k, c, p) for c, p in m]
        return sounds, spots

    A, a = [], []
    for folder in root.split(","):
        x, m = load(folder)
        a += [(k + len(A), c, p) for k, c, p in m]
        A += x
    a = np.asarray(a)
    B, b = load(dev)
    b = np.asarray(b)
    np.random.default_rng(3).shuffle(b)
    print("recordings", len(A), "training sounds", len(a), "check sounds", len(b), flush=True)
    count = np.bincount(a[:, 2], minlength=len(G.PHONES))
    weight = torch.from_numpy((1 / np.sqrt(np.maximum(count, 50))).astype(np.float32))
    weight = weight / weight.mean()
    echoes = []
    for _ in range(60):
        t = np.arange(int(16000 * rng.uniform(.04, .22))) / 16000
        h = rng.standard_normal(len(t)) * np.exp(-t * rng.uniform(25, 90)) * rng.uniform(.05, .35)
        h[0] = 1
        echoes.append(h.astype(np.float32))

    def cut(x, c, n=WINDOW):
        s = c - n // 2
        y = np.zeros(n, np.float32)
        lo, hi = max(0, s), min(len(x), s + n)
        if hi > lo:
            y[lo - s:hi - s] = x[lo:hi].astype(np.float32) / 32767
        return y

    def disturbed(x, c):
        c += int(rng.integers(-220, 221))
        # A child's vocal tract is shorter: playing speech faster moves every resonance up.
        up = rng.choice([25, 25, 25, 22, 23, 24, 26, 27, 28, 30])
        n = int(WINDOW * up / 25) + 40
        y = cut(x, c, n)
        if up != 25:
            y = resample_poly(y, 25, up)
        y = y[(len(y) - WINDOW) // 2:][:WINDOW]
        if len(y) < WINDOW:
            y = np.pad(y, (0, WINDOW - len(y)))
        if rng.random() < .35:
            y = fftconvolve(y, echoes[rng.integers(len(echoes))])[:WINDOW].astype(np.float32)
        if rng.random() < .5:  # another microphone: a gentle tilt and one bump
            f = np.fft.rfft(y)
            w = np.linspace(0, 8, len(f))
            g = rng.uniform(-6, 6) * (w / 8 - .5) + rng.uniform(-6, 6) * np.exp(-((w - rng.uniform(.3, 7)) / rng.uniform(.4, 1.5)) ** 2)
            y = np.fft.irfft(f * 10 ** (g / 20), WINDOW).astype(np.float32)
        if rng.random() < .6:
            noise = rng.standard_normal(WINDOW).astype(np.float32)
            if rng.random() < .5:
                noise = np.cumsum(noise)
                noise = (noise - np.convolve(noise, np.ones(81) / 81, "same")).astype(np.float32)
            y = y + noise / (noise.std() + 1e-6) * 10 ** (rng.uniform(-62, -34) / 20)
        return y * 10 ** (rng.uniform(-8, 8) / 20)

    class Ear(torch.nn.Module):
        def __init__(self):
            super().__init__()
            nn = torch.nn
            n, win = 512, 400
            t = np.arange(win)
            w = 0.5 - 0.5 * np.cos(2 * np.pi * t / win)
            k = np.arange(n // 2 + 1)[:, None]
            dft = np.concatenate([np.cos(2 * np.pi * k * t / n), -np.sin(2 * np.pi * k * t / n)]) * w
            self.register_buffer("dft", torch.from_numpy(dft[:, None].astype(np.float32)))
            mel = lambda f: 2595 * np.log10(1 + f / 700)  # noqa: E731
            edges = 700 * (10 ** (np.linspace(mel(70), mel(7700), 50) / 2595) - 1)
            f = np.arange(n // 2 + 1) * 16000 / n
            bank = np.maximum(0, np.minimum((f - edges[:-2, None]) / (edges[1:-1] - edges[:-2])[:, None], (edges[2:, None] - f) / (edges[2:] - edges[1:-1])[:, None]))
            self.register_buffer("bank", torch.from_numpy(bank.astype(np.float32)))
            block = lambda i, o, p: nn.Sequential(nn.Conv2d(i, o, 3, padding=1), nn.BatchNorm2d(o), nn.ReLU(), nn.MaxPool2d(p))  # noqa: E731
            self.body = nn.Sequential(block(1, 32, (2, 1)), block(32, 64, (2, 1)), block(64, 96, (2, 2)), block(96, 128, (2, 1)), nn.Flatten(),
                                      nn.Dropout(.3), nn.Linear(128 * 3 * 12, 160), nn.ReLU(), nn.Dropout(.2), nn.Linear(160, len(G.PHONES)))

        def forward(self, x):
            s = torch.nn.functional.conv1d(x[:, None], self.dft, stride=160)
            r, i = s[:, :257], s[:, 257:]
            m = torch.log(torch.matmul(self.bank, r * r + i * i) + 1e-5)
            m = (m - m.mean((1, 2), keepdim=True)) / 4
            return torch.log_softmax(self.body(m[:, None]), -1)

    ear = Ear()
    print("parameters", sum(p.numel() for p in ear.parameters()))
    opt = torch.optim.AdamW(ear.parameters(), lr=2e-3, weight_decay=2e-2)
    epochs, bs = 10, 256
    # Very common sounds do not need every example.
    keep = np.minimum(1, 11000 / count[a[:, 2]])
    per = int(keep.sum() / bs)
    plan = torch.optim.lr_scheduler.OneCycleLR(opt, 3e-3, total_steps=epochs * per + 5)
    loss_of = torch.nn.NLLLoss(weight=weight)
    X_dev = torch.from_numpy(np.stack([cut(B[k], c) for k, c, _ in b[:12000]]))
    y_dev = b[:12000, 2]

    def check():
        ear.eval()
        with torch.no_grad():
            lp = torch.cat([ear(X_dev[i:i + 512]) for i in range(0, len(X_dev), 512)]).numpy()
        ear.train()
        ok = (lp.argmax(1) == y_dev).mean()
        pairs = []
        for p, q in (("TH", "S"), ("TH", "T"), ("DH", "D"), ("IH", "IY"), ("AE", "EH"), ("R", "HH"), ("Z", "S"), ("NG", "N"), ("T", "CH")):
            i, j = G.PIDX[p], G.PIDX[q]
            u, v = y_dev == i, y_dev == j
            if u.sum() > 15 and v.sum() > 15:
                pairs.append(f"{p}/{q} {((lp[u, i] > lp[u, j]).mean() + (lp[v, j] > lp[v, i]).mean()) / 2:.2f}")
        return ok, "  ".join(pairs)

    for e in range(epochs):
        t = time.time()
        order = rng.permutation(np.flatnonzero(rng.random(len(a)) < keep))
        total = 0.0
        for n in range(min(per, len(order) // bs)):
            j = order[n * bs:(n + 1) * bs]
            x = torch.from_numpy(np.stack([disturbed(A[a[i, 0]], a[i, 1]) for i in j]))
            loss = loss_of(ear(x), torch.from_numpy(a[j, 2]))
            opt.zero_grad()
            loss.backward()
            opt.step()
            plan.step()
            total += float(loss.detach())
        ok, pairs = check()
        print(f"epoch {e} loss {total / max(n, 1):.3f} right {ok:.3f} | {pairs} | {time.time() - t:.0f}s", flush=True)
    ear.eval()
    torch.onnx.export(ear, (X_dev[:2],), out, input_names=["windows"], output_names=["logp"], dynamic_axes={"windows": {0: "n"}, "logp": {0: "n"}}, opset_version=17, dynamo=False)
    import onnxruntime as ort

    s = ort.InferenceSession(out, providers=["CPUExecutionProvider"])
    with torch.no_grad():
        d = np.abs(s.run(None, {"windows": X_dev[:64].numpy()})[0] - ear(X_dev[:64]).numpy()).max()
    print("exported", os.path.getsize(out) >> 10, "KB, largest difference", d)


if __name__ == "__main__":
    v = sys.argv
    if v[1] == "align":
        align(*v[2:6], int(v[6]), int(v[7]))
    else:
        train(v[2], v[3], v[4], v[5:])
