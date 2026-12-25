"""A short call that is seen and heard at once: as version 0.4 does it, as this one does, and with the new voices (V05-01, V05-25, V05-31).

usage: python scene.py say <models> <british.txt> <american.txt> <sounds of the app> <out>     every voice, and who does what and when
       (then FaceBench acts each <out>/<film>/<who>.tsv into <who>.poses, with the code of the version that is shown)
       python scene.py draw <out> <people of 0.4> <people of this version>                     one film for each folder

Three people talk, cut in and laugh; and each of the twenty says a line, in both versions next to each other. The faces are drawn as
the shader of the app draws them (film.py) and the voices speak as the app lets them speak, both on a computer: this shows how it looks
and sounds, and nothing about a phone, where the picture may be late and the sound comes out of another loudspeaker.
"""
from __future__ import annotations

import glob
import json
import multiprocessing as mp
import os
import subprocess
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [HERE, os.path.dirname(HERE)]

RATE, FPS, W, H = 48000, 30, 360, 440
# Who, what, and how it follows the line before: after it, or cutting into its end. "*" is everybody who laughs.
CALL = [
    ("grace", "Hi everybody! Can you hear me?", "after"), ("olivia", "Yes, loud and clear. So, Marcus, how was your weekend?", "after"),
    ("marcus", "Not bad at all. I tried to bake a cake, and, well, I burned it.", "after"), ("grace olivia", "*", "after"), ("olivia", "Oh no, not again!", "over"),
    ("marcus", "Again. But my daughter ate two pieces, so it can't be that bad.", "after"), ("grace", "Maybe next time you could bring it to the park. Would you like that, Olivia?", "after"),
    ("olivia", "I'd love to! As long as somebody else brings the bread.", "after"), ("grace marcus olivia", "*", "after"),
]
LINES = [
    "Nice to meet you! Do you prefer coffee, or a cup of warm milk?", "Maybe we can buy some bread, and meet my brother at the park.", "Really? I had no idea! Please tell me more about it.",
    "My mum makes the best soup. You should come and try it.", "Oh, I'm so sorry to hear that. Is there anything I can do?",
]
LAUGHS = {"grace": ("laugh_woman", 0, 1), "olivia": ("laugh_woman", 2, 1), "marcus": ("laugh_man", 0, 1)}
NEW = {"0.4": "Versão 0.4", "0.5": "0.5, vozes de sempre", "0.5-new": "0.5, vozes novas"}


def at_rate(x, rate):
    from scipy.signal import resample_poly
    q = int(np.gcd(RATE, rate))
    return resample_poly(np.asarray(x, np.float64), RATE // q, rate // q)


def write(path, x):
    import soundfile as sf
    sf.write(path, np.clip(x, -1, 1), RATE, subtype="PCM_16")


class Scene:
    """Collects what is heard and what everybody does."""

    def __init__(self, folder, people):
        os.makedirs(folder, exist_ok=True)
        self.folder, self.people, self.sound, self.does, self.n = folder, people, np.zeros(RATE), {p: [(0., "mood", "LISTENING")] for p in people}, 0
        self.end = .8

    def put(self, who, x, at, mood):
        name = f"{who}-{self.n}.wav"
        self.n += 1
        write(os.path.join(self.folder, name), x)
        a, b = int(at * RATE), int(at * RATE) + len(x)
        self.sound = np.pad(self.sound, (0, max(0, b - len(self.sound))))
        self.sound[a:b] += x
        # Whoever still laughs when they begin to speak does not fall silent when the laugh ends.
        self.does[who] = [d for d in self.does[who] if d[2] != "LISTENING" or not at <= d[0] < b / RATE] + [(at - .05, "mood", mood), (at, "say", name), (b / RATE, "mood", "LISTENING")]
        return b / RATE

    def close(self, more=1.2):
        end = self.end + more
        self.sound = np.pad(self.sound, (0, max(0, int(end * RATE) - len(self.sound))))
        write(os.path.join(self.folder, "sound.wav"), self.sound / max(1, np.abs(self.sound).max()))
        for who, does in self.does.items():
            with open(os.path.join(self.folder, who + ".tsv"), "w", encoding="utf8") as o:
                for t, what, more in sorted(does, key=lambda d: d[0]) + [(end, "end", "")]:
                    o.write(f"{max(0, t):.3f}\t{what}\t{more}\n")


def say(models, british, american, sounds, out):
    import soundfile as sf
    import voice_listen as V
    os.makedirs(out, exist_ok=True)
    cast = V.Cast(models, british, american, out, whole=True)

    def spoken(who, text, how):
        # The usual voices speak as in 0.4; only Grace and Marcus hear more of their recording since 0.5.
        x, rate = cast.streamed(who, text) if how == "0.5-new" and who in cast.new else cast.listed(who, text, how != "0.4" and cast.old[who]["kind"] == "pocket")
        return V.level(at_rate(x, rate))

    def laughter(who, k):
        kind, first, pitch = LAUGHS[who]
        some = sorted(glob.glob(os.path.join(sounds, kind + "_*.ogg")))
        x, rate = sf.read(some[(first + k) % len(some)], dtype="float64", always_2d=True)
        return .5 * V.level(at_rate(x.mean(1), int(rate * pitch)))
    about = {}
    for how in NEW:
        s, laughs = Scene(os.path.join(out, f"call-{how}"), ["grace", "marcus", "olivia"]), 0
        for who, text, join in CALL:
            begin = s.end + (.35 if join == "after" else -.45)
            if text == "*":
                ends = [s.put(w, laughter(w, laughs), begin + .12 * k, "LAUGHING") for k, w in enumerate(who.split())]
                laughs += 1
                s.end = max(ends) - .5
                continue
            s.end = s.put(who, spoken(who, text, how), begin, "SPEAKING")
            for p in s.people:
                if p != who and len(text) > 40:
                    s.does[p].append((begin + 1.3 + .4 * s.people.index(p), "nod", ""))
        s.close()
        about[f"call-{how}"] = {"left": s.people, "version": ["0.4" if how == "0.4" else "0.5"] * 3, "title": NEW[how]}
        print(how, round(s.end, 1), "s", flush=True)
    everybody = sorted(cast.old)
    for k, who in enumerate(everybody):
        s = Scene(os.path.join(out, f"one-{k + 1:02d}-{who}"), [who])
        s.end = s.put(who, spoken(who, LINES[k % len(LINES)], "0.5"), .9, "SPEAKING")
        s.does[who].append((.35, "nod", ""))
        s.close(1.6)
        about[f"one-{k + 1:02d}-{who}"] = {"left": [who, who], "version": ["0.4", "0.5"], "title": who.capitalize()}
    json.dump(about, open(os.path.join(out, "about.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)


def one(job):
    """Some pictures of one face, after each other."""
    folder, who, path, old = job
    os.environ["OLD"] = "1" if old else "0"
    import torch
    torch.set_num_threads(1)
    import film as F
    F.OLD, F.MEET = old, 0 if old else 1
    r = F.Rig(os.path.join(folder, who))
    return [r.draw(p, W, H, **({"meet": 0} if old else {}))[0] for p in F.poses(path)]


def draw(out, before, now):
    from PIL import Image, ImageDraw, ImageFont
    about = json.load(open(os.path.join(out, "about.json"), encoding="utf8"))
    face = next((f for f in glob.glob("/usr/share/fonts/truetype/dejavu/DejaVuSans-Bold.ttf")), None)
    font = ImageFont.truetype(face, 20) if face else ImageFont.load_default()
    with mp.Pool(os.cpu_count()) as pool:
        for name, a in about.items():
            here = os.path.join(out, name)
            jobs = [(before if v == "0.4" else now, who, os.path.join(here, f"{who}.{v}.poses"), v == "0.4") for who, v in zip(a["left"], a["version"])]
            faces = pool.map(one, jobs, chunksize=1)
            n = min(map(len, faces))
            wide = W * len(faces)
            pipe = subprocess.Popen(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{wide}x{H + 40}", "-r", str(FPS), "-i", "-", "-i", os.path.join(here, "sound.wav"),
                                     "-c:v", "libx264", "-preset", "medium", "-crf", "23", "-pix_fmt", "yuv420p", "-c:a", "aac", "-b:a", "128k", "-movflags", "+faststart", "-shortest", os.path.join(out, name + ".mp4")], stdin=subprocess.PIPE)
            bar = Image.new("RGB", (wide, 40), (14, 19, 38))
            d = ImageDraw.Draw(bar)
            for k, (who, v) in enumerate(zip(a["left"], a["version"])):
                d.text((W * k + 12, 9), a["title"] if name.startswith("call") and k == 0 else f"{a['title']}, {v}" if name.startswith("one") else "", fill=(255, 255, 255), font=font)
            bar = np.asarray(bar)
            for k in range(n):
                pipe.stdin.write(np.vstack([bar, np.hstack([f[k] for f in faces])]).tobytes())
            pipe.stdin.close()
            assert pipe.wait() == 0
            print(name, n, "pictures", flush=True)
    # Everybody after each other in one film, for whoever goes through all of them.
    with open(os.path.join(out, "all.txt"), "w") as o:
        o.writelines(f"file '{n}.mp4'\n" for n in about if n.startswith("one-"))
    subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "concat", "-safe", "0", "-i", os.path.join(out, "all.txt"), "-c", "copy", "-movflags", "+faststart", os.path.join(out, "everybody.mp4")], check=True)


if __name__ == "__main__":
    {"say": say, "draw": draw}[sys.argv[1]](*sys.argv[2:])
