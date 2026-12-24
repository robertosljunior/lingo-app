"""The second ear again (see second_ear.py), taught with a graphics card: sixty hours and every speaker.

usage: python ear_gpu.py align <lexicon.bin> <librispeech dir> <out.npz>
       python ear_gpu.py britain <lexicon.bin> <dir with the voices of OpenSLR 83> <out.npz>
       python ear_gpu.py learners <lexicon.bin> <speechocean762 dir> <out.npz> <check.npz>
       python ear_gpu.py train <out.onnx> <minutes> --teach a.npz:share:sure ... --check name=b.npz ...

What goes in and out is the same as before, so the app does not change: 270 ms around one sound, and how
likely each of the 37 sounds is. New:
  * more native speakers, American (LibriSpeech, CC BY 4.0) and from the United Kingdom and Ireland (OpenSLR 83,
    CC BY-SA 4.0), also where the phoneme recogniser was not sure: those are the sounds the app is asked about;
  * learners of English whose sounds were approved one by one by people (speechocean762, training half, CC BY 4.0),
    when wanted. Some of them are kept out, and tell how good it is with people it never heard;
  * a child is made by moving the resonances, not by playing the sound faster: length tells "ship" from "sheep";
  * noise made of other voices, and the pairs Brazilians confuse looked at on their own.
test-clean and the test half of speechocean762 are never read here: they are the exam of android-lab-hearing.yml.
"""
from __future__ import annotations

import argparse
import json
import multiprocessing
import os
import random
import re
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
HOURS = float(os.environ.get("HOURS", 60))  # what fits on the card, as 16-bit sound
PAIRS = (("TH", "S"), ("TH", "T"), ("TH", "F"), ("DH", "D"), ("IH", "IY"), ("AE", "EH"), ("UH", "UW"), ("AH", "AA"), ("R", "HH"), ("Z", "S"), ("NG", "N"), ("N", "M"), ("T", "CH"), ("D", "JH"))


def level(x):
    x = x / (np.sqrt((x ** 2).mean()) + 1e-6) * 0.06
    return np.clip(np.round(x * 32767), -32768, 32767).astype(np.int16)


def place(job):
    """Where each sound is, and by how much the recogniser prefers it to any other (hundredths of a nat)."""
    lp, seq, counts = job
    ph, bl = G.fold(lp)
    if len(bl) < len(seq):
        return []
    here = []
    for i, (s, e) in enumerate(G.viterbi(ph, bl, seq)):
        if s >= 0 and counts[i]:
            top = ph[s:e + 1].max(0)
            here.append((int((s + e + 1) / 2 * FRAME), seq[i], int(100 * (top[seq[i]] - np.delete(top, seq[i]).max()))))
    return here


def listen(items, out, load=sf.read):
    """items: (file, sounds, which of them count). Writes the speech and where each sound is, however unsure."""
    from transformers import AutoModelForCTC

    net = AutoModelForCTC.from_pretrained(LISTENER).cuda().half().eval()
    spots, at, used, t0, raw = [], 0, 0, time.time(), open(out.replace(".npz", ".i16"), "wb")
    sounds = {}

    def jobs():
        for n, (f, seq, counts) in enumerate(items):
            x, rate = load(f, dtype="float32")
            if rate != 16000 or len(x) > 17 * 16000 or len(x) < 4000:
                continue
            with torch.inference_mode():
                y = torch.from_numpy((x - x.mean()) / np.sqrt(x.var() + 1e-7)).cuda().half()[None]
                lp = torch.log_softmax(net(y).logits[0].float(), -1).cpu().numpy()
            sounds[n] = level(x)
            yield lp, seq, counts
    with multiprocessing.get_context("spawn").Pool(2) as pool:
        waiting, source = [], jobs()
        while True:
            while len(waiting) < 12 and (job := next(source, None)) is not None:
                waiting.append((max(sounds), pool.apply_async(place, (job,))))
            if not waiting:
                break
            n, r = waiting.pop(0)
            here, x = r.get(), sounds.pop(n)
            if here:
                raw.write(x.tobytes())
                spots += [(at + c, p, m) for c, p, m in here]
                at += len(x)
                used += 1
                if at > HOURS * 3600 * 16000:
                    break
            if used % 1000 == 0:
                print(n, "of", len(items), len(spots), "sounds", f"{time.time() - t0:.0f}s", flush=True)
    raw.close()
    np.savez(out, spots=np.asarray(spots, np.int64))
    print(out, used, "recordings", len(spots), "sounds", f"{at / 16000 / 3600:.1f} hours", flush=True)


def countable(lex, w):
    """Vowels of little words are blurred, and some words have two pronunciations: those sounds teach nothing sure."""
    return [not (q in H.SMALL and p in H.VOWELS or any(len(v) != len(lex[q][0]) or v[i][0] != p for v in lex[q])) for q in w for i, (p, _) in enumerate(lex[q][0])]


def align(lexpath, root, out):
    lex, items = H.lexicon(lexpath), []
    for f, w in corpus(root):
        if all(q in lex for q in w):
            seq, _ = H.flat([lex[q][0] for q in w])
            items.append((f, [G.PIDX[p] for p in seq], countable(lex, w)))
    random.Random(1).shuffle(items)
    listen(items, out)


def britain(lexpath, root, out):
    """The sounds are named as in the dictionary, which is American: "go" is OW also with a London O. A vowel that
    is another one there ("bath") or an R that nobody says loses to its rivals, and training leaves it out."""
    from scipy.signal import resample_poly

    def load(f, dtype):
        x, rate = sf.read(f, dtype=dtype)
        assert rate == 48000, (f, rate)
        return resample_poly(x, 1, 3).astype(np.float32), 16000
    lex, items = H.lexicon(lexpath), []
    for d in sorted(os.listdir(root)):
        index = os.path.join(root, d, "line_index.csv")
        for l in open(index, encoding="utf8") if os.path.exists(index) else ():
            _, f, text = (c.strip() for c in l.split(",", 2))
            w = re.findall(r"[a-z]+(?:'[a-z]+)?", text.lower())
            if 3 <= len(w) <= 30 and not re.search(r"\d", text) and all(q in lex for q in w):
                seq, _ = H.flat([lex[q][0] for q in w])
                items.append((os.path.join(root, d, f + ".wav"), [G.PIDX[p] for p in seq], countable(lex, w)))
    random.Random(1).shuffle(items)
    listen(items, out, load)


def learners(lexpath, root, out, check):
    """Sounds that most of the experts called right. The listener only says where they are: people said what they are."""
    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    spk = dict(l.split() for l in open(os.path.join(root, "train", "utt2spk")))
    people = sorted(set(spk.values()))
    kept = set(people[::6])
    items = {False: [], True: []}
    for l in open(os.path.join(root, "train", "wav.scp")):
        u, f = l.split()
        seq, counts = [], []
        for w in scores[u]["words"]:
            for p, a in zip(w["phones"], w["phones-accuracy"]):
                seq.append(G.PIDX[G.norm_phone(p)])
                counts.append(a >= 1.8 and not (w["text"].lower() in H.SMALL and G.norm_phone(p) in H.VOWELS))
        items[spk[u] in kept].append((os.path.join(root, f), seq, counts))
    print(len(people), "learners,", len(kept), "kept to check")
    listen(items[False], out)
    listen(items[True], check)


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
        def bank(up):
            # A resonance at f is drawn where one at f x up would be.
            f = np.arange(n // 2 + 1) * 16000 / n * up
            return np.maximum(0, np.minimum((f - edges[:-2, None]) / (edges[1:-1] - edges[:-2])[:, None], (edges[2:, None] - f) / (edges[2:] - edges[1:-1])[:, None])).astype(np.float32)
        self.register_buffer("bank", torch.from_numpy(bank(1.0)))
        # Longer and shorter vocal tracts than the reader's, for training only.
        self.register_buffer("throats", torch.from_numpy(np.stack([bank(v) for v in (1, 1, 1, .86, .9, .95, 1.05, 1.1, 1.16, 1.22)])), persistent=False)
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

    def picture(self, x, bank=None):
        """[bank]: other filters, one set for each sound of the batch, to move the resonances of a voice."""
        s = torch.nn.functional.conv1d(x[:, None], self.dft, stride=160)
        r, i = s[:, :257], s[:, 257:]
        m = torch.log(torch.matmul(self.bank if bank is None else bank, r * r + i * i) + 1e-5)
        return (m - m.mean((1, 2), keepdim=True)) / 4

    def forward(self, x):
        return self.look(self.picture(x))

    def look(self, m):
        y = self.first(m[:, None])
        for p in self.steps:
            y = torch.relu(p["a"](y) + p["s"](y))
            y = torch.relu(p["b"](y) + y)
        return torch.log_softmax(self.last(y), -1)


def conv1(i, o):
    return torch.nn.Sequential(torch.nn.Conv2d(i, o, 1, bias=False), torch.nn.BatchNorm2d(o))


class Sounds:
    """All the speech on the card, cut and disturbed there. files: (path, how sure the recogniser must have been, in nats)."""

    def __init__(self, files, seed):
        raws = [np.memmap(f.replace(".npz", ".i16"), np.int16, "r") for f, _ in files]
        self.speech = torch.zeros(sum(map(len, raws)) + 16000, dtype=torch.int16, device="cuda")
        spots, at = [], 0
        self.of = []
        for k, ((f, sure), raw) in enumerate(zip(files, raws)):
            z = np.load(f)["spots"]
            z = z[z[:, 2] > sure * 100]
            spots.append(z + [[at, 0, 0]])
            self.of += [k] * len(z)
            for i in range(0, len(raw), 1 << 26):  # in pieces: the machine has less memory than the card
                piece = torch.from_numpy(np.array(raw[i:i + (1 << 26)]))
                self.speech[8000 + at + i:8000 + at + i + len(piece)] = piece.cuda()
            at += len(raw)
        spots = np.concatenate(spots)
        self.where = torch.from_numpy(spots[:, 0] + 8000).cuda()
        self.what = torch.from_numpy(spots[:, 1]).cuda()
        self.sure = spots[:, 2] / 100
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
        y = self.cut(c)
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


def contrasts(lp, y):
    """For each pair Brazilians confuse, how often the right one of the two is preferred."""
    said = {}
    for p, q in PAIRS:
        i, j = G.PIDX[p], G.PIDX[q]
        u, v = y == i, y == j
        if u.sum() > 15 and v.sum() > 15:
            said[f"{p}/{q}"] = ((lp[u, i] > lp[u, j]).float().mean() + (lp[v, j] > lp[v, i]).float().mean()).item() / 2
    return said


def train(a):
    torch.manual_seed(0)
    np.random.seed(0)
    teach = [t.rsplit(":", 2) for t in a.teach]
    A = Sounds([(f, float(sure)) for f, _, sure in teach], 1)
    checks = []
    for c in a.check:
        name, f = c.split("=")
        B = Sounds([(f, -99.0)], 2)
        for part, m in (("sure", B.sure >= 2), ("unsure", (B.sure < 2) & (B.sure > -3))):
            pick = np.random.default_rng(3).permutation(np.flatnonzero(m))[:20000]
            checks.append((f"{name}, {part}", B.cut(B.where[torch.from_numpy(pick).cuda()]).half().cpu(), B.what[torch.from_numpy(pick).cuda()]))
        del B
        torch.cuda.empty_cache()
    what = A.what.cpu().numpy()
    odds = np.zeros(len(what))
    for k, (f, share, _) in enumerate(teach):
        m = A.of == k
        count = np.bincount(what[m], minlength=len(G.PHONES))
        # Rare sounds are seen more often, common ones not all the time; where the recogniser doubted, half as often.
        o = (1 / count[what[m]]) ** .5 * np.where(A.sure[m] < 1, .5, 1)
        odds[m] = o / o.sum() * float(share)
        print(f"{os.path.basename(f)}: {m.sum()} sounds, {float(share):.0%} of the lessons", flush=True)
    odds = torch.from_numpy(odds / odds.sum()).cuda().double().cumsum(0)
    ear = Ear().cuda()
    if a.begin:
        ear.load_state_dict(torch.load(a.begin, map_location="cuda"), strict=False)
    print("parameters", sum(p.numel() for p in ear.parameters()), flush=True)
    slow = torch.optim.swa_utils.AveragedModel(ear, multi_avg_fn=torch.optim.swa_utils.get_ema_multi_avg_fn(.999), use_buffers=True)
    opt = torch.optim.AdamW(ear.parameters(), lr=3e-3, weight_decay=2e-2)
    # In 16 bits the smallest corrections would become zero: they are made larger on the way back, and small again before they are used.
    scaler = torch.amp.GradScaler("cuda")
    size, t0, step, total = 1024, time.time(), 0, 0.0
    rival = torch.zeros((len(G.PHONES), len(G.PHONES)), device="cuda")
    for p, q in PAIRS:
        rival[G.PIDX[p], G.PIDX[q]] = rival[G.PIDX[q], G.PIDX[p]] = 1

    @torch.inference_mode()
    def check(net):
        net.eval()
        for name, x, y in checks:
            lp = torch.cat([net(p.cuda().float()) for p in x.split(2048)])
            print(f"    {name:20s} right {(lp.argmax(1) == y).float().mean().item():.3f} | " + "  ".join(f"{k} {v:.3f}" for k, v in contrasts(lp, y).items()), flush=True)

    def keep():
        torch.save({k: v.cpu() for k, v in slow.module.state_dict().items()}, a.out + ".tmp")
        os.replace(a.out + ".tmp", a.out.replace(".onnx", ".pt"))
    while (done := (time.time() - t0) / (a.minutes * 60)) < 1:
        for g in opt.param_groups:
            g["lr"] = 3e-3 * min(1, step / 500) * (0.5 + 0.5 * np.cos(np.pi * done)) + 1e-6
        j = torch.searchsorted(odds, torch.rand(size, device="cuda", dtype=torch.double)).clamp(max=len(what) - 1)
        x, y = A.batch(j)
        ear.train()
        # The picture needs all the digits: quiet sounds would drown in 16 bits.
        m = ear.picture(x, ear.throats[torch.randint(len(ear.throats), (size,), device="cuda")])
        with torch.autocast("cuda", dtype=torch.float16):
            lp = ear.look(m)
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
        if step % 4000 == 0:
            print(f"step {step} {(time.time() - t0) / 60:.0f} min, loss {total / 200:.3f}", flush=True)
            check(slow)
            keep()
            total = 0.0
    print(f"final: step {step}", flush=True)
    check(slow)
    keep()
    export(slow.module, a.out, checks[0][1][:64].float())


def export(net, out, x):
    net = net.cpu().float().eval()
    torch.onnx.export(net, (torch.randn(2, WINDOW) * .05,), out, input_names=["windows"], output_names=["logp"], dynamic_axes={"windows": {0: "n"}, "logp": {0: "n"}}, opset_version=17, dynamo=False)
    import onnxruntime as ort

    s = ort.InferenceSession(out, providers=["CPUExecutionProvider"])
    with torch.no_grad():
        d = np.abs(s.run(None, {"windows": x.numpy()})[0] - net(x).numpy()).max()
    print("exported", os.path.getsize(out) >> 10, "KB, largest difference", d, flush=True)


if __name__ == "__main__":
    v = sys.argv
    if v[1] == "align":
        align(*v[2:5])
    elif v[1] == "britain":
        britain(*v[2:5])
    elif v[1] == "learners":
        learners(*v[2:6])
    else:
        p = argparse.ArgumentParser()
        p.add_argument("out")
        p.add_argument("minutes", type=float)
        p.add_argument("--teach", nargs="+", required=True)
        p.add_argument("--check", nargs="+", required=True)
        p.add_argument("--begin", help="a .pt to continue from")
        train(p.parse_args(v[2:]))
