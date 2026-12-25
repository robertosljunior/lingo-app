"""Would the app judge single sounds better, if it listened to what its phonetic network hears and not only to what it writes down?

usage: python sounds_deep.py hear <speechocean762> <out folder>       for a machine with a graphics card
       python sounds_deep.py try <out folder>                         which layer, by learners of the training half who were kept out
       python sounds_deep.py exam <out folder> <layer>                the test half, once

Today a small network looks at 90 numbers for each sound, all of them made of the probabilities of 39 phonemes (calibrate.py). Here
it also gets the state of one layer in the middle of the large network, averaged over the sound. On the phone that would be one more
output of a graph that runs already. A try for a later version: nothing of it is in the app.

The marks are of five teachers for each sound (speechocean762, CC BY 4.0). "Wrong" is under 0.75 of 2, as everywhere in Lingo.
"""
from __future__ import annotations

import json
import os
import sys
import time

import numpy as np
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import calibrate as C  # noqa: E402
import ctc_gop as G  # noqa: E402
from so762_features import phone_rows  # noqa: E402

LAYERS = [6, 9, 12, 15, 18, 21, 24]
NET = "mouthfool/wav2vec2-xls-r-300m-english-phoneme"
# What the app marks today of what the teachers found right (run 51607104430), so that both are asked at the same price.
PRICE = {"adults": .054, "children": .037}


def hear(root, out):
    import soundfile as sf
    from transformers import AutoModelForCTC
    os.makedirs(out, exist_ok=True)
    net = AutoModelForCTC.from_pretrained(NET).cuda().half().eval()
    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    rows, deep, of, t0 = [], [], [], time.time()
    n_u = n_w = 0
    for split in ("train", "test"):
        u2s = dict(l.split() for l in open(os.path.join(root, split, "utt2spk")))
        age = dict(l.split() for l in open(os.path.join(root, split, "spk2age")))
        for l in open(os.path.join(root, split, "wav.scp")):
            u, f = l.split()
            x, rate = sf.read(os.path.join(root, f), dtype="float32")
            assert rate == 16000
            seq, y, word = [], [], []
            for k, w in enumerate(scores[u]["words"]):
                for p, a in zip(w["phones"], w["phones-accuracy"]):
                    seq.append(G.PIDX[G.norm_phone(p)])
                    y.append(a)
                    word.append(k)
            with torch.inference_mode():
                o = net(torch.from_numpy((x - x.mean()) / np.sqrt(x.var() + 1e-7)).cuda().half()[None], output_hidden_states=True)
                ph, bl = G.fold(torch.log_softmax(o.logits[0].float(), -1).cpu().numpy())
                r = G.score(ph, bl, seq)
                if r is None:
                    continue
                seg = G.viterbi(ph, bl, seq)
                h = torch.stack([o.hidden_states[k][0] for k in LAYERS]).float()
                sums = torch.cat([torch.zeros_like(h[:, :1]), h.cumsum(1)], 1)
                a = torch.tensor([max(0, s) for s, _ in seg]).cuda()
                b = torch.tensor([max(0, e) + 1 for _, e in seg]).cuda()
                d = (sums[:, b] - sums[:, a]) / (b - a)[None, :, None]
            rows.append(C.context_rows(phone_rows(r, seg, ph, bl, seq), word))
            deep.append(d.permute(1, 0, 2).half().cpu().numpy())
            of += [(n_u, n_w + w, s, a, split == "train", int(u2s[u]), int(age[u2s[u]]) <= 15) for w, s, a in zip(word, seq, y)]
            n_w += word[-1] + 1
            n_u += 1
            if n_u % 1000 == 0:
                print(n_u, "sentences", round(time.time() - t0), "s", flush=True)
    of = np.array(of, np.float64)
    X = C.wide_context(np.concatenate(rows), of[:, 0].astype(int), of[:, 1].astype(int))
    np.savez(os.path.join(out, "rows.npz"), X=X, of=of)
    np.save(os.path.join(out, "deep.npy"), np.concatenate(deep))
    print(len(of), "sounds", flush=True)


class Net(torch.nn.Module):
    def __init__(self, rows, deep, width=96):
        super().__init__()
        nn = torch.nn
        self.deep = nn.Sequential(nn.LayerNorm(deep), nn.Dropout(.2), nn.Linear(deep, width), nn.Tanh()) if deep else None
        self.name = nn.Embedding(len(G.PHONES), 24)
        self.last = nn.Sequential(nn.Dropout(.2), nn.Linear(rows + 24 + (width if deep else 0), 128), nn.ReLU(), nn.Dropout(.2), nn.Linear(128, 1))

    def forward(self, x, d, p):
        parts = [x, self.name(p)] + ([self.deep(d)] if self.deep else [])
        return self.last(torch.cat(parts, 1))[:, 0]


def teach(X, D, p, y, w, use, seed, epochs=14):
    torch.manual_seed(seed)
    net = Net(X.shape[1], D.shape[1] if D is not None else 0).cuda()
    opt = torch.optim.AdamW(net.parameters(), 1.5e-3, weight_decay=.03)
    i = torch.from_numpy(use).cuda()
    steps = epochs * (len(i) // 512)
    for k in range(steps):
        for g in opt.param_groups:
            g["lr"] = 1.5e-3 * min(1, k / 200) * (.5 + .5 * np.cos(np.pi * k / steps)) + 1e-6
        j = i[torch.randint(len(i), (512,), device="cuda")]
        z = net(X[j], None if D is None else D[j].float(), p[j])
        loss = (w[j] * (z - y[j]) ** 2).mean()
        opt.zero_grad()
        loss.backward()
        opt.step()
    return net.eval()


def judge(net, X, D, p):
    with torch.no_grad():
        return torch.cat([net(X[a:a + 8192], None if D is None else D[a:a + 8192].float(), p[a:a + 8192]) for a in range(0, len(X), 8192)]).cpu().numpy()


def told(name, z, y, child):
    line = f"{name:26s}"
    for who, m in (("adults", ~child), ("children", child)):
        bad = y[m] < .75
        t = np.quantile(z[m][~bad], PRICE[who])
        line += f" | {who}: agrees {np.corrcoef(z[m], y[m])[0, 1]:.3f}, finds {(z[m][bad] < t).mean():.1%} of {bad.sum()} wrong ones with {PRICE[who]:.1%} of the right ones marked"
    print(line, flush=True)


class Data:
    def __init__(self, folder, layer):
        z = np.load(os.path.join(folder, "rows.npz"))
        of = z["of"]
        self.train, self.spk, self.child = of[:, 4] > 0, of[:, 5].astype(int), of[:, 6] > 0
        self.y = of[:, 3].astype(np.float32)
        X = z["X"].astype(np.float32)
        mu, sd = X[self.train].mean(0), X[self.train].std(0) + 1e-3
        self.X = torch.from_numpy((X - mu) / sd).cuda()
        self.p = torch.from_numpy(of[:, 2].astype(np.int64)).cuda()
        self.D = None if layer is None else torch.from_numpy(np.array(np.load(os.path.join(folder, "deep.npy"), "r")[:, LAYERS.index(layer)])).cuda()
        self.Y = torch.from_numpy(self.y).cuda()
        self.w = torch.from_numpy(np.where(self.y < .75, 3, np.where(self.y < 1.5, 2, 1)).astype(np.float32)).cuda()


def try_layers(folder):
    for layer in [None] + LAYERS:
        d = Data(folder, layer)
        part = np.unique(d.spk, return_inverse=True)[1] % 5
        z = np.zeros(len(d.y))
        for k in range(5):
            net = teach(d.X, d.D, d.p, d.Y, d.w, np.flatnonzero(d.train & (part != k)), k)
            out = judge(net, d.X, d.D, d.p)
            z[d.train & (part == k)] = out[d.train & (part == k)]
        m = d.train
        told("as today" if layer is None else f"and layer {layer}", z[m], d.y[m], d.child[m])


def exam(folder, layer):
    for l in (None, int(layer)):
        d = Data(folder, l)
        z = np.mean([judge(teach(d.X, d.D, d.p, d.Y, d.w, np.flatnonzero(d.train), k), d.X, d.D, d.p) for k in range(5)], 0)
        told("as today" if l is None else f"and layer {l}", z[~d.train], d.y[~d.train], d.child[~d.train])


if __name__ == "__main__":
    {"hear": hear, "try": try_layers, "exam": exam}[sys.argv[1]](*sys.argv[2:])
