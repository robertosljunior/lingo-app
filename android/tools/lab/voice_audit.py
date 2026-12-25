"""Where does a voice of the app lose its naturalness? One thing is changed at a time (V05-04).

usage: python voice_audit.py say <person> <folder of the packs> <british.txt> <american.txt> <out folder>
       python voice_audit.py score <folder of say> <parakeet folder> <out.json>
       python voice_audit.py table <folder with *.json>

"say" speaks the frozen lines of data/voice_lines.tsv with the settings of the app, read from Voices.kt, and then again
with a single change: the pauses left as the voice made them, whole sentences read as sentences and not word by word,
the weights before they were made small, other amounts of chance, no tuning of the throat, slowing down by the voice
itself or by the player. "score" asks a network that was taught by listeners how natural each clip sounds, whether the
words are understood, and measures pauses, pace and melody. "table" compares every change with the app, line by line.

The numbers only tell where to listen first. They approve nothing: that is for people, see docs/android-next/evidence.
"""
from __future__ import annotations

import glob
import json
import os
import re
import subprocess
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)

PACKS = {
    "ENGLAND": ("en_GB-vctk-medium", "british"), "NORTH": ("en_GB-northern_english_male-medium", "british"), "ELDER": ("en_GB-cori-medium", "british"), "IRELAND": ("en_GB-jenny_dioco-medium", "british"),
    "SCOTLAND": ("en_GB-alba-medium", "british"), "AMERICA": ("en_US-libritts_r-medium", "american"), "WORLD": ("en_US-arctic-medium", "american"),
}
KOTLIN = os.path.join(HERE, "..", "..", "app", "src", "main", "kotlin", "app", "lingo", "speak", "speech", "Voices.kt")


def cast():
    """Who speaks with what, from the code of the app itself."""
    text, out = open(KOTLIN, encoding="utf8").read(), {}
<<<<<<< HEAD
    for who, number, gain in re.findall(r'"(\w+)" to Throat\.Recording\((\d+), ([\d.]+)f[,)]', text):
=======
    for who, number, gain in re.findall(r'"(\w+)" to Throat\.Recording\((\d+), ([\d.]+)f[^)]*\)', text):
>>>>>>> pos05/p0-voice-faces
        out[who] = {"kind": "pocket", "number": int(number), "gain": float(gain)}
    for who, pack, sid, rest in re.findall(r'"(\w+)" to Throat\.Speaker\(Pack\.(\w+), (\d+)([^)]*)\)', text):
        v = dict(re.findall(r"(\w+) = ([\d.]+)f", rest))
        out[who] = {"kind": "piper", "pack": pack, "sid": int(sid), **{k: float(v.get(k, d)) for k, d in (("pitch", 1), ("pace", 1), ("gain", 1), ("shake", 0))}}
    assert len(out) == 20, len(out)
    return out


def tremble(x, rate, depth):
    """The same sway as Tremble in Voices.kt."""
    if not depth:
        return x
    n = np.arange(len(x))
    slow = 2 * np.pi * .7 * n / rate
    angle = np.cumsum(2 * np.pi * (5 + .6 * np.sin(slow)) / rate)
    reach = depth * rate / (2 * np.pi * 5)
    at = np.clip(n - 1 - reach * (1 + np.sin(angle)), 0, max(0, len(x) - 2))
    k = at.astype(int)
    return (x[k] * (1 - (at - k)) + x[np.minimum(k + 1, len(x) - 1)] * (at - k)) * (1 + 6 * depth * np.sin(angle + 1))


def sentences(text):
    """Cut where the library cuts: after . ! ? ; :"""
    return [s.strip() for s in re.findall(r"[^.!?;:]*[.!?;:]?", text) if re.search(r"[A-Za-z]", s)]


class Reader:
    """Whole sentences in the marks the voices learned from. Only in the laboratory: the app carries no phonemiser."""

    def __init__(self, voice):
        import espeakng_loader
        from phonemizer.backend import EspeakBackend
        from phonemizer.backend.espeak.wrapper import EspeakWrapper
        EspeakWrapper.set_library(espeakng_loader.get_library_path())
        EspeakWrapper.set_data_path(espeakng_loader.get_data_path())
        self.say = EspeakBackend(voice, preserve_punctuation=True, with_stress=True, language_switch="remove-flags")

    def __call__(self, parts):
        from phonemizer.separator import Separator
        return [[ord(c) for c in p.strip()] for p in self.say.phonemize(parts, separator=Separator(phone="", word=" ", syllable=""), strip=True)]


class Piper:
    def __init__(self, folder, words, noise, w):
        import sherpa_onnx as so
        self.so = so
        self.tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, vits=so.OfflineTtsVitsModelConfig(
            model=glob.glob(os.path.join(folder, "*.onnx"))[0], tokens=os.path.join(folder, "tokens.txt"), lexicon=words, noise_scale=noise, noise_scale_w=w))))

    def __call__(self, text, sid, speed, silence, marks=None):
        g = self.so.GenerationConfig()
        g.sid, g.speed, g.silence_scale = sid, speed, silence
        if marks:
            g.phoneme_codepoints = marks
        o = self.tts.generate(text, g)
        return np.asarray(o.samples, np.float64), o.sample_rate


def spoken(x, rate):
    """A sentence without the silence around it, with soft edges."""
    hop = rate // 100
    e = 10 * np.log10(np.square(x[:len(x) // hop * hop]).reshape(-1, hop).mean(1) + 1e-10)
    on = np.flatnonzero(e > max(np.percentile(e, 90) - 30, np.percentile(e, 3) + 5))
    y = x[max(0, on[0] - 3) * hop:(on[-1] + 5) * hop].copy()
    n = 3 * hop
    y[:n] *= np.linspace(0, 1, n)
    y[-n:] *= np.linspace(1, 0, n)
    return y


def stretched(x, rate, speed, folder):
    """What Android does with another speed: Sonic, the very library of its player."""
    import soundfile as sf
    a, b = os.path.join(folder, "a.wav"), os.path.join(folder, "b.wav")
    sf.write(a, np.clip(x, -1, 1), rate, subtype="PCM_16")
    subprocess.run(["sonic", "-s", str(speed), a, b], check=True, capture_output=True)
    y, r = sf.read(b)
    return y, r


def say(who, packs, british, american, out):
    import soundfile as sf
    os.makedirs(out, exist_ok=True)
    v = cast()[who]
    rows = [dict(zip(("id", "set", "kind", "text"), l.rstrip("\n").split("\t"))) for l in open(os.path.join(HERE, "data", "voice_lines.tsv"), encoding="utf8")][1:]
    rows = [r for r in rows if r["set"] == "dev"]
    clips = []

    def keep(arm, r, x, rate, gain=v["gain"]):
        loud = np.abs(x * gain)
        assert "/" not in arm
        name = f"{arm}--{r['id']}.flac"
        sf.write(os.path.join(out, name), np.clip(x * gain, -1, 1), int(rate), subtype="PCM_16")
        clips.append({"who": who, "arm": arm, "id": r["id"], "kind": r["kind"], "text": r["text"], "file": name, "clipped": float((loud > 1).mean())})

    if v["kind"] == "piper":
        name, words = PACKS[v["pack"]]
        words = british if words == "british" else american
        small, full = (os.path.join(packs, f"vits-piper-{name}{q}") for q in ("-int8", ""))
        voice = json.load(open(glob.glob(os.path.join(small, "*.onnx.json"))[0], encoding="utf8"))
        # Dorothy's voice learned from eSpeak's plain "en", which is its British English under another name.
        read = Reader({"en": "en-gb"}.get(voice["espeak"]["voice"], voice["espeak"]["voice"]))
        whole = {r["id"]: read(sentences(r["text"])) for r in rows}
        line = {r["id"]: read([r["text"]]) for r in rows}
        json.dump({r["id"]: ["".join(map(chr, p)) for p in whole[r["id"]]] for r in rows}, open(os.path.join(out, "marks.json"), "w"), ensure_ascii=False, indent=0)
        sid, pitch, pace, shake = v["sid"], v["pitch"], v["pace"], v["shake"]
        app = Piper(small, words, .6, .75)

        def arm(title, tts, silence=.2, marks=None, pitch=pitch, pace=pace, shake=shake, slow=1.0, gap=None):
            for r in rows:
                if gap is None:
                    x, rate = tts(r["text"], sid, pace * slow / pitch, silence, marks[r["id"]] if marks else None)
                else:
                    # Sentence by sentence, with the time in between that a person takes.
                    parts, made = sentences(r["text"]), []
                    for k, part in enumerate(parts):
                        x, rate = tts(part, sid, pace * slow / pitch, silence, [marks[r["id"]][k]] if marks else None)
                        made.append(spoken(x, rate))
                    hole = np.zeros(int(gap * rate * pitch))
                    x = np.concatenate([q for m in made for q in (m, hole)][:-1])
                yield title, r, tremble(x, round(rate * pitch), shake), round(rate * pitch)

        def run(*a, **k):
            for title, r, x, rate in arm(*a, **k):
                keep(title, r, x, rate)

        run("app", app)
        run("app again", app)  # how much two readings of the same differ by chance alone
        run("pauses", app, silence=1.0)
        run("breaks", app, silence=1.0, gap=.35)
        run("sentence", app, marks=whole)
        run("pauses+sentence", app, silence=1.0, marks=whole)
        run("pauses+one breath", app, silence=1.0, marks=line)
        if pitch != 1:
            run("no pitch", app, pitch=1.0)
        if shake:
            run("no shake", app, shake=0.0)
        if pace != 1:
            run("no pace", app, pace=1.0)
        # The learner's speed: the player stretches what was said, or the voice itself speaks more slowly.
        for speed in (.88, .72):
            for title, r, x, rate in arm("x", app):
                keep(f"player {speed}", r, *stretched(x * v["gain"], rate, speed, out), gain=1.0)
            run(f"voice {speed}", app, slow=speed)
        for noise, w in ((.333, .333), (.667, .8), (.8, .9)):
            run(f"chance {noise} {w}", Piper(small, words, noise, w))
        # As fast as people talk to each other, and no faster.
        said = [c for c in clips if c["arm"] == "app"]
        rate = 60 * sum(len(c["text"].split()) for c in said) / sum(pauses(*sf.read(os.path.join(out, c["file"])))[1] for c in said)
        calm = float(np.clip(165 / rate, .5, 1.0))
        print(who, "says", round(rate), "words a minute in the app; calm is", round(calm, 2), flush=True)
        run("calm", app, silence=1.0, slow=calm, gap=.35)
        run("calm+sentence", app, silence=1.0, slow=calm, gap=.35, marks=whole)
        run("calm+chance .333", Piper(small, words, .333, .333), silence=1.0, slow=calm, gap=.35)
        app = None
        big = Piper(full, words, .6, .75)
        run("large weights", big)
        run("calm+sentence+large", big, silence=1.0, slow=calm, gap=.35, marks=whole)
    else:
        import sherpa_onnx as so
        ref = {0: "grace", 1: "marcus"}[v["number"]]
        x0, sr = sf.read(os.path.join(packs, "refs", f"{ref}.wav"), dtype="float32")

        def pocket(folder):
            j = lambda n: glob.glob(os.path.join(folder, n))[0]  # noqa: E731
            return so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, pocket=so.OfflineTtsPocketModelConfig(
                lm_flow=j("lm_flow*.onnx"), lm_main=j("lm_main*.onnx"), encoder=j("encoder*.onnx"), decoder=j("decoder*.onnx"), text_conditioner=j("text_conditioner.onnx"), vocab_json=j("vocab.json"), token_scores_json=j("token_scores.json")))))

        def run(title, tts, steps=5, **extra):
            for r in rows:
                g = so.GenerationConfig()
                g.reference_audio, g.reference_sample_rate, g.num_steps, g.silence_scale = x0, sr, steps, 1.0
                g.extra = {"max_frames": "280", **{k: str(q) for k, q in extra.items()}}
                o = tts.generate(r["text"], g)
                keep(title, r, np.asarray(o.samples, np.float64), o.sample_rate)

        small = pocket(glob.glob(os.path.join(packs, "sherpa-onnx-pocket-tts-int8*"))[0])
        run("app", small)
        run("app again", small)
        for t in (.4, .55, .85):
            run(f"warmth {t}", small, temperature=t)
        for s in (1, 2, 10):
            run(f"steps {s}", small, steps=s)
        run("sentences together", small, min_char_in_sentence=400, max_char_in_sentence=400)
        for speed in (.88, .72):
            for c in [c for c in clips if c["arm"] == "app"]:
                x, rate = sf.read(os.path.join(out, c["file"]))
                keep(f"player {speed}", c, *stretched(x, rate, speed, out), gain=1.0)
        small = None
        run("large weights", pocket(glob.glob(os.path.join(packs, "sherpa-onnx-pocket-tts-2*"))[0]))
    for f in ("a.wav", "b.wav"):
        if os.path.exists(os.path.join(out, f)):
            os.remove(os.path.join(out, f))
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)
    print(who, len(clips), "clips", flush=True)


def norm(s):
    return re.sub(r"\s+", " ", re.sub(r"[^a-z' ]+", " ", s.lower().replace("’", "'"))).strip().split()


def edit(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1]


def pauses(x, rate):
    """Silences of 80 ms and more inside a clip, and how long it speaks, in seconds. Some voices bring the noise of their room."""
    hop = rate // 100
    e = 10 * np.log10(np.square(x[:len(x) // hop * hop]).reshape(-1, hop).mean(1) + 1e-10)
    if len(e) < 10:
        return [], len(x) / rate
    limit = max(np.percentile(e, 90) - 30, np.percentile(e, 3) + 5)
    on = np.flatnonzero(e > limit)
    out, run = [], 0
    for k in range(on[0], on[-1] + 1):
        if e[k] <= limit:
            run += 1
        else:
            if run >= 8:
                out.append(run / 100)
            run = 0
    return out, (on[-1] + 1 - on[0]) / 100


def score(folder, parakeet, out):
    import sherpa_onnx as so
    import soundfile as sf
    import torch
    from scipy.signal import resample_poly

    import prosody
    g = lambda p: glob.glob(os.path.join(parakeet, p))[0]  # noqa: E731
    asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"), num_threads=os.cpu_count() or 2, model_type="nemo_transducer")
    mos = torch.hub.load("tarepan/SpeechMOS:v1.2.0", "utmos22_strong", trust_repo=True, skip_validation=True)
    clips = json.load(open(os.path.join(folder, "clips.json")))
    for c in clips:
        x, rate = sf.read(os.path.join(folder, c["file"]))
        y = resample_poly(x, 16000 // np.gcd(16000, rate), rate // np.gcd(16000, rate)).astype(np.float32)
        y = y / max(1e-3, np.abs(y).max()) * .8
        with torch.no_grad():
            c["natural"] = round(float(mos(torch.from_numpy(y)[None], 16000)[0]), 3)
        s = asr.create_stream()
        s.accept_waveform(16000, y)
        asr.decode_stream(s)
        c["heard"], c["words"] = s.result.text, len(norm(c["text"]))
        c["wrong"] = edit(norm(c["text"]), norm(c["heard"]))
        p, long = pauses(y.astype(np.float64), 16000)
        c["pauses"], c["seconds"] = p, long
        h = prosody.track(y)[0]
        h = h[h > 0]
        c["melody"] = round(float(np.std(12 * np.log2(h / np.median(h)))), 2) if len(h) > 10 else None
        c["hz"] = round(float(np.median(h)), 1) if len(h) > 10 else None
    json.dump(clips, open(out, "w"), indent=0)
    print(len(clips), "scored")


def table(folder):
    rows = [c for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for c in json.load(open(f))]
    rng = np.random.default_rng(1)
    base = {(c["who"], c["id"]): c for c in rows if c["arm"] == "app"}
    people = sorted({c["who"] for c in rows})

    def line(title, some):
        """Paired with the app, line by line; the interval draws people and lines again."""
        d = {}
        for c in some:
            d.setdefault(c["who"], []).append(c["natural"] - base[c["who"], c["id"]]["natural"])
        if not d:
            return
        many = [np.mean([rng.choice(d[w], len(d[w])).mean() for w in rng.choice(list(d), len(d))]) for _ in range(2000)]
        lo, hi = np.quantile(many, (.025, .975))
        one = np.concatenate([d[w] for w in d])
        inside = [p for c in some for p in c["pauses"]]
        wer = sum(c["wrong"] for c in some) / sum(c["words"] for c in some)
        pace = sum(c["words"] for c in some) / sum(c["seconds"] for c in some) * 60
        mel = np.mean([c["melody"] for c in some if c["melody"] is not None])
        print(f"  {title:22s} {np.mean([c['natural'] for c in some]):5.2f}  {np.mean([np.mean(v) for v in d.values()]):+.3f} [{lo:+.3f} {hi:+.3f}]  better in {np.mean(one > 0):4.0%}   words wrong {wer:5.1%}   {pace:3.0f} words a minute   "
              f"pauses {len(inside) / len(some):.2f} a line, middle {1000 * np.median(inside) if inside else 0:.0f} ms, over 250 ms {np.mean([p > .25 for p in inside]) if inside else 0:4.0%}   melody {mel:.1f}   cut {np.mean([c['clipped'] for c in some]):.3%}")

    arms = list(dict.fromkeys(c["arm"] for c in rows))
    for kind, title in (("piper", "EIGHTEEN VOICES THAT READ A WORD LIST"), ("pocket", "TWO VOICES THAT READ LETTERS")):
        names = [w for w in people if cast()[w]["kind"] == kind]
        if not names:
            continue
        print(f"\n{title}: {', '.join(names)}\n  change                 natural  against the app [95%]")
        for a in arms:
            line(a, [c for c in rows if c["arm"] == a and c["who"] in names])
        print("  by kind of line:")
        for k in dict.fromkeys(c["kind"] for c in rows):
            for a in (("app", "calm", "calm+sentence", "calm+sentence+large") if kind == "piper" else ("app", "sentences together")):
                line(f"{k}: {a}", [c for c in rows if c["arm"] == a and c["kind"] == k and c["who"] in names])
    print("\nPERSON BY PERSON")
    for w in people:
        print(w)
        for a in arms:
            line(a, [c for c in rows if c["arm"] == a and c["who"] == w])


if __name__ == "__main__":
    a = sys.argv[1:]
    {"say": lambda: say(*a[1:6]), "score": lambda: score(*a[1:4]), "table": lambda: table(a[1])}[a[0]]()
