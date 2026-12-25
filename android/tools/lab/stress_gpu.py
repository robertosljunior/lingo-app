"""Teaches a small network to hear which syllable of a word is the strong one. For a machine with a graphics card (Colab, T4).

usage: python stress_gpu.py natives <librispeech split> <its TextGrids> <out.npz> [hours]
       python stress_gpu.py voices <librispeech split, for its texts> <out.npz> <hours> <seed> <voice.onnx> [...]
       python stress_gpu.py learners <speechocean762> <out.npz> train|test
       python stress_gpu.py exam <net.onnx> <some.npz> ...
       python stress_gpu.py train <out.onnx> <minutes> --teach a.npz:share ... --check name=b.npz ...

Two things must not happen. The network may not learn where the strong syllable of each word belongs, for then it would
praise whatever a learner says: so half of what it hears are ready-made voices (Piper, trained on LibriTTS-R and VCTK, CC BY
4.0) that were told to put the force on another syllable, "HOtel", "comforTAble", with and without the full vowel that a
Brazilian would use there. And it may not mistake one voice's habits for force: the other half are people reading books
(LibriSpeech, CC BY 4.0), with the syllables marked by the Montreal Forced Aligner (Lugosch et al., CC BY 4.0).

In the app: sound of the whole sentence, the middle of every vowel (in steps of 5 ms) and the word it belongs to. Out comes
one number per vowel, to be compared inside a word. Whether it may say anything to a learner is decided elsewhere, by an exam
with people it never heard: readers, other voices, and words whose stress was judged by teachers (speechocean762, test half).
"""
from __future__ import annotations

import glob
import json
import os
import random
import re
import sys
import time

import numpy as np

SR, HOP, BANDS = 16000, 80, 64
REACH = 9  # steps of 5 ms on each side of the middle of a vowel
MOST = 6  # vowels of a word


def tier(text, name):
    t = text[text.index(f'"{name}"'):]
    end = t.find('class = "IntervalTier"', 10)
    t = t if end < 0 else t[:end]
    return [(w, float(a), float(b)) for a, b, w in re.findall(r'xmin = ([\d.]+)\s+xmax = ([\d.]+)\s+text = "([^"]*)"', t)]


def keep(out, where, words, vowels):
    np.savez(out, where=np.array(where), words=np.array(words), vowels=np.array(vowels, np.float32))
    w = np.array(words)
    print(out, len(where), "sentences", len(words), "words", f"{(w[:, 3] != w[:, 4]).mean():.1%} with the force elsewhere,", round(sum(n for _, n in where) / SR / 3600, 1), "hours", flush=True)


def natives(root, marks, out, hours=35.0):
    import soundfile as sf
    grids = {os.path.basename(f)[:-9]: f for f in glob.glob(os.path.join(marks, "**", "*.TextGrid"), recursive=True)}
    where, words, vowels, at, t0 = [], [], [], 0, time.time()
    files = sorted(glob.glob(os.path.join(root, "**", "*.flac"), recursive=True))
    # A part of everybody rather than everything of a few.
    random.Random(5).shuffle(files)
    sound = open(out.replace(".npz", ".i16"), "wb")
    for f in files:
        u = os.path.basename(f)[:-5]
        if u not in grids or at > float(hours) * 3600 * SR:
            continue
        text = open(grids[u], encoding="utf8").read()
        sounds = [(p, a, b) for p, a, b in tier(text, "phones") if p]
        here, k = [], 0
        for w, a, b in tier(text, "words"):
            while k < len(sounds) and sounds[k][1] < a - 1e-3:
                k += 1
            mine = []
            while k < len(sounds) and sounds[k][2] <= b + 1e-3:
                mine.append(sounds[k])
                k += 1
            v = [(p[-1], (c + d) * 100) for p, c, d in mine if p[-1].isdigit()]
            if w and 2 <= len(v) <= MOST and sum(p == "1" for p, _ in v) == 1:
                here.append(v)
        if not here:
            continue
        x, sr = sf.read(f, dtype="int16")
        assert sr == SR
        for v in here:
            strong = [p for p, _ in v].index("1")
            words.append((len(where), len(vowels), len(v), strong, strong))
            vowels += [m for _, m in v]
        where.append((at, len(x)))
        x.tofile(sound)
        at += len(x)
        if len(where) % 3000 == 0:
            print(len(where), "sentences", round(time.time() - t0), "s", flush=True)
    sound.close()
    keep(out, where, words, vowels)


NUCLEUS = re.compile("aɪ|aʊ|eɪ|oʊ|əʊ|ɔɪ|[iuɑɔɜoeaæɛɪʊʌəɐɒᵻɚ]ː?")
WEAK = "əɐᵻ"
FULL = {"american": ["ɑː", "ɛ", "æ", "ʌ", "oʊ", "ɪ", "eɪ", "iː"], "british": ["ɒ", "ɛ", "a", "ʌ", "əʊ", "ɪ", "eɪ", "iː"]}


def moved(word, r, accent):
    """One word as eSpeak writes it: how it is to be said, where its vowels begin and end in that, where the force is and belongs."""
    plain, belongs, spans = "", [], []
    for m in re.finditer("[ˈˌ]|" + NUCLEUS.pattern + "|.", word):
        t = m.group()
        if t == "ˈ":
            belongs.append(len(spans))
        elif t != "ˌ":
            if NUCLEUS.fullmatch(t):
                spans.append(t)
                plain += "\0"
            else:
                plain += t
    if len(belongs) != 1 or not 2 <= len(spans) <= MOST or belongs[0] >= len(spans):
        return word, 0, -1, -1
    home = belongs[0]
    if r.random() < .45:
        return build(plain, spans, home, word), len(spans), home, home
    to = r.choice([k for k in range(len(spans)) if k != home])
    if spans[to][0] in WEAK and r.random() < .75:
        spans[to] = r.choice(FULL[accent])
    if r.random() < .35:
        spans[home] = "ə"
    # Learners also keep the other vowels full.
    for k in range(len(spans)):
        if k != to and spans[k] in WEAK and r.random() < .2:
            spans[k] = r.choice(FULL[accent])
    return build(plain, spans, to), len(spans), to, home


def build(plain, spans, strong, original=None):
    if original is not None:
        return original
    out, k = "", 0
    for c in plain:
        if c == "\0":
            out += ("ˈ" if k == strong else "") + spans[k]
            k += 1
        else:
            out += c
    return out


def voices(root, out, hours, seed, files):
    """Voices that were told where to put the force, and tell themselves how long each sound became."""
    import onnx
    import onnxruntime as ort
    from phonemizer.backend import EspeakBackend
    from phonemizer.backend.espeak.wrapper import EspeakWrapper
    from phonemizer.separator import Separator
    from scipy.signal import resample_poly
    try:
        import espeakng_loader
        EspeakWrapper.set_library(espeakng_loader.get_library_path())
        EspeakWrapper.set_data_path(espeakng_loader.get_data_path())
    except ImportError:
        pass
    r = random.Random(int(seed))
    if "CUDAExecutionProvider" in ort.get_available_providers() and hasattr(ort, "preload_dlls"):
        ort.preload_dlls()
    speakers = []
    for f in files:
        m = onnx.load(f)
        # What the voice itself decides about lengths: the last rounding up before the sounds are laid out in time.
        ceil = [n.output[0] for n in m.graph.node if n.op_type == "Ceil"]
        assert len(ceil) == 1, ceil
        m.graph.output.append(onnx.helper.make_empty_tensor_value_info(ceil[0]))
        o = ort.SessionOptions()
        o.log_severity_level = 3
        s = ort.InferenceSession(m.SerializeToString(), o, providers=[p for p in ("CUDAExecutionProvider", "CPUExecutionProvider") if p in ort.get_available_providers()])
        c = json.load(open(f + ".json", encoding="utf8"))
        speakers.append((s, c, "british" if "GB" in os.path.basename(f) else "american"))
        print(os.path.basename(f), c.get("num_speakers"), "speakers", s.get_providers()[0], flush=True)
    say = {a: EspeakBackend(v, preserve_punctuation=True, with_stress=True) for a, v in (("american", "en-us"), ("british", "en-gb"))}
    texts = []
    for f in sorted(glob.glob(os.path.join(root, "**", "*.trans.txt"), recursive=True)):
        for line in open(f, encoding="utf8"):
            w = line.split()[1:]
            k = 0
            while k < len(w):
                n = r.randint(3, 13)
                if len(part := w[k:k + n]) >= 3:
                    texts.append(" ".join(part).lower())
                k += n
    r.shuffle(texts)
    where, words, vowels, at, t0, k = [], [], [], 0, time.time(), 0
    sound = open(out.replace(".npz", ".i16"), "wb")
    while at < float(hours) * 3600 * SR:
        s, c, accent = r.choice(speakers)
        some = texts[k:k + 64]
        k += 64
        if not some:
            r.shuffle(texts)
            k = 0
            continue
        table, rate = c["phoneme_id_map"], c["audio"]["sample_rate"]
        for text in say[accent].phonemize(some, separator=Separator(phone="", word=" ", syllable=""), strip=True):
            line, here = "", []
            for w in text.split():
                w, many, strong, home = moved(w, r, accent)
                if strong >= 0:
                    begin = len(line)
                    spans, chars = [], w.replace("ˈ", "\1").replace("ˌ", "\1")
                    spans = [(begin + m.start(), begin + m.end()) for m in NUCLEUS.finditer(chars)]
                    # Two vowels that came to stand side by side may read as one.
                    if len(spans) == many:
                        here.append((spans, strong, home))
                line += w + " "
            line = line.strip() + r.choice([".", ".", "?", ",", "!"])
            if not here or any(q not in table for q in line):
                continue
            ids = [table["^"][0], table["_"][0]]
            for q in line:
                ids += [table[q][0], table["_"][0]]
            ids.append(table["$"][0])
            many = c.get("num_speakers", 1)
            feed = {"input": np.array([ids], np.int64), "input_lengths": np.array([len(ids)], np.int64), "scales": np.array([r.choice([.333, .667]), r.uniform(.85, 1.6), r.choice([.333, .8])], np.float32)}
            if many > 1:
                feed["sid"] = np.array([r.randrange(many)], np.int64)
            got = s.run(None, feed)
            x, long = got[0].ravel(), got[-1].ravel()
            edge = np.concatenate([[0], np.cumsum(long)]) * 256 / rate
            x = resample_poly(x, 16000, rate) if rate != SR else x
            x = x / (np.sqrt((x ** 2).mean()) + 1e-6) * .06
            for spans, strong, home in here:
                words.append((len(where), len(vowels), len(spans), strong, home))
                # Character q is id 2 + 2 * q, and its share of the silence after it belongs to it.
                vowels += [(edge[2 + 2 * a] + edge[2 + 2 * b]) * 100 for a, b in spans]
            x = np.clip(np.round(x * 32767), -32768, 32767).astype(np.int16)
            where.append((at, len(x)))
            x.tofile(sound)
            at += len(x)
        if k % 1280 == 0:
            print(len(where), "sentences", round(at / SR / 3600, 2), "hours", round(time.time() - t0), "s", flush=True)
    sound.close()
    keep(out, where, words, vowels)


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

    class Strong(nn.Module):
        """Hears a whole sentence once, and gives each vowel a number: the largest of a word is its strong syllable."""

        def __init__(self, c=96):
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
            self.steps = nn.Sequential(*[Block(c, d) for d in (1, 2, 4, 8, 1)])
            self.look = nn.Conv1d(c, 1, 1)
            self.last = nn.Sequential(nn.Linear(6 * c, 128), nn.ReLU(), nn.Dropout(.25), nn.Linear(128, 1))

        def power(self, x):
            """Power in each band every 5 ms; the middle of step i is at 5 * i milliseconds."""
            s = torch.nn.functional.conv1d(torch.nn.functional.pad(x[:, None], (200, 200)), self.dft, stride=HOP)
            return torch.matmul(self.bank, s[:, :257] ** 2 + s[:, 257:] ** 2)

        def judge(self, p, one, middle, word):
            """[one]: which sentence of the batch each vowel belongs to; [word]: which word, counted through the batch."""
            m = torch.log(p + 1e-6)
            mean = m.mean((1, 2), keepdim=True)
            m = (m - mean) / torch.sqrt(((m - mean) ** 2).mean((1, 2), keepdim=True) + .05)
            h = self.steps(self.first(m))
            h, look = h[one], self.look(h)[one]
            t = torch.arange(h.shape[2], device=h.device)[None]
            out = ((t < middle[:, None] - REACH) | (t > middle[:, None] + REACH))[:, None]
            most = h.masked_fill(out, -1e4).amax(2)
            least = (-h).masked_fill(out, -1e4).amax(2)
            there = torch.softmax(look.masked_fill(out, -1e4), 2)
            f = torch.cat([most, least, (h * there).sum(2)], 1)
            # Force is force against the other syllables of the same word.
            same = (word[:, None] == word[None]).to(f.dtype)
            return self.last(torch.cat([f, f - same @ f / same.sum(1, keepdim=True)], 1))[:, 0]

        def forward(self, sound, middle, word):
            return self.judge(self.power(sound), torch.zeros_like(middle), middle, word)

    return Strong()


class Speech:
    def __init__(self, file, seed):
        import torch
        z = np.load(file)
        self.x = torch.from_numpy(np.fromfile(file.replace(".npz", ".i16"), np.int16)).cuda()
        self.where, self.words, self.vowels = z["where"], z["words"], z["vowels"]
        self.first = np.searchsorted(self.words[:, 0], np.arange(len(self.where) + 1))
        self.r = np.random.default_rng(seed)
        self.t = torch.Generator("cuda").manual_seed(seed)

    def batch(self, net, size, seconds=5.0, change=True):
        """Power pictures of pieces of sentences, the middles of their vowels, words, and which vowel is the strong one."""
        import torch
        r, long = self.r, int(seconds * 200)
        source = int(long * (1.25 if change else 1)) + 1
        pieces, maps, ones, middles, of, strong, home = [], [], [], [], [], [], []
        for k in range(size):
            u = int(r.integers(len(self.where)))
            at, n = self.where[u]
            begin = int(r.integers(max(1, n // HOP - source + 1)))
            i = torch.arange(source * HOP, device="cuda") + at + begin * HOP
            pieces.append(torch.where(i < at + n, self.x[i.clamp(max=len(self.x) - 1)], 0))
            slow = float(r.choice([1, r.uniform(.82, 1.2), r.uniform(1.2, 1.7)])) if change else 1.0
            maps.append(np.arange(long) / slow)
            for w in self.words[self.first[u]:self.first[u + 1]]:
                m = (self.vowels[w[1]:w[1] + w[2]] - begin) * slow
                if m.min() < 12 or m.max() > min(long, (n // HOP - begin) * slow) - 12:
                    continue
                if change:
                    # In the app the middles come from another network, in steps of 20 ms.
                    m = m + r.normal(0, 3.0, len(m))
                ones += [k] * len(m)
                middles += list(np.clip(np.round(m), 0, long - 1))
                of += [len(strong)] * len(m)
                strong.append(len(middles) - len(m) + int(w[3]))
                home.append(len(middles) - len(m) + int(w[4]))
        c = lambda a, t=torch.int64: torch.from_numpy(np.asarray(a)).to("cuda", t)  # noqa: E731
        with torch.no_grad():
            p = net.power(torch.stack(pieces).float() / 32768)[:, :, :source]
            m = c(np.stack(maps), torch.float32).clamp(max=source - 1.001)
            a = m.floor().long()
            f = (m - a)[:, None]
            a = a[:, None].expand(-1, BANDS, -1)
            p = p.gather(2, a) * (1 - f) + p.gather(2, a + 1) * f
            if change:
                g = lambda *s: torch.randn(s, device="cuda", generator=self.t)  # noqa: E731
                e = lambda *s: torch.rand(s, device="cuda", generator=self.t)  # noqa: E731
                # Another room, another microphone: a slope and a few bumps over the bands, and noise of any level.
                x = torch.linspace(-1, 1, BANDS, device="cuda")[None, :, None]
                bumps = torch.nn.functional.interpolate(g(size, 1, 8), BANDS, mode="linear").transpose(1, 2)
                p = p * torch.exp(.6 * g(size, 1, 1) * x + .35 * bumps)
                # A voice of another size: the bands move up or down by a few.
                shift = (e(size) * 9 - 3).round().long() * (e(size) < .5)
                q = (torch.arange(BANDS, device="cuda")[None] - shift[:, None]).clamp(0, BANDS - 1)
                p = p.gather(1, q[:, :, None].expand(-1, -1, p.shape[2]))
                level = p.mean((1, 2), keepdim=True)
                p = p + level * 10 ** (-(5 + 40 * e(size, 1, 1)) / 10) * torch.exp(.5 * g(size, 1, 1) * x) * -torch.log(e(*p.shape) + 1e-6)
        return p, c(ones), c(middles), c(of), c(strong), c(home)


def judge(net, file, batches=40):
    """How often the strong syllable is found, and what is said of words with it elsewhere, at several degrees of certainty."""
    import torch
    s = Speech(file, 3)
    right, sure, away = [], [], []
    with torch.no_grad():
        for _ in range(batches):
            p, one, middle, word, strong, home = s.batch(net, 48, change=False)
            z = net.judge(p, one, middle, word).float()
            n = int(word.max()) + 1
            most = torch.full((n,), -1e9, device="cuda").scatter_reduce(0, word, z, "amax")
            total = torch.zeros(n, device="cuda").scatter_add(0, word, torch.exp(z - most[word]))
            at_home = torch.exp(z[home] - most) / total
            right.append((z[strong] >= most).cpu())
            sure.append(at_home.cpu())
            away.append((strong != home).cpu())
    right, sure, away = (torch.cat(q).numpy() for q in (right, sure, away))
    text = f"found {right.mean():.1%} of {len(right)}"
    for t in (.3, .15, .05, .02):
        text += f" | under {t}: said elsewhere {(sure[~away] < t).mean():.2%} at home" + (f", {(sure[away] < t).mean():.1%} away" if away.any() else "")
    return text


def learners(root, out, half):
    """Words of learners whose stress was judged by teachers, five of them for each word. The training half may be taught, the
    test half, with other people in it, is only the exam.
    Where the vowels are is told by a phoneme recogniser, as in the app, and not by hand."""
    import soundfile as sf
    import torch
    from transformers import AutoModelForCTC

    sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
    import ctc_gop as G
    net = AutoModelForCTC.from_pretrained("mouthfool/wav2vec2-xls-r-300m-english-phoneme").cuda().half().eval()
    scores = json.load(open(os.path.join(root, "resource", "scores.json"), encoding="utf8"))
    spk = dict(l.split() for l in open(os.path.join(root, half, "utt2spk")))
    age = dict(l.split() for l in open(os.path.join(root, half, "spk2age")))
    where, words, vowels, right, young, who, at, lost = [], [], [], [], [], [], 0, 0
    sound = open(out.replace(".npz", ".i16"), "wb")
    for l in open(os.path.join(root, half, "wav.scp")):
        u, f = l.split()
        x, rate = sf.read(os.path.join(root, f), dtype="float32")
        assert rate == SR
        seq, mine = [], []
        for w in scores[u]["words"]:
            v = [(len(seq) + k, p[-1]) for k, p in enumerate(w["phones"]) if p[-1].isdigit()]
            seq += [G.PIDX[G.norm_phone(p)] for p in w["phones"]]
            if 2 <= len(v) <= MOST and sum(d == "1" for _, d in v) == 1:
                mine.append((v, w["stress"] >= 8))
        with torch.inference_mode():
            y = torch.from_numpy((x - x.mean()) / np.sqrt(x.var() + 1e-7)).cuda().half()[None]
            ph, bl = G.fold(torch.log_softmax(net(y).logits[0].float(), -1).cpu().numpy())
        spans = G.viterbi(ph, bl, seq) if len(bl) >= len(seq) else [(-1, -1)] * len(seq)
        here = False
        for v, ok in mine:
            if any(spans[k][0] < 0 for k, _ in v):
                lost += 1
                continue
            strong = [d for _, d in v].index("1")
            words.append((len(where), len(vowels), len(v), strong, strong))
            if half == "train" and not ok:
                # To learn from, a wrong word of two vowels has the force on the other one; of longer words nobody wrote down where.
                if len(v) > 2:
                    words.pop()
                    continue
                words[-1] = (len(where), len(vowels), 2, 1 - strong, strong)
            # Frames of 20 ms, in steps of 5 ms.
            vowels += [(spans[k][0] + spans[k][1] + 1) * 2 for k, _ in v]
            right.append(ok)
            young.append(int(age[spk[u]]) < 16)
            who.append(int(spk[u]))
            here = True
        if here:
            x = np.clip(np.round(x / (np.sqrt((x ** 2).mean()) + 1e-6) * .06 * 32767), -32768, 32767).astype(np.int16)
            x.tofile(sound)
            where.append((at, len(x)))
            at += len(x)
    sound.close()
    np.savez(out, where=np.array(where), words=np.array(words), vowels=np.array(vowels, np.float32), right=np.array(right), young=np.array(young), who=np.array(who))
    print(out, len(where), "sentences", len(words), "words,", int((~np.array(right)).sum()), "with the stress wrong for the teachers;", lost, "words whose vowels were not all found", flush=True)


def exam(model, files):
    """What the network says about words of people it never heard, one sentence at a time, as the app would ask it."""
    import onnxruntime as ort
    s = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    for f in files:
        z = np.load(f)
        x = np.memmap(f.replace(".npz", ".i16"), np.int16, "r")
        home, away, best = [], [], []
        first = np.searchsorted(z["words"][:, 0], np.arange(len(z["where"]) + 1))
        for u, (at, n) in enumerate(z["where"]):
            w = z["words"][first[u]:first[u + 1]]
            m = np.concatenate([z["vowels"][q[1]:q[1] + q[2]] for q in w]).round().astype(np.int64)
            of = np.concatenate([[k] * q[2] for k, q in enumerate(w)]).astype(np.int64)
            y = s.run(None, {"sound": x[at:at + n].astype(np.float32)[None] / 32768, "middle": m.clip(0, n // HOP - 1), "word": of})[0]
            for k, q in enumerate(w):
                v = y[of == k]
                p = np.exp(v - v.max())
                p /= p.sum()
                home.append(p[q[4]])
                best.append(int(p.argmax()) == q[3])
        home, best, w = np.array(home), np.array(best), z["words"]
        right = z["right"] if "right" in z else w[:, 3] == w[:, 4]
        groups = {"all": np.ones(len(home), bool), "two vowels": w[:, 2] == 2, "three and more": w[:, 2] > 2}
        if "young" in z:
            groups |= {"children": z["young"], "adults": ~z["young"]}
        print(f"{os.path.basename(f)}: the strong syllable of the dictionary is the strongest in {(home > .5).mean():.1%}" + ("" if "right" in z else f"; the one that was asked for in {best.mean():.1%}"))
        for name, g in groups.items():
            a, b = home[g & right], home[g & ~right]
            if len(b) < 10:
                print(f"   {name:15s} {len(a):6d} right: said elsewhere " + ", ".join(f"under {t} {(a < t).mean():.2%}" for t in (.3, .15, .05, .02)))
                continue
            auc = (b[:, None] < a[None]).mean() + .5 * (b[:, None] == a[None]).mean()
            print(f"   {name:15s} {len(a):6d} right, {len(b):5d} wrong: told apart {auc:.3f}; " + ", ".join(f"under {t} {(a < t).mean():.2%} and {(b < t).mean():.1%}" for t in (.3, .15, .05, .02)))


def train(out, minutes, teach, check):
    import torch
    torch.manual_seed(1)
    net = network().cuda()
    data = [(Speech(f, k + 1), float(w)) for k, (f, w) in enumerate(q.rsplit(":", 1) for q in teach)]
    share = np.array([w for _, w in data]) / sum(w for _, w in data)
    print(sum(p.numel() for p in net.parameters()), "weights; shares", share, flush=True)
    opt = torch.optim.AdamW(net.parameters(), 2e-3, weight_decay=.02)
    scaler = torch.amp.GradScaler("cuda")
    end, t0, step, told, mean = minutes * 60, time.time(), 0, 0, 1.0
    r = np.random.default_rng(0)
    slow = {k: v.detach().clone() for k, v in net.state_dict().items()}
    while (gone := time.time() - t0) < end:
        for g in opt.param_groups:
            g["lr"] = 2e-3 * min(1, step / 300) * (.5 + .5 * np.cos(np.pi * gone / end)) + 1e-5
        net.train()
        p, one, middle, word, strong, _ = data[r.choice(len(data), p=share)][0].batch(net, 48)
        if len(strong) == 0:
            continue
        with torch.autocast("cuda"):
            z = net.judge(p, one, middle, word)
        z = z.float()
        n = len(strong)
        most = torch.full((n,), -1e9, device="cuda").scatter_reduce(0, word, z, "amax").detach()
        total = most + torch.log(torch.zeros(n, device="cuda").scatter_add(0, word, torch.exp(z - most[word])))
        # A little doubt is kept: a dictionary is not always what a reader said.
        loss = .96 * (total - z[strong]).mean() + .04 * (total[word] - z).mean()
        opt.zero_grad()
        scaler.scale(loss).backward()
        scaler.unscale_(opt)
        torch.nn.utils.clip_grad_norm_(net.parameters(), 2.0)
        scaler.step(opt)
        scaler.update()
        step += 1
        # A number that is too large for half precision is left out by the scaler; the mean may not remember it.
        if np.isfinite(now := loss.item()):
            mean += (now - mean) * .01
        with torch.no_grad():
            for k, v in net.state_dict().items():
                slow[k].copy_(slow[k] + (v - slow[k]) * .002 if v.dtype.is_floating_point and step > 500 else v)
        if gone > told:
            told += 300
            kept = {k: v.clone() for k, v in net.state_dict().items()}
            net.load_state_dict(slow)
            net.eval()
            print(f"{gone / 60:.0f} min, step {step}, loss {mean:.3f}", flush=True)
            for q in check:
                name, f = q.split("=")
                print("   ", name, judge(net, f), flush=True)
            torch.save(net.state_dict(), out.replace(".onnx", ".pt"))
            net.load_state_dict(kept)
    net.load_state_dict(slow)
    net.eval()
    for q in check:
        name, f = q.split("=")
        print("END", name, judge(net, f, 150), flush=True)
    torch.save(net.state_dict(), out.replace(".onnx", ".pt"))
    net = net.cpu()
    x, m, w = torch.randn(1, 48000) * .05, torch.tensor([100, 140, 300, 330, 360]), torch.tensor([0, 0, 1, 1, 1])
    torch.onnx.export(net, (x, m, w), out, input_names=["sound", "middle", "word"], output_names=["force"], dynamic_axes={"sound": {1: "samples"}, "middle": {0: "vowels"}, "word": {0: "vowels"}, "force": {0: "vowels"}}, opset_version=17, dynamo=False)
    import onnxruntime as ort
    s = ort.InferenceSession(out, providers=["CPUExecutionProvider"])
    x2, m2, w2 = torch.randn(1, 33333) * .05, torch.tensor([50, 90]), torch.tensor([0, 0])
    print("exported", os.path.getsize(out) >> 10, "KB, largest difference", float(np.abs(s.run(None, {"sound": x2.numpy(), "middle": m2.numpy(), "word": w2.numpy()})[0] - net(x2, m2, w2).detach().numpy()).max()), flush=True)


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "natives":
        natives(*a[1:5])
    elif a[0] == "learners":
        learners(*a[1:4])
    elif a[0] == "exam":
        exam(a[1], a[2:])
    elif a[0] == "voices":
        voices(a[1], a[2], a[3], a[4], a[5:])
    else:
        t, c = a.index("--teach"), a.index("--check")
        train(a[1], float(a[2]), a[t + 1:c], a[c + 1:])
