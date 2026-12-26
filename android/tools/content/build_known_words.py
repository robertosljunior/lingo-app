"""The words somebody may think of when a sound goes wrong: "three" with a T is "tree". See core/speech/AnotherWord.kt.

usage: python build_known_words.py <lexicon.bin> <sentences.bin> <out known_words.txt>

Common words that stand in the approved sentences, without names, abbreviations and whatever does not suit a child: a dictionary is full of those, and
"your bed sounded like Bev" helps nobody. One word a line, in the order of the alphabet.
"""
import collections
import gzip
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from build_minimal_pairs import unfit  # noqa: E402

KNOWN = 3.0  # on the scale of the dictionary: once in a million words

# Letters, names and foreign words that got into the sentences; short words that are only half of another one.
NEVER = set("ai al am pm ca co com em est ex fe fi ha hi jr ka ko ku mi mo mu na ne ni nu os pa pi po pu ra ri ro ru sa se si ta te ti tu va vi wa wu ya "
            "boston paris london china japan spain france italy brazil texas maria anna emma jack john james david peter paul bill bob george henry joe".split())


def main(lexicon, sentences, out):
    used = collections.Counter(w for l in gzip.open(sentences).read().decode().splitlines() if not l.startswith("#") for w in set(re.findall(r"(?<![A-Z.?!] )\b[a-z]+(?:'[a-z]+)*", l.split("\t")[5])))
    words = []
    for l in gzip.open(lexicon).read().decode().splitlines():
        w, z, _ = l.split("\t")
        if (ord(z) - 48) / 5 >= KNOWN and used[w] and w.isalpha() and 2 <= len(w) <= 14 and w not in NEVER and not unfit(w):
            words.append(w)
    with open(out, "w", encoding="utf8", newline="\n") as f:
        f.write("\n".join(sorted(words)) + "\n")
    print(len(words), "words")


if __name__ == "__main__":
    main(*sys.argv[1:4])
