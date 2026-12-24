"""The second ear again (see second_ear.py), taught with a graphics card: sixty hours and every speaker.

usage: python ear_gpu.py align <lexicon.bin> <librispeech dir> <out.npz>
       python ear_gpu.py learners <lexicon.bin> <speechocean762 dir> <out.npz>
       python ear_gpu.py train <dev.npz> <out.onnx> <minutes> <train.npz...>

What goes in and out is the same as before, so the app does not change: 270 ms around one sound, and how
likely each of the 37 sounds is. New: more speakers, learners of English whose sounds were
approved one by one by people (speechocean762, training half only, CC BY 4.0), noise made of other
voices, and the pairs Brazilians confuse are looked at on their own. test-clean and the test half of
speechocean762 are never read here: they are the exam of android-lab-hearing.yml.
"""
from __future__ import annotations

import json
import os
import random
import sys
import time

import numpy as np
import soundfile as sf
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ctc_gop as G  # noqa: E402
import habits as H  # noqa: E402
from second_ear import FRAME, WINDOW, corpus  # noqa: E402

LISTENER = "mouthfool/wav2vec2-xls-r-300m-english-phoneme"
HOURS = 60  # what fits on the card, as 16-bit sound
PAIRS = (("TH", "S"), ("TH", "T"), ("TH", "F"), ("DH", "D"), ("IH", "IY"), ("AE", "EH"), ("UH", "UW"), ("AH", "AA"), ("R", "HH"), ("Z", "S"), ("NG", "N"), ("N", "M"), ("T", "CH"), ("D", "JH"))


def level(x):
    x = x / (np.sqrt((x ** 2).mean()) + 1e-6) * 0.06
    return np.clip(np.round(x * 32767), -32768, 32767).astype(np.int16)


def listen(items, out, sure):
    """items: (file, sounds, which of them count). Writes the speech and where each sure sound is."""
    from transformers import AutoModelForCTC

    net = AutoModelForCTC.from_pretrained(LISTENER).cuda().half().eval()
    spots, at, used, t0, raw = [], 0, 0, time.time(), open(out.replace(".npz", ".i16"), "wb")
    for n, (f, seq, counts) in enumerate(items):
        x, rate = sf.read(f, dtype="float32")
        if rate != 16000 or len(x) > 17 * 16000 or len(x) < 4000:
            continue
        with torch.inference_mode():
            y = torch.from_numpy((x - x.mean()) / np.sqrt(x.var() + 1e-7)).cuda().half()[None]
            lp = torch.log_softmax(net(y).logits[0].float(), -1).cpu().numpy()
        ph, bl = G.fold(lp)
        if len(bl) < len(seq):
            continue
        seg = G.viterbi(ph, bl, seq)
        here = []
        for i, c in enumerate(seq):
            s, e = seg[i]
            if s < 0 or not counts[i]:
                continue
            top = ph[s:e + 1].max(0)
            if top[c] - np.delete(top, c).max() > sure:
                here.append((at + int((s + e + 1) / 2 * FRAME), c))
        if here:
            raw.write(level(x).tobytes())
            spots += here
            at += len(x)
            used += 1
            if at > HOURS * 3600 * 16000:
                break
        if n % 2000 == 0:
            print(n, "of", len(items), len(spots), "sounds", f"{time.time() - t0:.0f}s", flush=True)
    raw.close()
    np.savez(out, spots=np.asarray(spots, np.int64))
    print(out, used, "recordings", len(spots), "sounds", f"{at / 16000 / 3600:.1f} hours", flush=True)


def align(lexpath, root, out):
    lex, items = H.lexicon(lexpath), []
    for f, w in corpus(root):
        if all(q in lex for q in w):
            seq, _ = H.flat([lex[q][0] for q in w])
            # Vowels of little words are blurred, and some words have two pronunciations.
            counts = [not (q in H.SMALL and p in H.VOWELS or any(len(v) != len(lex[q][0]) or v[i][0] != p for v in lex[q])) for q in w for i, (p, _) in enumerate(lex[q][0])]
            items.append((f, [G.PIDX[p] for p in seq], counts))
    random.Random(1).shuffle(items)
    listen(items, out, 2.0)


def learners(lexpath, root, out):
    """Sounds that most of the experts called right. The listener only says where they are: people said what they are."""
    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    items = []
    for l in open(os.path.join(root, "train", "wav.scp")):
        u, f = l.split()
        seq, counts = [], []
        for w in scores[u]["words"]:
            for p, a in zip(w["phones"], w["phones-accuracy"]):
                seq.append(G.PIDX[G.norm_phone(p)])
                counts.append(a >= 1.8 and not (w["text"].lower() in H.SMALL and G.norm_phone(p) in H.VOWELS))
        items.append((os.path.join(root, f), seq, counts))
    listen(items, out, -3.0)


class Ear(torch.nn.Module):
    """The picture of the sound is drawn as before; the network that looks at it is deeper, with shortcuts."""

    def __init__(self, width=(40, 80, 128, 176)):
        super().__init__()
        nn, n, win = torch.nn, 512, 400
        t = np.arange(win)
        k = np.arange(n // 2 + 1)[:, None]
        dft = np.concatenate([np.cos(2 * np.pi * k * t / n), -np.sin(2 * np.pi * k * t / n)]) * (0.5 - 0.5 * np.cos(2 * np.pi * t / win))
        self.register_buffer("dft", torch.from_numpy(dft[:, None].astype(np.float32)))
        edges = 700 * (10 ** (np.linspace(2595 * np.log10(1 + 70 / 700), 2595 * np.log10(1 + 7700 / 700), 66) / 2595) - 1)
        f = np.arange(n // 2 + 1) * 16000 / n
        bank = np.maximum(0, np.minimum((f - edges[:-2, None]) / (edges[1:-1] - edges[:-2])[:, None], (edges[2:, None] - f) / (edges[2:] - edges[1:-1])[:, None]))
        self.register_buffer("bank", torch.from_numpy(bank.astype(np.float32)))
        conv = lambda i, o, s=1: nn.Sequential(nn.Conv2d(i, o, 3, stride=s, padding=1, bias=False), nn.BatchNorm2d(o))  # noqa: E731
        self.first = nn.Sequential(conv(1, width[0]), nn.ReLU())
        self.steps = nn.ModuleList()
        before = width[0]
        for i, w in enumerate(width):
            stride = (2, 2) if i == 2 else (2, 1)
            self.steps.append(nn.ModuleDict({"a": nn.Sequential(conv(before, w, stride), nn.ReLU(), conv(w, w)), "s": nn.Sequential(nn.AvgPool2d(stride, ceil_mode=True), conv1(before, w)),
                                             "b": nn.Sequential(conv(w, w), nn.ReLU(), conv(w, w))}))
            before = w
        # The height (which resonance) and the time (which moment) of what is left both matter for vowels.
        self.last = nn.Sequential(nn.Conv2d(before, 48, 1), nn.ReLU(), nn.Flatten(), nn.Dropout(.3), nn.Linear(48 * 4 * 13, 256), nn.ReLU(), nn.Dropout(.2), nn.Linear(256, len(G.PHONES)))

    def forward(self, x):
        s = torch.nn.functional.conv1d(x[:, None], self.dft, stride=160)
        r, i = s[:, :257], s[:, 257:]
        m = torch.log(torch.matmul(self.bank, r * r + i * i) + 1e-5)
        m = (m - m.mean((1, 2), keepdim=True)) / 4
        y = self.first(m[:, None])
        for p in self.steps:
            y = torch.relu(p["a"](y) + p["s"](y))
            y = torch.relu(p["b"](y) + y)
        return torch.log_softmax(self.last(y), -1)


def conv1(i, o):
    return torch.nn.Sequential(torch.nn.Conv2d(i, o, 1, bias=False), torch.nn.BatchNorm2d(o))


class Sounds:
    """All the speech on the card, cut and disturbed there."""

    def __init__(self, files, seed):
        raws = [np.memmap(f.replace(".npz", ".i16"), np.int16, "r") for f in files]
        self.speech = torch.zeros(sum(map(len, raws)) + 16000, dtype=torch.int16, device="cuda")
        spots, at = [], 0
        self.of = []
        for k, (f, raw) in enumerate(zip(files, raws)):
            z = np.load(f)["spots"]
            spots.append(z + [[at, 0]])
            self.of += [k] * len(z)
            for i in range(0, len(raw), 1 << 26):  # in pieces: the machine has less memory than the card
                piece = torch.from_numpy(np.array(raw[i:i + (1 << 26)]))
                self.speech[8000 + at + i:8000 + at + i + len(piece)] = piece.cuda()
            at += len(raw)
        spots = np.concatenate(spots)
        self.where = torch.from_numpy(spots[:, 0] + 8000).cuda()
        self.what = torch.from_numpy(spots[:, 1]).cuda()
        self.of = np.asarray(self.of)
        self.g = torch.Generator("cuda").manual_seed(seed)
        t = torch.arange(3520, device="cuda") / 16000
        n = 300
        u = lambda a, b: torch.rand(n, 1, device="cuda", generator=self.g) * (b - a) + a  # noqa: E731
        e = torch.randn(n, 3520, device="cuda", generator=self.g) * torch.exp(-t * u(25, 90)) * u(.05, .35) * (t < u(.04, .22))
        e[:, 0] = 1
        self.echo = torch.fft.rfft(e, 8192)

    def cut(self, centre, n=WINDOW):
        i = (centre - n // 2)[:, None] + torch.arange(n, device="cuda")
        return self.speech[i.clamp(0, len(self.speech) - 1)].float() / 32767

    def rand(self, n, a=0.0, b=1.0):
        return torch.rand(n, 1, device="cuda", generator=self.g) * (b - a) + a

    def batch(self, j):
        n = len(j)
        c = self.where[j] + torch.randint(-220, 221, (n,), device="cuda", generator=self.g)
        # A child's vocal tract is shorter: playing speech faster moves every resonance up. One speed for each eighth of the batch.
        parts = []
        for part in c.chunk(8):
            size = int(WINDOW * float(np.random.choice([1, 1, 1, .88, .92, .96, 1.04, 1.08, 1.13, 1.2]))) // 2 * 2
            f = torch.fft.rfft(self.cut(part, size))
            keep = WINDOW // 2 + 1
            f = f[:, :keep] if f.shape[1] >= keep else torch.nn.functional.pad(f, (0, keep - f.shape[1]))
            parts.append(torch.fft.irfft(f, WINDOW) * (WINDOW / size))
        y = torch.cat(parts)
        # Echo, on a third of them.
        wet = torch.fft.irfft(torch.fft.rfft(y, 8192) * self.echo[torch.randint(len(self.echo), (n,), device="cuda", generator=self.g)], 8192)[:, :WINDOW]
        y = torch.where(self.rand(n) < .35, wet, y)
        # Another microphone: a tilt, one bump, and sometimes the narrow band of a cheap one.
        w = torch.linspace(0, 8, WINDOW // 2 + 1, device="cuda")[None]
        gain = self.rand(n, -6, 6) * (w / 8 - .5) + self.rand(n, -6, 6) * torch.exp(-((w - self.rand(n, .3, 7)) / self.rand(n, .4, 1.5)) ** 2)
        gain = gain - 30 * torch.sigmoid((w - self.rand(n, 4.5, 7.5)) * 6) * (self.rand(n) < .15)
        y = torch.where(self.rand(n) < .55, torch.fft.irfft(torch.fft.rfft(y) * 10 ** (gain / 20), WINDOW), y)
        # Noise of the room, or other people talking.
        white = torch.randn(n, WINDOW, device="cuda", generator=self.g)
        brown = torch.fft.irfft(torch.fft.rfft(white) / (torch.arange(WINDOW // 2 + 1, device="cuda") + 20.0), WINDOW)
        other = self.cut(self.where[torch.randint(len(self.where), (n,), device="cuda", generator=self.g)])
        kind = self.rand(n)
        noise = torch.where(kind < .4, white, torch.where(kind < .75, brown, other))
        noise = noise / (noise.std(1, keepdim=True) + 1e-6)
        loud = torch.where(kind < .75, self.rand(n, -62, -32), self.rand(n, -62, -38))
        y = y + noise * 10 ** (loud / 20) * (self.rand(n) < .6)
        return y * 10 ** (self.rand(n, -8, 8) / 20), self.what[j]


def train(dev, out, minutes, files):
    torch.manual_seed(0)
    np.random.seed(0)
    A, B = Sounds(files, 1), Sounds([dev], 2)
    what = A.what.cpu().numpy()
    count = np.bincount(what, minlength=len(G.PHONES))
    print("training sounds", len(what), "check sounds", len(B.what), "learners", int((A.of == len(files) - 1).sum()), flush=True)
    # Rare sounds are seen more often, common ones not all the time.
    odds = (1 / count[what]) ** .5
    odds[A.of == len(files) - 1] *= 2
    odds = torch.from_numpy(odds / odds.sum()).cuda().double().cumsum(0)
    pick = np.random.default_rng(3).permutation(len(B.what))[:40000]
    pick = torch.from_numpy(pick).cuda()
    ear = Ear().cuda()
    print("parameters", sum(p.numel() for p in ear.parameters()), flush=True)
    slow = torch.optim.swa_utils.AveragedModel(ear, multi_avg_fn=torch.optim.swa_utils.get_ema_multi_avg_fn(.999), use_buffers=True)
    opt = torch.optim.AdamW(ear.parameters(), lr=3e-3, weight_decay=2e-2)
    # In 16 bits the smallest corrections would become zero: they are made larger on the way back, and small again before they are used.
    scaler = torch.amp.GradScaler("cuda")
    size, t0, step, total = 1024, time.time(), 0, 0.0
    index = {frozenset((G.PIDX[p], G.PIDX[q])) for p, q in PAIRS}
    rival = torch.full((len(G.PHONES), len(G.PHONES)), 0.0, device="cuda")
    for p in index:
        a, b = tuple(p)
        rival[a, b] = rival[b, a] = 1

    @torch.inference_mode()
    def check(net):
        net.eval()
        lp = torch.cat([net(B.cut(B.where[p])) for p in pick.split(2048)])
        y = B.what[pick]
        said = []
        for p, q in PAIRS:
            i, j = G.PIDX[p], G.PIDX[q]
            u, v = y == i, y == j
            if u.sum() > 15 and v.sum() > 15:
                said.append(f"{p}/{q} {((lp[u, i] > lp[u, j]).float().mean() + (lp[v, j] > lp[v, i]).float().mean()).item() / 2:.3f}")
        return (lp.argmax(1) == y).float().mean().item(), "  ".join(said)

    while (done := (time.time() - t0) / (minutes * 60)) < 1:
        for g in opt.param_groups:
            g["lr"] = 3e-3 * min(1, step / 500) * (0.5 + 0.5 * np.cos(np.pi * done)) + 1e-6
        j = torch.searchsorted(odds, torch.rand(size, device="cuda", dtype=torch.double)).clamp(max=len(what) - 1)
        x, y = A.batch(j)
        ear.train()
        with torch.autocast("cuda", dtype=torch.float16):
            lp = ear(x)
        lp = lp.float()
        loss = torch.nn.functional.nll_loss(lp, y) * .95 - .05 * lp.mean(1).mean()
        # The confusions of Brazilians once more, each pair alone: what matters is which of the two it was.
        other = lp.gather(1, y[:, None]) - lp
        loss = loss + .5 * (torch.nn.functional.softplus(-other) * rival[y]).sum(1).mean()
        opt.zero_grad()
        scaler.scale(loss).backward()
        scaler.unscale_(opt)
        torch.nn.utils.clip_grad_norm_(ear.parameters(), 2.0)
        scaler.step(opt)
        scaler.update()
        slow.update_parameters(ear)
        total += loss.item() if step % 20 == 0 else 0
        step += 1
        if step % 2000 == 0:
            ok, pairs = check(slow)
            print(f"step {step} {(time.time() - t0) / 60:.0f} min, loss {total / 100:.3f} right {ok:.3f} | {pairs}", flush=True)
            total = 0.0
    ok, pairs = check(slow)
    print(f"final: step {step} right {ok:.3f} | {pairs}", flush=True)
    net = slow.module.cpu().float().eval()
    torch.onnx.export(net, (torch.randn(2, WINDOW) * .05,), out, input_names=["windows"], output_names=["logp"], dynamic_axes={"windows": {0: "n"}, "logp": {0: "n"}}, opset_version=17, dynamo=False)
    import onnxruntime as ort

    s = ort.InferenceSession(out, providers=["CPUExecutionProvider"])
    x = B.cut(B.where[pick[:64]]).cpu()
    with torch.no_grad():
        d = np.abs(s.run(None, {"windows": x.numpy()})[0] - net(x).numpy()).max()
    print("exported", os.path.getsize(out) >> 10, "KB, largest difference", d, flush=True)


if __name__ == "__main__":
    v = sys.argv
    if v[1] == "align":
        align(*v[2:5])
    elif v[1] == "learners":
        learners(*v[2:5])
    else:
        train(v[2], v[3], float(v[4]), v[5:])
