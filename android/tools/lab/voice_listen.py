"""Pairs of clips for people who listen without knowing which is which (V05-08): the voice of version 0.4 and another one.

usage: python voice_listen.py <folder of the models> <british.txt> <american.txt> <out folder>

The lines are the half of voice_lines.tsv that nobody has used to choose anything ("kept"), each of them once. Both clips of a pair
have the same loudness, and which one comes first is drawn by lot. key.json tells it, and does not go to who listens.
"""
from __future__ import annotations

import json
import os
import re
import subprocess
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import voice_audit as A  # noqa: E402
import voice_rivals as R  # noqa: E402

CORE = os.path.join(HERE, "..", "..", "core", "src", "main", "kotlin", "app", "lingo", "core", "voice", "Timbre.kt")
# A calmer way that was tried and taken back: three people who listened liked the voices better as they were in 0.4 (V05-08).
CALM = {"ENGLAND": .65, "NORTH": .64, "ELDER": .81, "IRELAND": .68, "SCOTLAND": .68, "AMERICA": .64, "WORLD": .78}
TOO_SHORT = ("short-02k", "short-03k", "short-05k", "short-08k")


def timbres():
    """Who has which new voice, from the code of the app itself."""
    out = {}
    for who, voice, gain, speeds, rest in re.findall(r'"(\w+)" to Timbre\("([\w-]+)", ([\d.]+)f, listOf\(([\d, ]+)\)([^)]*)\)', open(CORE, encoding="utf8").read()):
        v = dict(re.findall(r"(\w+) = ([\d.]+)", rest))
        out[who] = {"voice": voice, "gain": float(gain), "speeds": [int(q) for q in speeds.split(",")], "talk": float(v.get("talk", 185)), "pitch": float(v.get("pitch", 1))}
    assert len(out) >= 14, len(out)
    return out


def delta(t):
    """How much more time to ask for at the pace of a conversation, and what is left for the player: as in Timbre."""
    pace = np.minimum.accumulate([s * t["pitch"] / t["talk"] for s in t["speeds"]])
    w = float(np.clip(1, pace[-1], pace[0]))
    return round(float(np.interp(-w, -pace, [0, .3, .6, 1, 1.6])), 1), 1 / w


def level(x):
    e = np.square(x[:len(x) // 480 * 480]).reshape(-1, 480).mean(1)
    return x * 10 ** ((-20 - 10 * np.log10(e[e > np.quantile(e, .9) / 100].mean() + 1e-10)) / 20)


class Cast:
    """Everybody with the voice of version 0.4, with the same one as calm as it is now, and with the new one."""

    def __init__(self, folder, british, american, out, whole=False):
        import phonon as F
        self.folder, self.lists, self.out = folder, {"british": british, "american": american}, out
        self.old, self.new, self.packs = A.cast(), timbres(), {}
        F.fetch(os.path.join(folder, "phonon"), [t["voice"] for t in self.new.values()])
        self.phonon = F.Phonon(os.path.join(folder, "phonon"), "fp32")
        # Whether Grace and Marcus hear all of their recording, as they do since 0.5, once asked to be calm.
        self.letters = {False: R.pocket(folder, False), True: R.pocket(folder, True) if whole else None}

    def listed(self, who, text, calm):
        v = self.old[who]
        if v["kind"] == "pocket":
            x, rate, _, _ = (self.letters[calm] or self.letters[False])["us woman" if who == "grace" else "us man"](text)
            return x, rate
        key = v["pack"], calm
        if key not in self.packs:
            name, words = A.PACKS[v["pack"]]
            self.packs[key] = A.Piper(os.path.join(self.folder, f"vits-piper-{name}-int8"), self.lists[words], *((.333, .333) if calm else (.6, .75)))
        tts = self.packs[key]
        if not calm:
            x, rate = tts(text, v["sid"], v["pace"] / v["pitch"], .2)
        else:
            made = []
            for q in A.sentences(text):
                x, rate = tts(q, v["sid"], v["pace"] * CALM[v["pack"]] / v["pitch"], 1.0)
                made += [A.spoken(x, rate), np.zeros(int(.35 * rate * v["pitch"]))]
            x = np.concatenate(made[:-1])
        rate = round(rate * v["pitch"])
        return A.tremble(x, rate, v["shake"]), rate

    def streamed(self, who, text):
        t = self.new[who]
        d, left = delta(t)
        x, rate = self.phonon(text, t["voice"], rng=np.random.default_rng(abs(hash(text)) % 1000), delta=d), round(24000 * t["pitch"])
        return A.stretched(np.clip(x * t["gain"], -1, 1), rate, left, self.out) if left < .97 else (x, rate)


def main(folder, british, american, out):
    import soundfile as sf
    from scipy.signal import resample_poly
    os.makedirs(out, exist_ok=True)
    cast = Cast(folder, british, american, out)
    rows = [r for r in R.lines("kept") if r["id"] not in TOO_SHORT]
    rng = np.random.default_rng(20261224)
    rng.shuffle(rows)
    # Everybody who has a new voice twice, against 0.4 and against the calmer voice of 0.5: the new ones also speak more slowly, and
    # only the second pair tells whether it is the voice or the pace that people like. And the voices that stay, calmer, against 0.4.
    plan = [(who, "new", other) for who in cast.new for other in ("0.4", "calm")] + [(who, "calm", "0.4") for who in ("dorothy", "arjun", "aoife", "isla", "olivia", "tom", "mei", "zoe")]
    key = []
    for n, (who, one, other) in enumerate(plan):
        text = rows[n]["text"]
        make = {"0.4": lambda: cast.listed(who, text, False), "calm": lambda: cast.listed(who, text, True), "new": lambda: cast.streamed(who, text)}  # noqa: B023
        clips = {one: make[one](), other: make[other]()}
        order = [one, other] if rng.integers(2) else [other, one]
        for side, kind in zip("ab", order):
            x, rate = clips[kind]
            y = level(resample_poly(x, 24000 // np.gcd(24000, rate), rate // np.gcd(24000, rate)))
            wav, mp3 = os.path.join(out, "x.wav"), os.path.join(out, f"{n + 1:02d}{side}.mp3")
            sf.write(wav, np.clip(np.concatenate([np.zeros(2400), y, np.zeros(4800)]), -1, 1), 24000, subtype="PCM_16")
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", wav, "-ac", "1", "-b:a", "56k", mp3], check=True)
        key.append({"pair": n + 1, "who": who, "id": rows[n]["id"], "text": text, "a": order[0], "b": order[1]})
        print(n + 1, who, one, "against", other, flush=True)
    os.remove(os.path.join(out, "x.wav"))
    json.dump(key, open(os.path.join(out, "key.json"), "w"), indent=1)
    json.dump([{"pair": k["pair"], "text": k["text"]} for k in key], open(os.path.join(out, "pairs.json"), "w"), indent=0)


if __name__ == "__main__":
    main(*sys.argv[1:5])
