"""Freezes a few clips with every intermediate number, so the Kotlin port can be checked exactly.

usage: python make_fixtures.py <model.onnx> <pocket dir> <voice refs dir> <lexicon.bin> <calibration.json> <out dir>

The clips are synthetic speech (no person is recorded) and include deliberate mistakes typical of
Brazilian speakers. They test the arithmetic, not the quality of the judgement: that is what
calibrate.py measures on real people.
"""
from __future__ import annotations

import gzip
import json
import os
import sys

import numpy as np
import onnxruntime as ort
import sherpa_onnx as so
from scipy.io import wavfile
from scipy.signal import resample_poly

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import calibrate as C  # noqa: E402
import ctc_gop as G  # noqa: E402
import prosody  # noqa: E402
from so762_features import phone_rows  # noqa: E402

SOUNDS = G.PHONES + ["AO", "ZH"]
CLIPS = [
    ("think_good", "p299", "I think there are three things on the table.", "I think there are three things on the table."),
    ("think_bad", "p299", "I sink zere are sree sings on the table.", "I think there are three things on the table."),
    ("school_good", "p345", "The school is next to a big park.", "The school is next to a big park."),
    ("school_bad", "p345", "The eschool is next to a bigy parky.", "The school is next to a big park."),
    ("question", "p231", "Are you coming home tonight?", "Are you coming home tonight?"),
    ("other_text", "p231", "Are you coming home tonight?", "My brother bought a yellow bicycle yesterday."),
]


def net(w, x):
    h = np.asarray(w["b1"]) + np.asarray(w["w1"]).reshape(w["hidden"], w["inputs"]) @ ((x - np.asarray(w["mean"])) * np.asarray(w["scale"]))
    return float(np.maximum(h, 0) @ np.asarray(w["w2"]) + w["b2"])


def main():
    model, pocket, refs, lexpath, calpath, out = sys.argv[1:7]
    os.makedirs(out, exist_ok=True)
    cal = json.load(open(calpath))
    lex = {l.split("\t")[0]: l.split("\t")[2].split("|")[0] for l in gzip.open(lexpath).read().decode().splitlines()}
    j = lambda n: os.path.join(pocket, n)  # noqa: E731
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(pocket=so.OfflineTtsPocketModelConfig(
        lm_flow=j("lm_flow.int8.onnx"), lm_main=j("lm_main.int8.onnx"), encoder=j("encoder.onnx"), decoder=j("decoder.int8.onnx"),
        text_conditioner=j("text_conditioner.onnx"), vocab_json=j("vocab.json"), token_scores_json=j("token_scores.json")), num_threads=4)))
    s = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    import soundfile as sf
    index = []
    for name, voice, spoken, expected in CLIPS:
        ref, sr = sf.read(os.path.join(refs, voice + "_023_enhanced.wav"), dtype="float32")
        g = so.GenerationConfig()
        g.reference_audio, g.reference_sample_rate = ref, sr
        o = tts.generate(spoken, g)
        x = resample_poly(np.asarray(o.samples, np.float64), 2, 3)
        pcm = np.clip(np.round(x * 32767), -32768, 32767).astype(np.int16)
        wavfile.write(os.path.join(out, name + ".wav"), 16000, pcm)
        a = pcm.astype(np.float32) / 32768
        lp = s.run(None, {"audio": ((a - a.mean()) / np.sqrt(a.var() + 1e-7)).astype(np.float32)[None]})[0][0].astype(np.float16)
        lp.tofile(os.path.join(out, name + ".logp"))
        seq, widx, words = [], [], []
        for wi, w in enumerate("".join(c for c in expected.lower() if c.isalpha() or c in " '").split()):
            n = 0
            for c in lex[w]:
                if not c.isdigit():
                    seq.append(G.PIDX[G.norm_phone(SOUNDS[ord(c) - 64])])
                    widx.append(wi)
                    n += 1
            words.append([w, n])
        ph, bl = G.fold(lp)
        r = G.score(ph, bl, seq)
        seg = G.viterbi(ph, bl, seq)
        f0, db = prosody.track(a)
        rows = np.concatenate([C.context_rows(phone_rows(r, seg, ph, bl, seq), widx), np.zeros((len(seq), 1), np.float32)], 1)
        pp = np.asarray([min(2.0, max(0.0, net(cal["phone"], q))) for q in rows])
        wp = []
        for wi in range(len(words)):
            k = [i for i, v in enumerate(widx) if v == wi]
            p, q = pp[k], rows[k][:, 2 * C.P + 2]
            wp.append(min(10.0, max(0.0, net(cal["word"], np.asarray([p.mean(), p.min(), np.sort(p)[: max(1, len(p) // 2)].mean(), len(p) / 10, q.max(), q.mean(), pp.mean(), 0.0])))))
        wp = np.asarray(wp)
        tim = C.timing_features(seg, seq, widx, len(bl), f0, db)
        u = np.r_[pp.mean(), np.percentile(pp, 10), (pp < 0.75).mean(), (pp < 1.5).mean(), wp.mean(), wp.min(), wp.std(), r["can"] / len(bl), tim, 0.0]
        rd = lambda v, d=5: [round(float(t), d) for t in np.asarray(v, float).ravel()]  # noqa: E731
        index.append({
            "name": name, "voice": voice, "spoken": spoken, "expected": expected, "frames": len(bl), "vocab": int(lp.shape[1]), "words": words,
            "phones": [G.PHONES[p] for p in seq], "canonical": round(r["can"], 4), "sub": rd(np.maximum(r["sub"], -60), 4), "del": rd(np.maximum(r["del"], -60), 4),
            "ins": rd(np.maximum(r["ins"], -60), 4), "spans": [list(map(int, q)) for q in seg], "f0": rd(f0, 2), "db": rd(db, 2),
            "phoneScores": rd(pp), "wordScores": rd(wp), "sentenceFeatures": rd(u), "sentence": {k: round(net(cal["utterance"][k], u), 4) for k in cal["utterance"]},
            "freeGapPerSound": round(float((np.maximum(ph.max(1), bl).sum() - r["can"]) / len(seq)), 4),
        })
        print(name, "gap", index[-1]["freeGapPerSound"], "sentence", index[-1]["sentence"], "weakest", sorted(zip(rd(pp, 2), index[-1]["phones"]))[:6], flush=True)
    json.dump(index, open(os.path.join(out, "clips.json"), "w"))


if __name__ == "__main__":
    main()
