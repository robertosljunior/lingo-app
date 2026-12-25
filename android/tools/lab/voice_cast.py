"""Which of the ready-made voices of Phonon suits which person of the app, and how each keeps the pace of a conversation (V05-08).

usage: python voice_cast.py say <folder of the model> <part, or boys> <of parts> <out folder>
       python voice_audit.py score <out folder> <parakeet folder> <scores.json>
       python voice_cast.py table <folder with scores>

Every voice says the same twenty-four frozen lines, asked for more and more time (duration_delta), so that "calm" and "slowly" can be
asked of the voice itself instead of stretching what it said. The young ones are also tried with a smaller throat: said slower and
played faster by the same amount, as the children of the app speak today. What a network says about naturalness only shortens the
list; who gets which voice is decided by people who listen.
"""
from __future__ import annotations

import glob
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
from phonon import Phonon, fetch  # noqa: E402

# Monsters, a pirate and a demon came with the voices too; nobody of the app sounds like them.
NOBODY = ("Captain Silas Blackwater", "Morwenna of the Deep", "Old Mortlake", "Azgorath", "The Thing Under the Stairs", "Vyrmathrax the Ancient", "Grub the Ogre")
YOUNG = ("Freya", "Elodie-Rose", "Lottie", "Zoey", "Marlowe", "Brooklyn", "Juniper", "Tilly", "Maeve")
PACES = (0.0, .3, .6, 1.0, 1.6)
# Boys of eleven and twelve: young men with a smaller throat, or, as in films, a woman's voice that is hardly changed.
BOYS = {"Teddy": (1.22, 1.32), "Fennick the Young Elf": (1.32, 1.45), "Toby": (1.32,), "Alfie": (1.32,), "Juniper": (1.12,), "Tilly": (1.12,), "Elodie-Rose": (1.22,), "Marlowe": (1.22,), "Brooklyn": (1.22,)}


def cast(folder):
    fetch(folder)
    rows = [json.loads(l) for l in open(os.path.join(folder, "voices", "voices.jsonl"), encoding="utf8") if l.strip()]
    # Three men from India are tried with English as well: somebody in the app comes from Mumbai.
    return [r for r in rows if (r["language"] == "en" and r["name"] not in NOBODY) or (r["locale"] == "hi-in" and r["gender"] == "male")]


def say(folder, part, parts, out):
    import soundfile as sf
    from scipy.signal import resample_poly
    from voice_rivals import lines
    os.makedirs(out, exist_ok=True)
    boys = part == "boys"
    mine = [r for r in cast(folder) if r["name"] in BOYS] if boys else cast(folder)[int(part)::int(parts)]
    fetch(folder, [r["voice_id"] for r in mine])
    p = Phonon(folder, "fp32")
    clips = []
    for r in mine:
        some = [(1.6, q) for q in BOYS[r["name"]]] if boys else [(d, 1.0) for d in PACES] + ([(.6, 1.12), (.6, 1.22)] if r["name"] in YOUNG else [])
        for delta, pitch in some:
            rng = np.random.default_rng(1)
            for q in lines("dev")[::2]:
                x = p(q["text"], r["voice_id"], rng=rng, delta=delta)
                if pitch != 1:
                    x = resample_poly(x, 100, round(100 * pitch)).astype(np.float32)
                name = f"{r['voice_id']}--{delta}--{pitch}--{q['id']}.flac"
                sf.write(os.path.join(out, name), np.clip(x, -1, 1), 24000, subtype="PCM_16")
                e = np.square(x[:len(x) // 480 * 480]).reshape(-1, 480).mean(1)
                loud = 10 * np.log10(e[e > np.quantile(e, .9) / 100].mean() + 1e-10)
                clips.append({"who": r["name"], "voice": r["voice_id"], "locale": r["locale"], "arm": f"{delta}/{pitch}", "id": q["id"], "kind": q["kind"], "text": q["text"], "file": name, "long": round(len(x) / 24000, 3), "loud": round(float(loud), 2)})
        print(r["name"], "done", flush=True)
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)


def table(folder):
    rows = [c for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for c in json.load(open(f))]
    base = {w: np.mean([c["natural"] for c in rows if c["who"] == w and c["arm"] in ("0.3/1.0",) or c["who"] == w and c["arm"].startswith("1.6/") and c["arm"] != "1.6/1.0"]) for w in {c["who"] for c in rows}}
    print("natural: a guess of a network, 1 to 5. wpm: words a minute, pauses included. loud: of the spoken parts, dB. hz: middle of the melody\n")
    for w in sorted(base, key=lambda w: -base[w]):
        some = [c for c in rows if c["who"] == w]
        print(f"{w} ({some[0]['locale']}, {some[0]['voice']})")
        for a in dict.fromkeys(c["arm"] for c in some):
            q = [c for c in some if c["arm"] == a]
            hz = [c["hz"] for c in q if c.get("hz")]
            print(f"   {a:9s} natural {np.mean([c['natural'] for c in q]):.2f}  words wrong {sum(c['wrong'] for c in q) / sum(c['words'] for c in q):5.1%}  {60 * sum(c['words'] for c in q) / sum(c['seconds'] for c in q):3.0f} wpm  pauses {sum(len(c['pauses']) for c in q) / len(q):.2f}"
                  f"  loud {np.mean([c['loud'] for c in q]):6.1f}  {np.median(hz) if hz else 0:4.0f} hz  melody {np.mean([c['melody'] for c in q if c['melody'] is not None]):.1f}")


if __name__ == "__main__":
    a = sys.argv[1:]
    {"say": lambda: say(*a[1:5]), "table": lambda: table(a[1])}[a[0]]()
