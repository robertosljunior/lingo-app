"""Do the voices say "didja" so that it is still understood? Nobody has to like it: the recogniser of the app has to get it.

usage: python everyday.py <models.json of the app> <folder written by MeltedTest> <out.json> <shard> <shards> [pocket folder]
       python everyday.py report <folder with out.json files>

Every speaker of the app reads sentences twice, as they are written ("did you") and as people say them ("didja"). The
ears of the app write down what they hear, and long and short forms count as the same words. A form that is understood
less often than its two words has no place in the mouth of a teacher. The files are the ones that the app downloads.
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
        "gotcha": "got you", "whatcha": "what you", "didja": "did you", "betcha": "bet you", "alright": "all right", "ok": "okay", "'cause": "because", "cause": "because", "til": "until"}
# As in Voices.CAST: who speaks with which voice, how fast and how high.
CAST = {"olivia": ("british/england", 85, 1, 1), "priya": ("british/england", 68, 1, 1), "lindiwe": ("british/england", 73, 1, 1), "amina": ("british/england", 89, 1.05, 1), "lily": ("british/england", 43, 1, 1.27),
        "tom": ("british/tom", 0, 1, .96), "dorothy": ("british/elder", 0, .88, .9), "aoife": ("british/ireland", 0, 1, 1), "isla": ("british/scotland", 0, 1, 1), "arjun": ("american/world", 3, 1, 1), "mei": ("american/america", 281, 1.05, 1),
        "sofia": ("american/america", 310, 1.05, 1), "leila": ("american/america", 711, .97, 1), "elena": ("american/america", 379, .97, 1), "zoe": ("american/america", 179, 1.05, 1.2)}
EACH = 70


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
            by[f].append(p)
    rng = random.Random(3)
    chosen = {p[0]: p for f in by.values() for p in rng.sample(f, min(6, len(f))) if len(p[0].split()) <= 14}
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

            def say(t):
                g = so.GenerationConfig()
                g.reference_audio, g.reference_sample_rate = ref, rate
                return tts.generate(t, g)
        else:
            if pack not in voices:
                side = pack.split("/")[0]
                lex = f"words-{pack.replace('/', '-')}.txt"
                with open(lex, "w", encoding="utf8") as f:
                    f.write(open(f"voices/{side}/lexicon.txt", encoding="utf8").read())
                    f.write(open(os.path.join(dump, f"words-{side}.txt"), encoding="utf8").read())
                voices[pack] = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, vits=so.OfflineTtsVitsModelConfig(
                    model=f"voices/{pack}.onnx", lexicon=lex, tokens=f"voices/{pack}.tokens.txt", noise_scale=.6, noise_scale_w=.75))))
            say = lambda t, tts=voices[pack], sid=sid, speed=pace / pitch: tts.generate(t, sid=sid, speed=speed)  # noqa: E731
        for written, voiced, forms in rng.sample(chosen, min(EACH, len(chosen))):
            row = {"who": name, "forms": forms.split(","), "text": written}
            for way, t in (("written", written), ("voiced", voiced)):
                o = say(t)
                # Spoken slower and played faster by the same amount, as the app does.
                got = hear(o.samples, int(o.sample_rate * pitch))
                row[way] = {"heard": got, "wrong": edits(words(written), words(got)), "seconds": round(len(o.samples) / o.sample_rate, 2)}
            row["words"] = len(words(written))
            rows.append(row)
        mine = [r for r in rows if r["who"] == name]
        print(name, "words wrong: written {:.1%}, as people say it {:.1%}".format(*(sum(r[w]["wrong"] for r in mine) / sum(r["words"] for r in mine) for w in ("written", "voiced"))), flush=True)
    json.dump(rows, open(out, "w", encoding="utf8"), ensure_ascii=False, indent=0)


def report(folder):
    rows = [r for f in glob.glob(os.path.join(folder, "**", "*.json"), recursive=True) for r in json.load(open(f, encoding="utf8"))]
    n = sum(r["words"] for r in rows)
    print(f"{len(rows)} readings, {n} words; wrong when written {sum(r['written']['wrong'] for r in rows) / n:.2%}, as people say it {sum(r['voiced']['wrong'] for r in rows) / n:.2%}; "
          f"length {sum(r['voiced']['seconds'] for r in rows) / sum(r['written']['seconds'] for r in rows):.0%} of the written")
    for name in sorted({r["who"] for r in rows}):
        m = [r for r in rows if r["who"] == name]
        k = sum(r["words"] for r in m)
        print(f"  {name:8s} written {sum(r['written']['wrong'] for r in m) / k:.1%}  voiced {sum(r['voiced']['wrong'] for r in m) / k:.1%}")
    by = collections.defaultdict(list)
    for r in rows:
        for f in r["forms"]:
            by[f].append(r)
    print("form: readings, sentences that lost something when written / as people say it")
    weak = []
    for f, m in sorted(by.items(), key=lambda q: -len(q[1])):
        a, b = (sum(r[w]["wrong"] > 0 for r in m) / len(m) for w in ("written", "voiced"))
        if len(m) >= 8 and b > a + .15:
            weak.append(f)
        print(f"  {f:12s} {len(m):4d}  {a:.0%} / {b:.0%}" + ("   WEAK" if f in weak else ""))
    for r in [r for r in rows if r["voiced"]["wrong"] > r["written"]["wrong"]][:40]:
        print("   ", r["who"], "|", r["text"], "|", r["voiced"]["heard"])
    print("not to be used:", " ".join(weak) or "none")


if __name__ == "__main__":
    report(sys.argv[2]) if sys.argv[1] == "report" else main()
