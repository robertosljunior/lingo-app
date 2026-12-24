"""Do the voices say "didja" so that it is still understood? Nobody has to like it: the recogniser of the app has to get it.

usage: python everyday.py <models.json of the app> <folder written by MeltedTest> <out.json> <shard> <shards> [pocket folder]
       python everyday.py report <folder with out.json files>

Every speaker of the app reads sentences as they are written ("did you") and as people say them, in two ways ("didja" and
"didju"). The ears of the app write down what they hear, long and short forms count as the same words, and the question is
whether those two words were understood. A form that is lost more often than its two words has no place in the mouth of a
teacher: ConnectedSpeech.PROVEN holds the others. The files are the ones that the app downloads.
"""
from __future__ import annotations

import collections
import glob
import hashlib
import json
import os
import random
import re
import sys
import time
import urllib.request

import numpy as np

LONG = {"gonna": "going to", "wanna": "want to", "gotta": "got to", "hafta": "have to", "hasta": "has to", "lemme": "let me", "gimme": "give me", "kinda": "kind of", "outta": "out of", "lotta": "lot of", "dunno": "don't know",
        "gotcha": "got you", "whatcha": "what you", "didja": "did you", "didju": "did you", "betcha": "bet you", "ya": "you", "alright": "all right", "ok": "okay", "'cause": "because", "cause": "because", "til": "until"}
# As in Voices.CAST: who speaks with which voice, how fast and how high.
CAST = {"olivia": ("british/england", 85, 1, 1), "priya": ("british/england", 68, 1, 1), "lindiwe": ("british/england", 73, 1, 1), "amina": ("british/england", 89, 1.05, 1), "lily": ("british/england", 43, 1, 1.27),
        "tom": ("british/tom", 0, 1, .96), "dorothy": ("british/elder", 0, .88, .9), "aoife": ("british/ireland", 0, 1, 1), "isla": ("british/scotland", 0, 1, 1), "arjun": ("american/world", 3, 1, 1), "mei": ("american/america", 281, 1.05, 1),
        "sofia": ("american/america", 310, 1.05, 1), "leila": ("american/america", 711, .97, 1), "elena": ("american/america", 379, .97, 1), "zoe": ("american/america", 179, 1.05, 1.2)}
EACH = 130
WAYS = ("written", "didja", "didju")


def words(s):
    s = s.lower().replace("’", "'")
    return " ".join(LONG.get(w, w) for w in re.findall(r"[a-z0-9]+(?:'[a-z]+)?|'cause", s)).split()


def edits(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        p, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            p, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, p + (x != y))
    return d[-1]


def fetch(files, want):
    for f in files:
        if not want(f["path"]) or os.path.exists(f["path"]):
            continue
        os.makedirs(os.path.dirname(f["path"]), exist_ok=True)
        for k in range(4):
            try:
                urllib.request.urlretrieve(f["url"], f["path"])
                break
            except OSError as e:
                print("again", f["path"], e, flush=True)
                time.sleep(5)
        assert hashlib.sha256(open(f["path"], "rb").read()).hexdigest() == f["sha256"], f["path"]


def main():
    import sherpa_onnx as so
    from scipy.signal import resample_poly
    os.makedirs(os.path.dirname(os.path.abspath(sys.argv[3])), exist_ok=True)
    catalog, dump, out, shard, shards = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
    pocket = sys.argv[6] if len(sys.argv) > 6 else None
    packs = {p["id"]: p["files"] for p in json.load(open(catalog, encoding="utf8"))["packs"]}
    who = [(n, v) for i, (n, v) in enumerate(CAST.items()) if i % shards == shard]
    fetch(packs["ears"], lambda p: True)
    need = {v[0] for _, v in who}
    fetch(packs["voices"], lambda p: any(p.startswith("voices/" + n + ".") for n in need) or p.endswith("lexicon.txt"))
    ears = so.OfflineRecognizer.from_transducer(encoder="ears/encoder.int8.onnx", decoder="ears/decoder.int8.onnx", joiner="ears/joiner.int8.onnx", tokens="ears/tokens.txt", num_threads=os.cpu_count() or 2, model_type="nemo_transducer")

    def hear(x, rate):
        x = resample_poly(np.asarray(x, np.float64), 16000 // 50, rate // 50).astype(np.float32)
        s = ears.create_stream()
        s.accept_waveform(16000, x)
        ears.decode_stream(s)
        return s.result.text

    pairs = [l.rstrip("\n").split("\t") for l in open(os.path.join(dump, "sentences.tsv"), encoding="utf8")]
    by = collections.defaultdict(list)
    for p in pairs:
        for f in p[2].split(","):
            by[f.split("=")[0]].append(p)
    rng = random.Random(3)
    chosen = {p[0]: p for f in by.values() for p in rng.sample(f, min(9, len(f))) if len(p[0].split()) <= 14}
    chosen = list(chosen.values())
    print(len(pairs), "sentences,", len(by), "forms,", len(chosen), "chosen", flush=True)
    voices, rows = {}, []
    if pocket and shard == 0:
        who.append(("pocket", ("pocket", 0, 1, 1)))
    for name, (pack, sid, pace, pitch) in who:
        if pack == "pocket":
            c = so.OfflineTtsPocketModelConfig(*[glob.glob(os.path.join(pocket, "**", n), recursive=True)[0] for n in ("lm_flow*.onnx", "lm_main*.onnx", "encoder*.onnx", "decoder*.onnx", "text_conditioner*.onnx", "vocab.json", "token_scores.json")])
            tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(pocket=c, num_threads=os.cpu_count() or 2)))
            import soundfile as sf
            ref, rate = sf.read(sorted(glob.glob(os.path.join(pocket, "**", "*.wav"), recursive=True))[0], dtype="float32")

            def say(t, way):
                g = so.GenerationConfig()
                g.reference_audio, g.reference_sample_rate = ref, rate
                return tts.generate(t, g)
        else:
            for way in ("didja", "didju"):
                if (pack, way) in voices:
                    continue
                side = pack.split("/")[0]
                lex = f"words-{pack.replace('/', '-')}-{way}.txt"
                with open(lex, "w", encoding="utf8") as f:
                    # As the app does it: what is on the list of the pack already keeps the form it has there.
                    f.write(open(f"voices/{side}/lexicon.txt", encoding="utf8").read())
                    f.write(open(os.path.join(dump, f"words-{side}-{way}.txt"), encoding="utf8").read())
                voices[pack, way] = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, vits=so.OfflineTtsVitsModelConfig(
                    model=f"voices/{pack}.onnx", lexicon=lex, tokens=f"voices/{pack}.tokens.txt", noise_scale=.6, noise_scale_w=.75))))
            say = lambda t, way, pack=pack, sid=sid, speed=pace / pitch: voices[pack, "didju" if way == "didju" else "didja"].generate(t, sid=sid, speed=speed)  # noqa: E731
        for written, voiced, forms in rng.sample(chosen, min(EACH, len(chosen))):
            pairs_ = [f.split("=") for f in forms.split(",")]
            row = {"who": name, "forms": [f for f, _ in pairs_], "text": written}
            for way in WAYS:
                if pack == "pocket" and way == "didju":
                    continue  # it reads letters, not a word list
                o = say(written if way == "written" else voiced, way)
                # Spoken slower and played faster by the same amount, as the app does.
                got = hear(o.samples, int(o.sample_rate * pitch))
                flat = f" {' '.join(words(got))} "
                row[way] = {"heard": got, "wrong": edits(words(written), words(got)), "seconds": round(len(o.samples) / o.sample_rate, 2), "kept": [f" {' '.join(words(long))} " in flat for _, long in pairs_]}
            row["words"] = len(words(written))
            rows.append(row)
        mine = [r for r in rows if r["who"] == name]
        print(name, "words wrong:", ", ".join("{} {:.1%}".format(w, sum(r[w]["wrong"] for r in mine) / sum(r["words"] for r in mine)) for w in WAYS if w in mine[0]), flush=True)
    json.dump(rows, open(out, "w", encoding="utf8"), ensure_ascii=False, indent=0)


def report(folder):
    every = [r for f in glob.glob(os.path.join(folder, "**", "*.json"), recursive=True) for r in json.load(open(f, encoding="utf8"))]
    for title, rows in (("voices with a word list", [r for r in every if r["who"] != "pocket"]), ("voices that read letters", [r for r in every if r["who"] == "pocket"])):
        if not rows:
            continue
        ways = [w for w in WAYS if w in rows[0]]
        n = sum(r["words"] for r in rows)
        print(f"== {title}: {len(rows)} readings, {n} words; words wrong: " + ", ".join(f"{w} {sum(r[w]['wrong'] for r in rows) / n:.2%}" for w in ways)
              + "; length " + ", ".join(f"{w} {sum(r[w]['seconds'] for r in rows) / sum(r['written']['seconds'] for r in rows):.0%}" for w in ways[1:]))
        for name in sorted({r["who"] for r in rows}):
            m = [r for r in rows if r["who"] == name]
            print(f"  {name:8s} " + "  ".join(f"{w} {sum(r[w]['wrong'] for r in m) / sum(r['words'] for r in m):.1%}" for w in ways))
        by = collections.defaultdict(list)
        for r in rows:
            for k, f in enumerate(r["forms"]):
                by[f].append({w: r[w]["kept"][k] for w in ways} | {"row": r})
        good = {w: [] for w in ways[1:]}
        print("form: readings, how often its two words were understood")
        for f, m in sorted(by.items(), key=lambda q: -len(q[1])):
            kept = {w: sum(x[w] for x in m) / len(m) for w in ways}
            # As well as the two words, give or take three in a hundred, and never less than nine times in ten.
            fine = [w for w in ways[1:] if len(m) >= 12 and kept[w] >= max(.9, kept["written"] - .03)]
            if fine:
                good[max(fine, key=lambda w: kept[w])].append(f)
            print(f"  {f:12s} {len(m):4d}  " + "  ".join(f"{w} {kept[w]:.0%}" for w in ways) + ("   " + max(fine, key=lambda w: kept[w]) if fine else ""))
        lost = [(w, x["row"]) for m in by.values() for x in m for w in ways[1:] if x["written"] and not x[w]]
        for w, r in random.Random(1).sample(lost, min(30, len(lost))):
            print("   ", r["who"], w, "|", r["text"], "|", r[w]["heard"])
        for w, f in good.items():
            print(f"PROVEN as {w}:", " ".join(sorted(f)) or "none")


if __name__ == "__main__":
    report(sys.argv[2]) if sys.argv[1] == "report" else main()
