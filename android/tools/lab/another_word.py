"""Which habits of Brazilians change what is understood, and which are only an accent? Counted with the sentences and the dictionary of the app.

usage: python another_word.py <lexicon.bin> <sentences.bin> [<out.tsv>]

For every habit: in how many of 100 words of the sentences can it happen, and how often does another word come out when it does ("three" as "tree",
"live" as "leave", "eyes" as "ice"). A word counts as another one when whoever listens is likely to know it and to think of it: it is at most ten times
rarer than the one that was meant. "Tink" for "think" is no word, and is understood; "sink" is one.

Little words of grammar are left out: "and" without its D and "his" without its H is how natives say them, and nobody is misled.

This is what linguists call functional load. Munro and Derwing (2006, https://doi.org/10.1016/j.system.2006.09.004) let people listen to sentences with
one sound changed: mistakes of high load hurt understanding, those of low load hardly at all, however many there were.

What it cannot see: a word that is no other word and still is not understood, and what the rest of the sentence gives away. For that there are the studies
in which people listened to Brazilians (docs/android-next/pos-0.5/erros-de-brasileiros.md).
"""
from __future__ import annotations

import collections
import gzip
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from habits import SMALL, VOWELS, lexicon  # noqa: E402

STOPS = "B D G K P T".split()
RARER = 1.0  # tenfold, on the scale of the dictionary
KNOWN = 3.0  # once in a million words: "ail" and "ere" are words, and nobody thinks of them


def plain(ph):
    return [p for p, _ in ph]


def swap(a, b, where=lambda ph, i: True):
    """Every way to say a word with one [a] turned into [b], which is a sound, several, or none."""
    into = [b] if isinstance(b, str) and b else list(b or [])

    def at(ph):
        for i, (p, _) in enumerate(ph):
            if p == a and where(ph, i):
                yield plain(ph[:i]) + into + plain(ph[i + 1:])
    return at


def first(ph, i):
    return i == 0


def last(ph, i):
    return i == len(ph) - 1 and i > 0


def strong(ph, i):
    return ph[i][1] > 0


def closing(ph, i):
    return i > 0 and (i == len(ph) - 1 or ph[i + 1][0] not in VOWELS)


def before(*sounds):
    return lambda ph, i: i + 1 < len(ph) and ph[i + 1][0] in sounds


def both(*all_):
    return lambda ph, i: all(f(ph, i) for f in all_)


def past(w):
    return len(w) > 4 and w.endswith("ed") and not w.endswith("eed") and w not in ("hundred", "sacred", "naked")


def syllable(word, ph):
    """"Worked" in two syllables."""
    if past(word) and ph[-1][0] in "TD" and ph[-2][0] not in ("T", "D", "IH", "AH"):
        yield plain(ph[:-1]) + ["IH", "D"]


def support(ph):
    """"Eschool" and "bigui"."""
    if ph[0][0] == "S" and len(ph) > 2 and ph[1][0] in "T P K M N L W".split():
        yield ["IH"] + plain(ph)
    if ph[-1][0] in STOPS + ["F", "V", "CH", "JH"] and len(ph) > 2:
        yield plain(ph) + ["IY"]


# The difficulty in Skill.kt, and the ways Brazilians say it: each takes the sounds of a word and gives those that come out.
SLIPS = {
    "th": [("TH > T", swap("TH", "T")), ("TH > S", swap("TH", "S")), ("TH > F", swap("TH", "F"))],
    "dh": [("DH > D", swap("DH", "D")), ("DH > Z", swap("DH", "Z"))],
    "ih_iy": [("IH > IY", swap("IH", "IY", strong)), ("IY > IH", swap("IY", "IH", strong))],
    "ae": [("AE > EH", swap("AE", "EH", strong))],
    "eh": [("EH > AE", swap("EH", "AE", strong)), ("EH > EY", swap("EH", "EY", strong))],
    "uh": [("AH > AA", swap("AH", "AA", strong)), ("AH > OW", swap("AH", "OW", strong))],
    "oo": [("UH > UW", swap("UH", "UW", strong)), ("UW > UH", swap("UW", "UH", strong))],
    "er": [("ER > OR", swap("ER", ["AA", "R"], strong)), ("ER > EHR", swap("ER", ["EH", "R"], strong))],
    "aa": [("AA > OW", swap("AA", "OW", strong))],
    "glide": [("OW > AA", swap("OW", "AA", strong)), ("EY > EH", swap("EY", "EH", strong))],
    "r": [("R > H", swap("R", "HH", first))],
    "h": [("H > nothing", swap("HH", "", first)), ("H > R", swap("HH", "R", first))],
    "final_l": [("L > U", swap("L", "UW", closing)), ("L > O", swap("L", "OW", closing))],
    "nasal_end": [("M > N", swap("M", "N", last)), ("N > M", swap("N", "M", last)), ("NG > N", swap("NG", "N", last))],
    "ti": [("T > CH", swap("T", "CH", before("IY", "IH")))],
    "di": [("D > JH", swap("D", "JH", before("IY", "IH")))],
    "extra_vowel": [("a vowel more", support)],
    "final_cons": [(f"{c} > nothing", swap(c, "", last)) for c in "T D K P V B".split()],
    "z": [("Z > S", swap("Z", "S", last))],
    "snow": [("S > Z", swap("S", "Z", both(first, before("M", "N", "L"))))],
    "sh_ch": [("SH > CH", swap("SH", "CH")), ("CH > SH", swap("CH", "SH"))],
    "w": [("W > nothing", swap("W", "", both(first, before("UH", "UW"))))],
    "y": [("Y > JH", swap("Y", "JH", first))],
    "vf": [("V > F", swap("V", "F", last)), ("V > B", swap("V", "B")), ("B > P", swap("B", "P", last))],
    "sk": [("G > K", swap("G", "K", last))],
    "ed": [("-ED in a syllable of its own", None)],
}


def words_of(path):
    with open(path, "rb") as f:
        b = f.read()
    for l in (gzip.decompress(b) if b[:2] == b"\x1f\x8b" else b).decode("utf8").splitlines()[1:]:
        yield from re.findall(r"[a-z]+(?:'[a-z]+)*", l.split("\t")[5].lower().replace("’", "'"))


def count(lexpath, sentences):
    """One row for every way of every difficulty: how many of 100 words said have a place for it, and how many of those become another word."""
    with gzip.open(lexpath) as f:
        zipf = {w: (ord(z) - 48) / 5 for w, z, _ in (l.split("\t") for l in f.read().decode().splitlines())}
    lex = lexicon(lexpath)
    sounds = collections.defaultdict(list)
    for w, all_ in lex.items():
        # Names and letters are in the dictionary too: only what is common counts, and an apostrophe makes no new word here.
        if zipf[w] >= KNOWN and "'" not in w and (len(w) > 1 or w in "ai"):
            for v in all_:
                sounds[tuple(plain(v))].append(w)
    tokens = collections.Counter(w for w in words_of(sentences) if w in lex)
    total = sum(tokens.values())
    for skill, ways in SLIPS.items():
        for name, way in ways:
            place = other = 0.0
            seen = collections.Counter()
            for w, c in tokens.items():
                if w in SMALL or w.split("'")[0] in SMALL:
                    continue
                ph = lex[w][0]
                mine = {tuple(plain(v)) for v in lex[w]}
                for r in (way(ph) if way else syllable(w, ph)):
                    place += c
                    near = [x for x in sounds.get(tuple(r), ()) if zipf[x] >= zipf[w] - RARER and x != w] if tuple(r) not in mine else []
                    if near:
                        best = max(near, key=zipf.get)
                        # Whoever listens thinks of the commoner word of the two more easily.
                        other += c * 10 ** zipf[best] / (10 ** zipf[best] + 10 ** zipf[w])
                        seen[f"{w} > {best}"] += c
            yield skill, name, 100 * place / total, 100 * other / max(place, 1), 100 * other / total, [k for k, _ in seen.most_common(5)]


def main(lexpath, sentences, out=None):
    rows = list(count(lexpath, sentences))
    print(f"{'':12s} {'':28s} in so many of 100   another word comes   words of 100 lost,\n{'':12s} {'':28s} words of a sentence out so often, %      if it always happened")
    for skill, name, a, b, c, ex in sorted(rows, key=lambda r: -r[4]):
        print(f"{skill:12s} {name:28s}{a:12.2f}{b:20.1f}{c:20.3f}      {', '.join(ex)}")
    if out:
        with open(out, "w", encoding="utf8", newline="\n") as f:
            f.write("dificuldade\ttroca\tpalavras de 100 em que cabe\tvira outra palavra, %\tpalavras trocadas de 100, se acontecesse sempre\texemplos\n")
            for skill, name, a, b, c, ex in sorted(rows, key=lambda r: -r[4]):
                f.write("\t".join([f"snd.{skill}", name.replace("nothing", "nada").replace("-ED in a syllable of its own", "-ED em sílaba própria").replace("a vowel more", "uma vogal a mais")] + [f"{v:.{d}f}".replace(".", ",") for v, d in ((a, 2), (b, 1), (c, 3))] + [", ".join(ex)]) + "\n")


if __name__ == "__main__":
    main(*sys.argv[1:])
