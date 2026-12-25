"""Teaches a small network to hear whether two words touched. For a machine with a graphics card (Colab, T4: 45 minutes).

usage: python links_gpu.py prepare <librispeech split> <its TextGrids> <out.npz> [hours]
       python links_gpu.py train <train.npz> <dev.npz> <out.onnx> <minutes>

links.py tried to tell it from loudness alone. Judged fairly, with slow speech by itself, that rule found one gap of
80 ms in four: a closed T in slow speech is as quiet and as long as a pause in quick speech. This network hears the
whole sentence, so it knows how this person speaks and how quiet the room is, and it is told which two sounds meet.

Truth is made from people reading books (LibriSpeech, CC BY 4.0; silences marked by the Montreal Forced Aligner,
Lugosch et al., CC BY 4.0), never from the ready-made voices, which stay as an exam:
  * the sentence as it is, or drawn out up to two and a half times: slow, and still joined;
  * the same with silences opened between words, a few or nearly all of them: in blocks, at every pace.
Both are done on the picture of the sound (power in 64 bands every 5 ms), where stretching leaves the timbre alone.

In the app: sound of the whole sentence, and for each boundary the middle of the last sound of a word, the middle of the
first of the next (in steps of 5 ms) and which sounds they are. Out comes one number per boundary; links.py finds the
limits and judges it with other readers, with voices and with learners.
"""
from __future__ import annotations

import glob
import os
import random
import re
import sys
import time

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ctc_gop as G  # noqa: E402

SR, HOP, BANDS = 16000, 80, 64
REACH = 8  # steps of 5 ms on each side of the two middles that are looked at


def tier(text, name):
    t = text[text.index(f'"{name}"'):]
    end = t.find('class = "IntervalTier"', 10)
    t = t if end < 0 else t[:end]
    return [(w, float(a), float(b)) for a, b, w in re.findall(r'xmin = ([\d.]+)\s+xmax = ([\d.]+)\s+text = "([^"]*)"', t)]


def prepare(root, marks, out, hours=30.0):
    """The speech in one piece, and every place where a word follows another."""
    import soundfile as sf
    grids = {os.path.basename(f)[:-9]: f for f in glob.glob(os.path.join(marks, "**", "*.TextGrid"), recursive=True)}
    files = sorted(glob.glob(os.path.join(root, "**", "*.flac"), recursive=True))
    random.Random(5).shuffle(files)
    quiet = {"", "sil", "sp", "spn", "<eps>"}
    speech, where, borders, at, t0 = [], [], [], 0, time.time()
    for f in files:
        u = os.path.basename(f)[:-5]
        if u not in grids or at > hours * 3600 * SR:
            continue
        x, sr = sf.read(f, dtype="int16")
        assert sr == SR
        if len(x) < 3 * SR:
            continue
        text = open(grids[u], encoding="utf8").read()
        words = [(w, a, b) for w, a, b in tier(text, "words") if w.lower() not in quiet]
        sounds = [(w, a, b) for w, a, b in tier(text, "phones") if w.lower() not in quiet]
        ends = {round(b, 3): (p, (a + b) / 2) for p, a, b in sounds}
        starts = {round(a, 3): (p, (a + b) / 2) for p, a, b in sounds}
        n = 0
        for (_, _, e), (_, s, _) in zip(words, words[1:]):
            p, q = ends.get(round(e, 3)), starts.get(round(s, 3))
            if p is None or q is None or G.norm_phone(p[0]) not in G.PIDX or G.norm_phone(q[0]) not in G.PIDX:
                continue
            borders.append((len(where), e * 200, s * 200, p[1] * 200, q[1] * 200, G.PIDX[G.norm_phone(p[0])], G.PIDX[G.norm_phone(q[0])]))
            n += 1
        if n:
            where.append((at, len(x)))
            speech.append(x)
            at += len(x)
        if len(where) % 1000 == 0:
            print(len(where), "sentences", len(borders), "boundaries", round(time.time() - t0), "s", flush=True)
    np.concatenate(speech).tofile(out.replace(".npz", ".i16"))
    np.savez(out, where=np.array(where), borders=np.array(borders, np.float32))
    print(out, len(where), "sentences", len(borders), "boundaries", round(at / SR / 3600, 1), "hours", flush=True)


def network():
    import torch
    nn = torch.nn

    class Block(nn.Module):
        def __init__(self, c, d):
            super().__init__()
            self.a, self.b = nn.Conv1d(c, c, 5, padding=2 * d, dilation=d), nn.Conv1d(c, c, 5, padding=2, groups=8)
            self.n, self.m = nn.GroupNorm(8, c), nn.GroupNorm(8, c)

        def forward(self, x):
            return x + self.m(self.b(torch.relu(self.n(self.a(x)))))

    class Links(nn.Module):
        """Hears a whole sentence once, and answers for each of its boundaries."""

        def __init__(self, c=128):
            super().__init__()
            n, win = 512, 400
            t, k = np.arange(win), np.arange(n // 2 + 1)[:, None]
            dft = np.concatenate([np.cos(2 * np.pi * k * t / n), -np.sin(2 * np.pi * k * t / n)]) * (0.5 - 0.5 * np.cos(2 * np.pi * t / win))
            self.register_buffer("dft", torch.from_numpy(dft[:, None].astype(np.float32)))
            edges = 700 * (10 ** (np.linspace(2595 * np.log10(1 + 60 / 700), 2595 * np.log10(1 + 7800 / 700), BANDS + 2) / 2595) - 1)
            f = np.arange(n // 2 + 1) * SR / n
            bank = np.maximum(0, np.minimum((f - edges[:-2, None]) / (edges[1:-1] - edges[:-2])[:, None], (edges[2:, None] - f) / (edges[2:] - edges[1:-1])[:, None]))
            self.register_buffer("bank", torch.from_numpy((bank / (bank.sum(1, keepdims=True) + 1e-9)).astype(np.float32)))
            self.first = nn.Sequential(nn.Conv1d(BANDS, c, 5, padding=2), nn.ReLU())
            self.steps = nn.Sequential(*[Block(c, d) for d in (1, 2, 4, 8, 16, 2)])
            self.sound = nn.Embedding(len(G.PHONES), 12)
            self.last = nn.Sequential(nn.Linear(3 * c + 2 * 12 + 1, 96), nn.ReLU(), nn.Dropout(.2), nn.Linear(96, 1))
            self.look = nn.Conv1d(c, 1, 1)

        def power(self, x):
            """Power in each band every 5 ms; the middle of step i is at 5 * i milliseconds."""
            s = torch.nn.functional.conv1d(torch.nn.functional.pad(x[:, None], (200, 200)), self.dft, stride=HOP)
            return torch.matmul(self.bank, s[:, :257] ** 2 + s[:, 257:] ** 2)

        def judge(self, p, one, a, b, first, second):
            """[one]: which sentence of the batch each boundary belongs to."""
            m = torch.log(p + 1e-6)
            mean = m.mean((1, 2), keepdim=True)
            m = (m - mean) / torch.sqrt(((m - mean) ** 2).mean((1, 2), keepdim=True) + .05)
            h = self.steps(self.first(m))
            h, look = h[one], self.look(h)[one]
            t = torch.arange(h.shape[2], device=h.device)[None]
            out = ((t < a[:, None] - REACH) | (t > b[:, None] + REACH))[:, None]
            most = h.masked_fill(out, -1e4).amax(2)
            least = (-h).masked_fill(out, -1e4).amax(2)
            there = torch.softmax(look.masked_fill(out, -1e4), 2)
            return self.last(torch.cat([most, least, (h * there).sum(2), self.sound(first), self.sound(second), (b - a)[:, None].to(h.dtype) / 40], 1))[:, 0]

        def forward(self, sound, a, b, first, second):
            return self.judge(self.power(sound), torch.zeros_like(a), a, b, first, second)

    return Links()


class Speech:
    """Sentences on the card, slowed down and opened between words there."""

    def __init__(self, file, seed):
        import torch
        z = np.load(file)
        self.x = torch.from_numpy(np.fromfile(file.replace(".npz", ".i16"), np.int16)).cuda()
        self.where, b = z["where"], z["borders"]
        self.first = np.searchsorted(b[:, 0], np.arange(len(self.where) + 1))
        self.b = b
        self.r = np.random.default_rng(seed)
        self.t = torch.Generator("cuda").manual_seed(seed)

    def batch(self, net, size, seconds=7.0, change=True):
        """Power pictures of [size] pieces of sentences, their boundaries, and whether each of those is open."""
        import torch
        r, long = self.r, int(seconds * 200)
        source = long + 1
        pieces, maps, gains, rows, truth = [], [], [], [], []
        for k in range(size):
            u = int(r.integers(len(self.where)))
            at, n = self.where[u]
            q = self.b[self.first[u]:self.first[u + 1]]
            begin = int(r.integers(max(1, n // HOP - source + 1)))
            i = torch.arange(source * HOP, device="cuda") + at + begin * HOP
            pieces.append(torch.where(i < at + n, self.x[i.clamp(max=len(self.x) - 1)], 0))
            q = q[(q[:, 3] - begin > 14) & (q[:, 4] - begin < min(source, n // HOP - begin) - 14)]
            e, s, a, b = (q[:, 1:5] - begin).T
            natural = s - e
            slow = float(r.choice([1, 1, r.uniform(.85, 1.25), r.uniform(1.25, 2.5)])) if change else 1.0
            opened = np.zeros(len(q))
            if change:
                often = r.choice([0, .15, .5, .95])
                for j in np.flatnonzero((natural < 3) & (r.random(len(q)) < often)):
                    # The short ones are the hard ones, and the ones that a learner cannot hear alone.
                    opened[j] = r.uniform(5, 22) if (u := r.random()) < .55 else r.uniform(22, 50) if u < .9 else r.uniform(50, 90)
            # Where each step of the new picture comes from, with a stop at each opened boundary. Nobody is slow evenly: a
            # closed T may last twice as long as its neighbours and still be no pause.
            cut = (e + s) / 2
            knots = np.arange(0, source + 41, r.integers(10, 30))
            local = np.exp(r.normal(0, float(r.choice([0, .2, .4])) if change else 0, len(knots)))
            x = np.arange(source + 1, dtype=float)
            y = np.concatenate([[0], np.cumsum(np.interp(x[1:] - .5, knots, local))]) * slow
            holes, src, dst = [], [], []
            for j in np.flatnonzero(opened > 0):
                # Whoever stops after a word holds its end: up to twice as long, over the last tenth of a second.
                if r.random() < .6:
                    held = cut[j] - r.uniform(12, 30)
                    y = y + np.interp(x, [held, cut[j]], [0, 1]) * (cut[j] - held) * slow * r.uniform(.1, .9)
            for j in np.flatnonzero(opened > 0):
                y = y + (x > cut[j]) * opened[j]
            for j in np.flatnonzero(opened > 0):
                # The stop itself: from the end of one word to the beginning of the next nothing of the sentence is heard.
                k = int(np.floor(cut[j]))
                before = np.interp(cut[j], [k, k + 1], [y[k], y[k] + (y[min(k + 1, source)] - y[k] - opened[j])])
                src += [cut[j], cut[j] + 1e-3]
                dst += [before, before + opened[j]]
                holes.append((before, before + opened[j]))
            order = np.argsort(np.r_[x, src], kind="stable")
            src, dst = np.r_[x, src][order], np.maximum.accumulate(np.r_[y, dst][order])
            steps = np.arange(long)
            m = np.interp(steps, dst, src)
            g = np.ones(long)
            for h0, h1 in holes:
                # A word ends over some 10 to 50 ms, and the next one begins faster.
                down, up = r.uniform(2, 10), r.uniform(.7, 4)
                g *= np.where((steps >= h0) & (steps < h1), np.maximum(np.exp(-np.maximum(steps - h0, 0) / down * 2.3), np.exp(-np.maximum(h1 - steps, 0) / up * 2.3)), 1)
            maps.append(m)
            gains.append(g)
            to = lambda v: np.interp(v, src, dst)  # noqa: E731
            a2, b2, gap = to(a), to(b), natural * slow + opened
            jitter = r.uniform(-6, 6, (2, len(q))) if change else np.zeros((2, len(q)))
            # The app knows the middles in steps of 20 ms, halved.
            a3, b3 = np.round((a2 + jitter[0]) / 2) * 2, np.round((b2 + jitter[1]) / 2) * 2
            b3 = np.maximum(b3, a3 + 2)
            good = (b3 < long - REACH - 2) & (a3 > REACH)
            # Between touching and a gap that anybody hears there is a stretch where nobody should be taught.
            label = np.where(opened >= 7, 1, np.where((natural < 3) & (opened == 0), 0, np.where(gap >= 14, 1, -1)))
            for j in np.flatnonzero(good & (label >= 0)):
                rows.append((k, a3[j], b3[j], q[j, 5], q[j, 6], gap[j] * 5, slow))
                truth.append(label[j])
        rows, truth = torch.tensor(np.array(rows, np.float32), device="cuda"), torch.tensor(np.array(truth, np.float32), device="cuda")
        p = net.power(torch.stack(pieces).float() / 32768)
        if change:
            m = torch.tensor(np.array(maps), dtype=torch.float32, device="cuda").clamp(0, p.shape[2] - 1.001)
            g = torch.tensor(np.array(gains), dtype=torch.float32, device="cuda")[:, None]
            i = m.long()
            f = (m - i)[:, None]
            at = lambda j: p.gather(2, j[:, None].expand(-1, BANDS, -1))  # noqa: E731
            floor = torch.quantile(p[:, :, ::4], .05, dim=2, keepdim=True)
            p = at(i) * (1 - f) + at(i + 1) * f
            n = p.shape[0]
            u = lambda lo, hi: torch.rand(n, 1, 1, device="cuda", generator=self.t) * (hi - lo) + lo  # noqa: E731
            restless = lambda: torch.empty_like(p).exponential_(generator=self.t) * .5 + .5  # noqa: E731
            p = p * g ** 2 + floor * (1 - g ** 2) * restless()
            # The room goes on sounding for a while.
            t = torch.arange(80, device="cuda")[None, None].float()
            tail = torch.exp(-t * 13.8 / u(30, 100)) * 10 ** (u(-28, -12) / 10) * (torch.rand(n, 1, 1, device="cuda", generator=self.t) < .5)
            tail = tail / torch.exp(-t * 13.8 / 60).sum()
            tail[:, :, 0] = 1
            p = torch.nn.functional.conv1d(torch.nn.functional.pad(p.transpose(0, 1), (79, 0)), tail.flip(2), groups=n).transpose(0, 1)
            # Another microphone, and a noise that does not stop.
            w = torch.linspace(-1, 1, BANDS, device="cuda")[None, :, None]
            p = p * 10 ** ((u(-8, 8) * w + u(-7, 7) * torch.exp(-((w - u(-1, 1)) / u(.1, .5)) ** 2)) / 10)
            loud = p.mean((1, 2), keepdim=True)
            noise = 10 ** (u(-7, 7) * w / 10)
            p = p + loud * noise * 10 ** (u(-55, -14) / 10) * restless() * (torch.rand(n, 1, 1, device="cuda", generator=self.t) < .7)
            p = p * 10 ** (u(-15, 15) / 10)
        return p, rows, truth


def train(data, dev, out, minutes):
    import torch
    torch.manual_seed(0)
    A, B = Speech(data, 1), Speech(dev, 2)
    net = network().cuda()
    print("parameters", sum(q.numel() for q in net.parameters()), flush=True)
    slow = torch.optim.swa_utils.AveragedModel(net, multi_avg_fn=torch.optim.swa_utils.get_ema_multi_avg_fn(.998))
    opt = torch.optim.AdamW(net.parameters(), lr=2e-3, weight_decay=2e-2)
    exam = {"as they were said": [B.batch(net, 32, change=False) for _ in range(30)], "slowed and opened": [B.batch(net, 32) for _ in range(30)]}

    @torch.inference_mode()
    def check(m):
        m.eval()
        for name, batches in exam.items():
            z, y, gap, pace = [], [], [], []
            for p, r, t in batches:
                z.append(m.judge(p, r[:, 0].long(), r[:, 1], r[:, 2], r[:, 3].long(), r[:, 4].long()))
                y.append(t)
                gap.append(r[:, 5])
                pace.append(r[:, 6])
            z, y, gap, pace = (torch.cat(v).cpu().numpy() for v in (z, y, gap, pace))
            limit = np.quantile(z[y == 0], .98)
            print(f"    {name}: {len(y)} boundaries, {y.mean():.0%} open; with 2% false: " + ", ".join(f"{a}-{b} ms {np.mean(z[(y == 1) & (gap >= a) & (gap < b)] > limit):.0%}" for a, b in ((25, 50), (50, 90), (90, 150), (150, 999)) if ((y == 1) & (gap >= a) & (gap < b)).sum() > 20)
                  + f"; false when slow (1.5 or more) {np.mean(z[(y == 0) & (pace >= 1.5)] > limit) if ((y == 0) & (pace >= 1.5)).any() else 0:.1%}", flush=True)

    t0, step, total = time.time(), 0, 0.0
    while (done := (time.time() - t0) / (minutes * 60)) < 1:
        for g in opt.param_groups:
            g["lr"] = 2e-3 * min(1, (step + 1) / 300) * (.5 + .5 * np.cos(np.pi * done)) + 1e-6
        p, r, y = A.batch(net, 64)
        net.train()
        z = net.judge(p, r[:, 0].long(), r[:, 1], r[:, 2], r[:, 3].long(), r[:, 4].long())
        # Both answers weigh the same.
        w = torch.where(y > 0, .5 / y.mean().clamp(min=.02), .5 / (1 - y.mean()).clamp(min=.02))
        loss = (torch.nn.functional.binary_cross_entropy_with_logits(z, y * .96 + .02, reduction="none") * w).mean()
        opt.zero_grad()
        loss.backward()
        torch.nn.utils.clip_grad_norm_(net.parameters(), 2.0)
        opt.step()
        slow.update_parameters(net)
        total += loss.item() if step % 10 == 0 else 0
        step += 1
        if step % 1000 == 0:
            print(f"step {step} {(time.time() - t0) / 60:.0f} min, loss {total / 100:.3f}", flush=True)
            total = 0.0
            check(slow.module)
    print(f"final: step {step}", flush=True)
    check(slow.module)
    net = slow.module.cpu().float().eval()
    torch.save(net.state_dict(), out.replace(".onnx", ".pt"))
    two = lambda v: torch.tensor(v, dtype=torch.long)  # noqa: E731
    example = (torch.randn(1, 48000) * .05, two([40, 120, 300]), two([70, 160, 330]), two([3, 5, 9]), two([1, 2, 30]))
    torch.onnx.export(net, example, out, input_names=["sound", "a", "b", "first", "second"], output_names=["open"], dynamic_axes={"sound": {1: "samples"}, **{k: {0: "n"} for k in ("a", "b", "first", "second", "open")}}, opset_version=17, dynamo=False)
    import onnxruntime as ort
    s = ort.InferenceSession(out, providers=["CPUExecutionProvider"])
    other = (torch.randn(1, 70000) * .02, two([33, 200]), two([90, 261]), two([7, 8]), two([0, 11]))
    with torch.no_grad():
        d = np.abs(s.run(None, {k: v.numpy() for k, v in zip(("sound", "a", "b", "first", "second"), other)})[0] - net(*other).numpy()).max()
    print("exported", os.path.getsize(out) >> 10, "KB, largest difference", d, flush=True)


if __name__ == "__main__":
    v = sys.argv
    if v[1] == "prepare":
        prepare(*v[2:5], *(float(q) for q in v[5:6]))
    else:
        train(v[2], v[3], v[4], float(v[5]))
