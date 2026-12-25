"""A page on which people say how a word was said, without knowing what the laboratory thinks of it (V05-20).

usage: python voice_page.py <taught folder> <verdicts.json of voice_check.py decide> <folder of voice_check.py keep> <folder of the models>
                            <british.txt> <american.txt> <out.html> [how many sentences]

A file for the laboratory, made by hand from the artifacts of the check; it is not published. Nobody has to read phonetic signs. Another voice says the sentence in two ways, "MInute" and "miNUTE", as A and B in any order; then
the voice of the app is heard, and the question is which of the two it sounds like. Half of the sentences were called wrong by the
laboratory, half were not, and the page tells only at the end how often both agree. One file, no network, nothing leaves the phone:
whoever listened copies a line of letters.
"""
from __future__ import annotations

import base64
import collections
import html
import io
import json
import os
import random
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import voice_check as V  # noqa: E402

# Two voices of the lists, clear and calm, one for each side of the ocean.
READERS = {"british": "olivia", "american": "mei"}


def choose(verdicts, many, rng):
    """As many sentences that were called wrong as others, of many voices, and no sentence twice."""
    out, used = [], set()
    for wrong in (True, False):
        pool = [v for v in verdicts if v["wrong"] == wrong and (wrong or v["score"] > v["limit"])]
        rng.shuffle(pool)
        by = collections.Counter()
        some = []
        for most in (1, 2, 4, 100):
            for v in pool:
                if len(some) < many // 2 and v["id"] not in used and by[v["voice"]] < most:
                    some.append(v)
                    used.add(v["id"])
                    by[v["voice"]] += 1
        out += some
    rng.shuffle(out)
    return out


def sound(x, rate):
    import soundfile as sf
    o = io.BytesIO()
    sf.write(o, np.asarray(x, np.float32), rate, format="OGG", subtype="VORBIS")
    return "data:audio/ogg;base64," + base64.b64encode(o.getvalue()).decode()


def main(taught, verdicts, kept, models, british, american, out, many="40"):
    rng = random.Random(20261224)
    lines = V.rows(os.path.join(taught, "lines.tsv"))
    place = {r["id"]: i for i, r in enumerate(lines)}
    picked = choose(json.load(open(verdicts, encoding="utf8")), int(many), rng)
    ask = {}
    for which in {"british" if v["british"] else "american" for v in picked}:
        words = {w: V.coin(p, taught, w, out + "." + w) for w, p in (("british", british), ("american", american))}
        ask[which] = V.voice(READERS[which], models, words["british"], words["american"], taught)[3]
        for p in words.values():
            os.remove(p)
    cards = []
    for v in picked:
        r, which = lines[place[v["id"]]], "british" if v["british"] else "american"
        spots = [m.span() for m in V.WORD.finditer(r[which])]
        ways = {}
        for told in V.TOLD:
            a, b = spots[int(r["at"])]
            x, rate = ask[which](r[which][:a] + V.coined(place[v["id"]], told) + r[which][b:], False, 0)
            ways[told] = sound(np.asarray(x) / max(1e-3, np.abs(x).max()) * .7, int(rate))
        a, b = [m.span() for m in V.WORD.finditer(r["text"])][int(r["at"])]
        first = rng.choice(V.TOLD)
        clip = open(os.path.join(kept, v["file"], v["id"] + ".ogg"), "rb").read()
        cards.append({"t": [r["text"][:a], r["text"][a:b], r["text"][b:]], "a": ways[first], "b": ways["wrong" if first == "right" else "right"], "x": "data:audio/ogg;base64," + base64.b64encode(clip).decode(),
                      "k": ("a" if first == "right" else "b") + ("w" if v["wrong"] else "r"), "n": f"{v['voice']}/{v['id']}"})
    page = open(os.path.join(HERE, "voice_page.html"), encoding="utf8").read().replace("/*CARDS*/[]", json.dumps(cards).replace("</", "<\\/"))
    open(out, "w", encoding="utf8", newline="\n").write(page)
    print(len(cards), "sentences,", sum(v["wrong"] for v in picked), "of them called wrong,", len({v["voice"] for v in picked}), "voices,", os.path.getsize(out) // 1024, "KB:", html.escape(out))


if __name__ == "__main__":
    main(*sys.argv[1:])
