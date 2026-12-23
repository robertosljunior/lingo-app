"""Writes the pronunciation lexicon of the British Piper voices.

usage: python build_british_lexicon.py <lexicon.bin> <tokens.txt of the voice> <out lexicon.txt>

The voices were trained on eSpeak's "en-gb-x-rp" phonemes, so every word of the app's dictionary is
converted once, here, with that same voice: the phone needs no phonemiser. Little words such as
"to" and "of" get their weak form, otherwise every word would be stressed and sentences would march.
"""
from __future__ import annotations

import gzip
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


def main():
    lexicon, tokens, out = sys.argv[1:4]
    known = {l.rsplit(" ", 1)[0] for l in open(tokens, encoding="utf8").read().splitlines() if l}
    words = [l.split("\t")[0] for l in gzip.open(lexicon).read().decode().splitlines()]
    EspeakWrapper.set_library(espeakng_loader.get_library_path())
    EspeakWrapper.set_data_path(espeakng_loader.get_data_path())
    say = EspeakBackend("en-gb-x-rp", preserve_punctuation=False, with_stress=True)
    rows, lost = [], 0
    for i in range(0, len(words), 4000):
        part = words[i:i + 4000]
        for w, p in zip(part, say.phonemize(part, separator=Separator(phone="", word=" ", syllable=""), strip=True)):
            p = WEAK.get(w) or (p.replace("ˈ", "").replace("ˌ", "") if w in QUIET else p)
            marks = [c for c in p.replace(" ", "") if c in known]
            if not marks:
                lost += 1
                continue
            rows.append(f"{w} || {' '.join(marks)}")
    open(out, "w", encoding="utf8", newline="\n").write("\n".join(rows) + "\n")
    print(len(rows), "words", lost, "without pronunciation")
    for w in ("water", "park", "dance", "laugh", "girl", "schedule", "to", "comfortable", "thought"):
        print(next(r for r in rows if r.startswith(w + " ")))


if __name__ == "__main__":
    main()
