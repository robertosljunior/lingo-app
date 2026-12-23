"""Picks the voices of the first round: American and British people who sound like it.

usage: python cast_voices.py <kokoro dir | folder of piper voices> <parakeet dir> <accent classifier dir> <out dir> [british lexicon]

Kokoro-82M (Apache-2.0) ships ready-made voices of both countries and takes a pronunciation
lexicon for each, so the accent comes from the voice and from the words. It turned out too slow for
a live call, so the British people use Piper voices instead. For every candidate we measure speed, whether a recogniser understands it and which accent a classifier hears. The
classifier is only trusted between the United States and England: on real recordings it got 32 of
32 English and 17 of 20 American speakers right, but failed on Irish and South African ones.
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
from scipy.signal import resample_poly

VOICES = {
    "us": {"af_bella": 2, "af_heart": 3, "af_nicole": 6, "af_sarah": 9, "am_fenrir": 14, "am_michael": 16, "am_onyx": 17, "am_puck": 18},
    "gb": {"bf_alice": 20, "bf_emma": 21, "bf_isabella": 22, "bf_lily": 23, "bm_daniel": 24, "bm_fable": 25, "bm_george": 26, "bm_lewis": 27},
}
OWN = {"us": ("us", "canada"), "gb": ("england",)}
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


def classifier(folder, work):
    try:
        from speechbrain.inference.classifiers import EncoderClassifier
        from speechbrain.utils.fetching import LocalStrategy

        c = EncoderClassifier.from_hparams(folder, savedir=os.path.join(work, "accent"), local_strategy=LocalStrategy.COPY)
        enc = c.hparams.label_encoder.ind2lab
        return c, [enc[i] for i in range(len(enc))]
    except Exception as e:  # noqa: BLE001
        print("accent classifier unavailable:", repr(e)[:300], flush=True)
        return None, []


def main():
    kokoro, parakeet, accent, out = sys.argv[1:5]
    os.makedirs(out, exist_ok=True)
    k = lambda n: os.path.join(kokoro, n)  # noqa: E731
    p = lambda n: os.path.join(parakeet, n)  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=p("encoder.int8.onnx"), decoder=p("decoder.int8.onnx"), joiner=p("joiner.int8.onnx"),
                                               tokens=p("tokens.txt"), num_threads=2, model_type="nemo_transducer")
    clf, labels = classifier(accent, out)
    rows = []
    def engines():
        if len(sys.argv) > 5:
            for d in sorted(glob.glob(os.path.join(kokoro, "*", ""))):
                m = glob.glob(os.path.join(d, "*.onnx"))[0]
                yield "gb", so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=2, vits=so.OfflineTtsVitsModelConfig(
                    model=m, tokens=os.path.join(d, "tokens.txt"), lexicon=sys.argv[5])))), {os.path.basename(m)[6:-5]: 0}
            return
        for country, voices in VOICES.items():
            yield country, so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=2, kokoro=so.OfflineTtsKokoroModelConfig(
                model=k("model.int8.onnx"), voices=k("voices.bin"), tokens=k("tokens.txt"), lexicon=k(f"lexicon-{country}-en.txt"))))), voices

    for country, tts, voices in engines():
        for name, sid in voices.items():
            spent = length = 0.0
            wrong = total = 0
            post = []
            for i, t in enumerate(TEXT):
                t0 = time.time()
                o = tts.generate(t, sid=sid)
                spent += time.time() - t0
                x = np.asarray(o.samples, np.float32)
                length += len(x) / o.sample_rate
                if i == 1:
                    sf.write(os.path.join(out, f"{name}.wav"), x, o.sample_rate)
                g = np.gcd(16000, o.sample_rate)
                y = resample_poly(x, 16000 // g, o.sample_rate // g).astype(np.float32)
                s = asr.create_stream()
                s.accept_waveform(16000, y)
                asr.decode_stream(s)
                wrong += edit(norm(t), norm(s.result.text))
                total += len(norm(t))
                if clf is not None:
                    import torch

                    with torch.no_grad():
                        post.append(torch.softmax(clf.classify_batch(torch.from_numpy(y)[None])[0] * 30, -1)[0].numpy())
            row = {"voice": name, "sid": sid, "country": country, "rtf2threads": round(spent / length, 3), "wer": round(wrong / total, 4)}
            if post:
                m = dict(zip(labels, np.mean(post, 0)))
                row["ownAccent"] = round(float(sum(m.get(a, 0) for a in OWN[country])), 3)
                row["heardAs"] = max(m, key=m.get)
            rows.append(row)
            print(json.dumps(row), flush=True)
    json.dump(rows, open(os.path.join(out, "cast.json"), "w"), indent=1)


if __name__ == "__main__":
    main()
