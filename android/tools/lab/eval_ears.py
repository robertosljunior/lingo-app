"""Does the recogniser hear as well without sherpa-onnx in front of it?

usage: python eval_ears.py hear <front end> <model dir> <speechocean762 dir> <out.json> <shard> <shards>
       python eval_ears.py compare <*.json ...>

The app runs the network itself, to read its weights straight from the file (see slim.py). What goes
into it, the picture of the sound, can be drawn in more than one way: like sherpa-onnx or like NeMo,
which trained it. Every front end hears the same learners, adults and children, and the words are counted.
"""
from __future__ import annotations

import json
import os
import re
import sys
import time

import numpy as np

THREADS = os.cpu_count() or 4


def norm(s):
    return re.sub(r"[^a-z' ]+", " ", s.lower().replace("’", "'")).split()


def edit(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1]


def slaney(bins=128, size=512, rate=16000, top=8000.0):
    """The mel filters of librosa: triangles of equal area."""
    k = np.log(6.4) / 27
    mel = lambda f: 15 + np.log(f / 1000) / k if f >= 1000 else f * 3 / 200  # noqa: E731
    m = np.linspace(0, mel(top), bins + 2)
    e = np.where(m >= 15, 1000 * np.exp(k * (m - 15)), 200 / 3 * m)
    f = np.arange(size // 2 + 1) * rate / size
    w = np.minimum((f[None] - e[:-2, None]) / (e[1:-1] - e[:-2])[:, None], (e[2:, None] - f[None]) / (e[2:] - e[1:-1])[:, None])
    return np.maximum(0, w) * (2 / (e[2:] - e[:-2]))[:, None]


FILTERS = slaney()
WINDOW = np.zeros(512)
WINDOW[56:456] = .5 - .5 * np.cos(2 * np.pi * np.arange(400) / 399)


def nemo(x, pad="constant"):
    """AudioToMelSpectrogramPreprocessor of NeMo, with the settings of parakeet-tdt-0.6b-v2."""
    y = np.concatenate([x[:1], x[1:] - .97 * x[:-1]]).astype(np.float64)
    y = np.pad(y, 256, mode=pad)
    s = np.abs(np.fft.rfft(np.stack([y[i * 160:i * 160 + 512] for i in range(len(x) // 160)]) * WINDOW)) ** 2
    m = np.log(s @ FILTERS.T + 2 ** -24)
    return (m - m.mean(0)) / (m.std(0, ddof=1) + 1e-5)


def kaldi(window, high):
    import kaldi_native_fbank as knf

    def f(x):
        o = knf.FbankOptions()
        g = o.frame_opts
        g.dither, g.snip_edges, g.samp_freq, g.remove_dc_offset, g.window_type = 0, False, 16000, False, window
        o.mel_opts.num_bins, o.mel_opts.low_freq, o.mel_opts.high_freq, o.mel_opts.is_librosa = 128, 0, high, True
        b = knf.OnlineFbank(o)
        b.accept_waveform(16000, x.tolist())
        b.input_finished()
        m = np.stack([b.get_frame(i) for i in range(b.num_frames_ready)])
        return (m - m.mean(0)) / (m.std(0) + 1e-5)
    return f


def front(kind):
    if kind.startswith("nemo"):
        return lambda x: nemo(x, "reflect" if kind.endswith("reflect") else "constant")
    _, window, high = kind.split("-")
    return kaldi(window, float(high) - 8000)


class Ears:
    """What the app does in Ears.kt and Transducer.kt."""

    def __init__(self, d, front):
        import onnxruntime as ort

        def session(name, threads):
            o = ort.SessionOptions()
            o.intra_op_num_threads, o.inter_op_num_threads, o.log_severity_level = threads, 1, 3
            o.add_session_config_entry("session.disable_prepacking", "1")
            return ort.InferenceSession(os.path.join(d, name), o, providers=["CPUExecutionProvider"])
        self.enc, self.dec, self.joi, self.front = session("encoder.slim.onnx", THREADS), session("decoder.int8.onnx", 1), session("joiner.int8.onnx", 1), front
        self.tokens = [l.rsplit(" ", 1)[0] for l in open(os.path.join(d, "tokens.txt"), encoding="utf8").read().splitlines()]
        self.names = [i.name for i in self.dec.get_inputs()]

    def __call__(self, x):
        m = self.front(x)
        out, _ = self.enc.run(None, {"audio_signal": m.T[None].astype(np.float32), "length": np.array([len(m)], np.int64)})
        blank = len(self.tokens) - 1

        def step(y, a, b):
            r = self.dec.run(None, dict(zip(self.names, (np.array([[y]], np.int32), np.array([1], np.int32), a, b))))
            return r[0], r[2], r[3]
        g, a, b = step(blank, *[np.zeros((2, 1, 640), np.float32) for _ in range(2)])
        t, here, ids = 0, 0, []
        while t < out.shape[2]:
            l = self.joi.run(None, {"encoder_outputs": out[:, :, t:t + 1], "decoder_outputs": g})[0].ravel()
            y, skip = int(l[:blank + 1].argmax()), int(l[blank + 1:].argmax())
            if y != blank:
                ids.append(y)
                g, a, b = step(y, a, b)
            here = here + 1 if skip == 0 else 0
            if (y == blank and skip == 0) or here >= 10:
                skip, here = max(1, skip), 0
            t += skip
        return "".join(self.tokens[i] for i in ids).replace("▁", " ").strip()


def hear(kind, model, root, out, shard, shards):
    import soundfile as sf
    if kind == "sherpa":
        import sherpa_onnx as so
        j = lambda n: os.path.join(model, n)  # noqa: E731
        r = so.OfflineRecognizer.from_transducer(encoder=j("encoder.int8.onnx"), decoder=j("decoder.int8.onnx"), joiner=j("joiner.int8.onnx"), tokens=j("tokens.txt"), num_threads=THREADS, model_type="nemo_transducer")

        def ears(x):
            s = r.create_stream()
            s.accept_waveform(16000, x)
            r.decode_stream(s)
            return s.result.text.strip()
    else:
        ears = Ears(model, front(kind))
    text = {l.split(maxsplit=1)[0]: l.split(maxsplit=1)[1].strip() for l in open(os.path.join(root, "test", "text"))}
    u2s = dict(l.split() for l in open(os.path.join(root, "test", "utt2spk")))
    age = {k: float(v) for k, v in (l.split() for l in open(os.path.join(root, "test", "spk2age")))}
    rows, secs, audio = [], 0.0, 0.0
    for i, l in enumerate(open(os.path.join(root, "test", "wav.scp"))):
        if i % shards != shard:
            continue
        u, p = l.split()
        x, sr = sf.read(os.path.join(root, *p.split("/")), dtype="float32")
        assert sr == 16000
        t = time.time()
        h = ears(x)
        secs += time.time() - t
        audio += len(x) / sr
        rows.append([u, age[u2s[u]] <= 15, text[u], h])
    json.dump({"front": kind, "rows": rows, "seconds": secs, "audio": audio}, open(out, "w", encoding="utf8"), ensure_ascii=False)
    print(kind, len(rows), "sentences, real time factor", round(secs / audio, 3))


def compare(files):
    all_, time_ = {}, {}
    for f in files:
        d = json.load(open(f, encoding="utf8"))
        all_.setdefault(d["front"], {}).update({r[0]: r for r in d["rows"]})
        a, b = time_.get(d["front"], (0, 0))
        time_[d["front"]] = (a + d["seconds"], b + d["audio"])
    base = all_["sherpa"]
    rng = np.random.default_rng(1)
    keys = sorted(base)
    n = np.array([len(norm(base[k][2])) for k in keys])
    kid = np.array([base[k][1] for k in keys])
    wrong = {f: np.array([edit(norm(r[k][2]), norm(r[k][3])) for k in keys]) for f, r in all_.items()}
    print(f"{len(keys)} sentences, {n.sum()} words")
    for f, w in sorted(wrong.items(), key=lambda x: x[1].sum()):
        d = w - wrong["sherpa"]
        boot = [d[i].sum() / n[i].sum() * 100 for i in (rng.integers(len(keys), size=len(keys)) for _ in range(2000))]
        print(f"{f:18s} adults {100 * w[~kid].sum() / n[~kid].sum():5.2f}%  children {100 * w[kid].sum() / n[kid].sum():5.2f}%  all {100 * w.sum() / n.sum():5.2f}%  against sherpa {np.percentile(boot, 2.5):+.2f} to {np.percentile(boot, 97.5):+.2f}  "
              f"same text {100 * np.mean([all_[f][k][3] == base[k][3] for k in keys]):.0f}%  nothing heard {sum(not all_[f][k][3] for k in keys)}  real time {time_[f][0] / time_[f][1]:.3f}")


if __name__ == "__main__":
    if sys.argv[1] == "hear":
        hear(sys.argv[2], sys.argv[3], sys.argv[4], sys.argv[5], int(sys.argv[6]), int(sys.argv[7]))
    else:
        compare(sys.argv[2:])
