"""Auditions every ready-made voice: accent, naturalness, intelligibility and speed.

usage: python eval_voices.py <engine: recordings|pocket|piper> <models dir> <voice refs dir> <out.json> <shard> <shards>

Nobody records or trains anything: "pocket" speaks with the voice of a public VCTK clip
(CC BY 4.0, distributed by Kyutai as a ready-made voice) and "piper" is a multi-speaker model.
Real recordings are scored as well, to know how far the accent classifier can be trusted.
"""
from __future__ import annotations

import csv
import glob
import json
import os
import re
import sys
import time
import warnings

import numpy as np
import sherpa_onnx as so
import soundfile as sf
import torch
from scipy.signal import resample_poly

warnings.filterwarnings("ignore")
TEXT = [
    "Could you tell me about the last project you worked on, and what you learned from it?",
    "I started work at nine o'clock this morning, and the park near the water was already full of people.",
    "Well, my brother and I can't dance, but we had a really good laugh at the party last night.",
    "No, I don't know the way home from here. Let's ask the girl over there by the bus stop.",
]


def norm(s):
    return re.sub(r"\s+", " ", re.sub(r"[^a-z' ]+", " ", s.lower())).strip().split()


def edit(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1]


def main():
    engine, models, refs, out, shard, shards = *sys.argv[1:5], int(sys.argv[5]), int(sys.argv[6])
    info = list(csv.DictReader(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "data", "vctk_speakers.csv"))))
    info = [r for r in info if os.path.exists(os.path.join(refs, f"{r['id']}_023_enhanced.wav"))][shard::shards]
    from speechbrain.inference.classifiers import EncoderClassifier
    acc = EncoderClassifier.from_hparams("Jzuluaga/accent-id-commonaccent_ecapa", savedir="accent_ecapa")
    labels = [acc.hparams.label_encoder.ind2lab[i] for i in range(len(acc.hparams.label_encoder.ind2lab))]
    mos = torch.hub.load("tarepan/SpeechMOS:v1.2.0", "utmos22_strong", trust_repo=True)
    pk = glob.glob(os.path.join(models, "*parakeet*"))[0]
    g = lambda p: glob.glob(os.path.join(pk, p))[0]  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"),
                                               num_threads=4, model_type="nemo_transducer")
    if engine == "pocket":
        d = glob.glob(os.path.join(models, "*pocket*"))[0]
        j = lambda n: os.path.join(d, n)  # noqa: E731
        tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(pocket=so.OfflineTtsPocketModelConfig(
            lm_flow=j("lm_flow.int8.onnx"), lm_main=j("lm_main.int8.onnx"), encoder=j("encoder.onnx"), decoder=j("decoder.int8.onnx"),
            text_conditioner=j("text_conditioner.onnx"), vocab_json=j("vocab.json"), token_scores_json=j("token_scores.json")), num_threads=4)))
    elif engine == "piper":
        d = glob.glob(os.path.join(models, "*vctk-medium*"))[0]
        m = glob.glob(os.path.join(d, "*.onnx"))[0]
        sid = json.load(open(m + ".json", encoding="utf8"))["speaker_id_map"]
        tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(vits=so.OfflineTtsVitsModelConfig(
            model=m, tokens=os.path.join(d, "tokens.txt"), lexicon=os.path.join(models, "lexicon-en-us.txt")), num_threads=4)))
    res = []
    for r in info:
        ref, sr = sf.read(os.path.join(refs, f"{r['id']}_023_enhanced.wav"), dtype="float32")
        clips, secs, dur, bad, tot = [], 0.0, 0.0, 0, 0
        if engine == "recordings":
            clips = [(ref, sr, None)]
        else:
            for t in TEXT:
                t0 = time.time()
                if engine == "pocket":
                    c = so.GenerationConfig()
                    c.reference_audio, c.reference_sample_rate = ref, sr
                    o = tts.generate(t, c)
                else:
                    if r["id"] not in sid:
                        continue
                    o = tts.generate(t, sid=sid[r["id"]])
                secs += time.time() - t0
                clips.append((np.asarray(o.samples, np.float32), o.sample_rate, t))
        if not clips:
            continue
        post, ms = [], []
        for x, s, t in clips:
            y = resample_poly(x, 16000 // np.gcd(16000, s), s // np.gcd(16000, s)).astype(np.float32)
            dur += len(x) / s
            with torch.no_grad():
                post.append(torch.softmax(acc.classify_batch(torch.from_numpy(y)[None])[0] * 30, -1)[0].numpy())
                ms.append(float(mos(torch.from_numpy(y)[None], 16000)[0]))
            if t:
                st = asr.create_stream()
                st.accept_waveform(16000, y)
                asr.decode_stream(st)
                bad += edit(norm(t), norm(st.result.text))
                tot += len(norm(t))
        p = np.mean(post, 0)
        top = np.argsort(-p)[:3]
        res.append({**r, "engine": engine, "mos": round(float(np.mean(ms)), 3), "wer": round(bad / tot, 4) if tot else None,
                    "rtf": round(secs / dur, 3) if secs else None, "accent": {labels[i]: round(float(p[i]), 3) for i in top},
                    "accentPosterior": {labels[i]: round(float(v), 4) for i, v in enumerate(p)}})
        print(json.dumps({k: v for k, v in res[-1].items() if k != "accentPosterior"}), flush=True)
    json.dump(res, open(out, "w"), indent=1)


if __name__ == "__main__":
    main()
