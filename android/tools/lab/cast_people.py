"""Gives every person of the app a voice of their own, chosen by ear and by numbers.

usage: python cast_people.py <folder with the voice packs> <british words> <american words> <parakeet dir> <lines.json> <out folder>

lines.json is written by core/src/test/.../VoiceLines.kt: what each person really says in the app. The
candidates below are the best of the auditions (audition.py). Each one says those lines with the same
settings the app would use, and is judged by how natural and clear it sounds, by how old it seems, and
by how much it differs from everybody else: people who talk to each other must not sound alike. What
is chosen goes to app/.../speech/Voices.kt, together with the gain that makes them equally loud.
"""
from __future__ import annotations

import glob
import itertools
import json
import os
import sys

import numpy as np
from scipy.signal import resample_poly

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import audition as A  # noqa: E402
import prosody  # noqa: E402

PACKS = {
    "england": "vits-piper-en_GB-vctk-medium-int8", "america": "vits-piper-en_US-libritts_r-medium-int8", "ireland": "vits-piper-en_GB-jenny_dioco-medium-int8", "scotland": "vits-piper-en_GB-alba-medium-int8",
    "elder": "vits-piper-en_GB-cori-medium-int8", "north": "vits-piper-en_GB-northern_english_male-medium-int8", "world": "vits-piper-en_US-arctic-medium-int8",
}
# person: age the voice should suggest, then candidates (pack, speaker, pitch, pace, tremble)
CAST = {
    "olivia": (29, [("england", s, 1.0, 1.0, 0) for s in (85, 58, 68, 37)]),
    "priya": (35, [("england", s, 1.0, 1.0, 0) for s in (68, 85, 80, 35)]),
    "lindiwe": (30, [("england", s, 1.0, 1.0, 0) for s in (58, 73, 43, 89)]),
    "amina": (23, [("england", s, 1.0, 1.05, 0) for s in (89, 91, 37, 100)]),
    "dorothy": (78, [("elder", 0, p, v, t) for p, v, t in ((1.0, 1.0, 0), (1.0, .9, .008), (.95, .9, .008), (.95, .88, .014), (.9, .88, .008), (.9, .88, .014))]),
    "lily": (9, [("england", 43, 1.27, 1.0, 0), ("england", 37, 1.2, 1.0, 0), ("england", 72, 1.2, 1.0, 0), ("england", 63, 1.2, 1.0, 0)]),
    "rohan": (12, [("england", 100, 1.14, 1.05, 0), ("england", 100, 1.08, 1.05, 0), ("england", 68, 1.2, 1.05, 0)]),
    "aoife": (31, [("ireland", 0, 1.0, 1.0, 0)]),
    "isla": (37, [("scotland", 0, 1.0, 1.0, 0), ("scotland", 0, .96, 1.0, 0)]),
    "tom": (52, [("north", 0, 1.0, 1.0, 0), ("north", 0, .96, 1.0, 0)]),
    "arjun": (44, [("world", 3, 1.0, 1.0, 0)]),
    "mei": (28, [("america", s, 1.0, 1.05, 0) for s in (65, 131, 281, 250)]),
    "sofia": (36, [("america", s, 1.0, 1.05, 0) for s in (446, 310, 869, 582)]),
    "leila": (45, [("america", s, 1.0, .97, 0) for s in (239, 711, 143, 470)]),
    "elena": (54, [("america", s, 1.0, .97, 0) for s in (379, 245, 462, 64)]),
    "zoe": (10, [("america", 179, 1.2, 1.05, 0), ("america", 628, 1.14, 1.05, 0), ("america", 717, 1.2, 1.05, 0), ("america", 162, 1.08, 1.05, 0)]),
    "noah": (11, [("america", 676, 1.14, 1.0, 0), ("america", 96, 1.14, 1.0, 0), ("america", 639, 1.2, 1.0, 0)]),
    "camila": (8, [("america", 757, 1.2, 1.05, 0), ("america", 757, 1.27, 1.05, 0), ("america", 172, 1.14, 1.05, 0), ("america", 556, 1.14, 1.05, 0)]),
}


def tremble(x, rate, depth):
    """The same sway as Tremble in Voices.kt."""
    if not depth:
        return x
    n = np.arange(len(x))
    slow = 2 * np.pi * .7 * n / rate
    angle = np.cumsum(2 * np.pi * (5 + .6 * np.sin(slow)) / rate)
    reach = depth * rate / (2 * np.pi * 5)
    at = np.clip(n - 1 - reach * (1 + np.sin(angle)), 0, len(x) - 2)
    k = at.astype(int)
    return (x[k] * (1 - (at - k)) + x[k + 1] * (at - k)) * (1 + 6 * depth * np.sin(angle + 1))


def main():
    import sherpa_onnx as so
    import soundfile as sf
    import torch
    from speechbrain.inference.classifiers import EncoderClassifier

    packs, british, american, parakeet, lines, out = sys.argv[1:7]
    os.makedirs(out, exist_ok=True)
    lines = json.load(open(lines, encoding="utf8"))
    threads = os.cpu_count() or 2
    tts = {}
    for name, d in PACKS.items():
        d = os.path.join(packs, d)
        if os.path.isdir(d):
            tts[name] = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=threads, vits=so.OfflineTtsVitsModelConfig(
                model=glob.glob(os.path.join(d, "*.onnx"))[0], tokens=os.path.join(d, "tokens.txt"), lexicon=american if name in ("america", "world") else british, noise_scale=.6, noise_scale_w=.75))))
    g = lambda p: glob.glob(os.path.join(parakeet, p))[0]  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"), num_threads=threads, model_type="nemo_transducer")
    accent = EncoderClassifier.from_hparams("Jzuluaga/accent-id-commonaccent_ecapa", savedir="accent")
    labels = [accent.hparams.label_encoder.ind2lab[i] for i in range(len(accent.hparams.label_encoder.ind2lab))]
    who = EncoderClassifier.from_hparams("speechbrain/spkrec-ecapa-voxceleb", savedir="who")
    mos = torch.hub.load("tarepan/SpeechMOS:v1.2.0", "utmos22_strong", trust_repo=True, skip_validation=True)
    age = A.age_model()

    def judge(person, pack, sid, pitch, pace, shake):
        m, years, kid, loud, prints, post, f0, wrong, total = [], [], [], [], [], [], [], 0, 0
        whole = []
        for t in lines[person]:
            o = tts[pack].generate(t, sid=sid, speed=pace / pitch)
            rate = round(o.sample_rate * pitch)
            x = tremble(np.asarray(o.samples, np.float64), rate, shake)
            whole += [x, np.zeros(rate // 3)]
            y = resample_poly(x, 160, round(rate / 100)).astype(np.float32)
            e = np.square(y[:len(y) // 320 * 320]).reshape(-1, 320).mean(1)
            loud.append(e[e > e.max() * .01].mean())
            z = torch.from_numpy(y / max(1e-3, np.abs(y).max()) * .8)[None]
            with torch.no_grad():
                m.append(float(mos(z, 16000)))
                post.append(torch.softmax(accent.classify_batch(z)[0] * 30, -1)[0].numpy())
                prints.append(who.encode_batch(z)[0, 0].numpy())
            a, p = age(z[0].numpy())
            years.append(a)
            kid.append(p[2])
            s = asr.create_stream()
            s.accept_waveform(16000, z[0].numpy())
            asr.decode_stream(s)
            wrong += A.edit(A.norm(t), A.norm(s.result.text))
            total += len(A.norm(t))
            h = prosody.track(z[0].numpy())[0]
            if (h > 0).any():
                f0.append(float(np.median(h[h > 0])))
        sf.write(os.path.join(out, f"{person}-{pack}-{sid}-{pitch}-{shake}.ogg"), np.concatenate(whole).astype(np.float32) * .9, 24000 if False else 22050, format="OGG", subtype="VORBIS")
        e = np.mean(prints, 0)
        pr = dict(zip(labels, np.mean(post, 0)))
        return {"pack": pack, "sid": sid, "pitch": pitch, "pace": pace, "shake": shake, "natural": round(float(np.mean(m)), 3), "wer": round(wrong / total, 3), "age": round(float(np.mean(years)), 1), "kid": round(float(np.mean(kid)), 2),
                "f0": round(float(np.mean(f0)), 1), "db": round(float(10 * np.log10(np.mean(loud))), 1), "heard": max(pr, key=pr.get), "sure": round(float(max(pr.values())), 2), "who": e / np.linalg.norm(e)}

    table = {}
    for person, (years, options) in CAST.items():
        table[person] = [judge(person, *o) for o in options if o[0] in tts]
        for r in table[person]:
            # A voice of the wrong age is a worse voice; a child has to sound like one.
            r["fit"] = r["natural"] - 4 * r["wer"] - (.6 * (1 - r["kid"]) if years < 16 else .012 * abs(min(years, 60) - r["age"]))
            print(person, {k: v for k, v in r.items() if k != "who"}, flush=True)
    names = [p for p in table if table[p]]
    best, choice = -1e9, None
    # Small enough to try nearly everything: strongest first, then every swap that helps.
    pick = {p: int(np.argmax([r["fit"] for r in table[p]])) for p in names}

    def worth(pick):
        s = sum(table[p][pick[p]]["fit"] for p in names)
        for a, b in itertools.combinations(names, 2):
            x, y = table[a][pick[a]], table[b][pick[b]]
            if (x["pack"], x["sid"]) == (y["pack"], y["sid"]):
                s -= 5
            s -= 3 * max(0, float(x["who"] @ y["who"]) - .45)
        return s
    while worth(pick) > best + 1e-9:
        best, choice = worth(pick), dict(pick)
        for p in names:
            pick[p] = max(range(len(table[p])), key=lambda i: worth({**pick, p: i}))
    print("\n== chosen", round(best, 2))
    for p in names:
        r = table[p][choice[p]]
        near = max(((float(r["who"] @ table[q][choice[q]]["who"]), q) for q in names if q != p))
        print(p, {k: v for k, v in r.items() if k not in ("who", "fit")}, "gain", round(10 ** ((-20 - r["db"]) / 20), 2), "closest", near[1], round(near[0], 2))
    json.dump({p: [{k: v for k, v in r.items() if k != "who"} for r in table[p]] for p in names}, open(os.path.join(out, "cast.json"), "w"), indent=1)


if __name__ == "__main__":
    main()
