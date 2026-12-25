"""Other recordings for the voice that learns from ten seconds of somebody, for the people who have no new voice (V05-33).

usage: python pocket_refs.py say <person> <folder of the packs> <british.txt> <american.txt> <out folder>
       python voice_audit.py score <out folder> <parakeet folder> <scores/person.json>
       python pocket_refs.py who <out folder> <scores/person.json>            where each voice seems to be from, and whether it stays itself
       python pocket_refs.py table <folder with *.json>

No weights are changed: Pocket TTS gets another recording to begin from, and hears all of it (see slim_pocket.py). The recordings
are readers of the CSTR VCTK Corpus (University of Edinburgh, CC BY 4.0), who gave them for this purpose, in the cleaned form that
Kyutai publishes; Grace and Marcus of the app come from there as well. Nobody of our own is recorded or imitated.
"""
from __future__ import annotations

import collections
import glob
import json
import os
import sys
import time
import urllib.request

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
FROM = "https://huggingface.co/kyutai/tts-voices/resolve/323332d33f997de8394f24a193e1a76df720e01a/vctk/{}_023_enhanced.wav"
# Women from Dublin, Cork and Athlone; from Edinburgh, West Lothian, Ross and Aberdeen; men from India.
TRY = {"aoife": ["p288", "p283", "p266"], "isla": ["p262", "p264", "p265", "p249"], "arjun": ["p251", "p376"]}


def say(who, packs, british, american, out):
    import sherpa_onnx as so
    import soundfile as sf
    from scipy.signal import resample_poly

    import voice_audit as A
    import voice_rivals as V
    os.makedirs(out, exist_ok=True)
    clips = []

    def keep(arm, r, x, rate, first, made):
        name = f"{arm}--{r['id']}.flac"
        sf.write(os.path.join(out, name), np.clip(x, -1, 1), int(rate), subtype="PCM_16")
        clips.append({"who": who, "arm": arm, "id": r["id"], "kind": r["kind"], "text": r["text"], "file": name, "clipped": float((np.abs(x) > 1).mean()), "first": first, "made": made, "long": len(x) / rate})
    # The voice of today, as version 0.5 uses it: calm, with half the chance, and a breath between two sentences.
    v = A.cast()[who]
    name, words = A.PACKS[v["pack"]]
    tts = A.Piper(os.path.join(packs, f"vits-piper-{name}-int8"), british if words == "british" else american, .333, .333)
    calm = {"IRELAND": .68, "SCOTLAND": .68, "WORLD": .78}[v["pack"]]
    for r in V.lines("dev"):
        t, made = time.time(), []
        for part in A.sentences(r["text"]):
            x, rate = tts(part, v["sid"], v["pace"] * calm / v["pitch"], 1.0)
            made += [A.spoken(x, rate) * v["gain"], np.zeros(int(.35 * rate))]
        keep("today", r, np.concatenate(made[:-1]), rate, 0.0, time.time() - t)
    d = glob.glob(os.path.join(packs, "sherpa-onnx-pocket-tts-int8*"))[0]
    j = lambda n: glob.glob(os.path.join(d, n))[0]  # noqa: E731
    ear = os.path.join(packs, "encoder-whole.onnx")
    V.repair(j("encoder.onnx"), ear)
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, pocket=so.OfflineTtsPocketModelConfig(
        lm_flow=j("lm_flow*.onnx"), lm_main=j("lm_main*.onnx"), encoder=ear, decoder=j("decoder*.onnx"), text_conditioner=j("text_conditioner.onnx"), vocab_json=j("vocab.json"), token_scores_json=j("token_scores.json")))))
    for p in TRY[who]:
        f = os.path.join(out, p + "-recording.wav")
        urllib.request.urlretrieve(FROM.format(p), f)
        x, rate = sf.read(f, dtype="float32")
        x = resample_poly(x, 24000 // np.gcd(24000, rate), rate // np.gcd(24000, rate)).astype(np.float32)[:240000]
        x = np.pad(x, (0, 240000 - len(x)))
        for r in V.lines("dev"):
            g = so.GenerationConfig()
            g.reference_audio, g.reference_sample_rate, g.silence_scale = x, 24000, 1.0
            g.extra = {"max_frames": "280"}
            t, first = time.time(), []
            o = tts.generate(r["text"], g, lambda *a: first.append(time.time() - t) or 1)
            keep(p, r, np.asarray(o.samples, np.float64), o.sample_rate, first[0], time.time() - t)
        print(who, p, "done", flush=True)
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)


def who(folder, scores):
    """Where a network that knows accents places each voice, and how alike its own lines are to one that knows people."""
    import soundfile as sf
    import torch
    import torchaudio
    from scipy.signal import resample_poly
    # The library asks for something that newer versions of torchaudio do not have, and needs nothing of it.
    if not hasattr(torchaudio, "list_audio_backends"):
        torchaudio.list_audio_backends = lambda: ["soundfile"]
    from speechbrain.inference.classifiers import EncoderClassifier
    from speechbrain.utils.fetching import LocalStrategy
    net = lambda name, here: EncoderClassifier.from_hparams(os.environ.get(here, name), savedir=os.environ.get(here, here.lower()), local_strategy=LocalStrategy.COPY)  # noqa: E731
    accents, people = net("Jzuluaga/accent-id-commonaccent_ecapa", "ACCENTS"), net("speechbrain/spkrec-ecapa-voxceleb", "PEOPLE")
    rows = json.load(open(scores))
    hear = lambda f: torch.from_numpy(resample_poly(*(lambda x, r: (x, 16000 // np.gcd(16000, r), r // np.gcd(16000, r)))(*sf.read(f, dtype="float32"))).astype(np.float32))[None]  # noqa: E731
    label = accents.hparams.label_encoder.decode_ndim
    with torch.no_grad():
        for c in rows:
            y = hear(os.path.join(folder, c["file"]))
            c["from"] = {label(i): round(q, 3) for i, q in enumerate(torch.softmax(accents.classify_batch(y)[0][0] * 10, -1).tolist())}
            c["sound"] = [round(q, 4) for q in torch.nn.functional.normalize(people.encode_batch(y)[0, 0], dim=0).tolist()]
        for f in sorted(glob.glob(os.path.join(folder, "*-recording.wav"))):
            o = torch.softmax(accents.classify_batch(hear(f))[0][0] * 10, -1)
            print("recording", os.path.basename(f), [(label(i), round(float(o[i]), 2)) for i in o.argsort(descending=True)[:3].tolist()], flush=True)
    json.dump(rows, open(scores, "w"), indent=0)


def table(folder):
    rows = [c for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for c in json.load(open(f))]
    rng = np.random.default_rng(1)
    print("natural: 1 to 5 as a network guesses that listeners would mark it. from: where a network that knows accents places it.\nitself: how alike two lines of the same voice are, 0 to 1\n")
    for w in dict.fromkeys(c["who"] for c in rows):
        base = {c["id"]: c["natural"] for c in rows if c["who"] == w and c["arm"] == "today"}
        for a in dict.fromkeys(c["arm"] for c in rows if c["who"] == w):
            s = [c for c in rows if c["who"] == w and c["arm"] == a]
            d = np.array([c["natural"] - base[c["id"]] for c in s])
            lo, hi = np.quantile([rng.choice(d, len(d)).mean() for _ in range(2000)], (.025, .975))
            f = collections.Counter()
            for c in s:
                for k, q in c["from"].items():
                    f[k] += q / len(s)
            e = np.array([c["sound"] for c in s])
            own = (e @ e.T)[np.triu_indices(len(e), 1)].mean()
            print(f"{w:7s} {a:6s} natural {np.mean([c['natural'] for c in s]):.2f} ({d.mean():+.2f} [{lo:+.2f} {hi:+.2f}])  words wrong {sum(c['wrong'] for c in s) / sum(c['words'] for c in s):5.1%}  {60 * sum(c['words'] for c in s) / sum(c['seconds'] for c in s):3.0f} words a minute  "
                  f"{np.median([c['hz'] for c in s if c['hz']]):3.0f} Hz  itself {own:.2f}  first sound {1000 * np.median([c['first'] for c in s]):.0f} ms  time/sound {sum(c['made'] for c in s) / sum(c['long'] for c in s):.2f}  from {', '.join(f'{k} {q:.2f}' for k, q in f.most_common(3))}")


if __name__ == "__main__":
    {"say": say, "who": who, "table": table}[sys.argv[1]](*sys.argv[2:])
