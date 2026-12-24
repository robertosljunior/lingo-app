"""Turns real recordings and ready-made voices into the places of the app.

usage: python build_places.py <picked.json> <FSD50K clips> <DEMAND folder> <vctk voice folder> <libritts voice folder> <sentences.tsv> <out folder> [only, names]

Each voice folder also has words.txt, written by tools/content/build_voice_words.py.
Writes one Ogg Opus file per sound and places.json, which app.lingo.core.scenario.SoundBook reads.
Three kinds of sound:
  real        places from DEMAND, clips from FSD50K found by find_sounds.py and kept in picked.json
              after reading their titles (whoever recorded each one is in sounds.txt)
  spoken      people talking far away and loudspeaker announcements, said by the public voices the
              app already uses: English in the background, and nothing nobody has read
  drawn       game sounds, chimes and hums made here with a few lines of arithmetic
Long recordings leave here at -26 dB and short ones at -20 dB, so a recipe only says how far from the
usual each one is.
"""
from __future__ import annotations

import glob
import json
import os
import re
import sys

import numpy as np
import soundfile as sf
from scipy.signal import butter, fftconvolve, resample_poly, sosfilt

R = 24000
BED, EVENT = -26.0, -20.0
rnd = np.random.default_rng(11)

# place: long sounds (name, dB) and what happens now and then (name, every so many seconds, dB)
RECIPES = {
    "home": ([("home", -3)], [("dog", 48, -9), ("birds", 40, -10), ("door", 60, -8), ("car", 45, -13), ("clock", 70, -14), ("cat", 95, -8), ("dishes", 65, -11), ("doorbell", 160, -10)]),
    "kitchen": ([("kitchen", -1)], [("dishes", 13, -5), ("tap", 40, -8), ("frying", 45, -8), ("microwave", 60, -6), ("laugh_group", 50, -11), ("dog", 80, -11), ("chair", 45, -9)]),
    "street": ([("street", 0), ("square", -5)], [("car", 12, -4), ("horn", 24, -7), ("bus", 45, -5), ("steps", 20, -9), ("dog", 45, -8), ("siren", 95, -12), ("bikebell", 50, -7), ("motorbike", 60, -6), ("laugh_group", 60, -10)]),
    "market": ([("square", -3), ("talk_many", -4)], [("say_market", 11, 1), ("bag", 11, -5), ("coins", 15, -4), ("trolley", 28, -7), ("dog", 60, -9), ("kids", 70, -11), ("birds", 35, -10), ("laugh_group", 70, -12), ("steps", 20, -9)]),
    "office": ([("office", -4), ("talk_few", -12)], [("typing", 5, -2), ("phone", 32, -5), ("printer", 36, -4), ("door", 60, -11), ("steps", 45, -12), ("cough", 80, -11), ("chair", 40, -9), ("page", 30, -9), ("laugh_group", 120, -15)]),
    "meeting": ([("office", -7)], [("page", 9, -5), ("typing", 26, -8), ("chair", 28, -7), ("cough", 38, -8), ("door", 90, -12), ("phone", 130, -14), ("steps", 80, -14), ("glass", 60, -12)]),
    "school": ([("school", 0), ("talk_kids", -4)], [("kids", 25, -7), ("schoolbell", 110, -7), ("steps", 25, -8), ("door", 35, -7), ("ball", 45, -9), ("laugh_child", 22, -8), ("chair", 40, -8), ("say_school", 80, -7)]),
    "library": ([("hall", -11)], [("page", 6, -3), ("steps", 32, -10), ("cough", 36, -8), ("chair", 34, -7), ("typing", 30, -10), ("door", 90, -13)]),
    "airport": ([("airport", 0), ("talk_many", -6)], [("say_airport", 34, -3), ("trolley", 20, -7), ("plane", 65, -9), ("steps", 25, -8), ("baby", 120, -13), ("laugh_group", 70, -11), ("kids", 90, -13)]),
    "plane": ([("cabin", 2)], [("chime", 70, -9), ("cough", 50, -9), ("baby", 130, -13), ("glass", 45, -8), ("paper", 45, -9), ("talk_bit", 40, -9)]),
    "station": ([("station", 0), ("talk_many", -8)], [("say_station", 34, -3), ("train", 60, -4), ("steps", 18, -8), ("trolley", 40, -9), ("whistle", 120, -12)]),
    "car": ([("car", 0)], [("car", 22, -6), ("horn", 60, -9), ("motorbike", 70, -9)]),
    "restaurant": ([("restaurant", 0), ("talk_many", -4)], [("dishes", 9, -5), ("glass", 20, -6), ("laugh_group", 32, -8), ("chair", 35, -9), ("coffee", 80, -10), ("cough", 90, -12)]),
    "cafe": ([("canteen", -2), ("talk_few", -5)], [("coffee", 13, -1), ("dishes", 7, -4), ("glass", 14, -6), ("till", 50, -9), ("door", 50, -11), ("laugh_group", 60, -12), ("chair", 30, -9)]),
    "supermarket": ([("hall", -5), ("fridges", -5), ("talk_few", -9)], [("beep", 2.4, -3), ("trolley", 13, -4), ("say_shop", 42, -2), ("bag", 12, -4), ("till", 24, -5), ("steps", 30, -11), ("kids", 90, -14), ("coins", 34, -7)]),
    "store": ([("hall", -7), ("talk_few", -9)], [("till", 17, -3), ("bag", 9, -3), ("steps", 14, -6), ("doorbell", 40, -8), ("door", 45, -9), ("beep", 16, -7), ("coins", 30, -6), ("laugh_group", 110, -14)]),
    "park": ([("park", 0)], [("birds", 9, -5), ("dog", 20, -6), ("kids", 26, -8), ("bikebell", 45, -8), ("laugh_child", 45, -10), ("steps", 50, -10), ("ball", 60, -10)]),
    "gym": ([("hall", 0), ("music", -3)], [("weights", 9, -5), ("treadmill", 40, -8), ("ball", 40, -9), ("whistle", 70, -9), ("say_gym", 95, -7), ("cheer", 110, -13), ("steps", 40, -10)]),
    "beach": ([("waves", 0)], [("seagull", 16, -7), ("kids", 35, -9), ("dog", 55, -9), ("laugh_group", 60, -11), ("ball", 70, -11)]),
    "wild": ([("field", -1)], [("birds", 8, -5), ("steps", 40, -9), ("crickets", 60, -10), ("dog", 160, -15)]),
    "clinic": ([("hall", -2), ("talk_few", -11)], [("phone", 38, -10), ("door", 30, -8), ("steps", 22, -9), ("cough", 28, -8), ("typing", 35, -11), ("baby", 110, -13), ("paper", 45, -10)]),
    "lobby": ([("hall", -1), ("talk_few", -8)], [("trolley", 24, -6), ("steps", 11, -6), ("phone", 36, -8), ("door", 40, -9), ("laugh_group", 80, -12), ("glass", 80, -12), ("chime", 60, -10)]),
    "party": ([("talk_many", 1), ("music", -3)], [("laugh_group", 13, -5), ("glass", 14, -6), ("cheer", 48, -9), ("dishes", 35, -9), ("door", 60, -11)]),
    "stadium": ([("home", -6), ("crowd", -2)], [("cheer", 26, -9), ("whistle", 24, -9), ("bag", 45, -9), ("laugh_group", 60, -11), ("dog", 120, -13)]),
    "ship": ([("waves", -2)], [("creak", 11, -5), ("seagull", 22, -8), ("steps", 40, -9), ("schoolbell", 130, -15)]),
    "space": ([("hum", 0)], [("computer", 14, -10), ("door", 80, -13)]),
    "night": ([("fire", -1), ("crickets_long", -9)], [("owl", 60, -12), ("dog", 90, -15)]),
    "game": ([("home", -6)], [("typing", 24, -12), ("door", 90, -11), ("dog", 80, -12), ("computer", 45, -15)]),
    "quiet": ([("hall", -9)], [("paper", 60, -12), ("chair", 90, -13)]),
}
SAY = {
    "say_airport": ("gb", ["This is the final call for flight two four seven to Lisbon. Please go to gate twelve.", "Passengers for flight six one nine to New York, please have your passports ready.",
                           "Please keep your bags with you at all times.", "Flight three zero two from Dublin has now landed.", "Would passenger Carter please come to gate nine?"]),
    "say_station": ("gb", ["The next train at platform two is the ten fifteen to Manchester.", "We are sorry for the delay to the eleven twenty service to Leeds.", "Please stand behind the yellow line.",
                           "This train is for London only."]),
    "say_shop": ("us", ["Could a manager please come to checkout number three?", "Fresh bread is now half price at the bakery.", "Cleaning team to aisle five, please.", "This store will close in fifteen minutes."]),
    "say_school": ("us", ["Good morning, everyone. Basketball practice is at four o'clock today.", "Would Daniel Moore please come to the office?", "The science club meets in room twelve after lunch."]),
    "say_market": ("gb", ["Fresh strawberries! Two boxes for five pounds!", "Lovely apples, come and have a look!", "Last bread of the day, half price!", "Three for two on the tomatoes, my love!"]),
    "say_gym": ("us", ["The yoga class starts in five minutes in studio two.", "Please put the weights back when you finish."]),
}


def db(x):
    return 10 ** (x / 20)


def loud(x):
    return 20 * np.log10(np.sqrt(np.mean(np.square(x))) + 1e-9)


def band(x, lo=None, hi=None, order=4):
    if lo:
        x = sosfilt(butter(order, lo, "high", fs=R, output="sos"), x)
    if hi and hi < R / 2 * .98:
        x = sosfilt(butter(order, hi, "low", fs=R, output="sos"), x)
    return x


def read(path):
    x, r = sf.read(path, dtype="float64")
    x = x if x.ndim == 1 else x.mean(1)
    g = np.gcd(R, r)
    return resample_poly(x, R // g, r // g) if r != R else x


def room(x, seconds, wet=.5, dark=3500):
    """A room made of dying noise: enough to put a voice far away."""
    n = int(seconds * R)
    ir = band(rnd.standard_normal(n) * np.exp(-6.9 * np.arange(n) / n), 120, dark)
    ir /= np.sqrt(np.sum(ir ** 2))
    y = fftconvolve(x, ir)
    return np.pad(x, (0, n - 1)) * (1 - wet) + y * wet


def fades(x, a=.02, b=.08):
    x = x.copy()
    n, m = min(len(x) // 3, int(a * R)), min(len(x) // 3, int(b * R))
    x[:n] *= np.linspace(0, 1, n)
    x[len(x) - m:] *= np.linspace(1, 0, m)
    return x


def calm(x, seconds):
    """The most typical stretch: neither the loudest nor one with a single big noise in it."""
    n = int(seconds * R)
    if len(x) <= n:
        return x
    e = 10 * np.log10(np.square(x[:len(x) // R * R]).reshape(-1, R).mean(1) + 1e-9)
    k = int(seconds)
    mid = np.median(e)
    cost = [np.max(np.abs(e[i:i + k] - mid)) + np.std(e[i:i + k]) for i in range(len(e) - k + 1)]
    i = int(np.argmin(cost))
    return x[i * R:i * R + n]


def join(parts, melt=2.0):
    """One long recording from several, each melting into the next."""
    m = int(melt * R)
    out = parts[0]
    for p in parts[1:]:
        k = min(m, len(p) // 3, len(out) // 3)
        a = np.sin(np.linspace(0, np.pi / 2, k))
        out = np.concatenate([out[:-k], out[-k:] * a[::-1] + p[:k] * a, p[k:]])
    return out


def bed(x, ceiling=9000):
    x = band(x, 45, ceiling)
    # A single slammed door would come back in every turn of the loop: peaks are pressed down.
    n = int(.05 * R)
    e = np.sqrt(np.convolve(np.square(x), np.ones(n) / n, "same") + 1e-12)
    top = np.percentile(e, 80) * 1.6
    x = x * np.minimum(1, top / e) ** .7
    return np.clip(x * db(BED - loud(x)), -.98, .98)


def event(x, longest=9.0, target=EVENT):
    x = band(x, 60)
    n = int(.02 * R)
    e = np.sqrt(np.convolve(np.square(x), np.ones(n) / n, "same") + 1e-14)
    on = np.where(e > e.max() * .025)[0]
    x = x[max(0, on[0] - n):on[-1] + 3 * n][:int(longest * R)]
    e = np.sqrt(np.convolve(np.square(x), np.ones(n) / n, "same") + 1e-14)
    x = x * db(target) / np.sqrt(np.mean(np.square(x[e > e.max() * .15])) + 1e-14)
    p = np.abs(x).max()
    return fades(x * min(1, .9 / p), .008, .12 if len(x) < longest * R else .8)


# -- voices ----------------------------------------------------------------------------------------

class Crowd:
    def __init__(self, vctk, libri, sentences):
        import sherpa_onnx as so

        def tts(d):
            return so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=4, vits=so.OfflineTtsVitsModelConfig(
                model=glob.glob(os.path.join(d, "*.onnx"))[0], tokens=os.path.join(d, "tokens.txt"), lexicon=os.path.join(d, "words.txt"), noise_scale=.6, noise_scale_w=.75))))
        self.tts = {"gb": tts(vctk), "us": tts(libri)}
        self.lines = [l.split("\t")[0] for l in open(sentences, encoding="utf8").read().splitlines()]

    def say(self, who, sid, text, pitch=1.0, speed=1.0):
        o = self.tts[who].generate(text, sid=sid, speed=speed / pitch)
        x = np.asarray(o.samples, np.float64)
        x = resample_poly(x, 240, round(o.sample_rate * pitch / 100))
        return x * db(EVENT - loud(x))

    def talk(self, seconds, people, pitch=(1.0,), space=.7, wet=.7, dark=2600, pause=(.3, 2.4), spread=9.0):
        """Several conversations at once, each person at their own distance."""
        n = int(seconds * R)
        out = np.zeros(n + 6 * R)
        for i in range(people):
            who = "gb" if rnd.random() < .4 else "us"
            sid = int(rnd.integers(0, self.tts[who].num_speakers))
            p, near = float(rnd.choice(pitch)), -rnd.random() * spread
            at = rnd.random() * 4 * R
            one = np.zeros(n + 6 * R)
            while at < n:
                x = self.say(who, sid, self.lines[int(rnd.integers(len(self.lines)))], p, .95 + .2 * rnd.random())
                a = int(at)
                m = min(len(x), len(one) - a)
                one[a:a + m] += x[:m]
                at += len(x) + R * (pause[0] + rnd.random() * (pause[1] - pause[0]))
            out += one * db(near)
        y = room(out, space, wet, dark)
        # What runs over the end starts the loop again.
        y[:6 * R] += y[n:n + 6 * R] if len(y) >= n + 6 * R else 0
        return y[:n]


def announcement(x, kind):
    if kind == "say_market":  # nobody needs a loudspeaker to sell strawberries
        return room(band(x, 250, 5500) * 1.2, .5, .25, 4500)
    x = np.tanh(band(x, 380, 3400) * 5) / 3
    lead = chime(kind)
    y = np.concatenate([lead, np.zeros(int(.25 * R)), x])
    return room(y, 1.7 if kind in ("say_airport", "say_station") else 1.0, .45, 3000)


# -- drawn sounds ------------------------------------------------------------------------------------

def t(seconds):
    return np.arange(int(seconds * R)) / R


def tone(f, seconds, decay=6.0, shape=(1, .4, .2)):
    x = t(seconds)
    return sum(a * np.sin(2 * np.pi * f * (k + 1) * x) for k, a in enumerate(shape)) * np.exp(-decay * x) * np.minimum(1, x * 200)


def blip(f0, f1, seconds, duty=.5):
    x = t(seconds)
    phase = np.cumsum(np.linspace(f0, f1, len(x))) / R
    return np.where(phase % 1 < duty, 1.0, -1.0) * np.linspace(1, .2, len(x))


def row(parts, gap=0.0):
    return np.concatenate([np.concatenate([p, np.zeros(int(gap * R))]) for p in parts])


def noise(seconds):
    return rnd.standard_normal(int(seconds * R))


def chime(kind="chime"):
    if kind == "say_shop":
        return tone(660, .7, 4)
    if kind in ("say_school", "say_gym"):
        return row([tone(523, .35, 5), tone(659, .7, 4)])
    return row([tone(587, .4, 4), tone(740, .4, 4), tone(880, 1.1, 3)])


def page(k):
    """A sheet of paper: a soft sweep of noise, a pause, and the sheet landing."""
    x = t(.62 * k)
    rise = np.exp(-((x - .16 * k) / (.07 * k)) ** 2) + .55 * np.exp(-((x - .42 * k) / (.035 * k)) ** 2)
    grain = .6 + .4 * np.abs(np.interp(x, np.linspace(0, x[-1], 60), rnd.standard_normal(60)))
    return band(noise(.62 * k)[:len(x)], 1400, 8500) * rise * grain


def clank(k):
    """Iron plates meeting: partials that do not agree with each other, and a thump on the floor."""
    x = t(1.3)
    one = sum(a * np.sin(2 * np.pi * f * k * x + p) * np.exp(-d * x) for f, a, d, p in ((523, 1, 9, 0), (1187, .8, 11, 1), (1863, .6, 14, 2), (2741, .5, 18, 3), (3910, .35, 24, 4), (5230, .2, 32, 5)))
    thump = np.sin(2 * np.pi * 68 * x) * np.exp(-16 * x) * 1.6 + band(noise(1.3), 100, 700) * np.exp(-30 * x)
    y = one + thump
    late = int(.09 * R)
    y[late:] += .55 * one[:-late]
    return room(y, .9, .3, 5000)


def referee(seconds):
    """A whistle with a pea in it: two high notes that flutter."""
    x = t(seconds)
    flutter = .55 + .45 * np.sin(2 * np.pi * 34 * x)
    return (np.sin(2 * np.pi * 2870 * x) + .7 * np.sin(2 * np.pi * 3190 * x) + .12 * noise(seconds)[:len(x)]) * flutter * np.minimum(1, x * 90) * np.minimum(1, (seconds - x) * 40)


def drawn():
    soft = lambda x: band(x, 80, 6500)  # noqa: E731
    beat = np.zeros(int(16 * R))
    for b in range(32):  # a gym or a party next door: drum, bass and a hat, 120 to the minute
        a = int(b * .5 * R)
        k = np.sin(2 * np.pi * np.cumsum(np.linspace(120, 45, int(.16 * R))) / R) * np.linspace(1, 0, int(.16 * R))
        beat[a:a + len(k)] += k * 1.3
        h = band(noise(.05), 6000) * np.linspace(1, 0, int(.05 * R))
        c = min(len(h), len(beat) - a - R // 4)
        beat[a + R // 4:a + R // 4 + c] += h[:c] * .25
        f = [55, 55, 65.4, 49][b // 8 % 4] * (1.5 if b % 4 == 3 else 1)
        s = tone(f, .42, 3, (1, .5, .25)) * .6
        c = min(len(s), len(beat) - a)
        beat[a:a + c] += s[:c]
        if b % 4 == 2:
            for g in (220, 277, 330):
                s = tone(g * [1, 1, 1.19, .89][b // 8 % 4], .3, 8) * .18
                c = min(len(s), len(beat) - a)
                beat[a:a + c] += s[:c]
    x = t(40)
    hum = sum(a * np.sin(2 * np.pi * f * x + p) for f, a, p in ((52, 1, 0), (78.3, .6, 1), (104.4, .4, 2), (157, .15, 3))) + band(noise(40), 200, 900) * .5
    return {
        "music": np.tile(band(room(beat, .5, .4, 1800)[:len(beat)], 40, 1700), 3),
        "hum": hum * (1 + .15 * np.sin(2 * np.pi * x / 8)),
        # A row of open fridges: mains hum and moving air.
        "fridges": sum(a * np.sin(2 * np.pi * f * x) for f, a in ((60, .7), (120, 1), (240, .35), (360, .2))) * .5 + band(noise(40), 150, 1800) * .8,
    }, {
        "pop": [soft(blip(300 * k, 820 * k, .07)) for k in (1, 1.12)],
        "dig": [np.concatenate([band(noise(.06), 300, 2200) * np.linspace(1, 0, int(.06 * R)) ** 2 if i % 2 == 0 else np.zeros(int(.12 * R)) for i in range(7)]) for _ in range(2)],
        "hurt": [soft(blip(330, 110, .2, .3)), soft(blip(280, 90, .24, .3))],
        "levelup": [soft(row([blip(f, f, .085, .25) for f in (523, 659, 784, 1047)] + [blip(1319, 1319, .3, .25)]))],
        "coin": [soft(row([blip(784, 784, .07, .5), blip(1175, 1175, .32, .5)]))],
        "win": [soft(row([blip(f, f, d, .3) for f, d in ((523, .12), (523, .12), (523, .12), (698, .3), (880, .16), (1047, .55))], .02))],
        "countdown": [soft(row([tone(440, .22, 3), tone(440, .22, 3), tone(440, .22, 3), tone(880, .6, 2)], .55))],
        "beep": [room(tone(1960, .11, 2, (1, .2)), .4, .3, 5000), room(tone(1960, .09, 2, (1, .2)), .5, .45, 4500)],
        "zip": [band(noise(.55) * np.linspace(.2, 1, int(.55 * R)) * (1 + .8 * np.sign(np.sin(2 * np.pi * np.cumsum(np.linspace(40, 130, int(.55 * R))) / R))), 900, 7000)],
        "chime": [room(chime(), 1.4, .4, 4000), room(row([tone(880, .5, 3), tone(698, 1.1, 3)]), 1.4, .4, 4000)],
        "page": [page(k) for k in (1.0, .8, 1.25)],
        "weights": [clank(k) for k in (1.0, .86, 1.15, .93)],
        "whistle": [room(referee(d), .8, .35, 6000) for d in (.45, .9)],
        "computer": [room(soft(row([tone(float(f), .09, 8) for f in rnd.choice([880, 988, 1175, 1319, 1480], 4)], .04)), .6, .4, 4000) for _ in range(3)],
    }


# -- everything together -----------------------------------------------------------------------------

def main():
    found, clips, demand, vctk, libri, sentences, out = sys.argv[1:8]
    only = set(sys.argv[8].split(",")) if len(sys.argv) > 8 else None
    os.makedirs(out, exist_ok=True)
    found = json.load(open(found, encoding="utf8"))
    clip = lambda c: read(os.path.join(clips, c["id"] + ".wav"))  # noqa: E731
    credits, takes = [], {}

    def save(name, x):
        if only is None or re.sub(r"_\d+$", "", name) in only or name in only:
            # About 40 kbit/s: a place far behind a voice needs no more.
            sf.write(os.path.join(out, name + ".ogg"), x.astype(np.float32), R, format="OGG", subtype="OPUS", compression_level=.865)

    def credit(name, c):
        credits.append((name, c["title"].strip(), c["by"], "CC0" if c["licence"] == "CC0" else "CC BY 3.0", f"https://freesound.org/s/{c['id']}/"))

    far = lambda d: read(os.path.join(demand, d + ".wav"))  # noqa: E731
    beds = {
        "home": ["DLIVING"], "kitchen": ["DKITCHEN"], "office": ["OOFFICE"], "hall": ["OHALLWAY"], "restaurant": ["PRESTO"], "canteen": ["PCAFETER"], "station": ["PSTATION"], "square": ["SPSQUARE"], "street": ["STRAFFIC"],
        "park": ["NPARK"], "field": ["NFIELD"], "car": ["TCAR"],
    }
    for name, d in beds.items():
        save(name, bed(calm(far(d[0]), 44)))
        credits.append((name, f"DEMAND, {d[0]}, channel 1", "Joachim Thiemann, Nobutaka Ito, Emmanuel Vincent", "CC BY 4.0", "https://zenodo.org/records/1227121"))
    for name, kind, n in (("airport", "bed_airport", 3), ("school", "bed_school", 3), ("cabin", "bed_cabin", 2), ("waves", "waves", 2), ("crowd", "bed_crowd", 2), ("fire", "bed_fire", 2), ("crickets_long", "crickets", 2)):
        c = found.get(kind, [])[:n]
        if c:
            save(name, bed(calm(join([x * db(BED - loud(x)) for x in map(clip, c)] * (1 if len(c) > 2 else 2)), 44)))
            [credit(name, x) for x in c]
    long, short = drawn()
    for name, x in long.items():
        save(name, bed(x, 9000))
    work = os.path.join(os.path.dirname(os.path.abspath(out)), "spoken")
    os.makedirs(work, exist_ok=True)
    crowd = []

    def spoken(name, make):
        """Voices take minutes to make, so they are made once."""
        path = os.path.join(work, name + ".npy")
        if not os.path.exists(path):
            if not crowd:
                crowd.append(Crowd(vctk, libri, sentences))
            np.save(path, make(crowd[0]).astype(np.float32))
        return np.load(path).astype(np.float64)

    save("talk_few", bed(spoken("talk_few", lambda c: c.talk(44, 5, space=.8, wet=.75, pause=(.5, 6)))))
    save("talk_many", bed(spoken("talk_many", lambda c: c.talk(44, 26, space=1.0, wet=.8))))
    save("talk_kids", bed(spoken("talk_kids", lambda c: c.talk(44, 14, pitch=(1.18, 1.25, 1.32), space=.9, wet=.75, dark=3600))))
    short["talk_bit"] = [spoken(f"talk_bit_{i}", lambda c: c.talk(5, 2, space=.4, wet=.6, dark=2000)) for i in range(3)]
    voices = {"gb": (58, 60, 96), "us": (12, 77, 301)}
    for kind, (who, lines) in SAY.items():
        short[kind] = [announcement(spoken(f"{kind}_{i}", lambda c, i=i, s=s: c.say(who, voices[who][i % 3], s, speed=.95)), kind) for i, s in enumerate(lines)]
    for name, xs in short.items():
        takes[name] = len(xs)
        for i, x in enumerate(xs):
            save(f"{name}_{i}", event(x, 14 if name.startswith("say_") else 6))
    longest = {"rain": 14, "treadmill": 9, "frying": 8, "typing": 8, "printer": 8, "plane": 14, "train": 12, "siren": 10, "bus": 10, "kids": 9, "crickets": 7, "coffee": 9}
    many = {k: v for k, v in (("dog", 4), ("birds", 5), ("kids", 4), ("laugh_group", 5), ("laugh_woman", 6), ("laugh_man", 5), ("laugh_child", 6), ("dishes", 6), ("car", 5), ("horn", 3), ("steps", 4), ("cheer", 4))}
    skip = {"rain"}
    for kind, c in found.items():
        if kind.startswith("bed_") or kind in ("waves",) or not c:
            continue
        c = c[:many.get(kind, 1 if kind in skip else 3)]
        takes[kind] = len(c)
        for i, x in enumerate(c):
            save(f"{kind}_{i}", event(clip(x), longest.get(kind, 6)))
            credit(f"{kind}_{i}", x)
    recipes = []
    for place, (layers, events) in RECIPES.items():
        have = {os.path.basename(p)[:-4] for p in glob.glob(os.path.join(out, "*.ogg"))}
        missing = [s for s, _ in layers if s not in have] + [s for s, _, _ in events if s not in takes]
        if missing:
            print(place, "without", missing)
        recipes.append({"place": place, "layers": [{"sound": s, "db": d} for s, d in layers if s in have], "events": [{"sound": s, "every": e, "db": d} for s, e, d in events if s in takes]})
    json.dump({"takes": dict(sorted(takes.items())), "recipes": recipes}, open(os.path.join(out, "places.json"), "w"), separators=(",", ":"))
    # What the licences ask for: name of the work, author, licence, link, and that it was changed.
    works = {}
    for name, title, by, licence, link in sorted(set(credits)):
        works.setdefault((title, by, licence, link), []).append(name)
    with open(os.path.join(out, "sounds.txt"), "w", encoding="utf8", newline="\n") as f:
        f.write("Gravações usadas nos lugares e nas risadas do Lingo. Foram cortadas, filtradas e tiveram o volume igualado. As vozes ao fundo e os avisos de alto-falante são sintéticos; os sons de jogo foram desenhados para o app.\n\n")
        f.write("\n\n".join(f"“{re.sub(chr(92) + 's+', ' ', t)}”, de {by}. {li}. {link}" for t, by, li, link in works) + "\n")
    size = sum(os.path.getsize(p) for p in glob.glob(os.path.join(out, "*.ogg")))
    print(len(glob.glob(os.path.join(out, "*.ogg"))), "files,", round(size / 1e6, 1), "MB;", len(takes), "kinds of event")


if __name__ == "__main__":
    main()
