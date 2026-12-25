"""Other voices, next to the ones of the app: the same frozen lines, the same scores, and how fast they are (V05-07).

usage: python voice_rivals.py say <engine> <folder of the models> <british.txt> <american.txt> <out folder> [dev|kept]
       python voice_audit.py score <out folder> <parakeet folder> <out.json>
       python voice_rivals.py table <folder with *.json>
       python voice_rivals.py speed <engine> <folder of the models> <british.txt> <american.txt> <threads>

Each engine plays six parts, so that like is compared with like: a woman and a man from the USA, a woman and a man from
Britain, a child and an old lady. An engine without somebody for a part leaves it out. "now" is the app as it is, "calm" are
the same voices at the pace of people who talk, with their pauses and with as little chance as their makers advise. Everything runs here, on a processor, without a network.
"""
from __future__ import annotations

import glob
import json
import os
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import voice_audit as A  # noqa: E402

PARTS = ("us woman", "us man", "uk woman", "uk man", "child", "old lady")
THREADS = int(os.environ.get("THREADS", 0)) or os.cpu_count() or 2


def app(folder, british, american, calm):
    """Mei, Olivia, Tom, Zoe and Dorothy as the app speaks with them; Marcus has a voice that reads letters."""
    who = {"us woman": "mei", "uk woman": "olivia", "uk man": "tom", "child": "zoe", "old lady": "dorothy"}
    packs, out = {}, {}
    # Words a minute in the app, measured by voice_audit.py; calm is 165, and an old lady takes her time.
    pace = json.loads(os.environ.get("PACE", "{}"))

    def one(name):
        v = A.cast()[name]
        pack, words = A.PACKS[v["pack"]]
        key = v["pack"]
        if key not in packs:
            packs[key] = A.Piper(os.path.join(folder, f"vits-piper-{pack}-int8"), british if words == "british" else american, *((.333, .333) if calm else (.6, .75)))
        tts, slow = packs[key], float(np.clip((145 if name == "dorothy" else 165) / pace.get(name, 250), .5, 1)) if calm else 1.0

        def say(text):
            t = time.time()
            if not calm:
                x, rate = tts(text, v["sid"], v["pace"] / v["pitch"], .2)
                first = time.time() - t
            else:
                made, first = [], None
                for q in A.sentences(text):
                    x, rate = tts(q, v["sid"], v["pace"] * slow / v["pitch"], 1.0)
                    first = first or time.time() - t
                    made += [A.spoken(x, rate), np.zeros(int(.35 * rate * v["pitch"]))]
                x = np.concatenate(made[:-1])
            rate = round(rate * v["pitch"])
            return np.clip(A.tremble(x, rate, v["shake"]) * v["gain"], -1, 1), rate, first, time.time() - t
        return say
    for part, name in who.items():
        out[part] = one(name)
    return out


def phonon(folder, delta, kind="q4"):
    import phonon as F
    who = {"us woman": "4SZHfMpw-p46Ywgs", "us man": "LMDIYE0Oa377Qh6Z", "uk woman": "6PWnV0Nq4wu7RVBT", "uk man": "YyKcxPG7iIgS3jsK", "child": "cXoIXJ2llS8S0WOW", "old lady": "QXNr0SvkukLB4wPq"}
    home = os.path.join(folder, "phonon")
    F.fetch(home, who.values())
    p = F.Phonon(home, kind, THREADS)
    for v in who.values():
        p.voice(v)

    def one(v):
        def say(text):
            t, first, made = time.time(), None, []
            for q in p.stream(text, v, delta=delta):
                first = first or time.time() - t
                made.append(q)
            return np.concatenate(made), F.RATE, first, time.time() - t
        return say
    return {part: one(v) for part, v in who.items()}


def pocket(folder, whole):
    """Grace and Marcus of the app. The published ear hears one second of a recording; "whole" has it repaired to hear all ten."""
    import sherpa_onnx as so
    import soundfile as sf
    from scipy.signal import resample_poly
    d = glob.glob(os.path.join(folder, "sherpa-onnx-pocket-tts-int8*"))[0]
    j = lambda n: glob.glob(os.path.join(d, n))[0]  # noqa: E731
    ear = j("encoder.onnx")
    if whole:
        ear = os.path.join(folder, "encoder-whole.onnx")
        repair(j("encoder.onnx"), ear)
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=THREADS, pocket=so.OfflineTtsPocketModelConfig(
        lm_flow=j("lm_flow*.onnx"), lm_main=j("lm_main*.onnx"), encoder=ear, decoder=j("decoder*.onnx"), text_conditioner=j("text_conditioner.onnx"), vocab_json=j("vocab.json"), token_scores_json=j("token_scores.json")))))

    def one(name):
        x, rate = sf.read(os.path.join(folder, "refs", name + ".wav"), dtype="float32")
        x = resample_poly(x, 24000 // np.gcd(24000, rate), rate // np.gcd(24000, rate)).astype(np.float32)[:240000]
        x = np.pad(x, (0, 240000 - len(x)))

        def say(text, silence=1.0):
            g = so.GenerationConfig()
            g.reference_audio, g.reference_sample_rate, g.silence_scale = x, 24000, silence
            g.extra = {"max_frames": "280"}
            t, first = time.time(), []
            o = tts.generate(text, g, lambda *a: first.append(time.time() - t) or 1)
            return np.asarray(o.samples, np.float64), o.sample_rate, first[0], time.time() - t
        return say
    # The two recordings of VCTK that the app uses are of Americans.
    return {"us woman": one("grace"), "us man": one("marcus")}


def repair(src, dst):
    """The published encoder pads every recording to 24,960 samples, and so cuts it there: 1.04 seconds."""
    import onnx
    from onnx import numpy_helper
    m, n = onnx.load(src), 0
    for q in m.graph.node:
        if q.op_type == "Constant" and q.attribute and q.attribute[0].type == 4:
            a = numpy_helper.to_array(q.attribute[0].t)
            if a.size == 1 and np.issubdtype(a.dtype, np.integer) and int(a.reshape(-1)[0]) == 24960:
                q.attribute[0].t.CopyFrom(numpy_helper.from_array(np.full_like(a, 240000)))
                n += 1
    assert n == 1, n
    onnx.save(m, dst)


def kokoro(folder):
    import sherpa_onnx as so
    d = glob.glob(os.path.join(folder, "kokoro-multi-lang*"))[0]
    j = lambda n: os.path.join(d, n)  # noqa: E731
    make = lambda words: so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=THREADS, kokoro=so.OfflineTtsKokoroModelConfig(  # noqa: E731
        model=j("model.onnx"), voices=j("voices.bin"), tokens=j("tokens.txt"), lexicon=j(words)))))
    us, gb = make("lexicon-us-en.txt"), make("lexicon-gb-en.txt")
    # af_heart, am_michael, bf_emma, bm_george: the best mark of each group in the maker's own list.
    who = {"us woman": (us, 3), "us man": (us, 16), "uk woman": (gb, 21), "uk man": (gb, 26)}

    def one(tts, sid):
        def say(text):
            g = so.GenerationConfig()
            g.sid, g.silence_scale = sid, 1.0
            t, first = time.time(), []
            o = tts.generate(text, g, lambda *a: first.append(time.time() - t) or 1)
            return np.asarray(o.samples, np.float64), o.sample_rate, first[0], time.time() - t
        return say
    return {p: one(*v) for p, v in who.items()}


def supertonic(folder):
    import sherpa_onnx as so
    d = glob.glob(os.path.join(folder, "sherpa-onnx-supertonic*"))[0]
    j = lambda n: glob.glob(os.path.join(d, n))[0]  # noqa: E731
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=THREADS, supertonic=so.OfflineTtsSupertonicModelConfig(
        duration_predictor=j("duration_predictor*.onnx"), text_encoder=j("text_encoder*.onnx"), vector_estimator=j("vector_estimator*.onnx"), vocoder=j("vocoder*.onnx"), tts_json=j("tts.json"), unicode_indexer=j("unicode_indexer.bin"), voice_style=j("voice.bin")))))

    def one(sid):
        def say(text):
            g = so.GenerationConfig()
            g.sid, g.num_steps = sid, 5
            g.extra = {"lang": "en"}
            t, first = time.time(), []
            o = tts.generate(text, g, lambda *a: first.append(time.time() - t) or 1)
            return np.asarray(o.samples, np.float64), o.sample_rate, first[0], time.time() - t
        return say
    return {"us woman": one(0), "us man": one(5)}


def zipvoice(folder):
    """Speaks like a recording whose words are known. Its weights may not be used commercially: only for the laboratory."""
    import sherpa_onnx as so
    import soundfile as sf
    d = glob.glob(os.path.join(folder, "sherpa-onnx-zipvoice-distill*"))[0]
    j = lambda n: glob.glob(os.path.join(d, "**", n), recursive=True)[0]  # noqa: E731
    vocoder = (glob.glob(os.path.join(d, "voc*.onnx")) + glob.glob(os.path.join(folder, "voc*.onnx")))[0]
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=THREADS, zipvoice=so.OfflineTtsZipvoiceModelConfig(tokens=j("tokens.txt"), encoder=j("encoder*.onnx"), decoder=j("decoder*.onnx"), vocoder=vocoder, lexicon=j("lexicon.txt")))))
    # Sentence 23 of the VCTK corpus, which both of them read.
    words = "If the red of the second bow falls upon the green of the first, the result is to give a bow with an abnormally wide yellow band, since red and green light when mixed form yellow."

    def one(name):
        x, rate = sf.read(os.path.join(folder, "refs", name + ".wav"), dtype="float32")

        def say(text):
            g = so.GenerationConfig()
            g.reference_audio, g.reference_sample_rate, g.reference_text, g.num_steps, g.silence_scale = x, rate, words, 4, 1.0
            t, first = time.time(), []
            o = tts.generate(text, g, lambda *a: first.append(time.time() - t) or 1)
            return np.asarray(o.samples, np.float64), o.sample_rate, first[0] if first else time.time() - t, time.time() - t
        return say
    return {"us woman": one("grace"), "us man": one("marcus")}


ENGINES = {
    "now": lambda f, b, a: app(f, b, a, False), "calm": lambda f, b, a: app(f, b, a, True),
    "phonon": lambda f, b, a: phonon(f, 0.0), "phonon calm": lambda f, b, a: phonon(f, .3), "phonon whole": lambda f, b, a: phonon(f, 0.0, "fp32"),
    "pocket now": lambda f, b, a: pocket(f, False), "pocket repaired": lambda f, b, a: pocket(f, True),
    "kokoro": lambda f, b, a: kokoro(f), "supertonic": lambda f, b, a: supertonic(f), "zipvoice": lambda f, b, a: zipvoice(f),
}


def lines(which):
    rows = [dict(zip(("id", "set", "kind", "text"), l.rstrip("\n").split("\t"))) for l in open(os.path.join(HERE, "data", "voice_lines.tsv"), encoding="utf8")][1:]
    return [r for r in rows if r["set"] == which]


def say(engine, folder, british, american, out, which="dev"):
    import soundfile as sf
    os.makedirs(out, exist_ok=True)
    clips = []
    for part, speak in ENGINES[engine](folder, british, american).items():
        speak("Good morning.")
        for r in lines(which):
            x, rate, first, whole = speak(r["text"])
            name = f"{engine}--{part}--{r['id']}.flac"
            sf.write(os.path.join(out, name), np.clip(x, -1, 1), int(rate), subtype="PCM_16")
            clips.append({"who": part, "arm": engine, "id": r["id"], "kind": r["kind"], "text": r["text"], "file": name, "clipped": float((np.abs(x) >= 1).mean()), "first": round(first, 3), "made": round(whole, 3), "long": round(len(x) / rate, 3)})
        print(engine, part, "done", flush=True)
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)


def table(folder):
    rows = [c for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for c in json.load(open(f))]
    rng = np.random.default_rng(1)
    arms = [e for e in dict.fromkeys(c["arm"] for c in rows)]
    base = {(c["who"], c["id"]): c["natural"] for c in rows if c["arm"] == "now"}

    def line(title, some, against=True):
        n = np.array([c["natural"] for c in some])
        ids = sorted({c["id"] for c in some})
        by = {i: [c["natural"] for c in some if c["id"] == i] for i in ids}
        lo, hi = np.quantile([np.mean([v for i in rng.choice(ids, len(ids)) for v in by[i]]) for _ in range(1000)], (.025, .975))
        d = [c["natural"] - base[c["who"], c["id"]] for c in some if (c["who"], c["id"]) in base]
        inside = [p for c in some for p in c["pauses"]]
        print(f"  {title:28s} {n.mean():5.2f} [{lo:.2f} {hi:.2f}]" + (f"  {np.mean(d):+.2f} against the app in the same part" if d and against else " " * 41)
              + f"   words wrong {sum(c['wrong'] for c in some) / sum(c['words'] for c in some):5.1%}   {60 * sum(c['words'] for c in some) / sum(c['seconds'] for c in some):3.0f} words a minute   pauses {len(inside) / len(some):.2f} a line, middle {1000 * np.median(inside) if inside else 0:.0f} ms"
              + f"   melody {np.mean([c['melody'] for c in some if c['melody'] is not None]):.1f}   first sound {1000 * np.median([c['first'] for c in some]):.0f} ms, {np.quantile([1000 * c['first'] for c in some], .95):.0f} at most in 95%   time/sound {sum(c['made'] for c in some) / sum(c['long'] for c in some):.2f}")
    print("natural: 1 to 5 as a network guesses that listeners would mark it; it tells where to listen first and approves nothing\n")
    for a in arms:
        line(a, [c for c in rows if c["arm"] == a])
    for p in PARTS:
        print(p)
        for a in arms:
            some = [c for c in rows if c["arm"] == a and c["who"] == p]
            if some:
                line(a, some)


def speed(engine, folder, british, american, threads):
    """Only the clock: the same twelve lines, after one to warm up."""
    global THREADS
    THREADS = int(threads)
    some = lines("dev")[::4]
    for part, speak in ENGINES[engine](folder, british, american).items():
        speak("Good morning.")
        r = [speak(q["text"]) for q in some]
        first, ratio = np.array([v[2] for v in r]) * 1000, np.array([v[3] / (len(v[0]) / v[1]) for v in r])
        print(f"{engine:18s} {part:9s} {threads} threads: first sound {np.median(first):.0f} ms, 95% {np.quantile(first, .95):.0f}; time/sound {np.median(ratio):.3f}, 95% {np.quantile(ratio, .95):.3f}", flush=True)


if __name__ == "__main__":
    a = sys.argv[1:]
    {"say": lambda: say(*a[1:7]), "table": lambda: table(a[1]), "speed": lambda: speed(*a[1:6])}[a[0]]()
