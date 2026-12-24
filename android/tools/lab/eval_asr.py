"""Which recogniser hears learners best, and which one quietly fixes their grammar?

usage: python eval_asr.py <asr model dir> <speechocean dir> <pairs.tsv> <pocket tts dir> <voice refs dir> <out.json>

Two questions decide the choice for Lingo:
  1. word error rate on non-native readers, adults and children apart;
  2. "kept mistakes": when someone says "She work in a hospital", does the transcript keep
     "work"? A recogniser that repairs the sentence would hide exactly what we want to teach.
"""
from __future__ import annotations

import glob
import json
import os
import re
import sys
import time

import numpy as np
import sherpa_onnx as so
import soundfile as sf

THREADS = 4


def norm(s):
    s = s.lower().replace("’", "'")
    s = re.sub(r"[^a-z0-9' ]+", " ", s)
    s = re.sub(r"\b(it|that|there|what|where|who|he|she|how|let)'s\b", r"\1 is", s)
    s = s.replace("n't", " not").replace("'m", " am").replace("'re", " are").replace("'ve", " have").replace("'ll", " will").replace("'d", " would")
    return re.sub(r"\s+", " ", s).strip().split()


def edit(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1]


def recognizer(path):
    f = lambda pat: next(iter(sorted(glob.glob(os.path.join(path, pat)))), "")  # noqa: E731
    tok = f("*tokens.txt")
    n = os.path.basename(path.rstrip("/\\"))
    if "parakeet_tdt_ctc_110m" in n:
        return so.OfflineRecognizer.from_nemo_ctc(model=f("*.onnx"), tokens=tok, num_threads=THREADS)
    if "parakeet" in n:
        return so.OfflineRecognizer.from_transducer(encoder=f("encoder*.onnx"), decoder=f("decoder*.onnx"), joiner=f("joiner*.onnx"),
                                                    tokens=tok, num_threads=THREADS, model_type="nemo_transducer")
    if "moonshine" in n and f("*merged*"):
        return so.OfflineRecognizer.from_moonshine_v2(encoder=f("encoder*"), decoder=f("*merged*"), tokens=tok, num_threads=THREADS)
    if "whisper" in n:
        return so.OfflineRecognizer.from_whisper(encoder=f("*encoder.int8.onnx"), decoder=f("*decoder.int8.onnx"), tokens=tok, num_threads=THREADS, language="en")
    raise SystemExit("unknown model " + n)


def main():
    model, root, pairs, pocket, refs, out = sys.argv[1:7]
    r = recognizer(model)

    def hear(x, sr):
        s = r.create_stream()
        s.accept_waveform(sr, x)
        r.decode_stream(s)
        return s.result.text

    text = {l.split(maxsplit=1)[0]: l.split(maxsplit=1)[1] for l in open(os.path.join(root, "test", "text"))}
    u2s = dict(l.split() for l in open(os.path.join(root, "test", "utt2spk")))
    age = {k: float(v) for k, v in (l.split() for l in open(os.path.join(root, "test", "spk2age")))}
    err, tot, secs, audio, ex = {"adults": 0, "children": 0}, {"adults": 0, "children": 0}, 0.0, 0.0, []
    for i, l in enumerate(open(os.path.join(root, "test", "wav.scp"))):
        if i % 2:
            continue
        u, p = l.split()
        x, sr = sf.read(os.path.join(root, *p.split("/")), dtype="float32")
        t = time.time()
        h = hear(x, sr)
        secs += time.time() - t
        audio += len(x) / sr
        g = "children" if age[u2s[u]] <= 15 else "adults"
        a = norm(text[u])
        err[g] += edit(a, norm(h))
        tot[g] += len(a)
        if len(ex) < 6 and i % 400 == 0:
            ex.append([text[u].strip(), h])
    res = {"model": os.path.basename(model.rstrip("/\\")), "wer": {k: round(err[k] / tot[k], 4) for k in err}, "rtf4threads": round(secs / audio, 3), "examples": ex}

    j = lambda n: os.path.join(pocket, n)  # noqa: E731
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(pocket=so.OfflineTtsPocketModelConfig(
        lm_flow=j("lm_flow.int8.onnx"), lm_main=j("lm_main.int8.onnx"), encoder=j("encoder.onnx"), decoder=j("decoder.int8.onnx"),
        text_conditioner=j("text_conditioner.onnx"), vocab_json=j("vocab.json"), token_scores_json=j("token_scores.json")), num_threads=THREADS)))
    kept = fixed = other = 0
    lost = []
    for v in ("p311", "p251"):
        a, sr = sf.read(os.path.join(refs, v + "_023_enhanced.wav"), dtype="float32")
        for l in open(pairs, encoding="utf8"):
            c = l.rstrip("\n").split("\t")
            if len(c) < 3:
                continue
            g = so.GenerationConfig()
            g.reference_audio, g.reference_sample_rate = a, sr
            o = tts.generate(c[1], g)
            h = norm(hear(np.asarray(o.samples, np.float32), o.sample_rate))
            bad, good = edit(h, norm(c[1])), min(edit(h, norm(x)) for x in c[2].split("|"))
            if bad < good:
                kept += 1
            elif good < bad:
                fixed += 1
                lost.append([c[1], " ".join(h)])
            else:
                other += 1
    n = kept + fixed + other
    res["spokenMistakes"] = {"n": n, "kept": round(kept / n, 4), "silentlyFixed": round(fixed / n, 4), "unclear": round(other / n, 4), "fixedExamples": lost[:12]}
    json.dump(res, open(out, "w", encoding="utf8"), indent=1, ensure_ascii=False)
    print(json.dumps(res, indent=1, ensure_ascii=False))


if __name__ == "__main__":
    main()
