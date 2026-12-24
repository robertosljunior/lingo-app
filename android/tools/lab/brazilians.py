"""How well does an ear hear what Brazilians really do? An exam with real people instead of synthetic voices.

33 Brazilians and 40 natives of English read the same 69 words ("Please call Stella ..."), and trained phoneticians wrote
down every sound each of them made. So we know which Z was an S, and can ask the ear.

    python brazilians.py <folder for the data> <ear.onnx> [more ears to compare with the first ...]
           [--people 5 | --people portuguese2,english9] [--threads 1]

Needs numpy, scipy, onnxruntime and soundfile (0.12 or newer, for mp3). The first time it downloads 27 MB. Keep the folder
out of the repository: in GitHub Actions in a cache, never in an artifact.

Two ways of finding a sound in the recording, both with the first ear of the list, so that all ears judge the same places:
  words          from the words that should have been said. This is what the app can know.
  transcription  from what the phoneticians wrote, with repeated words and added vowels. The sound in question may be itself
                 or its slip, so the place does not give the answer away. What it gains is what better places could bring.

Numbers: AUC is how often a real slip gets more evidence than a sound said right (0.5 is guessing, 1 is perfect), with the
range that 90% of other groups of people like these would give. "same people" takes the right sounds of the Brazilians,
"natives" those of the control group: that second number is about false alarms. "found" is the share of the slips with more
evidence than 95% (or 99%) of the natives' right sounds. Half voiced sounds and doubtful ones count as neither.

One word says little about a vowel, so in the end each person is asked as a whole: of all the times they said "sheep" words and
"ship" words, how often did the first sound more like "sheep" than the second? This is what the app keeps (Contrast.kt).

Recordings and transcriptions: Speech Accent Archive, Steven Weinberger, George Mason University, https://osf.io/yh23d,
CC BY-NC-SA 4.0, so NOT FOR COMMERCIAL USE. For this exam only: never train with these people.
"""
from __future__ import annotations

import argparse
import collections
import concurrent.futures
import hashlib
import http.client
import math
import os
import re
import time
import unicodedata
import urllib.request

import numpy as np

# The order of the 37 outputs of the ear, as in ctc_gop.py and Phone.kt.
PHONES = "AA AE AH AW AY B CH D DH EH ER EY F G HH IH IY JH K L M N NG OW OY P R S SH T TH UH UW V W Y Z".split()
PIDX = {p: i for i, p in enumerate(PHONES)}
WINDOW = 4320
FLOOR = .005  # below this a probability is a guess (habits.json)

PASSAGE = """please:P L IY Z  call:K AA L  stella:S T EH L AH  ask:AE S K  her:HH ER  to:T UW  bring:B R IH NG  these:DH IY Z
things:TH IH NG Z  with:W IH TH  her:HH ER  from:F R AH M  the:DH AH  store:S T AA R  six:S IH K S  spoons:S P UW N Z  of:AH V
fresh:F R EH SH  snow:S N OW  peas:P IY Z  five:F AY V  thick:TH IH K  slabs:S L AE B Z  of:AH V  blue:B L UW  cheese:CH IY Z
and:AE N D  maybe:M EY B IY  a:AH  snack:S N AE K  for:F AA R  her:HH ER  brother:B R AH DH ER  bob:B AA B  we:W IY
also:AA L S OW  need:N IY D  a:AH  small:S M AA L  plastic:P L AE S T IH K  snake:S N EY K  and:AE N D  a:AH  big:B IH G
toy:T OY  frog:F R AA G  for:F AA R  the:DH AH  kids:K IH D Z  she:SH IY  can:K AE N  scoop:S K UW P  these:DH IY Z
things:TH IH NG Z  into:IH N T UW  three:TH R IY  red:R EH D  bags:B AE G Z  and:AE N D  we:W IY  will:W IH L  go:G OW
meet:M IY T  her:HH ER  wednesday:W EH N Z D EY  at:AE T  the:DH AH  train:T R EY N  station:S T EY SH AH N"""
WORDS = [(w, s.split()) for w, s in (x.split(":") for x in re.split(r"\s{2,}|\n", PASSAGE))]
MEANT = [(p, w, k, len(s), s[k + 1] if k + 1 < len(s) else "") for w, s in WORDS for k, p in enumerate(s)]  # sound, word, place, length, next

# What is asked: the sound, what it is said as, and where it counts. Each with a pair of words to picture it.
SLIPS = [
    ("final Z as S       peas > peace", "Z", ["S"], lambda w, k, n, nx: k == n - 1),
    ("TH as T            three > tree", "TH", ["T"], lambda w, k, n, nx: k == 0),
    ("TH as T, F or S", "TH", ["T", "F", "S"], lambda w, k, n, nx: k == 0),
    ("DH as D            they > day", "DH", ["D"], lambda w, k, n, nx: True),
    ("IH as IY           ship > sheep", "IH", ["IY"], lambda w, k, n, nx: w in ("six", "thick", "big", "kids")),
    ("the same before NG bring, things", "IH", ["IY"], lambda w, k, n, nx: nx == "NG"),
    ("AE as EH           bad > bed", "AE", ["EH"], lambda w, k, n, nx: w in ("ask", "slabs", "snack", "plastic", "bags")),
    ("S as Z before M N L  snow > znow", "S", ["Z"], lambda w, k, n, nx: k == 0 and nx in ("M", "N", "L")),
    ("final V as F       five", "V", ["F"], lambda w, k, n, nx: w == "five"),
]
FOUR = "mean of Z, TH as T, DH and ship"
# Slips of vowels are few, so also: does the ear tell two sounds apart when both were said right?
PAIRS = [
    ("IY and IH          sheep, ship", "IY", ("please", "these", "peas", "cheese", "need", "three", "meet"), "IH", ("six", "thick", "big", "kids")),
    ("EH and AE          bed, bad", "EH", ("stella", "fresh", "red"), "AE", ("ask", "slabs", "snack", "plastic", "bags")),
    ("S and Z            anywhere", "S", None, "Z", None),
]

# The letters of the transcriptions, as the sounds the ear knows. ? is a stop in the throat, DX the American T of "water".
LETTER = {c: p for p, letters in {
    "IY": "iy", "IH": "ɪɨʏ", "EY": "e", "EH": "ɛœ", "AE": "æ", "AA": "aɑɒɔ", "AH": "ʌəɐɘ", "OW": "oɵɤ", "UW": "uʉ", "UH": "ʊ", "ER": "ɝɚɜɞ",
    "P": "p", "B": "bβ", "T": "tʈ", "D": "dɖ", "K": "kc", "G": "ɡgɣ", "F": "fɸ", "V": "v", "TH": "θ", "DH": "ð", "S": "s", "Z": "zɮ", "SH": "ʃʒ",
    "CH": "ʧ", "JH": "ʤ", "M": "m", "N": "n", "NG": "ŋ", "L": "l", "R": "ɹrɻɽ", "W": "wʍ", "Y": "j", "HH": "hx", "DX": "ɾ", "?": "ʔʕ"}.items() for c in letters}
VOICELESS, VOICED, HOOK = "\u0325\u030a", "\u032c", "\u02de"
VOWELS = set("AA AE AH AW AY EH ER EY IH IY OW OY UH UW".split())
NEAR = {frozenset(x.split("/")): c for c, row in {
    .15: "EY/EH OW/AA AY/AA OY/AA OY/OW AY/OY AW/OW AA/AH ER/AH IH/IY IH/AH UW/UH T/DX D/DX R/ER AY/AE OW/AH UH/AH",
    .3: "EH/AE IH/EH EY/IY EY/IH EY/AE AE/AA AE/AH EH/AH ER/AA ER/OW UH/OW UW/OW IY/AH AW/AA T/? K/? P/? D/? G/?",
    .5: "TH/T TH/S TH/F TH/DH DH/D DH/Z Z/S V/F G/K B/P D/T CH/SH N/M N/NG L/W L/OW L/UH L/UW HH/K S/SH Z/SH T/CH TH/CH V/W V/B W/UW Y/IY JH/D JH/CH HH/R N/D TH/D DH/T",
}.items() for x in row.split()}


def read(raw: str) -> list[tuple[str, str, bool]]:
    """A transcription as sounds the ear knows: (sound, its small marks, first of its word)."""
    s = raw[raw.find("[") + 1:raw.rfind("]") if "]" in raw else len(raw)]
    s = unicodedata.normalize("NFD", s).replace("\u0361", "").replace("\u035c", "")
    out = []
    for word in s.split():
        now: list[list] = []
        for ch in word:
            if ch in LETTER:
                now.append([LETTER[ch], "", ch])
            elif unicodedata.category(ch)[0] in "LN" and unicodedata.category(ch) != "Lm":
                raise SystemExit(f"a letter this exam does not know: {ch} U+{ord(ch):04X} in {word}")
            elif now:
                now[-1][1] += ch
        i = 0
        while i + 1 < len(now):  # two letters, one sound
            (a, ma, ca), (b, mb, cb) = now[i], now[i + 1]
            one = ("CH" if (a, b, cb) == ("T", "SH", "ʃ") else "JH" if (a, b, cb) == ("D", "SH", "ʒ") else a if a == b
                   else "EY" if a in ("EY", "EH") and b in ("IH", "IY") else "OY" if ca in "ɔo" and b in ("IH", "IY") else "AY" if a in ("AA", "AE") and b in ("IH", "IY")
                   else "AW" if ca in "aɑæ" and b in ("UH", "UW", "OW") else "OW" if (a in ("OW", "AH", "EH") or ca in "ɔɒ") and b in ("UH", "UW", "OW")
                   else "IY" if (a, b) == ("IH", "IY") else "ER" if a in ("AH", "ER") and (b == "R" or b == "ER") else None)
            if one:
                now[i:i + 2] = [[one, ma + mb, ca]]
            else:
                i += 1
        for k, (p, marks, _) in enumerate(now):
            out.append(("ER" if HOOK in marks and p == "AH" else p, marks, k == 0))
    return out


def match(said: list) -> list[int | None]:
    """Which said sound stands for each meant one, by the cheapest way from the dictionary to the transcription."""
    def cost(a, b):
        return 0 if a == b else NEAR.get(frozenset((a, b)), .6 if a in VOWELS and b in VOWELS else 1.7)

    n, m = len(MEANT), len(said)
    more = [.45 if p in ("IH", "IY", "AH", "R", "?") else .7 for p, _, _ in said]
    best = [[0.0] * (m + 1) for _ in range(n + 1)]
    came = [[2] * (m + 1) for _ in range(n + 1)]
    for j in range(1, m + 1):
        best[0][j] = best[0][j - 1] + more[j - 1]
    for i in range(1, n + 1):
        p, _, k, _, _ = MEANT[i - 1]
        up, row, back = best[i - 1], best[i], came[i]
        row[0], back[0] = up[0] + .9, 1
        for j in range(1, m + 1):
            q, _, begins = said[j - 1]
            a, b, c = up[j - 1] + cost(p, q) + (.1 if begins != (k == 0) else 0), up[j] + .9, row[j - 1] + more[j - 1]
            row[j], back[j] = (a, 0) if a <= b and a <= c else (b, 1) if b <= c else (c, 2)
    out: list[int | None] = [None] * n
    i, j = n, m
    while i or j:
        w = came[i][j] if i else 2
        if w == 0:
            out[i - 1] = j - 1
        i, j = i - (w != 2), j - (w != 1)
    return out


def verdict(slip, i: int, said: list, place: list) -> int | None:
    """1: the slip was made here, 0: it was said right, None: something else, or half and half."""
    _, right, instead, _ = slip
    j = place[i]
    if j is None:
        return None
    sound, marks, _ = said[j]
    twin = {"Z": VOICELESS, "V": VOICELESS, "S": VOICED}.get(sound, "") if {right, *instead} <= {"S", "Z", "F", "V"} else ""
    beside = [said[x][0] for x in (j - 1, j + 1) if 0 <= x < len(said) and x not in place and not said[max(x, j)][2]]
    if any(c in marks for c in twin) or (sound == right and set(instead) & set(beside)) or (sound in instead and right in beside):
        return None
    return 0 if sound == right else 1 if sound in instead else None


# ---------------------------------------------------------------- finding the sounds in the recording


def spans(heard: np.ndarray, loud: np.ndarray, states: list) -> list[tuple[int, int] | None]:
    """First and last frame of each state (sounds allowed, first of a word). Each sound lasts 40 ms or more, with a pause before any word."""
    quiet = np.clip((np.percentile(loud, 90) - loud - 22) / 6, 0, 3)
    heard = np.maximum(heard, -7)
    kind, whose, e = [], [], []
    for n, (allowed, begins) in enumerate(states):
        if begins:
            kind.append(0), whose.append(-1), e.append(-3.2 + 1.6 * quiet)
        v = heard[:, [PIDX[p] for p in allowed]].max(1) - 1.2 * quiet
        kind.extend((1, 2)), whose.extend((n, n)), e.extend((v, v))
    kind.append(0), whose.append(-1), e.append(-3.2 + 1.6 * quiet)
    e, kind = np.stack(e, 1), np.array(kind)
    J, no = len(kind), -1e9
    stay, skip = np.where(kind == 1, no, 0.0), np.where((kind == 1) & (np.r_[9, kind[:-1]] == 0), 0.0, no)
    d = np.full(J, no)
    d[0], d[1] = e[0, 0], e[0, 1] if kind[0] == 0 else no
    back = np.zeros((len(e), J), np.int8)
    for t in range(1, len(e)):
        three = np.stack((d + stay, np.r_[no, d[:-1]], np.r_[no, no, d[:-2]] + skip))
        back[t] = three.argmax(0)
        d = three.max(0) + e[t]
    j = J - 1 if d[J - 1] >= d[J - 2] else J - 2
    out: list = [None] * len(states)
    for t in range(len(e) - 1, -1, -1):
        n = whose[j]
        if n >= 0:
            out[n] = (t, out[n][1] if out[n] else t)
        j -= int(back[t, j])
    return out


class Ear:
    def __init__(self, path: str, threads: int):
        import onnxruntime as ort
        o = ort.SessionOptions()
        if threads:
            o.intra_op_num_threads = o.inter_op_num_threads = threads
        self.net = ort.InferenceSession(path, o, providers=["CPUExecutionProvider"])
        with open(path, "rb") as f:
            self.path, self.name = path, hashlib.sha256(f.read()).hexdigest()[:8]

    def hear(self, x: np.ndarray, middles) -> np.ndarray:
        """Log probabilities of the 37 sounds in windows around these samples. x has the loudness of the app already."""
        pad = np.r_[np.zeros(WINDOW, np.float32), x, np.zeros(WINDOW, np.float32)]
        out = []
        for a in range(0, len(middles), 256):
            cut = np.stack([pad[m + WINDOW // 2:m + WINDOW // 2 + WINDOW] for m in middles[a:a + 256]])
            out.append(self.net.run(None, {self.net.get_inputs()[0].name: cut})[0])
        out = np.concatenate(out)
        assert out.shape == (len(middles), len(PHONES)), f"{self.path} gives {out.shape[1]} numbers instead of {len(PHONES)}"
        return out


def sound_of(path: str) -> np.ndarray:
    import soundfile as sf
    from scipy.signal import resample_poly
    x, rate = sf.read(path, dtype="float32", always_2d=True)
    g = math.gcd(16000, rate)
    x = resample_poly(x.mean(1), 16000 // g, rate // g).astype(np.float32)
    return x * np.float32(.06 / (np.sqrt((x ** 2).mean()) + 1e-6))


# ---------------------------------------------------------------- the data


def fetch(folder: str, people: list[str]):
    """Downloads what is missing, and says when the archive no longer has the file this exam was made with."""
    todo = []
    for line in FILES.split("\n"):
        who, *rest = line.split()
        if who in people:
            todo += [(f"{who}{end}", at, code) for end, at, code in ((".txt", *rest[:2]), (".mp3", *rest[2:]))]
    os.makedirs(folder, exist_ok=True)

    def one(job):
        name, at, code = job
        path = os.path.join(folder, name)

        def same(b):
            return hashlib.sha256(b).hexdigest()[:16] == code

        if os.path.exists(path):
            with open(path, "rb") as f:
                return None if same(f.read()) else name
        for n in range(6):
            try:
                ask = urllib.request.Request(f"https://osf.io/download/{at}/", headers={"User-Agent": "python-urllib"})
                with urllib.request.urlopen(ask, timeout=120) as r:
                    data = r.read()
                if same(data) or n > 1:  # another file three times is no accident
                    break
            except (OSError, http.client.HTTPException) as e:
                if n == 5:
                    raise SystemExit(f"could not download {name}: {e}")
            time.sleep(5 * 2 ** n)
        with open(path + ".part", "wb") as f:
            f.write(data)
        os.replace(path + ".part", path)
        return None if same(data) else name

    with concurrent.futures.ThreadPoolExecutor(4) as pool:
        other = [n for n in pool.map(one, todo) if n]
    if other:
        print("NOT THE SAME EXAM: these files are different from those of 24 December 2026:", *other)


# ---------------------------------------------------------------- counting


def wins(bad, good, people):
    """How often a slip of one person beats a right sound of another one: won and played, person against person."""
    W, N = np.zeros((2, people, people))
    if len(bad) and len(good):
        b, g = np.array([v for _, v in bad]), np.array([v for _, v in good])
        at = np.array([p for p, _ in bad])[:, None], np.array([p for p, _ in good])[None]
        np.add.at(W, at, (b[:, None] > g[None]) + .5 * (b[:, None] == g[None]))
        np.add.at(N, at, 1.0)
    return W, N


def auc(tables, draws=None):
    """The AUC, or one for each draw of people. The mean of them when there are several tables."""
    if draws is None:
        return np.mean([W.sum() / max(N.sum(), 1) for W, N in tables])
    a, b = draws
    return np.mean([np.einsum("ri,ij,rj->r", a, W, b) / np.maximum(np.einsum("ri,ij,rj->r", a, N, b), 1e-9) for W, N in tables], 0)


def main():
    a = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    a.add_argument("folder")
    a.add_argument("ears", nargs="+")
    a.add_argument("--people", default="", help="how many of each group, or their names with commas between")
    a.add_argument("--threads", type=int, default=0)
    a = a.parse_args()
    every = [line.split()[0] for line in FILES.split("\n")]
    groups = [[p for p in every if p.startswith(g)] for g in ("portuguese", "english")]
    if a.people.isdigit():
        groups = [g[:int(a.people)] for g in groups]
    elif a.people:
        groups = [[p for p in g if p in a.people.split(",")] for g in groups]
    people = groups[0] + groups[1]
    home = np.array([p in groups[1] for p in people])  # natives
    fetch(a.folder, people)
    ears = [Ear(p, a.threads) for p in a.ears]
    os.makedirs(os.path.join(a.folder, "heard-" + ears[0].name), exist_ok=True)
    asked = [[(n, *s[1:3]) for n, s in enumerate(SLIPS) if s[1] == p and s[3](w, k, size, nx)] for p, w, k, size, nx in MEANT]
    rows = collections.defaultdict(lambda: ([], []))  # (ear, way, question, native) -> evidence of the right ones, of the slips
    agree = collections.defaultdict(list)
    inside = collections.defaultdict(list)  # (ear, way, pair) -> person, is it the first of the pair, evidence, what the phoneticians heard
    for me, who in enumerate(people):
        with open(os.path.join(a.folder, who + ".txt"), encoding="utf8") as f:
            said = read(f.read())
        place = match(said)
        x = sound_of(os.path.join(a.folder, who + ".mp3"))
        keep = os.path.join(a.folder, "heard-" + ears[0].name, who + ".npz")
        if not os.path.exists(keep):
            frames = len(x) // 320
            loud = 10 * np.log10((x[:frames * 320].reshape(-1, 320) ** 2).mean(1) + 1e-9)
            np.savez(keep + ".part.npz", L=ears[0].hear(x, [t * 320 + 160 for t in range(frames)]), db=loud)
            os.replace(keep + ".part.npz", keep)
        with np.load(keep) as z:
            heard, loud = z["L"], z["db"]
        meant_at = {j: i for i, j in enumerate(place) if j is not None}
        told = []
        for j, (p, _, begins) in enumerate(said):
            i = meant_at.get(j)
            p = MEANT[i][0] if p in ("?", "DX") and i is not None else {"DX": "D"}.get(p, p)
            told.append(({MEANT[i][0], *(q for _, _, instead in asked[i] for q in instead)} if i is not None and asked[i] else {p}, begins))
        real = [j for j, (s, _) in enumerate(told) if s != {"?"}]  # a stop in the throat that stands for nothing has no sound of its own
        first = {j: any(told[y][1] for y in range(real[n - 1] + 1 if n else 0, j + 1)) for n, j in enumerate(real)}
        found = dict(zip(real, spans(heard, loud, [(sorted(told[j][0]), first[j]) for j in real])))
        where = {"words": spans(heard, loud, [([p], k == 0) for p, _, k, _, _ in MEANT]), "transcription": [found.get(j) for j in place]}
        for way, at in where.items():
            sure = [i for i in range(len(MEANT)) if at[i] and place[i] is not None and said[place[i]][0] == MEANT[i][0]]
            agree[way].append(np.mean([PHONES[int(heard[sum(at[i]) // 2].argmax())] == MEANT[i][0] for i in sure]))
            jobs = []  # (question, 1 or 0, sound for, sound against, position)
            both = []  # (pair, is it the first, first, second, position, what was heard)
            for i, (p, w, k, _, _) in enumerate(MEANT):
                if not at[i]:
                    continue
                jobs += [(n, v, instead, right, i) for n, right, instead in asked[i] if (v := verdict(SLIPS[n], i, said, place)) is not None]
                for n, (_, one, in_one, two, in_two) in enumerate(PAIRS):
                    mine = in_one if p == one else in_two if p == two else ()
                    if (mine is None or w in mine) and verdict((0, p, [two if p == one else one], 0), i, said, place) == 0:
                        jobs.append((len(SLIPS) + n, int(p == one), [one], two, i))
                    if mine is not None and w in mine:
                        both.append((n, p == one, one, two, i, verdict((0, p, [two if p == one else one], 0), i, said, place)))
            middles = {i: int((at[i][0] + at[i][1] + 1) / 2 * 320) for i in sorted({j[4] for j in jobs + both})}
            for e, ear in enumerate(ears):
                got = dict(zip(middles, np.exp(ear.hear(x, list(middles.values()))) + FLOOR))
                for n, v, for_, against, i in jobs:
                    rows[e, way, n, bool(home[me])][v].append((me, math.log(max(got[i][PIDX[q]] for q in for_) / got[i][PIDX[against]])))
                for n, first, one, two, i, truth in both:
                    inside[e, way, n].append((me, first, math.log(got[i][PIDX[one]] / got[i][PIDX[two]]), truth))
        if (me + 1) % 10 == 0 or me + 1 == len(people):
            print(f"{me + 1} of {len(people)} people heard", flush=True)
    report(a.ears, ears, people, home, rows, agree)
    apart(a.ears, ears, home, inside)


# Where the app begins to say "they still sound alike", for the first two pairs. Chosen on 24 December 2026 with other natives
# (LibriSpeech, 85 and 28 readings: the lowest were 0.91 and 0.73) and before these people were asked.
ALIKE = (.88, .75)


def apart(paths, ears, home, inside):
    """Does a person keep two vowels apart? Asked of all the times they said them, right or wrong, and not of one word."""
    def order(v):
        v = np.array(v, float)
        return np.array([(v < x).sum() + ((v == x).sum() - 1) / 2 for x in v])

    print("\nall the times one person said two vowels: how often does the first sound more like the first than the second does? (1 kept apart, 0.5 the same)")
    for (e, way, n), said in sorted(inside.items()):
        people = {}
        for me, first, v, truth in said:
            people.setdefault(me, ([], [], []))[int(not first)].append(v)
            if truth is not None:
                people[me][2].append(truth)
        far, mixed = {}, {}
        for me, (one, two, truth) in people.items():
            if len(one) >= 2 and len(two) >= 2 and truth:
                far[me] = np.mean([(a > b) + .5 * (a == b) for a in one for b in two])
                mixed[me] = np.mean(truth)
        at_home, away = (np.array([far[m] for m in far if home[m] == g]) for g in (True, False))
        if len(at_home) < 5 or len(away) < 5:
            continue
        low = ALIKE[n] if n < len(ALIKE) else np.quantile(at_home, .05)
        print(f"{paths[e]}, places from the {way}: {PAIRS[n][0]}")
        for title, v in (("natives", at_home), ("Brazilians", away)):
            print(f"  {title:10s} {len(v):2d} people: lowest {v.min():.2f}, 5% {np.quantile(v, .05):.2f}, 25% {np.quantile(v, .25):.2f}, median {np.median(v):.2f}; under {low:.2f}: {np.mean(v < low):4.0%}")
        his = [m for m in far if not home[m]]
        print(f"  Brazilians, order by this and by how often the phoneticians heard one for the other: {-np.corrcoef(order([far[m] for m in his]), order([mixed[m] for m in his]))[0, 1]:.2f}")
        for title, test in (("never", lambda v: v == 0), ("less than a quarter", lambda v: 0 < v < .25), ("a quarter or more", lambda v: v >= .25)):
            v = np.array([far[m] for m in his if test(mixed[m])])
            if len(v):
                print(f"    mixed {title:20s} {len(v):2d} people: median {np.median(v):.2f}, under {low:.2f}: {np.mean(v < low):4.0%}")


def report(paths, ears, people, home, rows, agree):
    rng, n = np.random.default_rng(1), len(people)
    draws = [np.array([np.bincount(rng.choice(who, len(who)), minlength=n) for _ in range(1000)], float) if len(who) else np.zeros((1000, n))
             for who in (np.flatnonzero(~home), np.flatnonzero(home))]
    print(f"{(~home).sum()} Brazilians and {home.sum()} natives, {len(MEANT)} sounds each. Speech Accent Archive, CC BY-NC-SA 4.0, not for commercial use")
    for way in ("words", "transcription"):
        print(f"places from the {way}: there the first ear hears {100 * np.mean(agree[way]):.0f}% of the sounds said right as what they are; "
              f"least with {', '.join(f'{people[i]} {100 * agree[way][i]:.0f}%' for i in np.argsort(agree[way])[:3])}")

    def number(t, d):
        if min(N.sum() for _, N in t) == 0:
            return f"{'-':^17s}"
        low, high = np.quantile(auc(t, d), (.05, .95))
        return f"{auc(t):.3f} ({low:.2f}-{high:.2f})"

    whose = (draws[0], draws[0]), (draws[0], draws[1])  # the slips are always of Brazilians, the right sounds of either
    both = (draws[0], draws[0]), (draws[1], draws[1])
    for way in ("words", "transcription"):
        tables = []
        for e, ear in enumerate(ears):
            print(f"\n{paths[e]} (sha256 {ear.name}), places from the {way}")
            print(f"{'':36s}|  Brazilians  |    natives   |       AUC against right sounds of      | found with alarms in")
            print(f"{'':36s}| slips  right | slips  right |   the same people       natives        | 5%    1% of natives'")
            mine = {}
            for q, (title, *_) in enumerate(SLIPS):
                right, slips = rows[e, way, q, False]
                good, own = rows[e, way, q, True]
                t = mine[title] = [wins(slips, right, n)], [wins(slips, good, n)]
                v = np.array([v for _, v in slips])
                found = [f"{100 * np.mean(v > np.quantile([g for _, g in good], 1 - s)):3.0f}%" if len(v) and len(good) > 20 else "  - " for s in (.05, .01)]
                print(f"{title:36s}| {len(slips):5d} {len(right):6d} | {len(own):5d} {len(good):6d} | {number(t[0], whose[0])}  {number(t[1], whose[1])}    | {found[0]}  {found[1]}")
            t = mine[FOUR] = [sum((mine[SLIPS[q][0]][g] for q in (0, 1, 3, 4)), []) for g in (0, 1)]
            print(f"{FOUR:36s}| {'':12s} | {'':12s} | {number(t[0], whose[0])}  {number(t[1], whose[1])}    |")
            print("both said right, told apart?        | first second | first second |   Brazilians            natives         |")
            for q, (title, *_) in enumerate(PAIRS, len(SLIPS)):
                t = mine[title] = [[wins(rows[e, way, q, g][1], rows[e, way, q, g][0], n)] for g in (False, True)]
                size = [f"{len(rows[e, way, q, g][1]):5d} {len(rows[e, way, q, g][0]):6d}" for g in (False, True)]
                print(f"{title:36s}| {size[0]} | {size[1]} | {number(t[0], both[0])}  {number(t[1], both[1])}    |")
            tables.append(mine)
        for e in range(1, len(ears)):
            print(f"\n{paths[e]} minus {paths[0]}, places from the {way} (90% range, the same people drawn for both)")
            for q, title in enumerate(tables[0]):
                cells = []
                for g in (0, 1):
                    new, old, d = tables[e][title][g], tables[0][title][g], (whose if q <= len(SLIPS) else both)[g]
                    if min(N.sum() for _, N in old) == 0:
                        cells.append("-")
                        continue
                    low, high = np.quantile(auc(new, d) - auc(old, d), (.05, .95))
                    cells.append(f"{auc(new) - auc(old):+.3f} ({low:+.3f} to {high:+.3f}){' *' if low > 0 or high < 0 else ''}")
                print(f"{title:36s}| {cells[0]:30s} | {cells[1]}")


# Speaker, then the transcription and the recording: number of the file in the archive and first half of its sha256.
FILES = """\
portuguese1 6a7e0e09fd6a20fe5f0021ba 17cb2ee0bc914013 698b91e8ae7d38c3b10c88f1 8dfc993ece9e86dc
portuguese2 6a7e0e297ebdf08df7d90d0c 7e6a15e5eed066ec 96rvp f6767087ff12f278
portuguese3 6a7e0e4a14e77865ea002240 787e7c5c4633fd30 698b9252e10d85de00dfc4ed 0c59bcc9314dc63b
portuguese6 6a7e0e73f62cff78a8a59398 9a3ea3e121fa8902 698b92f4e10d85de00dfc552 43adb5ce565931f0
portuguese7 6a7e0e76fd6a20fe5f00220a e9132dcf1329abe4 698b931bcffa45e4fee24d58 9491864c4437eb14
portuguese8 6a7e0e79fd6a20fe5f002210 04530c5cc4d40021 rs75d 8e1895756559b530
portuguese9 6a7e0e7b4e1beb3d3ad90d47 3f63c95e8ba56014 698b93278b3f4e5025dfc5fe 5eef0f2f976b8702
portuguese10 6a7e0e0bfd6a20fe5f0021bc 80b29baca06dda2c 698b91ec59e5cbdd890c88c1 257bccd513cbf5b3
portuguese11 6a7e0e0ef62cff78a8a5937f 9e48e4ad8e88a08d 698b91ef3414fc2c3cc7298d 03941ecbd2efecf7
portuguese13 6a7e0e13f62cff78a8a59381 36bd3ae2d5f358bc 698b91f70f78129fdee24d97 d54f59d77ea7815f
portuguese14 6a7e0e16fd6a20fe5f0021c3 e61a5eb6c6185afc 698b91fe6ae58a5239c72968 1e95447cc9132728
portuguese15 6a7e0e1b020b0cac01a592bb 4febee895ab2f3e2 698b92063414fc2c3cc7299c 98054e9ba3f7c25b
portuguese16 6a7e0e1dc53dc45c490021eb 994d888e36fcd910 698b920c6ae58a5239c7296a 6234ef63cb867061
portuguese17 6a7e0e217ecbaa1e25d90e84 c0763f9df0378281 698b921148f9dcb6de0c892c a3de97579c97c25b
portuguese19 6a7e0e27f5a26a854a0022ae 1d15fce77aab7ce7 698b9217bf21a0de2f0c88aa 6d50ad8ce869f441
portuguese20 6a7e0e2c7ecbaa1e25d90e95 eae2f8c9adf493c7 698b92230f78129fdee24da6 f1dad857faa2157b
portuguese21 6a7e0e2f14e77865ea002235 86a10e352ce3f15d 698b92278b3f4e5025dfc524 99b6642b014ea4bb
portuguese23 6a7e0e35ad3f0c5af0a591c1 815252a2183b9717 698b92330f78129fdee24dab 617facb3b52f1db4
portuguese24 6a7e0e3814e77865ea002238 6c8f22135cd030ec 698b92368b3f4e5025dfc52b 8c5979f73ee2ba4d
portuguese25 6a7e0e3cc85bb508a1d90e3e 7a952ad93f357a9b 698b923c3414fc2c3cc729da 50319067e121200c
portuguese26 6a7e0e3ec53dc45c490021fd fbad243bac3c2dfe 698b92406ae58a5239c7298c 32fe932f922d0f01
portuguese27 6a7e0e41fd6a20fe5f0021ea 1e1b4307a6f3bfaf 698b9244ad673dff16c728e6 8efe603f2a192454
portuguese28 6a7e0e44ad3f0c5af0a591cf 26cf09ef59a25f1f 698b9249e10d85de00dfc4e9 e2b4b59bf2dee3e9
portuguese29 6a7e0e47c85bb508a1d90e45 a78baf455fb72c2e 698b924f6ae58a5239c7298e 78ce6e74111f2ea1
portuguese30 6a7e0e4dc53dc45c49002200 a9ce7dc6dc035f0f 698b9258a082c494d1c72a9e 52d06bbb140c4d39
portuguese31 6a7e0e4fc53dc45c49002202 b595f547179de203 698b925ed1672a4697e24ba0 83b1074ee1de8d29
portuguese32 6a7e0e527ebdf08df7d90d18 0078bcd23d81f49e 698b9261cffa45e4fee24c8b 37be65f23d37ab85
portuguese33 6a7e0e554e1beb3d3ad90d3a fe1884e8145fe9d7 698b92683414fc2c3cc729ec fb688c78f7a7caad
portuguese34 6a7e0e5814e77865ea002246 719bf8189662a6a6 698b926e3414fc2c3cc729ee 1c4b7df0b6145f31
portuguese35 6a7e0e5b020b0cac01a592ca 8a662dec18cbfb30 698b9271a082c494d1c72aab 39f67de81d895276
portuguese36 6a7e0e5ead3f0c5af0a5920b 4d52548d8939d110 698b92773414fc2c3cc729f5 4947c4b404bae85a
portuguese37 6a7e0e6314e77865ea002248 c8a2796db5ae734d 698b927cf685f0cd3ee24b6d c2a244422c37699b
portuguese38 6a7e0e664e1beb3d3ad90d42 78b6ad503df6f933 698b927f3f82f496ffdfc429 9e815ed7de7fee41
english1 6a7e01944704944492a592a6 793245fc4ad246c3 8stjc 7d8c3fa308d69599
english2 6a7e02d70b60ccab68a59229 338bbcfc64333b2c 698ab375dc24b717cac72d26 f673e274f0ac151f
english3 6a7e02fb9135102ed1d90daf 1153033406c5799c 698ab4f0e434ecbfebe2509b 6bb92eb6a916123f
english6 6a7e03839135102ed1d90e1c fb5f30278db1aa20 698abeb879eaefc57bc728e1 816f4868e4278f94
english7 6a7e03a97300250c720021d0 46070d617af85d5c sv5ru 79516b30f42a373f
english8 6a7e03cb43e20f0d7600218b f528431b59215db5 698abff72c59920a23dfc3e7 94faab648e1d2746
english9 6a7e03f7f68dae732bd90e81 79f2b26a059d20f5 698b46d24fce80bff3dfcf41 5983a1ee1c34ed2d
english10 6a7e0199b2bb7f6338a59337 814da78bf2a48865 tpjc2 34edf2a5ae6eb784
english11 6a7e01be4704944492a593bf edb9c6b3d3f5bf59 cb7qz f1db8835c10d9e99
english14 6a7e02344704944492a5940e 3cf3401095ea07bc 698ab298791d8e0a02e24b92 439477c9ffeec716
english15 6a7e025c51f281fcf2a592bd 25f4aaee7c04cae6 698ab2b99163e0d3badfc685 6e56bdd32f1e4c13
english16 6a7e028154152551e80022e8 aba8b44d432b3235 698ab2dc9163e0d3badfc69a 2d8b0c5d4c9c86e2
english18 6a7e02cc4704944492a59458 70ebcb980651213e 698ab326791d8e0a02e24cdb 504d4455ea5dcabb
english19 6a7e02d43cb996957c0022c2 7ad6685134227692 698ab34aa77edfa196dfc698 788b04384233bd59
english20 6a7e02da54152551e8002321 6ef09068264cab7f 698ab378f4ebf8ed23e250e5 d5528713cbe48fac
english21 6a7e02dc54152551e8002324 9ee680ac4ad6db2d 698ab39c9163e0d3badfc7ec 621141cd8a094fd0
english23 6a7e02e79135102ed1d90d99 f07c0e1235fe56af 3j8su bea1e801469f32af
english24 6a7e02e99135102ed1d90d9b e17b35cbe3e37246 698ab40f791d8e0a02e24d8b 4fec9235ab823821
english25 6a7e02ecf68dae732bd90dec 7ea9b6c3245ed1be 698ab430f4ebf8ed23e2515d 98fb18c310ac2c65
english27 6a7e02f36e8569a18600232e de4c94da95535e68 698ab47a859abb5890c72e00 5a9fbc481366720b
english30 6a7e02fe6e8569a186002339 a62e1e7cd10ee995 698ab4f479594d6a0ec73142 0bf75628377cea4f
english32 6a7e0308c30d364536a59253 3a4fdd93bd4c0953 698ab53985b4936731c72e40 6c3d9497a2853785
english33 6a7e030cf68dae732bd90e02 a5913c93dc02775c 698ab562791d8e0a02e24eac f0497f7f9e19c1aa
english34 6a7e03113cb996957c0022ec 6b9ccd809a5d6abe tg35p f3bb02bfd730aa79
english38 6a7e031fc30d364536a5927d 0f0025d01c38b160 pgs58 dd93114e158e49b9
english40 6a7e032a5911737b1ba5916c 6cf1e6e2f1e90e62 698ab660b1a0f415a5dfc766 b56934ad6fe9c61a
english43 6a7e03339135102ed1d90df4 693976aa627a9bdc 698ab6e39163e0d3badfc983 0c7cfedcfbe7e613
english45 6a7e033a7300250c72002191 57265c3518e64b14 698ab73dca7a2e2f4fdfccb6 482823d3e9e2b8cc
english49 6a7e034901b669f1c0d90ee7 7d841496ff6dad8c 698ab7da9163e0d3badfc9cc e48a6972c96ea1ed
english50 6a7e0351f68dae732bd90e29 4066b1862402625d 698ab80be434ecbfebe251a8 d1e58e59b1777791
english56 6a7e037651f281fcf2a5931e ae7aef43ed62ebe7 698abe2e639ff81584c7291c df288b69c43b91d2
english57 6a7e0379c30d364536a59292 c0d0187388454f4e 698abe5296061ded02c72b39 2b9057e236e856eb
english58 6a7e037bf68dae732bd90e48 1241d163378ba6b6 698abe74791d8e0a02e25140 116d3a677e29fc8f
english69 6a7e03a60b60ccab68a592b0 62ce3ff6d29beb49 698abfa5b9132e74e5e24eb4 fc43363da21b6f7d
english72 6a7e03b1c30d364536a592c1 fb04ce8f71eaaf8b 698abfb73d9d151d12e24dd2 ffbaf8f79f4255e2
english73 6a7e03b443e20f0d76002183 889db65a3209ba66 698abfb9b1a0f415a5dfcae5 708cfc73994b6b02
english80 6a7e03d143e20f0d7600218f 9aa78ce7efda243b 698abffab1a0f415a5dfcbf3 27c25321c36bfb8c
english85 6a7e03e19135102ed1d90e5f ca8fe981d6878ff9 698b46c052d60e8bd6c73256 6ceb19d5033046b8
english134 6a7e021554152551e80022c4 418c6aef9ca3a0fe mct5k 9959d6b05dfac25c
english156 6a7e02736e8569a1860022e7 b67c5060080b6ac1 698ab2cfdc24b717cac72cdc 7500adfbe4fbaae5"""

if __name__ == "__main__":
    main()
