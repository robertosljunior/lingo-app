"""Builds app/src/main/assets/lexicon.bin from the CMU Pronouncing Dictionary.

usage: python build_lexicon.py <cmudict.dict> <out lexicon.bin>

One line per word, sorted bytewise so the app can binary-search it without parsing:
    word TAB zipf TAB pron [| pron ...]
zipf is one character, '0' + round(zipf frequency * 5) (0 = unknown word, ~8 = "the").
A pronunciation is a string where every sound is chr(64 + index in SOUNDS) and every vowel is
followed by its stress digit. AO and ZH keep their own symbols for display even though the
acoustic model cannot separate them from AA and SH.
"""
import gzip
import re
import sys

from wordfreq import zipf_frequency

SOUNDS = ("AA AE AH AW AY B CH D DH EH ER EY F G HH IH IY JH K L M N NG OW OY P R S "
          "SH T TH UH UW V W Y Z AO ZH").split()
CODE = {s: chr(64 + i) for i, s in enumerate(SOUNDS)}

# Names and places used by Lingo's characters and scenarios that CMUdict lacks or gets wrong.
EXTRA = {
    "aoife": ["IY1 F AH0"], "brennan": ["B R EH1 N AH0 N"], "callum": ["K AE1 L AH0 M"], "declan": ["D EH1 K L AH0 N"],
    "lindiwe": ["L IH0 N D IY1 W EY0"], "arjun": ["AA1 R JH UW0 N", "AA1 R JH AH0 N"], "nair": ["N AY1 ER0", "N EH1 R"],
    "bengaluru": ["B EH1 NG G AH0 L UH2 R UW0"], "fraser": ["F R EY1 Z ER0"], "molefe": ["M OW0 L EH1 F EY0"],
    "edinburgh": ["EH1 D AH0 N B ER0 AH0", "EH1 D AH0 N B R AH0", "EH1 D IH0 N B AH0 R OW2"],
    "lingo": ["L IH1 NG G OW0"], "wifi": ["W AY1 F AY2"], "app": ["AE1 P"], "apps": ["AE1 P S"], "email": ["IY1 M EY2 L"],
    "emails": ["IY1 M EY2 L Z"], "online": ["AO1 N L AY2 N"], "smartphone": ["S M AA1 R T F OW2 N"], "selfie": ["S EH1 L F IY0"],
    "podcast": ["P AA1 D K AE2 S T"], "podcasts": ["P AA1 D K AE2 S T S"], "blog": ["B L AO1 G"], "youtube": ["Y UW1 T UW2 B"],
    "google": ["G UW1 G AH0 L"], "netflix": ["N EH1 T F L IH2 K S"], "tiktok": ["T IH1 K T AA2 K"], "covid": ["K OW1 V IH0 D"],
}


def main():
    src, out = sys.argv[1:3]
    words = {}
    for line in open(src, encoding="utf8"):
        line = line.split("#")[0].strip()
        if not line:
            continue
        w, *ph = line.split()
        w = re.sub(r"\(\d+\)$", "", w).lower()
        if not re.fullmatch(r"[a-z][a-z']*|'(?:em|til|cause|bout|tis|twas)", w) or not ph:
            continue
        words.setdefault(w, []).append(ph)
    for w, prons in EXTRA.items():
        words[w] = [p.split() for p in prons]
    lines = []
    for w, prons in words.items():
        enc = []
        for ph in prons:
            s = ""
            for p in ph:
                base = p.rstrip("012")
                s += CODE[base] + (p[len(base):] if p != base else "")
            if s not in enc:
                enc.append(s)
        z = zipf_frequency(w, "en")
        lines.append(f"{w}\t{chr(48 + round(z * 5))}\t{'|'.join(enc)}")
    lines.sort(key=lambda x: x.split("\t")[0].encode())
    data = ("\n".join(lines) + "\n").encode()
    with open(out, "wb") as f:
        f.write(gzip.compress(data, 9, mtime=0))
    print(len(lines), "words,", len(data) // 1024, "KiB raw,", sum(z.count("|") for z in lines), "extra variants")


if __name__ == "__main__":
    main()
