"""Listens to the finished places the way the app plays them.

usage: python check_places.py <places folder> <voice folder with words.txt> <sentences.tsv> <parakeet dir> <out folder>

Two questions. Where does it sound like? A model that knows sounds and words (CLAP) picks a place from
the list for each one. And can a person still be understood in the middle of it? The same sentences are
said in every place at the three loudness levels of the app, and a recogniser counts the lost words.
"""
from __future__ import annotations

import glob
import json
import os
import re
import sys

import numpy as np
import soundfile as sf
from scipy.signal import resample_poly

R = 24000
VOICE, BED, EVENT, LIFT = -20, -26, -20, 5  # as in Ambience.kt
LEVELS = {"soft": 21, "real": 14, "hard": 6}
DESCRIBE = {
    "home": "a quiet living room at home", "kitchen": "somebody cooking in a kitchen", "street": "a busy street with traffic", "market": "a crowded street market", "office": "an office with people typing", "meeting": "a quiet meeting room",
    "school": "a school full of children", "library": "a silent library", "airport": "a busy airport terminal", "plane": "the inside of a flying aeroplane", "station": "a train station", "car": "the inside of a moving car",
    "restaurant": "a restaurant with many people eating", "cafe": "a coffee shop with an espresso machine", "supermarket": "a supermarket checkout with beeps", "store": "a small shop", "park": "a park with birds and children", "gym": "a gym with weights and music",
    "beach": "waves on a beach with seagulls", "wild": "birds in the countryside", "clinic": "the waiting room of a clinic", "lobby": "the lobby of a hotel", "party": "a party with music and people laughing", "stadium": "people watching a football match",
    "ship": "a wooden ship at sea", "space": "the inside of a spaceship", "night": "a campfire at night", "game": "somebody playing a video game at home", "quiet": "a silent room",
}
rnd = np.random.default_rng(3)


def db(x):
    return 10 ** (x / 20)


def load(folder, name):
    x, r = sf.read(os.path.join(folder, name + ".ogg"), dtype="float64")
    return resample_poly(x, R, r) if r != R else x


def render(folder, book, recipe, seconds):
    """The same mixture as Ambience.kt, in one channel."""
    n = seconds * R
    out = np.zeros(n + 20 * R)
    for l in recipe["layers"]:
        x = load(folder, l["sound"])
        a = int(rnd.integers(len(x)))
        out[:n] += np.tile(x, n // len(x) + 2)[a:a + n] * db(l["db"])
    for e in recipe["events"]:
        at = e["every"] * rnd.random() * .8
        while at < seconds:
            x = load(folder, f"{e['sound']}_{int(rnd.integers(book['takes'][e['sound']]))}")
            i = int(at * R)
            out[i:i + len(x)] += x[:len(out) - i] * db(e["db"] + BED - EVENT + LIFT + rnd.random() * 5 - 3)
            at += np.clip(-np.log(1 - rnd.random() * .95) * e["every"], .35 * e["every"], 2.2 * e["every"])
    return out[:n]


def main():
    import sherpa_onnx as so
    import torch
    from transformers import ClapModel, ClapProcessor

    folder, voice, sentences, parakeet, out = sys.argv[1:6]
    os.makedirs(out, exist_ok=True)
    book = json.load(open(os.path.join(folder, "places.json")))
    name = "laion/larger_clap_general"
    model, proc = ClapModel.from_pretrained(name).eval(), ClapProcessor.from_pretrained(name)
    unit = lambda o: torch.nn.functional.normalize(getattr(o, "pooler_output", o), dim=-1)  # noqa: E731
    places = [r["place"] for r in book["recipes"]]
    with torch.no_grad():
        t = unit(model.get_text_features(**proc(text=["This is a sound of " + DESCRIBE[p] for p in places], return_tensors="pt", padding=True)))
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=4, vits=so.OfflineTtsVitsModelConfig(
        model=glob.glob(os.path.join(voice, "*.onnx"))[0], tokens=os.path.join(voice, "tokens.txt"), lexicon=os.path.join(voice, "words.txt")))))
    g = lambda p: glob.glob(os.path.join(parakeet, p))[0]  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"), num_threads=4, model_type="nemo_transducer")
    norm = lambda s: re.sub(r"[^a-z' ]+", " ", s.lower()).split()  # noqa: E731

    def edit(a, b):
        d = list(range(len(b) + 1))
        for i, x in enumerate(a, 1):
            p, d[0] = d[0], i
            for j, y in enumerate(b, 1):
                p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
        return d[-1]
    lines = [l for l in open(sentences, encoding="utf8").read().splitlines() if 6 <= len(l.split()) <= 12 and re.fullmatch(r"[A-Za-z' ,.?!]+", l)]
    lines = [lines[int(i)] for i in rnd.choice(len(lines), 12, replace=False)]
    speech = []
    for i, l in enumerate(lines):
        o = tts.generate(l, sid=(12, 131, 446, 900)[i % 4])
        x = resample_poly(np.asarray(o.samples, np.float64), 160, 147)
        e = np.square(x[:len(x) // 480 * 480]).reshape(-1, 480).mean(1)
        speech.append(x * db(VOICE) / np.sqrt(e[e > e.max() * .01].mean()))

    def lost(noise, level):
        wrong = total = 0
        for l, s in zip(lines, speech):
            x = s.copy()
            if noise is not None:
                a = int(rnd.integers(len(noise) - len(s)))
                x += noise[a:a + len(s)] * db(VOICE - LEVELS[level] - BED)
            z = asr.create_stream()
            z.accept_waveform(16000, resample_poly(x, 2, 3).astype(np.float32))
            asr.decode_stream(z)
            wrong += edit(norm(l), norm(z.result.text))
            total += len(norm(l))
        return round(100 * wrong / total, 1)

    print("silence", lost(None, None), "% of the words lost", flush=True)
    right, rows = 0, []
    for r in book["recipes"]:
        x = render(folder, book, r, 40)
        votes = np.zeros(len(places))
        with torch.no_grad():
            for i in range(4):
                y = resample_poly(x[i * 10 * R:(i + 1) * 10 * R], 2, 1).astype(np.float32)
                votes += torch.softmax(unit(model.get_audio_features(**proc(audio=[y / (np.abs(y).max() + 1e-6) * .7], sampling_rate=48000, return_tensors="pt"))) @ t.T * 30, -1)[0].numpy() / 4
        top = np.argsort(-votes)[:3]
        rank = int(np.where(np.argsort(-votes) == places.index(r["place"]))[0][0]) + 1
        right += rank <= 3
        row = {"place": r["place"], "rank": rank, "heard": [f"{places[i]} {votes[i]:.2f}" for i in top], "loud": round(float(20 * np.log10(np.sqrt(np.mean(x ** 2)))), 1), **{k: lost(x, k) for k in LEVELS}}
        rows.append(row)
        print(row, flush=True)
        sf.write(os.path.join(out, r["place"] + ".ogg"), (x[:12 * R] * db(6)).astype(np.float32), R, format="OGG", subtype="VORBIS")
    print(f"{right} of {len(rows)} places are among the first three guesses;", {k: round(float(np.mean([r[k] for r in rows])), 1) for k in LEVELS}, "% of the words lost on average")
    json.dump(rows, open(os.path.join(out, "check.json"), "w"), indent=1)


if __name__ == "__main__":
    main()
