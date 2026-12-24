"""Qwen3-TTS in the laboratory: what the official models can do, and the reference for the Kotlin port (V05-09, V05-10).

usage: python qwen.py fetch <pack folder> [int4|int8 ...] [encoders]     the converted 0.6B Base, at a fixed revision, every file checked
       python qwen.py design <folder of the 1.7B VoiceDesign> <out folder> [id ...]       an invented voice for each person
       python qwen.py encode <pack folder> <folder with id.wav and id.txt> <out folder>   what the model needs of a voice
       python qwen.py golden <pack folder> <folder of voices> <weights> <out.json>        without chance, for the Kotlin port to repeat
       python qwen.py fixture <merges.txt> <out.json>                                     a little tokenizer for the tests
       python qwen.py official <arm> <model folder> <out folder>                          the frozen lines with the official programme
       python qwen.py table <folder with scores> [speeds.txt ...]

The conversion is Yofardev/qwen3-tts-0.6b-base-onnx (Apache-2.0) of Qwen/Qwen3-TTS-12Hz-0.6B-Base (Apache-2.0, Alibaba Qwen team).
How the prompt is put together follows tools/export/pipeline.py of YofarDev/qwen3_tts_flutter (Apache-2.0).
Every voice made here is invented from a description; nobody was recorded for it, and nobody is imitated.
"""
from __future__ import annotations

import glob
import hashlib
import json
import os
import struct
import sys
import urllib.request

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

REPO = "https://huggingface.co/Yofardev/qwen3-tts-0.6b-base-onnx/resolve/6022d84331574fd74994d253b77702492743fb42/"
SHARED = [
    ("config.json", 1264, "2cc8bf82a3b269ae51ff7eab681d4d2396a7c65e6bda7d9f96dc069f2e600cea"),
    ("tokenizer/merges.txt", 1671839, "599bab54075088774b1733fde865d5bd747cbcc7a547c5bc12610e874e26f5e3"),
    ("text_embeddings.q8", 156190220, "6a21d229cb6d5f6172b6b6124937bd199866472eed87137059ea723d2a29e67d"),
    ("codec_embeddings.bin", 524288, "9f687a006568c4fdf23ad03443fa9ef83c8c80b5b97c05392d06feef1044548a"),
    ("vocoder.onnx", 231473971, "0a18bef4a7cb3f160d6720a992f2b1fe21ff26c11ab4589a47d79da3e819140a"),
]
WEIGHTS = {
    "int4": [("int4/talker.onnx", 279333288, "bc52d3e9d3407171082b6074f8415d2ccc7e9dd5b109606dd5a5b60bf80d526d"), ("int4/code_predictor.onnx", 143242285, "f333eaa1e11040bbe95b6bb25ef1143760ce643e8e10003201a95bc8d6e59b73")],
    "int8": [("int8/talker.onnx", 459525140, "93ab2175a734bbe665cb9d3cd4127da55517ce4168b92de12557c112481fb9c1"), ("int8/code_predictor.onnx", 187971265, "a86c52c05227384a6eb45c9f022677bdcfa7cf06148363ad69d1992d4398ff41")],
}
ENCODERS = [("speaker_encoder.onnx", 20407518, "9c8fb13ac576b59c5a695f419999cca34cf066f7b3b435638be37744b1b77849"), ("codec_encoder.onnx", 166011959, "a7be42a0ce7fed86c49da3964b1879707fb3df86ae3d7ca87f907cbc63f8f9c1")]


def fetch(folder, *what):
    files = SHARED + [f for w in what if w in WEIGHTS for f in WEIGHTS[w]] + (ENCODERS if "encoders" in what else [])
    for name, size, sha in files:
        to = os.path.join(folder, name)
        os.makedirs(os.path.dirname(to), exist_ok=True)
        if not os.path.exists(to):
            urllib.request.urlretrieve(REPO + name, to + ".part")
            os.replace(to + ".part", to)
        h = hashlib.sha256()
        with open(to, "rb") as f:
            while b := f.read(1 << 22):
                h.update(b)
        assert os.path.getsize(to) == size and h.hexdigest() == sha, name
        print(name, size, flush=True)


# ---- the text, as Qwen2 cuts it

PATTERN = r"(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\r\n\p{L}\p{N}]?\p{L}+|\p{N}| ?[^\s\p{L}\p{N}]+[\r\n]*|\s*[\r\n]+|\s+(?!\S)|\s+"


def letters():
    """How each byte is written in merges.txt, in the order of the vocabulary."""
    first = list(range(0x21, 0x7f)) + list(range(0xa1, 0xad)) + list(range(0xae, 0x100))
    rest = [b for b in range(256) if b not in first]
    return [(b, chr(b)) for b in first] + [(b, chr(256 + i)) for i, b in enumerate(rest)]


def tokenizer(merges):
    from tokenizers import Regex, Tokenizer, models, normalizers, pre_tokenizers
    pairs = [l.rstrip("\n") for l in open(merges, encoding="utf8")]
    pairs = [tuple(l.split(" ")) for l in pairs if l and not l.startswith("#version")]
    vocab = {c: i for i, (_, c) in enumerate(letters())}
    for i, (a, b) in enumerate(pairs):
        vocab[a + b] = 256 + i
    t = Tokenizer(models.BPE(vocab=vocab, merges=pairs, byte_fallback=False))
    t.normalizer = normalizers.NFC()
    t.pre_tokenizer = pre_tokenizers.Sequence([pre_tokenizers.Split(Regex(PATTERN), behavior="isolated", invert=False), pre_tokenizers.ByteLevel(add_prefix_space=False, use_regex=False)])
    return t, pairs


def fixture(merges, out):
    t, pairs = tokenizer(merges)
    texts = ["Hi! It's good to see you.", "I've got two tickets for 8:15, haven't you?", "We'll take it — but it costs £12.50, not more…", "  Two  spaces, and\na new line.\r\n\r\nThen “what?” she said.", "Zoë and José met at the café on Müller Street.",
             "DON'T say that; you're RIGHT, they'D know.", "What do you want to do?", "assistant", "\n", "100% sure :-) ok?!", "Where do you live? I live in Leicester (UK)."]
    byte = dict(letters())
    words = ["".join(byte[b] for b in x.encode()) for x in texts]
    # Every pair that could come up in these texts, with its place in the whole list.
    near = [[i, f"{a} {b}"] for i, (a, b) in enumerate(pairs) if any(a + b in w for w in words)]
    json.dump({"pairs": near, "cases": [{"text": x, "ids": t.encode(x, add_special_tokens=False).ids} for x in texts]}, open(out, "w", encoding="utf8"), ensure_ascii=False)
    print(len(near), "pairs", os.path.getsize(out), "bytes")


# ---- the converted networks, as the phone runs them

class Voice:
    def __init__(self, path, light=False):
        with open(path, "rb") as f:
            assert f.read(4) == b"QVOX"
            meta = json.loads(f.read(struct.unpack("<I", f.read(4))[0]))
            h, n = meta["hidden"], meta["frames"]
            self.speaker = np.frombuffer(f.read(4 * h), "<f4")
            self.codes = np.frombuffer(f.read(2 * n * 16), "<i2").reshape(n, 16).astype(np.int64)
            self.rows = np.frombuffer(f.read(4 * n * h), "<f4").reshape(n, h)
        self.words = meta["ref_text"]
        if light:
            self.codes, self.rows, self.words = self.codes[:0], self.rows[:0], ""


def keep(path, name, speaker, words, codes, rows):
    meta = json.dumps({"name": name, "description": "", "language": "english", "ref_text": words, "frames": len(codes), "hidden": len(speaker)}).encode()
    with open(path, "wb") as f:
        f.write(b"QVOX" + struct.pack("<I", len(meta)) + meta + speaker.astype("<f4").tobytes() + codes.astype("<i2").tobytes() + rows.astype("<f4").tobytes())


class Pack:
    def __init__(self, folder, weights, threads=0):
        import onnxruntime as ort
        self.c = json.load(open(os.path.join(folder, "config.json")))
        self.tok, _ = tokenizer(os.path.join(folder, "tokenizer", "merges.txt"))
        raw = np.memmap(os.path.join(folder, "text_embeddings.q8"), np.uint8, "r")
        n, h = struct.unpack("<II", bytes(raw[4:12]))
        self.scale, self.table = np.frombuffer(raw[12:12 + 4 * n], "<f4"), np.frombuffer(raw[12 + 4 * n:], np.int8).reshape(n, h)
        self.special = np.fromfile(os.path.join(folder, "codec_embeddings.bin"), "<f4").reshape(-1, h)
        o = ort.SessionOptions()
        o.intra_op_num_threads = threads
        s = lambda f: ort.InferenceSession(os.path.join(folder, f), o, providers=["CPUExecutionProvider"])  # noqa: E731
        self.talker, self.finer, self.voice = s(f"{weights}/talker.onnx"), s(f"{weights}/code_predictor.onnx"), s("vocoder.onnx")

    def text(self, ids):
        ids = np.asarray(ids, np.int64)
        return self.table[ids].astype(np.float32) * self.scale[ids][:, None]

    def sound(self, i):
        return self.special[i - self.c["codec_special_offset"]]

    def prompt(self, line, v):
        c, ids = self.c, lambda x: self.tok.encode(x, add_special_tokens=False).ids
        begin, end, nothing = self.text([c["tts_bos_token_id"], c["tts_eos_token_id"], c["tts_pad_token_id"]])
        steer = [self.sound(c[k]) for k in ("codec_think_id", "codec_think_bos_id")] + [self.sound(c["codec_language_id"]["english"]), self.sound(c["codec_think_eos_id"]), v.speaker, self.sound(c["codec_pad_id"])]
        rows = list(self.text([151644] + ids("assistant") + ids("\n"))) + [s + (begin if i == len(steer) - 1 else nothing) for i, s in enumerate(steer)]
        words = list(self.text(ids(line))) + [end]
        if len(v.codes) == 0:
            return np.stack(rows + [words[0] + self.sound(c["codec_bos_id"])])[None], words[1:], nothing
        words = list(self.text(ids(v.words))) + words
        heard = [self.sound(c["codec_bos_id"])] + list(v.rows)
        return np.stack(rows + [s + (words[i] if i < len(words) else nothing) for i, s in enumerate(heard)])[None], words[len(heard):], nothing

    def greedy(self, line, v, most):
        """The likeliest codes, and nothing else: what two programmes must agree on."""
        c = self.c
        rows, later, nothing = self.prompt(line, v)
        none = np.zeros((c["talker_layers"], 1, c["talker_kv_heads"], 0, c["talker_head_dim"]), np.float32)
        likely, hidden, k, x = self.talker.run(None, {"inputs_embeds": rows.astype(np.float32), "past_keys": none, "past_values": none})
        out, used = [], set()
        while len(out) < most:
            l = likely[0].copy()
            steer = np.arange(len(l) - 1024, len(l))
            l[steer[(steer != c["codec_eos_token_id"]) | (len(out) < 2)]] = -np.inf
            for i in used:
                l[i] = l[i] / 1.05 if l[i] > 0 else l[i] * 1.05
            first = int(l.argmax())
            if first == c["codec_eos_token_id"]:
                break
            used.add(first)
            word = later[len(out)] if len(out) < len(later) else nothing
            codes, step = self.finer.run(None, {"talker_hidden": hidden, "group0": np.array([first]), "text_embed": word[None].astype(np.float32), "rand": np.full(15, .5, np.float32), "temperature": np.array([1e-5], np.float32), "top_k": np.array([1])})
            out.append(codes.astype(int).tolist())
            likely, hidden, k, x = self.talker.run(None, {"inputs_embeds": step, "past_keys": k, "past_values": x})
        return out

    def say(self, codes):
        return self.voice.run(None, {"codes": np.array(codes, np.int64).T[None]})[0][0]


def golden(folder, voices, weights, out):
    p = Pack(folder, weights, os.cpu_count() or 4)
    cases = []
    for name, light in (("grace", True), ("tom", True), ("grace", False)):
        v = Voice(os.path.join(voices, name + ".qvoice"), light)
        for line in ("Well, I was thinking about it, and I'd rather go on Sunday.", "Where do you live?"):
            rows, later, _ = p.prompt(line, v)
            codes = p.greedy(line, v, 60)
            x = p.say(codes)
            cases.append({"voice": name, "light": light, "text": line, "rows": rows.shape[1], "sum": round(float(np.abs(rows.astype(np.float64)).sum()), 5), "later": len(later), "codes": codes, "loudness": [round(float(np.sqrt((q ** 2).mean())), 4) for q in x.reshape(-1, 1920)]})
            print(name, "light" if light else "whole", line, len(codes), "moments", flush=True)
    json.dump(cases, open(out, "w"))


# ---- invented voices

def people():
    rows = [l.rstrip("\n").split("\t") for l in open(os.path.join(HERE, "data", "qwen_people.tsv"), encoding="utf8")]
    return [dict(zip(rows[0], r)) for r in rows[1:]]


def official_model(folder):
    import torch
    from qwen_tts import Qwen3TTSModel
    torch.set_num_threads(os.cpu_count() or 4)
    return Qwen3TTSModel.from_pretrained(folder, device_map="cpu", dtype=torch.float32), torch


def trimmed(x, limit=.01, air=2400):
    on = np.flatnonzero(np.abs(x) > limit)
    return x[max(0, on[0] - air):on[-1] + air] if len(on) else x


def design(model, out, *some):
    """Three tries for each person: which of them is kept is decided by what is understood of it, and how natural it sounds."""
    import soundfile as sf
    os.makedirs(out, exist_ok=True)
    m, torch = official_model(model)
    clips = []
    for p in people():
        if some and p["id"] not in some:
            continue
        for k in range(3):
            torch.manual_seed(100 + k)
            x, rate = m.generate_voice_design(text=p["words"], language="English", instruct=p["like"])
            x = trimmed(np.asarray(x[0], np.float32))
            assert rate == 24000
            name = f"{p['id']}-{k}.wav"
            sf.write(os.path.join(out, name), x[:10 * rate], rate)
            open(os.path.join(out, f"{p['id']}-{k}.txt"), "w", encoding="utf8").write(p["words"])
            clips.append({"who": p["id"], "arm": f"design {k}", "id": "own", "kind": "own", "text": p["words"], "file": name, "first": 0, "made": 0, "long": round(len(x) / rate, 3)})
            print(name, round(len(x) / rate, 1), "s", flush=True)
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"))


def choose(scores, folder, out):
    """The best understood of the three, then the most natural one."""
    import shutil
    os.makedirs(out, exist_ok=True)
    rows = json.load(open(scores))
    for who in dict.fromkeys(r["who"] for r in rows):
        # Longer than ten seconds does not fit the encoder; shorter than three tells too little of a voice.
        mine = [r for r in rows if r["who"] == who]
        best = min(mine, key=lambda r: (not 3 < r["long"] < 10, r["wrong"], -r["natural"]))
        print(who, best["file"], best["long"], "s, wrong", best["wrong"], "natural", best["natural"], "hz", best.get("hz"))
        for e in (".wav", ".txt"):
            shutil.copy(os.path.join(folder, best["file"][:-4] + e), os.path.join(out, who + e))


def encode(folder, wavs, out):
    import onnxruntime as ort
    import soundfile as sf
    os.makedirs(out, exist_ok=True)
    s = lambda f: ort.InferenceSession(os.path.join(folder, f), providers=["CPUExecutionProvider"])  # noqa: E731
    likeness, codec = s("speaker_encoder.onnx"), s("codec_encoder.onnx")
    for f in sorted(glob.glob(os.path.join(wavs, "*.wav"))):
        who = os.path.basename(f)[:-4]
        x, rate = sf.read(f, dtype="float32")
        assert rate == 24000 and len(x) <= 240000, (who, rate, len(x))
        speaker = likeness.run(None, {"audio": x[None]})[0][0]
        pad = np.zeros((1, 240000), np.float32)
        pad[0, :len(x)] = x
        codes, rows = codec.run(None, {"audio": pad})
        n = -(-len(x) // 1920)
        keep(os.path.join(out, who + ".qvoice"), who, speaker, open(f[:-4] + ".txt", encoding="utf8").read(), codes[0, :, :n].T, rows[0, :n])
        print(who, n, "moments", flush=True)


# ---- the official programme

SAME = "Tell me, what did you do on Sunday?"


def official(arm, model, out):
    """Every fourth frozen line. With and without an instruction from the same start, so that only the instruction can make a difference."""
    import soundfile as sf
    from voice_rivals import lines
    os.makedirs(out, exist_ok=True)
    m, torch = official_model(model)
    asks = {"plain": None, "happy": "Speak with great joy and excitement, laughing a little.", "sad": "Speak sadly and very slowly, almost whispering."}
    clips, notes = [], []
    for speaker in ("Ryan", "Aiden"):
        for ask, instruct in asks.items():
            for i, q in enumerate([{"id": "same", "kind": "same", "text": SAME}] + lines("dev")[::4]):
                if ask != "plain" and i > 4:
                    break
                torch.manual_seed(7)
                x, rate = m.generate_custom_voice(text=q["text"], language="English", speaker=speaker, **({"instruct": instruct} if instruct else {}))
                x = np.asarray(x[0], np.float32)
                name = f"{arm}--{speaker}--{ask}--{q['id']}.flac"
                sf.write(os.path.join(out, name), np.clip(x, -1, 1), rate, subtype="PCM_16")
                clips.append({"who": speaker, "arm": f"{arm} {ask}", "id": q["id"], "kind": q["kind"], "text": q["text"], "file": name, "first": 0, "made": 0, "long": round(len(x) / rate, 3)})
                notes.append((speaker, ask, q["id"], len(x), hashlib.sha256(x.tobytes()).hexdigest()[:12]))
        print(speaker, "done", flush=True)
    plain = {(s, i): (n, h) for s, a, i, n, h in notes if a == "plain"}
    for a in ("happy", "sad"):
        some = [(plain[s, i], (n, h)) for s, b, i, n, h in notes if b == a]
        print(f"{arm}: asked to be {a}, {sum(x[1] == y[1] for x, y in some)} of {len(some)} lines came out exactly as without being asked; length {np.mean([y[0] / x[0] for x, y in some]):.2f} times")
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)


def table(folder, *speeds):
    rows = [c for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for c in json.load(open(f))]
    rng = np.random.default_rng(1)
    print("natural: 1 to 5 as a network guesses that listeners would mark it; it tells where to listen first and approves nothing\n")
    for arm in dict.fromkeys(c["arm"] for c in rows):
        some = [c for c in rows if c["arm"] == arm]
        ids = sorted({c["id"] for c in some})
        by = {i: [c["natural"] for c in some if c["id"] == i] for i in ids}
        lo, hi = np.quantile([np.mean([v for i in rng.choice(ids, len(ids)) for v in by[i]]) for _ in range(1000)], (.025, .975))
        hz = [c["hz"] for c in some if c.get("hz")]
        print(f"{arm:34s} {len(some):3d} lines  natural {np.mean([c['natural'] for c in some]):.2f} [{lo:.2f} {hi:.2f}]  words wrong {sum(c['wrong'] for c in some) / sum(c['words'] for c in some):5.1%}  {60 * sum(c['words'] for c in some) / sum(c['seconds'] for c in some):3.0f} wpm"
              f"  pauses {sum(len(c['pauses']) for c in some) / len(some):.2f}  melody {np.mean([c['melody'] for c in some if c['melody'] is not None]):.1f}  {np.median(hz) if hz else 0:.0f} hz"
              + (f"  first {np.median([c['first'] for c in some]):.2f} s, 95% {np.quantile([c['first'] for c in some], .95):.2f}; work for a second of sound {np.median([c['made'] / c['long'] for c in some]):.2f}, 95% {np.quantile([c['made'] / c['long'] for c in some], .95):.2f}" if any(c["made"] for c in some) else ""))
    who = [w for w in dict.fromkeys(c["who"] for c in rows) if len({c["arm"] for c in rows if c["who"] == w}) and w not in ("Ryan", "Aiden")]
    if who:
        print("\nPERSON BY PERSON")
        for w in who:
            print(f"  {w:8s} " + "   ".join(f"{a}: {np.mean([c['natural'] for c in rows if c['who'] == w and c['arm'] == a]):.2f}, {np.mean([c['wrong'] for c in rows if c['who'] == w and c['arm'] == a]):.1f} wrong" for a in dict.fromkeys(c["arm"] for c in rows if c["who"] == w)))
    for f in speeds:
        print("\n" + open(f, encoding="utf8").read())


if __name__ == "__main__":
    a = sys.argv[1:]
    {"fetch": fetch, "design": design, "choose": choose, "encode": encode, "golden": golden, "fixture": fixture, "official": official, "table": table}[a[0]](*a[1:])
