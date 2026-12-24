"""Mines everyday minimal pairs for the contrasts Brazilian speakers confuse.

usage: python build_minimal_pairs.py <lexicon.bin> <sentences.bin> <out minimal_pairs.tsv>

Output: contrast TAB word1 TAB word2, best pairs (both words common) first. Only words that people
really use in the approved sentences: a dictionary is full of names and abbreviations.
"""
import collections
import gzip
import os
import re
import sys

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
from build_sentences import BLOCK, BLOCK_STEM, KID_BLOCK, KID_NEVER, KID_STEM, NAMES  # noqa: E402

SOUNDS = ("AA AE AH AW AY B CH D DH EH ER EY F G HH IH IY JH K L M N NG OW OY P R S SH T TH UH UW V W Y Z AO ZH").split()
CONTRASTS = [("IH", "IY"), ("AE", "EH"), ("AH", "AA"), ("AH", "AE"), ("UH", "UW"), ("TH", "T"), ("TH", "S"), ("TH", "F"), ("DH", "D"), ("DH", "Z"),
             ("R", "HH"), ("SH", "CH"), ("T", "CH"), ("D", "JH"), ("S", "Z"), ("N", "NG"), ("M", "N"), ("V", "B"), ("P", "B"), ("K", "G"), ("F", "V"),
             ("EH", "EY"), ("AO", "OW"), ("ER", "AO"), ("L", "R"), ("Y", "JH"), ("T", "D"), ("AH", "UH"), ("ER", "EH"), ("AY", "EY")]
AVOID = BLOCK | NAMES | set("""sheet shit beach bitch piece piss six sex sects sucks cunt count cock dick dyke hoe ho horny coke tits tit teat bum butt anal rectum
boob boobs balls nuts screw screwed strip stripper thong panties bra suck sucking lick licking hump pimp crack crap dope dyke fag faggot pedo homo
wank wanker prick twat knob bang banged penny willy wiener johnson nigger niggers chink spic paki gook kike tard cum semen testicles nipple nipples
bin laden isis nra gop dem rep der des mein les den von van las los san del el jo joe lou sue pam jen jan jill ann anne ian leo lee kim kate kay may
sal ted ned ed tim ron rob ray roy russ seth sean sid stan todd wes zach zac von hon ha uh um ah oh eh mm hm vs mr mrs ms dr st nd rd th inc ltd corp
pt bt ft lb lbs oz kg km cm mm mb gb tb hz khz cc dc ac ip os pc tv uk eu un ii iii iv vi vii viii ix xi xx xl re de la le et al ad ed em en
ve matt finn thor wrath raf hath fi ing hong wong chan chang dong ping su jay jon don terry gene jeff shane ruth fred sam ben mike boyd vp bp ref rev
gee yuri yi ye ji gen jess yale ur aw earl cos bert curse thee tho dye thou dow thy mod kobe josh max alex wang yang lang rae mae fay cass cale dale
gail hal cal mel del dell hewitt burke kirk clark mark marc carl karl luke jake jude dean glenn lynn lyn lena tina gina dana hank rick nick nicky mick
micky billy jimmy tommy bobby betty sally polly molly holly milly tilly jerry gary barry harry larry kerry perry sherry cherry ty tyre hughes
juan jun rome kane pre pro bro cons ups apps euro ye owe awe lew loo poe doe roe moe noe coe ma na mon hon fen ken len ren sen zen yen inn mast bas ass mat met
""".split())


SHADY = set("sin sins cop cops gut guts hang hangs meth hash gin joint joints feud hooker tart slag sod arse bong".split())


def unfit(w):
    """Everybody practises the same pairs, so they all have to suit a child."""
    return w in AVOID or w in SHADY or w in KID_BLOCK or bool(BLOCK_STEM.match(w) or KID_STEM.match(w) or KID_NEVER.fullmatch(w))


def main():
    used_in = collections.Counter(w for l in gzip.open(sys.argv[2]).read().decode().splitlines() if not l.startswith("#") for w in set(re.findall(r"[a-z]+(?:'[a-z]+)*", l.split("\t")[5].lower())))
    lex = {}
    for l in gzip.open(sys.argv[1]).read().decode().splitlines():
        w, z, p = l.split("\t")
        zipf = (ord(z) - 48) / 5
        if zipf < 3.4 or used_in[w] < 2 or unfit(w) or "'" in w or len(w) < 2 or len(w) > 8:
            continue
        ph, i = [], 0
        s = p.split("|")[0]
        while i < len(s):
            name = SOUNDS[ord(s[i]) - 64]
            i += 1
            st = ""
            if i < len(s) and s[i].isdigit():
                st = s[i]
                i += 1
            ph.append((name, st))
        lex[w] = (zipf, tuple(ph))
    by = {}
    for w, (z, ph) in lex.items():
        by.setdefault(tuple(ph), []).append(w)
    out = []
    for a, b in CONTRASTS:
        found = {}
        for w, (z, ph) in lex.items():
            for i, (n, st) in enumerate(ph):
                if n != a or (st == "0" and a not in ("IH",)):
                    continue
                other = ph[:i] + ((b, st),) + ph[i + 1:]
                for v in by.get(other, []):
                    if sum(1 for x in ph if x[1] != "") > 2 or (w, v) in found:
                        continue
                    found[(w, v)] = min(z, lex[v][0]) - 0.15 * len(ph)
        best = sorted(found.items(), key=lambda x: -x[1])
        used, keep = {}, []
        for (w, v), _ in best:
            if used.get(w, 0) >= 1 or used.get(v, 0) >= 1:
                continue
            used[w] = used.get(w, 0) + 1
            used[v] = used.get(v, 0) + 1
            keep.append((w, v))
        for w, v in keep[:28]:
            out.append(f"{a}_{b}\t{w}\t{v}")
        print(f"{a}/{b}: {len(keep)}  ", ", ".join(f"{w}-{v}" for w, v in keep[:12]))
    open(sys.argv[3], "w", encoding="utf8", newline="\n").write("\n".join(out) + "\n")
    print(len(out), "pairs")


if __name__ == "__main__":
    main()
