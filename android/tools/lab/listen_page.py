"""The page on which people judge the moods, the short sounds and whole conversations (P3-08, P3-16). Processor only.

usage: python listen_page.py make <moods> <sounds> <voices> <scenes> <faces> <out folder> [pairs of voice_listen.py]
       python listen_page.py read <answers folder> <moods key.json> <scenes key.json> <out folder with all.tsv>

make   <moods>   folders final-<who>-<mood> of acted.py search      <sounds>  the folder of murmurs.py choose      <voices>  <who>.wav, ten seconds of everybody
       <scenes>  the folder of lively.py play                       <faces>   assets/people of the app
       Nobody can see on the page which mood was meant, nor which side of a scene is the new one: that is in key.json, which stays here.
read   <answers folder> has one file for each person who listened, as the page keeps them. Only sums come out of it: how often a mood was recognised, with
       "normal" among the choices; which sounds nobody found strange (approved.txt, for murmurs.py take); and which conversation was preferred.
"""
import base64
import collections
import glob
import hashlib
import json
import math
import os
import re
import shutil
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
RATE = 24000
MOODS = ("welcome", "joy", "surprised")
# Said without any mood in their words, and not among the examples that were sent before.
LINES = ("They want to know before Friday.", "We need three chairs and a small table.", "That's what she said on the phone.")
NAMES = {"grace": "Grace", "marcus": "Marcus"}
SCENES = ("Uma loja primeiro", "Quatro dias livres", "O projeto atrasado")
ABOUT = {
    "Uma loja primeiro": "Três pessoas decidem onde testar umas máquinas de café.", "Quatro dias livres": "Um passeio na folga.", "O bolo na festa errada": "Um bolo entregue no lugar errado.",
    "O projeto atrasado": "Uma reunião sobre um site que atrasou.", "Cinco minutos para decidir": "Uma decisão com pouco tempo.",
}


def number(*what):
    return hashlib.sha256(" ".join(map(str, what)).encode()).hexdigest()[:8]


def mp3(path, x):
    import soundfile as sf
    sf.write(path, np.clip(x, -1, 1), RATE, format="MP3", subtype="MPEG_LAYER_III")


def make(moods, sounds, voices, scenes, faces, out, pairs=None):
    import soundfile as sf
    from PIL import Image

    import lively as L
    import murmurs as M
    os.makedirs(out, exist_ok=True)
    data, key = {"moods": [], "people": [], "scenes": []}, {"moods": {}, "scenes": {}}
    for who in NAMES:
        rows = {m: json.load(open(glob.glob(os.path.join(moods, "**", f"final-{who}-{m}", "judged.json"), recursive=True)[0])) for m in MOODS}
        for text in LINES:
            for m in ("plain",) + MOODS:
                if m == "plain":
                    c, folder = next((c, k) for k in MOODS for c in rows[k] if c["arm"] == "recording" and c["text"] == text)
                else:
                    # The recording that is in the app: the one with whole words, and of two the one that is more that person.
                    arms = collections.defaultdict(list)
                    for c in rows[m]:
                        if c["arm"] != "recording":
                            arms[c["arm"]].append(c)
                    best = min(arms.values(), key=lambda r: (sum(c["wrong"] for c in r), -sum(c["same"] for c in r)))
                    c, folder = next(c for c in best if c["text"] == text), m
                n = number("mood", who, m, text)
                mp3(os.path.join(out, f"m-{n}.mp3"), M.sound(os.path.join(os.path.dirname(glob.glob(os.path.join(moods, "**", f"final-{who}-{folder}", "judged.json"), recursive=True)[0]), c["file"])))
                data["moods"].append({"id": n, "name": NAMES[who], "text": text, "file": f"m-{n}.mp3"})
                key["moods"][n] = [who, m]
    rows = [l.rstrip("\n").split("\t") for l in open(os.path.join(sounds, "all.tsv"), encoding="utf8")]
    people = {p: name for p, name in re.findall(r'id = "(\w+)", name = "(\w+)"', open(os.path.join(HERE, "..", "..", "core", "src", "main", "kotlin", "app", "lingo", "core", "people", "People.kt"), encoding="utf8").read())}
    for who in sorted({r[0] for r in rows}):
        mine = [r for r in rows if r[0] == who and r[1] == "LISTEN"] + [r for r in rows if r[0] == who and r[1] == "LAUGH"][:1]
        x, rate = sf.read(os.path.join(voices, who + ".wav"), dtype="float32")
        x = L.at_rate(x if x.ndim == 1 else x.mean(1), rate)[:int(3.4 * RATE)]
        x[-2400:] *= np.linspace(1, 0, 2400)
        mp3(os.path.join(out, f"v-{who}.mp3"), L.level(x))
        face = Image.open(os.path.join(faces, who, "face.webp")).convert("RGB")
        side = min(face.size)
        face.crop(((face.width - side) // 2, 0, (face.width + side) // 2, side)).resize((192, 192)).save(os.path.join(out, f"f-{who}.webp"), quality=80)
        for r in mine:
            y, rate = sf.read(os.path.join(sounds, r[2] + ".ogg"), dtype="float32")
            mp3(os.path.join(out, r[2] + ".mp3"), np.concatenate([np.zeros(2400, np.float32), L.at_rate(y, rate), np.zeros(2400, np.float32)]))
        data["people"].append({"id": who, "name": people.get(who, who.capitalize()), "face": f"f-{who}.webp", "voice": f"v-{who}.mp3", "sounds": [{"name": r[2], "says": "risada" if r[1] == "LAUGH" else "“" + r[4].rstrip(".") + "”", "file": r[2] + ".mp3"} for r in mine]})
    plays = json.load(open(os.path.join(scenes, "plays.json"), encoding="utf8"))
    for a in [p for p in plays if p["way"] == "written" and p["seed"] == 1 and p["scene"] in SCENES]:
        b = next(p for p in plays if p["way"] == "lively" and (p["scene"], p["seed"]) == (a["scene"], a["seed"]))
        n = number("scene", a["scene"])
        two = [a, b] if int(n[0], 16) % 2 else [b, a]
        for i, p in enumerate(two):
            x, rate = sf.read(os.path.join(scenes, p["file"]), dtype="float32")
            # About a minute, up to where the learner has just been asked something.
            asked = [w["at"] for w, v in zip(p["words"][1:], p["words"]) if w["who"] == "learner"]
            end = next((t for t in asked if t > 52), len(x) / rate) - .4
            x = x[:int(end * rate)].copy()
            x[-int(.2 * rate):] *= np.linspace(1, 0, int(.2 * rate))
            mp3(os.path.join(out, f"c-{n}-{'ab'[i]}.mp3"), L.at_rate(x, rate))
        data["scenes"].append({"id": n, "name": a["scene"], "about": ABOUT.get(a["scene"], ""), "sides": [f"c-{n}-a.mp3", f"c-{n}-b.mp3"]})
        key["scenes"][n] = [p["way"] for p in two]
    if pairs:
        data["pairs"] = []
        for p in json.load(open(os.path.join(pairs, "pairs.json"), encoding="utf8")):
            n = f"{p['pair']:02d}"
            for side in "ab":
                shutil.copy(os.path.join(pairs, f"{n}{side}.mp3"), os.path.join(out, f"p-{n}{side}.mp3"))
            data["pairs"].append({"id": n, "text": p["text"], "sides": [f"p-{n}a.mp3", f"p-{n}b.mp3"]})
    n = len(os.listdir(out))
    data = packed(data, out)
    with open(os.path.join(out, "data.js"), "w", encoding="utf8", newline="\n") as f:
        f.write("const DATA = " + json.dumps(data, ensure_ascii=False).replace("<", "\\u003c") + ";\n")
    shutil.copy(os.path.join(HERE, "listen_page.html"), os.path.join(out, "index.html"))
    json.dump(key, open(out.rstrip("/\\") + "-key.json", "w"), indent=1)
    print(len(data["moods"]), "moods,", len(data["people"]), "people,", sum(len(p["sounds"]) for p in data["people"]), "sounds,", len(data["scenes"]), "pairs of scenes,", len(data.get("pairs", [])), "pairs of voices;", n, "sounds and faces in", len(os.listdir(out)), "files,", sum(os.path.getsize(os.path.join(out, f)) for f in os.listdir(out)) // 1000, "kB")


def packed(x, folder, most=200_000):
    """Hundreds of little files become one: whatever is small goes into the list itself."""
    if isinstance(x, dict):
        return {k: packed(v, folder, most) for k, v in x.items()}
    if isinstance(x, list):
        return [packed(v, folder, most) for v in x]
    path = os.path.join(folder, x) if isinstance(x, str) and x.endswith((".mp3", ".webp")) else ""
    if not path or not os.path.exists(path) or os.path.getsize(path) > most:
        return x
    with open(path, "rb") as f:
        raw = f.read()
    os.remove(path)
    return ("data:audio/mpeg;base64," if x.endswith(".mp3") else "data:image/webp;base64,") + base64.b64encode(raw).decode()


def wilson(k, n, z=1.96):
    """Where the true share lies, 95 times of 100."""
    if n == 0:
        return None
    p, d = k / n, 1 + z * z / n
    m, r = (p + z * z / 2 / n) / d, z * math.sqrt(p * (1 - p) / n + z * z / 4 / n / n) / d
    return [round(m - r, 2), round(m + r, 2)]


def read(answers, key, _, out):
    people = [json.load(open(f, encoding="utf8")) for f in sorted(glob.glob(os.path.join(answers, "**", "*.json"), recursive=True))]
    people = [p.get("data", p) for p in people]
    k = json.load(open(key))
    print(len(people), "people listened")
    seen = collections.defaultdict(collections.Counter)
    for p in people:
        for n, said in p.get("moods", {}).items():
            seen[tuple(k["moods"][n])][said] += 1
    for (who, mood), c in sorted(seen.items()):
        n = sum(c.values())
        print(f"{who:7} {mood:10} recognised {c[mood]} of {n} {wilson(c[mood], n)}  {dict(c)}")
    odd, asked = collections.Counter(), collections.Counter()
    for p in people:
        for who, names in p.get("signs", {}).items():
            asked[who] += 1
            odd.update(names)
    rows = [l.rstrip("\n").split("\t") for l in open(os.path.join(out, "all.tsv"), encoding="utf8")]
    # Nobody of at least two found it strange.
    good = [r[2] for r in rows if asked[r[0]] >= 2 and odd[r[2]] == 0 and r[1] in ("LISTEN", "LAUGH")]
    with open(os.path.join(out, "approved.txt"), "w", encoding="utf8", newline="\n") as f:
        f.writelines(n + "\n" for n in good)
    print(len(good), "sounds that nobody found strange;", sum(odd.values()), "marks on", len(odd), "others")
    won = collections.Counter()
    for p in people:
        for n, a in p.get("scenes", {}).items():
            won["same" if a["pick"] == "same" else k["scenes"][n]["ab".index(a["pick"])]] += 1
            won.update("rude, " + k["scenes"][n]["ab".index(s)] for s in a.get("rude", []))
    print("conversations:", dict(won), "for the lively one, of those who chose:", wilson(won["lively"], won["lively"] + won["written"]))


if __name__ == "__main__":
    {"make": make, "read": read}[sys.argv[1]](*sys.argv[2:])
