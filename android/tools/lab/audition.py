"""Auditions a thousand ready-made voices to cast more people, children and grandparents included.

usage: python audition.py <british|american|irish> <piper dir> <british lexicon> <lexicon.bin> <parakeet dir> <out.json> <shard> <shards>
       python audition.py short <out.json> <json files...>

Nobody records or trains anything: both models come with their voices (VCTK, 109 speakers; LibriTTS-R,
904 speakers; both CC BY 4.0). Every voice says the same sentences and is measured by models that only
work here and never ship:
  natural   UTMOS, a predictor of what listeners would say, 1..5
  clear     share of words a recogniser gets wrong
  accent    probability of England or of the United States, by a classifier
  age, kid  how old the voice sounds, and whether it sounds like a child
  who       a fingerprint, so that two people of the app never sound alike
A child is a young voice spoken slower and played faster by the same amount: pitch and resonance go up
together, as in a shorter throat, and the speed stays the same.
"""
from __future__ import annotations

import glob
import json
import os
import re
import sys
import time
import warnings

import numpy as np
from scipy.signal import resample_poly

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import habits as H  # noqa: E402
import prosody  # noqa: E402

warnings.filterwarnings("ignore")
TEXT = [
    "Hi! Did you finish your homework, or do you want to play a game first?",
    "Well, my brother and I can't dance, but we had a really good laugh at the party last night.",
    "I started at nine o'clock this morning, and the park near the water was already full of people.",
]
HIGHER = (1.08, 1.14, 1.2, 1.27)
LOWER = (.93, .87)


def norm(s):
    return re.sub(r"\s+", " ", re.sub(r"[^a-z' ]+", " ", s.lower())).strip().split()


def edit(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1]


def age_model():
    """audeering/wav2vec2-large-robust-6-ft-age-gender, as its card describes it (CC BY-NC-SA 4.0, only used to choose)."""
    import torch
    from transformers import Wav2Vec2Processor
    from transformers.models.wav2vec2.modeling_wav2vec2 import Wav2Vec2Model, Wav2Vec2PreTrainedModel

    class Head(torch.nn.Module):
        def __init__(self, c, n):
            super().__init__()
            self.dense, self.dropout, self.out_proj = torch.nn.Linear(c.hidden_size, c.hidden_size), torch.nn.Dropout(c.final_dropout), torch.nn.Linear(c.hidden_size, n)

        def forward(self, x):
            return self.out_proj(self.dropout(torch.tanh(self.dense(self.dropout(x)))))

    class AgeGender(Wav2Vec2PreTrainedModel):
        _tied_weights_keys = {}

        def __init__(self, c):
            super().__init__(c)
            self.wav2vec2, self.age, self.gender = Wav2Vec2Model(c), Head(c, 1), Head(c, 3)
            self.post_init()

        def forward(self, x):
            h = self.wav2vec2(x)[0].mean(1)
            return self.age(h), torch.softmax(self.gender(h), 1)

    name = "audeering/wav2vec2-large-robust-6-ft-age-gender"
    p, m = Wav2Vec2Processor.from_pretrained(name), AgeGender.from_pretrained(name).eval()

    def run(x):
        with torch.no_grad():
            a, g = m(torch.from_numpy(np.asarray(p(x, sampling_rate=16000)["input_values"][0], np.float32))[None])
        return float(a[0, 0]) * 100, g[0].tolist()  # years; female, male, child
    return run


def audition(kind, folder, british, lexpath, parakeet, out, shard, shards):
    import sherpa_onnx as so
    import torch
    from speechbrain.inference.classifiers import EncoderClassifier

    words = sorted({w for t in TEXT for w in norm(t)})
    if kind != "american":
        say = {l.split(" || ")[0]: l.split(" || ")[1] for l in open(british, encoding="utf8").read().splitlines()}
    else:
        full = H.spelled(lexpath)
        say = {w: " ".join("".join(H.say_american(full[w][0], w in H.SMALL))) for w in words}
    lex = os.path.join(folder, f"audition-{shard}.txt")
    open(lex, "w", encoding="utf8").write("\n".join(f"{w} || {say[w]}" for w in words) + "\n")
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, vits=so.OfflineTtsVitsModelConfig(
        model=glob.glob(os.path.join(folder, "*.onnx"))[0], tokens=os.path.join(folder, "tokens.txt"), lexicon=lex, noise_scale=.6, noise_scale_w=.75))))
    g = lambda p: glob.glob(os.path.join(parakeet, p))[0]  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"), num_threads=os.cpu_count() or 2, model_type="nemo_transducer")
    accent = EncoderClassifier.from_hparams("Jzuluaga/accent-id-commonaccent_ecapa", savedir="accent")
    labels = [accent.hparams.label_encoder.ind2lab[i] for i in range(len(accent.hparams.label_encoder.ind2lab))]
    who = EncoderClassifier.from_hparams("speechbrain/spkrec-ecapa-voxceleb", savedir="who")
    mos = torch.hub.load("tarepan/SpeechMOS:v1.2.0", "utmos22_strong", trust_repo=True, skip_validation=True)
    age = age_model()

    def judge(sid, pitch):
        r = {"sid": sid, "pitch": pitch}
        post, m, a, kid, female, f0, prints, wrong, total, spent, length = [], [], [], [], [], [], [], 0, 0, 0.0, 0.0
        for t in TEXT:
            t0 = time.time()
            o = tts.generate(t, sid=sid, speed=1 / pitch)
            spent += time.time() - t0
            x = np.asarray(o.samples, np.float64)
            y = resample_poly(x, 160, round(o.sample_rate * pitch / 100)).astype(np.float32)
            y = y / max(1e-3, np.abs(y).max()) * .8
            length += len(y) / 16000
            with torch.no_grad():
                z = torch.from_numpy(y)[None]
                m.append(float(mos(z, 16000)))
                post.append(torch.softmax(accent.classify_batch(z)[0] * 30, -1)[0].numpy())
                prints.append(who.encode_batch(z)[0, 0].numpy())
            years, p = age(y)
            a.append(years)
            female.append(p[0])
            kid.append(p[2])
            s = asr.create_stream()
            s.accept_waveform(16000, y)
            asr.decode_stream(s)
            wrong += edit(norm(t), norm(s.result.text))
            total += len(norm(t))
            h = prosody.track(y)[0]
            f0.append(float(np.median(h[h > 0])) if (h > 0).any() else 0.0)
        pr = dict(zip(labels, np.mean(post, 0)))
        r.update(natural=round(float(np.mean(m)), 3), wer=round(wrong / total, 3), england=round(float(pr["england"]), 3), us=round(float(pr["us"] + pr["canada"]), 3), heard=max(pr, key=pr.get), ireland=round(float(pr.get("ireland", 0)), 3), age=round(float(np.mean(a)), 1), female=round(float(np.mean(female)), 3),
                 kid=round(float(np.mean(kid)), 3), f0=round(float(np.mean(f0)), 1), rtf=round(spent / length, 3), who=[round(float(v), 3) for v in np.mean(prints, 0) / (np.linalg.norm(np.mean(prints, 0)) + 1e-9)])
        return r

    rows, t0 = [], time.time()
    for n, sid in enumerate(range(shard, tts.num_speakers, shards)):
        r = judge(sid, 1.0)
        rows.append(r)
        if r["natural"] >= 3.75 and r["wer"] <= .08:
            if r["female"] > .5 and r["age"] < 40 or r["kid"] > .2:
                rows += [judge(sid, p) for p in HIGHER]
            if r["f0"] < 190 and r["age"] > 32:
                rows += [judge(sid, p) for p in LOWER]
        if n % 10 == 0:
            print(n, "voices", f"{time.time() - t0:.0f} s", {k: v for k, v in r.items() if k != "who"}, flush=True)
            json.dump({"kind": kind, "voice": os.path.basename(folder.rstrip("/")), "rows": rows}, open(out, "w"))
    json.dump({"kind": kind, "voice": os.path.basename(folder.rstrip("/")), "rows": rows}, open(out, "w"))


def short(out, files):
    """The best of each kind, for a person to choose from."""
    rows = []
    for f in files:
        d = json.load(open(f))
        rows += [dict(r, kind=d["kind"], voice=d.get("voice", "")) for r in d["rows"]]
    json.dump(rows, open(out, "w"))
    own = lambda r: r["us"] if r["kind"] == "american" else max(r["england"], r.get("ireland", 0))  # noqa: E731
    ok = [r for r in rows if r["wer"] <= .07 and own(r) >= .5]
    print(len(rows), "auditions,", len(ok), "clear and with the right accent")
    groups = {
        "children": lambda r: r["pitch"] > 1 and r["kid"] >= .5,
        "women, young": lambda r: r["pitch"] == 1 and r["female"] > .6 and r["age"] < 33,
        "women, middle": lambda r: r["pitch"] == 1 and r["female"] > .6 and 33 <= r["age"] < 50,
        "women, older": lambda r: r["female"] > .5 and r["age"] >= 50,
        "men": lambda r: r["pitch"] == 1 and r["female"] < .3 and r["kid"] < .3,
    }
    for kind in sorted({r["kind"] for r in rows}):
        for name, fits in groups.items():
            best = sorted((r for r in ok if r["kind"] == kind and fits(r)), key=lambda r: -r["natural"])[:16]
            print("==", kind, name, sum(1 for r in ok if r["kind"] == kind and fits(r)))
            for r in best:
                print("   ", r.get("voice", ""), r.get("heard", ""), {k: r[k] for k in ("sid", "pitch", "natural", "wer", "age", "kid", "female", "f0")}, "own accent", round(own(r), 2))


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "short":
        short(a[1], a[2:])
    else:
        audition(*a[:6], int(a[6]), int(a[7]))
