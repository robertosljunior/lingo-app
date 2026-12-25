"""Pairs of clips for people who listen without knowing which is which, and what an ear network hears in every voice (P0-03).

usage: python voice_listen.py say <who,who> <folder of the models> <british.txt> <american.txt> <texts folder> <out>     the usual voices
       (the new ones are said by the code of the app: core/bench/SpokenBench.kt say ... 1.0,0.72 2 <out>)
       python voice_listen.py hear <usual|new> <out> <parakeet folder> <whisper folder> <heard.json>
       python voice_listen.py pairs <folder with usual-* and new-* of say> <out folder>
       python voice_listen.py report <folder with the *.json of hear>
       python voice_listen.py first <folder of the models> <british.txt> <american.txt> <out folder>                     as it was for V05-08

The lines are data/listen_lines.tsv, forty sentences that nobody had used before, balanced over negatives, prices, dates, questions,
names, contractions, words that tell an accent, and slow speech. They were committed with their hash (FRESH) before any voice said them,
and this program does nothing with others. Every voice says all of them, twice at the natural pace and twice slowly.

pairs    32 pairs compare the voice that a person has today with their new one; eight more compare slow speech as it is today with the same
         and a breath between two ideas (P0-04). Both clips of a pair have the same loudness, and which one comes first is drawn by lot.
         pairs.json is for the page, key.json tells who is who and does not go to whoever listens.
report   what would change the sense: a "not" that comes or goes, another number, another day. Two recognisers that know nothing of the text hear
         each clip, with silence around it and without. Only what neither of them hears right in any way is called a swap; what one of
         them misses is a doubt. It says nothing about which voice is nicer.
"""
from __future__ import annotations

import collections
import glob
import hashlib
import json
import os
import re
import subprocess
import sys
import zlib

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import voice_audit as A  # noqa: E402
import voice_rivals as R  # noqa: E402

FRESH = "f1c3af2455272fb64a07a272b142e5dd74020f3a104b5a303ffe92562f875a4f"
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
        x, rate = self.phonon(text, t["voice"], rng=np.random.default_rng(zlib.crc32(text.encode()) % 1000), delta=d), round(24000 * t["pitch"])
        return A.stretched(np.clip(x * t["gain"], -1, 1), rate, left, self.out) if left < .97 else (x, rate)


# ------------------------------------------------------------------------------------------ the new comparison

def fresh():
    raw = open(os.path.join(HERE, "data", "listen_lines.tsv"), "rb").read()
    assert hashlib.sha256(raw).hexdigest() == FRESH, "these sentences were frozen before anybody said them"
    head, *rows = [l.split("\t") for l in raw.decode("utf8").splitlines()]
    return [dict(zip(head, r)) for r in rows]


def say(who, models, british, american, texts, out):
    import soundfile as sf
    import voice_check as C
    import voice_phrasing as P
    fresh()
    voice = P.Usual(models, british, american, texts, out)
    for w in who.split(","):
        with open(os.path.join(out, "clips.tsv"), "a", encoding="utf8", newline="\n") as o:
            if o.tell() == 0:
                o.write("who\tid\thow\tpace\treading\tfile\tstretch\n")
            for r in C.rows(os.path.join(texts, "spoken.tsv")):
                for pace in (1.0, .72) if r["how"] == "plain" else (.72,):
                    for n in range(2):
                        x, rate, stretch = voice(w, r, pace, .2 if r["how"] == "plain" else 1.0)
                        f = f"{w}-{r['id']}-{r['how']}-{pace}-{n}.wav"
                        sf.write(os.path.join(out, f), x, int(rate), subtype="PCM_16")
                        o.write("\t".join(map(str, (w, r["id"], r["how"], pace, n, f, round(stretch, 4)))) + "\n")
        print(w, "done", flush=True)


def as_heard(folder, c, tmp):
    """A clip as it leaves the player, which draws out what the voice did not."""
    import soundfile as sf
    x, rate = sf.read(os.path.join(folder, c["file"]), dtype="float64")
    return A.stretched(x, rate, float(c["stretch"]), tmp) if abs(float(c["stretch"]) - 1) > .02 else (x, rate)


ORDINAL = "first second third fourth fifth sixth seventh eighth ninth tenth eleventh twelfth thirteenth fourteenth fifteenth sixteenth seventeenth eighteenth nineteenth twentieth thirtieth".split()
UNITS = "zero one two three four five six seven eight nine ten eleven twelve thirteen fourteen fifteen sixteen seventeen eighteen nineteen".split()
TENS = "twenty thirty forty fifty sixty seventy eighty ninety".split()
DAYS = "monday tuesday wednesday thursday friday saturday sunday january february march april june july august september october november december".split()
NOT = ("not", "no", "never", "nobody", "nothing", "none")
MONTHS = "january|february|march|april|june|july|august|september|october|november|december"


def number(n):
    return [UNITS[n]] if n < 20 else [TENS[n // 10 - 2]] + ([UNITS[n % 10]] if n % 10 else []) if n < 100 else [UNITS[n // 100], "hundred"] + (number(n % 100) if n % 100 else []) if n < 1000 else number(n // 100) + (number(n % 100) if n % 100 else ["hundred"])


def nth(n):
    names = {1: "first", 2: "second", 3: "third", 5: "fifth", 8: "eighth", 9: "ninth", 12: "twelfth"}
    if n >= 20 and n % 10:
        return number(n // 10 * 10) + nth(n % 10)
    return [names.get(n) or (number(n)[0][:-1] + "ieth" if n >= 20 else number(n)[0] + "th")]


def plainly(text):
    """The words of a text whichever way they are written: $9.99 and nine ninety-nine dollars, 13th and thirteenth, did not and didn't, 2.30 and half past two."""
    t = text.lower().replace("’", "'").replace("-", " ")
    t = re.sub(r"[$]\s?(\d+(?:[.,]\d+)?)", r"\1 dollars", t)
    t = re.sub(r"[£]\s?(\d+(?:[.,]\d+)?)", r"\1 pounds", t)
    t = re.sub(r"\b(\d+)(?:st|nd|rd|th)\b", lambda m: " " + " ".join(nth(int(m[1]))) + " ", t)
    # "Tuesday 2 February" is the second of February, in the hand of whoever writes it so.
    t = re.sub(rf"\b([1-9]|[12]\d|3[01]) (?=(?:{MONTHS})\b)", lambda m: " ".join(nth(int(m[1]))) + " ", t)
    t = re.sub(rf"\b({MONTHS}) ([1-9]|[12]\d|3[01])\b(?![.:]\d)", lambda m: m[1] + " " + " ".join(nth(int(m[2]))), t)
    t = re.sub(r"\b(\d{1,3})[.:](\d\d)\b", lambda m: f" {' '.join(number(int(m[1])))} {' '.join(number(int(m[2]))) if int(m[2]) else ''} ", t)
    t = re.sub(r"\d+", lambda m: f" {' '.join(number(int(m.group())))} " if int(m.group()) < 10000 else m.group(), t)
    # "Seven fifty" is written 750 as well; and "no" may be heard as "nope", and "on Mondays" as "on Monday".
    t = re.sub(rf"\bhundred (?:and )?(?=(?:{'|'.join(UNITS + TENS)})\b)", "", t)
    t = re.sub(r"\bnope\b", "no", t)
    t = re.sub(r"\b((?:mon|tues|wednes|thurs|fri|satur|sun)day)'?s\b", r"\1", t)
    t = re.sub(r"\bcan ?not\b", "can't", t)
    t = re.sub(r"\b(did|do|does|is|are|was|were|must|should|could|would|have|has|had) not\b", r"\1n't", t)
    t = re.sub(r"\b(it|he|she|that|what|where|here|there|who|how|somebody|someone)'s\b", r"\1 is", t)
    for a, b in {"'re": " are", "'m": " am", "'ll": " will", "'ve": " have", "'d": " would"}.items():
        t = re.sub(rf"{a}\b", b, t)
    w = re.findall(r"[a-z]+(?:'[a-z]+)*", t)
    out, i = [], 0
    while i < len(w):
        if w[i:i + 2] == ["half", "past"] and i + 2 < len(w):
            out += [w[i + 2], "thirty"]
            i += 3
        elif w[i:i + 2] == ["quarter", "past"] and i + 2 < len(w):
            out += [w[i + 2], "fifteen"]
            i += 3
        else:
            out.append(w[i])
            i += 1
    return [w for w in out if w not in ("a", "the", "and", "of")]


def weighty(words):
    """What must not change: negations, numbers and days. In any order, for "the second of February" is also written February 2nd."""
    # "One" is a number in "one child" and none in "the small one": only what is certainly a number counts.
    return sorted(w for w in words if w.endswith("n't") or w in NOT or w in UNITS and w != "one" or w in TENS or w in DAYS or w in ORDINAL or w == "hundred")


class Two:
    """Two recognisers of different makers, so that the habit of one is not taken for a fault of the voice."""

    def __init__(self, parakeet, whisper):
        import sherpa_onnx as so
        g = lambda d, p: sorted(glob.glob(os.path.join(d, p)))[0]  # noqa: E731
        n = os.cpu_count() or 2
        self.ears = [so.OfflineRecognizer.from_transducer(encoder=g(parakeet, "encoder*"), decoder=g(parakeet, "decoder*"), joiner=g(parakeet, "joiner*"), tokens=g(parakeet, "tokens.txt"), num_threads=n, model_type="nemo_transducer"),
                     so.OfflineRecognizer.from_whisper(encoder=g(whisper, "*encoder.int8.onnx"), decoder=g(whisper, "*decoder.int8.onnx"), tokens=g(whisper, "*tokens.txt"), num_threads=n, language="en")]

    def __call__(self, x):
        out = []
        for ear in self.ears:
            for y in (np.pad(x, 4800), x):
                s = ear.create_stream()
                s.accept_waveform(16000, y.astype(np.float32))
                ear.decode_stream(s)
                out.append(s.result.text.strip())
        return out


def judged(r, text):
    """What the four hearings of a clip say about it: two by each recogniser, with silence around it and without."""
    words = plainly(text[r["id"]]["text"])
    right = [weighty(plainly(h)) == weighty(words) for h in r["heard"]]
    r["verdict"] = "right" if any(right[:2]) and any(right[2:]) else "doubt" if any(right) else "swap"
    r["wrong"], r["words"] = min(A.edit(words, plainly(h)) for h in r["heard"]), len(words)
    return r


def hear(engine, folder, parakeet, whisper, out):
    import voice_check as C
    from scipy.signal import resample_poly
    text, two, kept = {r["id"]: r for r in fresh()}, Two(parakeet, whisper), []
    for c in C.rows(os.path.join(folder, "clips.tsv")):
        x, rate = as_heard(folder, c, folder)
        q = int(np.gcd(16000, int(rate)))
        x = resample_poly(x, 16000 // q, int(rate) // q)
        r = {"engine": engine, "who": c["who"], "id": c["id"], "how": c["how"], "pace": float(c["pace"]), "reading": int(c["reading"]), "seconds": round(len(x) / 16000, 2), "heard": two(x / max(1e-3, np.abs(x).max()) * .7)}
        kept.append(judged(r, text))
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    json.dump(kept, open(out, "w", encoding="utf8"), ensure_ascii=False, indent=0)
    print(engine, len(kept), collections.Counter(r["verdict"] for r in kept), flush=True)


def report(folder):
    text = {r["id"]: r for r in fresh()}
    # Judged anew from what was heard: whoever learns here that "2 February" is the second of February does not have to ask the voices again.
    rows = [judged(r, text) for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for r in json.load(open(f, encoding="utf8"))]
    plain = [r for r in rows if r["how"] == "plain"]
    print(len(rows), "clips. Swap: neither recogniser hears the right negations, numbers and days in any way. Doubt: one of them does not. Wrong words: the best of four hearings\n")
    print(f"{'':9s}{'voice':8s}" + "".join(f"{t:>34s}" for t in ("natural: swaps, doubts, wrong", "slow: swaps, doubts, wrong")))
    for who in sorted({r["who"] for r in plain}):
        for engine in ("usual", "new"):
            some = [r for r in plain if r["who"] == who and r["engine"] == engine]
            if some:
                cells = []
                for pace in (1.0, .72):
                    q = [r for r in some if r["pace"] == pace]
                    v = collections.Counter(r["verdict"] for r in q)
                    cells.append(f"{v['swap']:3d} {v['doubt']:3d} of {len(q)} {100 * sum(r['wrong'] for r in q) / max(1, sum(r['words'] for r in q)):6.1f}%")
                print(f"{who:9s}{engine:8s}" + "".join(f"{c:>34s}" for c in cells))
    for engine in ("usual", "new"):
        for pace in (1.0, .72):
            q = [r for r in plain if r["engine"] == engine and r["pace"] == pace]
            if q:
                print(f"\n{engine}, pace {pace}: {sum(r['verdict'] == 'swap' for r in q)} swaps and {sum(r['verdict'] == 'doubt' for r in q)} doubts in {len(q)} clips, {100 * sum(r['wrong'] for r in q) / sum(r['words'] for r in q):.1f}% of the words wrong")
    print("\nEVERY SWAP, for somebody to listen to")
    for r in sorted((r for r in rows if r["verdict"] == "swap"), key=lambda r: (r["who"], r["engine"], r["id"])):
        print(f"  {r['who']}, {r['engine']}, {r['pace']}, {r['how']}, reading {r['reading']}: “{text[r['id']]['text']}” heard as “{r['heard'][0]}” and “{r['heard'][2]}”")
    print("\nBY KIND of sentence, swaps in clips, usual and new voices:")
    for k in dict.fromkeys(t["kind"] for t in text.values()):
        q = {e: [r for r in plain if text[r["id"]]["kind"] == k and r["engine"] == e] for e in ("usual", "new")}
        print(f"  {k:10s}" + "   ".join(f"{e} {sum(r['verdict'] == 'swap' for r in v)} of {len(v)}" for e, v in q.items()))


# Slow speech with and without a breath: half of the pairs with the usual voices, half with the new ones.
USUAL_PAUSES = ("olivia", "dorothy", "amina", "arjun")


def pairs(folder, out):
    import soundfile as sf
    import voice_check as C
    from scipy.signal import resample_poly
    os.makedirs(out, exist_ok=True)
    clips = {}
    for f in glob.glob(os.path.join(folder, "*", "clips.tsv")):
        engine = os.path.basename(os.path.dirname(f)).split("-")[0]
        for c in C.rows(f):
            clips[engine, c["who"], c["id"], c["how"], float(c["pace"]), int(c["reading"])] = (os.path.dirname(f), c)
    rows = fresh()
    rng = np.random.default_rng(20261225)
    # In every kind of sentence each side comes first as often as the other: many people like better what they have heard last.
    turned = {}
    for kind in dict.fromkeys(r["kind"] for r in rows):
        for n, i in enumerate(rng.permutation([r["id"] for r in rows if r["kind"] == kind])):
            turned[str(i)] = n % 2 == 1
    key = []
    for n, k in enumerate(rng.permutation(len(rows))):
        r = rows[k]
        pace = float(r["pace"])
        if r["kind"] == "pausa":
            engine = "usual" if r["who"] in USUAL_PAUSES else "new"
            two = {"slow, as today": (engine, "plain"), "slow, with a breath": (engine, "paused")}
        else:
            two = {"today": ("usual", "plain"), "new": ("new", "plain")}
        order = list(two)[::-1] if turned[r["id"]] else list(two)
        for side, name in zip("ab", order):
            engine, how = two[name]
            x, rate = as_heard(*clips[engine, r["who"], r["id"], how, pace, 0], out)
            q = int(np.gcd(24000, int(rate)))
            y = level(resample_poly(x, 24000 // q, int(rate) // q))
            wav, mp3 = os.path.join(out, "x.wav"), os.path.join(out, f"{n + 1:02d}{side}.mp3")
            sf.write(wav, np.clip(np.concatenate([np.zeros(2400), y, np.zeros(4800)]), -1, 1), 24000, subtype="PCM_16")
            subprocess.run(["ffmpeg", "-v", "error", "-y", "-i", wav, "-ac", "1", "-b:a", "56k", mp3], check=True)
        key.append({"pair": n + 1, "who": r["who"], "id": r["id"], "kind": r["kind"], "pace": pace, "text": r["text"], "a": order[0], "b": order[1], **({"voice": "usual" if r["who"] in USUAL_PAUSES else "new"} if r["kind"] == "pausa" else {})})
        print(n + 1, r["who"], r["kind"], flush=True)
    for f in ("x.wav", "a.wav", "b.wav"):
        if os.path.exists(os.path.join(out, f)):
            os.remove(os.path.join(out, f))
    json.dump(key, open(os.path.join(out, "key.json"), "w", encoding="utf8"), indent=1, ensure_ascii=False)
    json.dump([{"pair": k["pair"], "text": k["text"]} for k in key], open(os.path.join(out, "pairs.json"), "w", encoding="utf8"), indent=0, ensure_ascii=False)


# ------------------------------------------------------------------------------------------ the first comparison, V05-08

def first(folder, british, american, out):
    """The lines are the half of voice_lines.tsv that nobody has used to choose anything ("kept"), each of them once."""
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
    a = sys.argv[1:]
    {"say": say, "hear": hear, "pairs": pairs, "report": report, "first": first}[a[0]](*a[1:])
