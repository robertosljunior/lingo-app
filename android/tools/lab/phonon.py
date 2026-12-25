"""Phonon 31M (gradium/phonon-31m-en, Apache-2.0) with ONNX Runtime alone, as the app runs it: the reference for the Kotlin port.

usage: python phonon.py fetch <folder> [voice id ...]      the two graphs, the tokenizer and some voices, at a fixed revision
       python phonon.py say <folder> <voice id> <out.wav> <text>
       python phonon.py golden <folder> <out.json>         numbers that the Kotlin port has to repeat

The conversion is onnx-community/phonon-31m-en-ONNX. Its streaming graphs are used (revision STREAM): the first sound comes
after one frame of 80 ms, and not after the whole sentence. A voice is 125 frames of 512 numbers, heard once; every
sentence starts from the state it leaves behind.
"""
from __future__ import annotations

import json
import os
import re
import sys
import unicodedata
import urllib.request

import numpy as np

REPO = "https://huggingface.co/onnx-community/phonon-31m-en-ONNX/resolve"
STREAM = "4f0cda7c60dddb4862d0e68ff9ff60c32ffdc9f4"
VOICES = "56191e76bdb2564dc2e3eef862504172abf748a4"
FILES = ["onnx/flow_lm.onnx", "onnx/flow_lm_q4.onnx", "onnx/flow_lm_q4.onnx_data", "onnx/mimi_decoder.onnx", "tokenizer.json", "config.json"]
RATE, FRAME, LATENT = 24000, 1920, 32
END, WARMTH = 4.0, .3
# The model reads up to fifty pieces at a time; longer lines are cut at the end of a sentence, then at a comma.
MOST = 50
KEPT = set("àáâãäçèéêëíîïñóôõöùúûüÀÁÂÃÄÇÈÉÊËÍÎÏÑÓÔÕÖÙÚÛÜ")


def fetch(folder, voices=()):
    for f, rev in [(f, STREAM) for f in FILES] + [(f"voices/{v}.bin", VOICES) for v in voices] + [("voices/voices.jsonl", VOICES)]:
        to = os.path.join(folder, f)
        if not os.path.exists(to):
            os.makedirs(os.path.dirname(to), exist_ok=True)
            urllib.request.urlretrieve(f"{REPO}/{rev}/{f}", to + ".part")
            os.replace(to + ".part", to)


class Pieces:
    """SentencePiece unigram, the likeliest way to cut a text into pieces of the vocabulary; what no piece covers goes byte by byte."""

    def __init__(self, path):
        t = json.load(open(path, encoding="utf8"))
        assert t["model"]["type"] == "Unigram"
        self.table = {p: (i, s) for i, (p, s) in enumerate(t["model"]["vocab"])}
        self.unknown = t["model"]["unk_id"]
        self.longest = max(map(len, self.table))
        self.floor = min(s for _, s in self.table.values()) - 10

    def __call__(self, text):
        x = "▁" + text.replace(" ", "▁")
        best = [(0.0, 0, None)] + [(-1e18, 0, None)] * len(x)
        for i in range(len(x)):
            if best[i][0] <= -1e17:
                continue
            for n in range(1, min(self.longest, len(x) - i) + 1):
                got = self.table.get(x[i:i + n])
                if got and best[i][0] + got[1] > best[i + n][0]:
                    best[i + n] = (best[i][0] + got[1], i, got[0])
            if x[i] not in self.table and best[i][0] + self.floor > best[i + 1][0]:
                best[i + 1] = (best[i][0] + self.floor, i, None)
        out, i = [], len(x)
        while i:
            _, a, k = best[i]
            out.append([k] if k is not None else [self.table.get(f"<0x{b:02X}>", (self.unknown,))[0] for b in x[a:i].encode()])
            i = a
        return [k for q in reversed(out) for k in q]


def tidy(text):
    """As the tokenizer that comes with the model prepares English: plain quotes and letters, a comma where ; : ( ) stood, a
    capital at the beginning and an end at the end."""
    t = text.translate({0x2018: "'", 0x2019: "'", 0x201C: '"', 0x201D: '"', 0x2026: ".", 0x2013: " ", 0x2014: " "})
    # Letters of its other languages stay as they are: they are in its alphabet.
    t = "".join(c if c < "" or c in KEPT else "".join(q for q in unicodedata.normalize("NFD", c) if unicodedata.category(q) != "Mn") for c in unicodedata.normalize("NFC", t))
    t = re.sub(r"(?<!\S):|:(?!\S)|[;()]", ", ", t)
    t = re.sub(r"(?:\s|[!()*,\-./:;<=>?\[\]\\^_`{|}~]|(?<![0-9])\$)+(?=[.,])", "", t)
    t = re.sub(r"\s+", " ", t).strip()
    t = re.sub(r"(?<=[.!?,;])'$", "", re.sub(r'"+$', "", t)).strip()
    t = t[:1].upper() + t[1:]
    return t + "." if t and t[-1].isalnum() else t


class Phonon:
    def __init__(self, folder, kind="q4", threads=0):
        import onnxruntime as ort
        o = ort.SessionOptions()
        if threads:
            o.intra_op_num_threads = threads
        flow = {"fp32": "flow_lm", "q4": "flow_lm_q4"}[kind]
        self.flow = ort.InferenceSession(os.path.join(folder, "onnx", flow + ".onnx"), o, providers=["CPUExecutionProvider"])
        self.mimi = ort.InferenceSession(os.path.join(folder, "onnx", "mimi_decoder.onnx"), o, providers=["CPUExecutionProvider"])
        self.pieces = Pieces(os.path.join(folder, "tokenizer.json"))
        self.folder, self.heard = folder, {}
        self.names = [i.name for i in self.flow.get_inputs() if i.name.startswith("past")]
        self.flow_out = [o.name for o in self.flow.get_outputs()]
        self.mimi_out = [o.name for o in self.mimi.get_outputs()]
        self.quiet = {i.name: np.zeros([d if isinstance(d, int) else 0 for d in i.shape], np.int64 if "int64" in i.type else np.float32) for i in self.mimi.get_inputs() if i.name != "latent"}

    def step(self, past, text=(), voice=None, latent=None, noise=None, delta=0.0):
        f = {"text_ids": np.array([text], np.int64).reshape(1, -1), "voice_latents": np.zeros((1, 512, 0), np.float32) if voice is None else voice,
             "latent": np.zeros((1, 0, LATENT), np.float32) if latent is None else latent, "noise": np.zeros((1, LATENT), np.float32) if noise is None else noise,
             "num_speakers": np.array([1], np.int64), "duration_delta": np.array([delta], np.float32), **past}
        r = dict(zip(self.flow_out, self.flow.run(None, f)))
        return r["latent_out"], float(r["eos_logit"][0, 0]), {k.replace("present.", "past_key_values."): v for k, v in r.items() if k.startswith("present")}

    def voice(self, name, delta=0.0):
        if (name, delta) not in self.heard:
            v = np.fromfile(os.path.join(self.folder, "voices", name + ".bin"), np.float32).reshape(1, 512, -1)
            self.heard[name, delta] = self.step({n: np.zeros((1, 8, 0, 64), np.float32) for n in self.names}, voice=v, delta=delta)[2]
        return self.heard[name, delta]

    def parts(self, text):
        """Whole sentences together as long as they fit; a sentence that is too long is cut at a comma."""
        out = []
        for s in re.findall(r"[^.!?]*[.!?]+[\"')]*\s*|[^.!?]+$", tidy(text)):
            for q in ([s] if len(self.pieces(s)) <= MOST else re.findall(r"[^,;:]*[,;:]\s*|[^,;:]+$", s)):
                if out and len(self.pieces((out[-1] + q).strip())) <= MOST:
                    out[-1] += q
                else:
                    out.append(q)
        return [t for t in (tidy(q) for q in out) if any(c.isalnum() for c in t)]

    def stream(self, text, voice, rng=None, warmth=WARMTH, after=None, delta=0.0):
        """24 kHz sound, 80 ms at a time. [delta] is how much time to take: -0.3 is quick, 0.3 calm, 1 slow. The model was taught
        with it, so whole pauses and vowels grow, and nothing is stretched afterwards."""
        rng = rng or np.random.default_rng()
        for part in self.parts(text):
            ids = self.pieces(part)
            _, _, past = self.step(self.voice(voice, delta), text=ids, delta=delta)
            codec, latent, left = dict(self.quiet), np.full((1, 1, LATENT), np.nan, np.float32), None
            for _ in range(int(np.ceil((len(ids) / (3 if delta <= 0 else 2) + 2) * 12.5))):
                latent, end, past = self.step(past, latent=latent, noise=(rng.standard_normal((1, LATENT)) * np.sqrt(warmth)).astype(np.float32), delta=delta)
                r = dict(zip(self.mimi_out, self.mimi.run(None, {"latent": latent, **codec})))
                codec = {k.replace("present.", "past_key_values.", 1) if re.match(r"present\.\d", k) else k.replace("present_", "past_", 1): v for k, v in r.items() if k != "audio"}
                yield r["audio"].ravel()
                if left is None and end > END:
                    left = after if after is not None else 3 if len(part.split()) <= 4 else 1
                if left is not None:
                    if left == 0:
                        break
                    left -= 1

    def __call__(self, text, voice, **k):
        return np.concatenate(list(self.stream(text, voice, **k)))


def golden(folder, out):
    """Without chance, so that another program can be compared number by number."""
    p = Phonon(folder, "q4")
    v = sorted(f[:-4] for f in os.listdir(os.path.join(folder, "voices")) if f.endswith(".bin"))[0]
    texts = ["Hello from Lingo.", "I can't go; it's 8:15, isn't it?", "So, Zoë said “what?” and we laughed. Then the lights went out."]
    cases = [{"text": t, "parts": p.parts(t), "ids": [p.pieces(q) for q in p.parts(t)]} for t in texts]
    x = p(texts[0], v, warmth=0)
    json.dump({"voice": v, "cases": cases, "frames": len(x) // FRAME, "loudness": [round(float(np.sqrt((q ** 2).mean())), 4) for q in x.reshape(-1, FRAME)]}, open(out, "w"), indent=1)


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "fetch":
        fetch(a[1], a[2:])
    elif a[0] == "say":
        import soundfile as sf
        fetch(a[1], [a[2]])
        sf.write(a[3], Phonon(a[1])(a[4], a[2]), RATE)
    else:
        golden(a[1], a[2])
