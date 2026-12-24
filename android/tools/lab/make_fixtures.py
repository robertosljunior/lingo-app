"""Freezes a few clips with every intermediate number, so the Kotlin port can be checked exactly.

usage: python make_fixtures.py <model.onnx> <pocket dir> <voice refs dir> <lexicon.bin> <calibration.json> <out dir>
       python make_fixtures.py ear <ear.onnx> <out dir>      adds what the second ear hears to the same clips
       python make_fixtures.py marks <lexicon.bin> <calibration.json> <out dir>      new marks for the same clips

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
from so762_features import ear_rows, ear_windows, phone_rows  # noqa: E402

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


def add_ear(model, out):
    """What the second ear thinks of every sound, cut exactly as in habits.py."""
    s = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    clips = json.load(open(os.path.join(out, "clips.json")))
    for c in clips:
        _, pcm = wavfile.read(os.path.join(out, c["name"] + ".wav"))
        x = pcm.astype(np.float32) / 32768
        y = np.pad(x / (np.sqrt((x ** 2).mean()) + 1e-6) * 0.06, 2160)
        at = [int((a + b + 1) / 2 * 320) if a >= 0 else 0 for a, b in c["spans"]]
        w = np.stack([np.pad(y[k:k + 4320], (0, max(0, k + 4320 - len(y)))) for k in at]).astype(np.float32)
        c["ear"] = [round(float(v), 3) for v in s.run(None, {"windows": w})[0].ravel()]
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"))


def dictionary(path):
    return {l.split("\t")[0]: l.split("\t")[2].split("|")[0] for l in gzip.open(path).read().decode().splitlines()}


def entry(name, voice, spoken, expected, a, lp, lex, cal, ear_path):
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
    rows = C.wide_context(C.context_rows(phone_rows(r, seg, ph, bl, seq), widx), np.zeros(len(seq), int), np.asarray(widx))
    if cal["phone"]["inputs"] > rows.shape[1]:  # the marks were fitted with both ears
        ear = ort.InferenceSession(ear_path, providers=["CPUExecutionProvider"])
        rows = np.c_[rows, ear_rows(ear.run(None, {"windows": ear_windows(a, seg)})[0], seg, seq, widx)]
    pp = np.asarray([min(2.0, max(0.0, net(cal["phone"], q))) for q in rows])
    wp = []
    for wi in range(len(words)):
        k = [i for i, v in enumerate(widx) if v == wi]
        p, q = pp[k], rows[k][:, 2 * C.P + 2]
        wp.append(min(10.0, max(0.0, net(cal["word"], np.asarray([p.mean(), p.min(), np.sort(p)[: max(1, len(p) // 2)].mean(), len(p) / 10, q.max(), q.mean(), pp.mean()])))))
    wp = np.asarray(wp)
    tim = C.timing_features(seg, seq, widx, len(bl), f0, db)
    u = np.r_[pp.mean(), np.percentile(pp, 10), (pp < 0.75).mean(), (pp < 1.5).mean(), wp.mean(), wp.min(), wp.std(), r["can"] / len(bl), tim]
    rd = lambda v, d=5: [round(float(t), d) for t in np.asarray(v, float).ravel()]  # noqa: E731
    return {
        "name": name, "voice": voice, "spoken": spoken, "expected": expected, "frames": len(bl), "vocab": int(lp.shape[1]), "words": words,
        "phones": [G.PHONES[p] for p in seq], "canonical": round(r["can"], 4), "sub": rd(np.maximum(r["sub"], -60), 4), "del": rd(np.maximum(r["del"], -60), 4),
        "ins": rd(np.maximum(r["ins"], -60), 4), "spans": [list(map(int, q)) for q in seg], "f0": rd(f0, 2), "db": rd(db, 2),
        "phoneScores": rd(pp), "wordScores": rd(wp), "sentenceFeatures": rd(u), "sentence": {k: round(net(cal["utterance"][k], u), 4) for k in cal["utterance"]},
        "freeGapPerSound": round(float((np.maximum(ph.max(1), bl).sum() - r["can"]) / len(seq)), 4),
    }


def new_marks(lexpath, calpath, out):
    """Other marks for the same sounds: the clips and what the first ear heard stay as they are."""
    clips, lex, cal = json.load(open(os.path.join(out, "clips.json"))), dictionary(lexpath), json.load(open(calpath))
    ear = os.path.join(os.path.dirname(lexpath), "ear.onnx")
    for n, c in enumerate(clips):
        _, pcm = wavfile.read(os.path.join(out, c["name"] + ".wav"))
        lp = np.fromfile(os.path.join(out, c["name"] + ".logp"), np.float16).reshape(c["frames"], c["vocab"])
        new = entry(c["name"], c["voice"], c["spoken"], c["expected"], pcm.astype(np.float32) / 32768, lp, lex, cal, ear)
        assert new["phones"] == c["phones"] and new["spans"] == c["spans"], c["name"]
        print(c["name"], c["sentence"], "->", new["sentence"])
        clips[n] = {**c, **new}
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"))


def main():
    if sys.argv[1] == "ear":
        return add_ear(*sys.argv[2:4])
    if sys.argv[1] == "marks":
        return new_marks(*sys.argv[2:5])
    model, pocket, refs, lexpath, calpath, out = sys.argv[1:7]
    os.makedirs(out, exist_ok=True)
    cal = json.load(open(calpath))
    lex = dictionary(lexpath)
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
        index.append(entry(name, voice, spoken, expected, a, lp, lex, cal, os.path.join(os.path.dirname(lexpath), "ear.onnx")))
        print(name, "gap", index[-1]["freeGapPerSound"], "sentence", index[-1]["sentence"], "weakest", sorted(zip([round(v, 2) for v in index[-1]["phoneScores"]], index[-1]["phones"]))[:6], flush=True)
    json.dump(index, open(os.path.join(out, "clips.json"), "w"))


if __name__ == "__main__":
    main()
