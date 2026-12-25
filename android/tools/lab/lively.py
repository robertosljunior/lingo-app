"""Whole scenes for people to listen to: as they are written, and as people play them who listen to each other (P3-16). Processor only.

usage: python lively.py play <lively.json> <models> <british.txt> <american.txt> <sounds of who listens> <out folder> [scene,scene]
       python lively.py pairs <out folder> <pairs folder>       two ways of the same scene, nobody knows which is which
       python lively.py meet <lively.json> <models> <british.txt> <american.txt> <sounds of who listens>
                                                                 the usual voices: how many of these signs find a pause, as they speak now and with their pauses whole

lively.json is written by the code of the app (core/floor/LivelyDump.kt): the same answers of the learner, the same seed, with the director and without.
Reading what they say, before anybody hears it, has found more than any test. The voices are those of the app, the new ones where a person has one. The sound is put together as talk/Stage.kt does it: whoever cuts in begins 0.42 s before
the other has finished, whoever gives way gets softer, and a "mm-hmm" lies in a pause that is really there, 9 dB below, or is left out. The learner
of these scenes is an invented voice as well.
"""
import glob
import hashlib
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
RATE = 24000
OVERLAP, GAP, SOFTLY, INTO, COVERS, NEAR = .42, .08, .355, .04, .25, .45
LEARNERS = ("olivia", "arjun")


def at_rate(x, rate):
    from math import gcd

    from scipy.signal import resample_poly
    g = gcd(int(rate), RATE)
    return (x if rate == RATE else resample_poly(x, RATE // g, int(rate) // g)).astype(np.float32)


def level(x, db=-23.):
    e = np.square(x[:len(x) // 480 * 480]).reshape(-1, 480).mean(1)
    return x * 10 ** ((db - 10 * np.log10(e[e > np.quantile(e, .9) / 100].mean() + 1e-10)) / 20)


def breaths(x, least=.14):
    """As core/floor/Breaths.kt: silences of at least 140 ms between two words, in seconds."""
    hop, out, loud, spoke, begun = RATE // 100, [], 0., False, None
    for i in range(0, len(x) - hop + 1, hop):
        v = float(np.sqrt(np.square(x[i:i + hop]).mean()))
        loud = max(v, loud * .9985)
        if v < max(.004, loud * .09):
            begun = i if begun is None else begun
        else:
            if spoke and begun is not None and (i - begun) / RATE >= least:
                out.append((begun / RATE, i / RATE))
            begun, spoke = None, True
    return out


def behind(found, pieces, after, seconds):
    """As core/floor/Breaths.kt: the breath of the [after]th mark, by its number or by how much there was to say."""
    if len(found) == len(pieces) - 1:
        return found[after - 1]
    n, quiet, spoken = [sum(c.isalnum() for c in p) for p in pieces], 0., []
    for a, b in found:
        spoken.append(a - quiet)
        quiet += b - a
    place = lambda k: (seconds - quiet) * sum(n[:k]) / sum(n)  # noqa: E731
    if not found:
        return None
    i = min(range(len(found)), key=lambda j: abs(spoken[j] - place(after)))
    off = abs(spoken[i] - place(after))
    clear = all(j == i or abs(spoken[j] - place(after)) > off + .12 for j in range(len(found))) and all(k == after or abs(spoken[i] - place(k)) > off for k in range(1, len(pieces)))
    return found[i] if off <= NEAR and clear else None


class Mix:
    def __init__(self):
        self.x = np.zeros(RATE, np.float32)

    def put(self, y, at):
        a = max(0, int(at * RATE))
        if len(self.x) < a + len(y):
            self.x = np.append(self.x, np.zeros(a + len(y) - len(self.x) + RATE, np.float32))
        self.x[a:a + len(y)] += y


def perform(play, speak, signs, laughs):
    m, words = Mix(), []
    end = begin = .4
    met = left = 0
    for n, l in enumerate(play["lines"]):
        if l.get("laugh") and l["who"] in laughs:
            at = begin + .1 if l["join"] == "WITH" else end + .05
            m.put(laughs[l["who"]], at)
            if not l["text"]:
                end = max(end, at + .5)
                continue
            end = max(end, at + .42)
        if not l["text"]:
            continue
        x = speak(l["who"], l["text"], n)
        at = end - OVERLAP if l["join"] == "OVER" else begin + .1 if l["join"] == "WITH" else end + (GAP if l["who"] != "learner" else .9)
        if l.get("act") == "YIELD":
            x = x * np.linspace(.85, .3, len(x), dtype=np.float32)
        m.put(x, at)
        words.append({"at": round(at, 2), "who": l["who"], "text": l["text"], "act": l.get("act")})
        if l.get("listener"):
            b, mine = behind(breaths(x), l["pieces"], l["after"], len(x) / RATE), [s for w, s in signs if w == l["listener"]]
            if b and mine:
                y = mine[n % len(mine)]
                if len(y) / RATE <= b[1] - b[0] + COVERS:
                    m.put(y * SOFTLY, at + b[0] + INTO)
                    words.append({"at": round(at + b[0] + INTO, 2), "who": l["listener"], "text": "(mm-hmm)", "act": "LISTEN"})
                    met += 1
                else:
                    left += 1
            else:
                left += 1
        begin, end = at, max(end, at + len(x) / RATE) if l["join"] == "WITH" else at + len(x) / RATE
        if l["who"] == "learner":
            end += .35
    x = m.x[:int((end + .6) * RATE)]
    return x * min(1., .89 / max(1e-6, float(np.abs(x).max()))), words, met, left


def play(plan, models, british, american, sounds, out, only=""):
    import soundfile as sf
    from voice_listen import Cast
    os.makedirs(out, exist_ok=True)
    cast = Cast(models, british, american, out)
    kept = {}

    def speak(who, text, n):
        w = who if who != "learner" else next(v for v in LEARNERS if v not in now["cast"])
        text = text.replace("—", ",") if text.endswith("—") else text
        if (w, text) not in kept:
            x, rate = cast.streamed(w, text) if w in cast.new else cast.listed(w, text, False)
            kept[w, text] = level(at_rate(np.asarray(x, np.float32), rate))
        return kept[w, text]
    rows = [l.rstrip("\n").split("\t") for l in open(os.path.join(sounds, "all.tsv"), encoding="utf8")] if os.path.exists(os.path.join(sounds, "all.tsv")) else []
    signs = [(r[0], at_rate(*sf.read(os.path.join(sounds, r[2] + ".ogg"), dtype="float32"))) for r in rows if r[1] == "LISTEN" and r[4] in ("Mm-hmm.", "Uh-huh.", "I see.")]
    laughs = {}
    for r in rows:
        if r[1] == "LAUGH":
            laughs.setdefault(r[0], at_rate(*sf.read(os.path.join(sounds, r[2] + ".ogg"), dtype="float32")))
    listing = []
    for p in json.load(open(plan, encoding="utf8")):
        if only and p["scene"] not in only.split(","):
            continue
        now = p
        x, words, met, left = perform(p, speak, signs, laughs)
        name = f"{hashlib.sha256(p['scene'].encode()).hexdigest()[:6]}-{p['seed']}-{p['way']}"
        sf.write(os.path.join(out, name + ".ogg"), x, RATE, format="OGG", subtype="VORBIS")
        listing.append({"file": name + ".ogg", "scene": p["scene"], "cast": p["cast"], "seed": p["seed"], "way": p["way"], "seconds": round(len(x) / RATE, 1), "signs": met, "signs left out": left, "words": words})
        print(name, p["scene"], p["way"], round(len(x) / RATE), "s;", met, "signs in a pause,", left, "only a nod", flush=True)
    json.dump(listing, open(os.path.join(out, "plays.json"), "w", encoding="utf8"), ensure_ascii=False, indent=1)


def meet(plan, models, british, american, sounds):
    import tempfile

    import soundfile as sf
    from voice_listen import A, Cast
    cast = Cast(models, british, american, tempfile.mkdtemp())
    rows = [l.rstrip("\n").split("\t") for l in open(os.path.join(sounds, "all.tsv"), encoding="utf8")]
    lengths = {}
    for r in rows:
        if r[1] == "LISTEN" and int(r[3]) <= 560:
            lengths.setdefault(r[0], []).append(int(r[3]) / 1000)
    lines = {(l["who"], l["text"], l["after"]): l for p in json.load(open(plan, encoding="utf8")) if p["way"] == "lively" for l in p["lines"] if l.get("listener") and l["who"] in cast.old and cast.old[l["who"]]["kind"] != "pocket"}
    print("| Pausas | Falas | Acham a pausa | Cabe o sinal mais curto de quem escuta | Pausa do meio, s | Quanto a fala fica mais longa, s |\n|---|---|---|---|---|---|")
    first = {}
    for silence in (.2, 1.):
        found, fits, longer = [], 0, []
        for k, l in lines.items():
            v = cast.old[l["who"]]
            name, words = A.PACKS[v["pack"]]
            if v["pack"] not in cast.packs:
                cast.packs[v["pack"]] = A.Piper(os.path.join(models, f"vits-piper-{name}-int8"), cast.lists[words], .6, .75)
            x, rate = cast.packs[v["pack"]](l["text"], v["sid"], v["pace"] / v["pitch"], silence)
            x = at_rate(np.asarray(x, np.float32), round(rate * v["pitch"]))
            b = behind(breaths(x), l["pieces"], l["after"], len(x) / RATE)
            first.setdefault(k, len(x) / RATE)
            longer.append(len(x) / RATE - first[k])
            if b:
                found.append(b[1] - b[0])
                fits += min(lengths.get(l["listener"], [9.])) <= b[1] - b[0] + COVERS
        print(f"| {'um quinto, como hoje' if silence < 1 else 'inteiras'} | {len(lines)} | {len(found)} | {fits} | {np.median(found) if found else 0:.2f} | {np.median(longer):.2f} |", flush=True)


def pairs(folder, out):
    import shutil
    os.makedirs(out, exist_ok=True)
    rows = json.load(open(os.path.join(folder, "plays.json"), encoding="utf8"))
    page, key = [], {}
    for a in [r for r in rows if r["way"] == "written"]:
        b = next(r for r in rows if r["way"] == "lively" and (r["scene"], r["seed"]) == (a["scene"], a["seed"]))
        n = hashlib.sha256(f"pair {a['scene']} {a['seed']}".encode()).hexdigest()
        two = [a, b] if int(n[0], 16) % 2 else [b, a]
        for i, r in enumerate(two):
            shutil.copy(os.path.join(folder, r["file"]), os.path.join(out, f"{n[:8]}-{i + 1}.ogg"))
        page.append({"id": n[:8], "scene": a["scene"], "seconds": [r["seconds"] for r in two]})
        key[n[:8]] = [r["way"] for r in two]
    json.dump(page, open(os.path.join(out, "pairs.json"), "w", encoding="utf8"), ensure_ascii=False, indent=1)
    json.dump(key, open(os.path.join(folder, "key.json"), "w"), indent=1)
    print(len(page), "pairs,", sum(os.path.getsize(f) for f in glob.glob(os.path.join(out, "*.ogg"))) // 1000, "kB")


if __name__ == "__main__":
    {"play": play, "pairs": pairs, "meet": meet}[sys.argv[1]](*sys.argv[2:])
