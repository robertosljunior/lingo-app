"""Writes the word list of the Piper voices: how each word of the app's dictionary is said.

usage: python build_voice_words.py <lexicon.bin> <tokens.txt of the voice> <en-gb-x-rp|en-us> <out.txt> [sentences.tsv]

The voices learned from eSpeak's marks, so every word is converted once, here, with that same tool:
the phone needs no phonemiser. Little words such as "to" and "of" get the form they have inside
sentences, otherwise every word would be stressed and sentences would march. For British voices the
forms are written below; for American ones they are counted in real sentences.
"""
from __future__ import annotations

import collections
import gzip
import re
import sys

import espeakng_loader
from phonemizer.backend import EspeakBackend
from phonemizer.backend.espeak.wrapper import EspeakWrapper
from phonemizer.separator import Separator

WEAK = {
    "a": "ɐ", "an": "ɐn", "the": "ðə", "to": "tə", "of": "əv", "and": "ənd", "for": "fə", "at": "ət", "from": "fɹəm", "can": "kən", "them": "ðəm", "as": "əz", "than": "ðən",
    "some": "səm", "but": "bət", "was": "wəz", "were": "wə",
}
QUIET = ("i you he she it we they me him her us my your his its our their is are am be been in on with by or if that this do does did have has had will would could should not so "
         "i'm you're he's she's it's we're they're i'll you'll we'll i've you've we've i'd you'd there what who").split()


def counted(say, path):
    """The commonest form of each little word in the middle of sentences."""
    seen = collections.defaultdict(collections.Counter)
    lines = [l.split("\t")[0] for l in open(path, encoding="utf8").read().splitlines()]
    lines = [l for l in lines if re.fullmatch(r"[A-Za-z' ,]+[.?!]", l)][:12000]
    little = set(WEAK) | set(QUIET)
    for i in range(0, len(lines), 2000):
        part = lines[i:i + 2000]
        for l, p in zip(part, say.phonemize(part, separator=Separator(phone="", word=" ", syllable=""), strip=True)):
            words, marks = re.findall(r"[a-z']+", l.lower()), p.split()
            if len(words) == len(marks):
                for w, m in list(zip(words, marks))[:-1]:
                    if w in little:
                        seen[w][m] += 1
    return {w: c.most_common(1)[0][0] for w, c in seen.items() if sum(c.values()) >= 5}


def main():
    lexicon, tokens, accent, out = sys.argv[1:5]
    known = {l.rsplit(" ", 1)[0] for l in open(tokens, encoding="utf8").read().splitlines() if l}
    words = [l.split("\t")[0] for l in gzip.open(lexicon).read().decode().splitlines()]
    EspeakWrapper.set_library(espeakng_loader.get_library_path())
    EspeakWrapper.set_data_path(espeakng_loader.get_data_path())
    say = EspeakBackend(accent, preserve_punctuation=False, with_stress=True)
    if len(sys.argv) > 5:
        weak, quiet = counted(say, sys.argv[5]), set()
        print({w: weak[w] for w in list(WEAK) if w in weak})
    else:
        weak, quiet = WEAK, set(QUIET)
    rows, lost = [], 0
    for i in range(0, len(words), 4000):
        part = words[i:i + 4000]
        for w, p in zip(part, say.phonemize(part, separator=Separator(phone="", word=" ", syllable=""), strip=True)):
            p = weak.get(w) or (p.replace("ˈ", "").replace("ˌ", "") if w in quiet else p)
            marks = [c for c in p.replace(" ", "") if c in known]
            if not marks:
                lost += 1
                continue
            rows.append(f"{w} || {' '.join(marks)}")
    open(out, "w", encoding="utf8", newline="\n").write("\n".join(rows) + "\n")
    print(len(rows), "words", lost, "without pronunciation")
    for w in ("water", "park", "dance", "laugh", "girl", "schedule", "to", "comfortable", "thought", "little"):
        print(next(r for r in rows if r.startswith(w + " ")))


if __name__ == "__main__":
    main()
