"""Learners whose mistakes people marked sound by sound, as lists for the judge (kind "marked").

usage: python marked.py l2arctic <out> <lexicon.bin> <parquet...>              the sentences of L2-ARCTIC that were marked by hand
       python marked.py epadb    <out> <lexicon.bin> <repository> <train|test> EpaDB, 30 people who may teach or 20 who may not
       python marked.py marks    <out> <lexicon.bin> <repository> <train|test> the same without any sound: only the list, to look at the marks
       python marked.py count    <folders with list.jsonl...>                  what they were marked for, sound by sound

  L2-ARCTIC  Texas A&M and Iowa State University, https://psi.engr.tamu.edu/l2-arctic-corpus, CC BY-NC 4.0. 24 people, four for each of Arabic, Mandarin,
             Hindi, Korean, Spanish and Vietnamese; 3,599 sentences with every sound that was changed, left out or added. Kept at
             https://huggingface.co/datasets/chikingsley/l2-arctic-manual-v5.0-16k with the same licence.
  EpaDB      Universidad de Buenos Aires, https://doi.org/10.21437/Interspeech.2019-1839, CC BY-NC 4.0. 50 Argentines who read 64 short sentences at home.
             Kept at https://github.com/donggangj/EpaDB with the same licence.

Not for sale: whoever learns from these two may not be sold, and says so (rights.py). The owner allowed them to teach in the laboratory on 25 December 2026,
because Lingo has no price. What was taught with them is not published without another yes.

Phoneticians write down everything they hear, and most of it is an accent. Here only another sound of English counts as a mistake. What natives do as well,
and what nobody has to change, is neither right nor wrong and teaches nothing: weak vowels, the R that the British leave out, a T between vowels that is only
a touch, the last T or D before a consonant, an O without its glide, a B, D or G that hardly closes, and whatever the annotators themselves left open.
"""
from __future__ import annotations

import collections
import glob
import io
import json
import os
import re
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ctc_gop as G  # noqa: E402
import habits as H  # noqa: E402

VOWELS = H.VOWELS
# EpaDB writes more than the sounds of English: breath after a stop, the vowels and the tapped R of Spanish, stops that hardly close.
SPANISH = {"Th": "T", "Kh": "K", "Ph": "P", "Sh": "SH", "LL": "L", "AX": "AH", "A": "AA", "E": "EH", "I": "IY", "O": "O", "U": "UW", "BH": "BH", "GH": "GH", "X": "X", "RR": "DX", "DX": "DX", "OSH": "OW",
           "EDX": "EH", "ADX": "AA", "ODX": "OW", "UWDX": "UW", "AR": "AA", "ARR": "AA", "UR": "UH", "OR": "OW", "IR": "IH"}
KNOWN = set(G.PHONES) | {"AO", "ZH", "DX", "O", "BH", "GH", "X"}


def plain(p):
    """One of the 39 sounds, or one of the few that are none of them and stay as they are."""
    return p if p in ("DX", "O", "BH", "GH", "X", "-") else G.norm_phone(p)


Said = collections.namedtuple("Said", "meant heard more")  # the sound of the text; what came: a sound, "-" for nothing, None when nobody can tell; what came beside it


# ---------------------------------------------------------------------------------- which word a sound belongs to

def distance(a, b):
    d = list(range(len(b) + 1))
    for i, x in enumerate(a, 1):
        last, d[0] = d[0], i
        for j, y in enumerate(b, 1):
            last, d[j] = d[j], min(d[j] + 1, d[j - 1] + 1, last + (0 if x == y else .6 if x in VOWELS and y in VOWELS else 1))
    return d[-1]


def words_of(words, sounds, lex):
    """Where each word begins and ends in the row of sounds, and the way of the dictionary that fits best; None when text and sounds are not the same thing."""
    n, m = len(words), len(sounds)
    best = [[(1e9, 0, None)] * (m + 1) for _ in range(n + 1)]
    best[0][0] = (0.0, 0, None)
    plain_ = [G.norm_phone(p) for p in sounds]
    for k, w in enumerate(words, 1):
        ways = lex.get(w) or lex.get(w.replace("'", "")) or []
        short, long = min(map(len, ways), default=1) - 3, max(map(len, ways), default=13) + 3
        for j in range(1, m + 1):
            for i in range(max(0, j - long), min(j, j - short + 1)):
                before = best[k - 1][i][0]
                if before >= best[k][j][0]:
                    continue
                piece = plain_[i:j]
                cost, way = min(((distance([p for p, _ in v], piece), v) for v in ways), key=lambda t: t[0], default=(.5 * (j - i), None))
                if before + cost < best[k][j][0]:
                    best[k][j] = (before + cost, i, way)
    if best[n][m][0] > .3 * m:
        return None
    out, j = [], m
    for k in range(n, 0, -1):
        _, i, way = best[k][j]
        out.append((i, j, way))
        j = i
    return out[::-1]


def stresses(piece, way):
    """The stress of each sound of a word by the dictionary: -1 for consonants, 0 for a weak vowel. Unknown words count as strong everywhere."""
    if way is None:
        return [1 if G.norm_phone(p) in VOWELS else -1 for p in piece]
    vowels = [s for p, s in way if p in VOWELS]
    mine = [i for i, p in enumerate(piece) if G.norm_phone(p) in VOWELS]
    out = [-1] * len(piece)
    for n, i in enumerate(mine):
        out[i] = vowels[n] if len(vowels) == len(mine) else max(vowels, default=1)
    return out


# ---------------------------------------------------------------------------------- mistake, accent, or neither

def verdict(word, k, row, strong, after):
    """What came for sound [k] of a word: the sound itself when it is right, another one, "-" for nothing, or None when it is an accent or nobody can tell.

    @param after the first sound of the next word, None at the end"""
    p, said = plain(row[k].meant), row[k].heard
    if said is None:
        return None
    said = plain(said)
    if said == p:
        return p
    nxt = plain(row[k + 1].meant) if k + 1 < len(row) else after
    before = plain(row[k - 1].meant) if k else None
    last = k == len(row) - 1
    if p in VOWELS and strong[k] <= 0:
        return None  # a weak vowel: natives say many things there
    if p == "ER" and (said == "AH" or said in VOWELS and said not in ("EH", "AA", "OW", "UH", "IH")):
        return None  # "work" without its R, as in London
    if p == "R" and said == "-" and before in VOWELS and nxt not in VOWELS:
        return None
    if p in ("T", "D") and said == "DX":
        return p
    if p in ("T", "D") and said == "-" and last and before not in VOWELS and (after is None or after not in VOWELS):
        return None  # "las' week"
    if said == "-" and word in H.SMALL:
        return None  # "an'", "o'"
    if nxt in ("R", "NG") and {p, said} in ({"IH", "IY"}, {"EH", "AE"}, {"UH", "UW"}, {"UH", "AA"}):
        return None
    if said == "O":
        return None if p in ("AA", "OW") else "OW"
    if said == "BH":
        return "B" if p == "V" else None if p == "B" else "B"
    if said == "GH":
        return None if p == "G" else "G"
    if said == "X":
        return None if p == "HH" else "HH"
    if (p, said) in (("D", "DH"), ("Y", "IY"), ("Y", "-"), ("W", "UW"), ("HH", "-")) and (p != "HH" or word in H.SMALL):
        return None
    return said


def truth_of(words, row, lex):
    """For every word its sounds as judge.py reads them: [meant, heard, marks, added]."""
    at = words_of(words, [s.meant for s in row], lex)
    if at is None:
        return None
    out = []
    for w, (i, j, way) in zip(words, at):
        piece = row[i:j]
        strong = stresses([s.meant for s in piece], way)
        after = plain(row[j].meant) if j < len(row) else None
        out.append([[plain(s.meant), verdict(w, k, piece, strong, after), "", [plain(m) for m in s.more if plain(m) in VOWELS]] for k, s in enumerate(piece)])
    return out


def shelve(shelf, x, words, truth, **more):
    if x is None:
        shelf.list.write(json.dumps({"id": f"{os.path.basename(shelf.out)}-{shelf.n + 1}", "wav": "", "text": " ".join(words), "kind": "marked", "truth": truth, **more}) + "\n")
        shelf.n += 1
    else:
        shelf.add(x * .06 / (np.sqrt((x ** 2).mean()) + 1e-6), " ".join(words), kind="marked", truth=truth, **more)


# ---------------------------------------------------------------------------------- L2-ARCTIC

EXAM = {"NJS", "TLV", "TNI", "TXHC", "YKWK", "ZHAA"}  # one person of each language, those everybody keeps for their exams


def events(rows):
    """The sounds of the text in their order, with what was heard for each. What was added stands beside its neighbours, as in judge.py."""
    row, waiting = [], []
    for e in rows:
        meant, said, kind = e["canonical_raw"], e["perceived_raw"], e["error_type"]
        if kind.startswith("add"):
            m = re.sub(r"[^A-Z]", "", (said or "").upper())
            if m in KNOWN and row:
                row[-1] = row[-1]._replace(more=[*row[-1].more, m])
            if m in KNOWN:
                waiting.append(m)
            continue
        m = re.sub(r"\d", "", meant or "").upper()
        if m in ("SIL", "SP", "SPN", "") or m not in KNOWN and m != "AX":
            continue
        m = "AH" if m == "AX" else m
        if kind == "correct":
            h = m
        elif kind.startswith("del"):
            h = "-"
        else:
            s = re.sub(r"\d", "", said or "").upper()
            h = "AH" if s == "AX" else s if s in KNOWN else None  # "err", or a star for something in between
        row.append(Said(m, h, list(waiting)))
        waiting = []
    return row


def l2arctic(out, lexpath, files):
    import pyarrow.parquet as pq
    import soundfile as sf
    lex, shelf, lost, kinds = H.lexicon(lexpath), H.Shelf(out), 0, collections.Counter()
    for f in files:
        for batch in pq.ParquetFile(f).iter_batches(64):
            for r in batch.to_pylist():
                if r["subset"] != "scripted_manual":
                    continue
                words = re.findall(r"[a-z]+(?:'[a-z]+)*", r["transcript"].lower().replace("’", "'"))
                kinds.update(e["error_type"] for e in r["manual_events"])
                truth = truth_of(words, events(r["manual_events"]), lex)
                x, rate = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float64")
                if truth is None or rate != 16000 or len(x) > 13 * rate:
                    lost += 1
                    continue
                shelve(shelf, x, words, truth, source="l2-arctic", who=r["speaker_id"], language=r["native_language"], sex=r["gender"], part="exam" if r["speaker_id"] in EXAM else "train", line=r["utterance_id"])
    shelf.close()
    print("left out:", lost, "| marks:", dict(kinds))


# ---------------------------------------------------------------------------------- EpaDB

def epa_rows(path):
    row = []
    for l in open(path, encoding="utf8", errors="replace"):
        t = l.split()
        if len(t) < 4:  # the half that may not teach has no times in its lines
            continue
        meant, said = t[1], t[2]
        parts = said.split("+")
        clean = [SPANISH.get(p, p) if "*" not in p else None for p in parts]
        clean = [p if p is None or p in KNOWN or p == "0" else None for p in clean]
        m = SPANISH.get(meant, meant)
        if meant == "0" or m not in KNOWN:
            # Nothing had to be said here. A vowel that was said anyway belongs to its neighbours.
            if clean[0] not in (None, "0") and row:
                row[-1] = row[-1]._replace(more=[*row[-1].more, clean[0]])
            continue
        if len(clean) > 1 and None not in clean:
            here = [p for p in clean if plain(p) == plain(m)]
            rest = [p for p in clean if plain(p) != plain(m)]
            row.append(Said(m, here[0] if here else clean[0], rest if here else clean[1:]))
        else:
            row.append(Said(m, "-" if clean[0] == "0" else clean[0], []))
    return row


def epadb(out, lexpath, root, part, sound=True):
    lex, shelf, lost = H.lexicon(lexpath), H.Shelf(out), 0
    if sound:
        import soundfile as sf
        from scipy.signal import resample_poly
    for d in sorted(glob.glob(os.path.join(root, part, "spkr*"))):
        who = os.path.basename(d)
        for f in sorted(glob.glob(os.path.join(d, "labels", "*.csv"))):
            name = os.path.splitext(os.path.basename(f))[0]
            with open(os.path.join(d, "transcriptions", name + ".lab"), encoding="utf8", errors="replace") as t:
                words = re.findall(r"[a-z]+(?:'[a-z]+)*", t.read().lower().replace("’", "'"))
            words = ["i'm" if w == "im" else w for w in words]
            truth = truth_of(words, epa_rows(f), lex)
            x = None
            if sound and truth is not None:
                x, rate = sf.read(os.path.join(d, "waveforms", name + ".wav"), dtype="float64", always_2d=True)
                g = np.gcd(rate, 16000)
                x = resample_poly(x.mean(1), 16000 // g, rate // g)
            if truth is None or x is not None and len(x) > 13 * 16000:
                lost += 1
                continue
            shelve(shelf, x, words, truth, source="epadb", who=who, language="Spanish", part="exam" if part == "test" else "train", line=name.rsplit("_", 1)[1])
    shelf.close()
    print("left out:", lost)


# ---------------------------------------------------------------------------------- what they were marked for

def count(folders):
    n, wrong, what, people, added = collections.Counter(), collections.Counter(), collections.defaultdict(collections.Counter), collections.defaultdict(set), collections.Counter()
    for f in folders:
        for l in open(os.path.join(f, "list.jsonl"), encoding="utf8"):
            r = json.loads(l)
            people[r["source"], r["part"]].add(r["who"])
            for word in r["truth"]:
                for k, (p, said, _, more) in enumerate(word):
                    if more and (k == len(word) - 1 and p not in VOWELS or k == 0 and p == "S"):
                        added[p, "before" if k == 0 else "after"] += 1
                    if said is None:
                        n["neither"] += 1
                        continue
                    n[p] += 1
                    if said != p:
                        wrong[p] += 1
                        what[p][said] += 1
    print({" ".join(k): len(v) for k, v in people.items()}, "|", sum(v for k, v in n.items() if k != "neither"), "sounds with an answer,", sum(wrong.values()), "wrong,", n["neither"], "neither right nor wrong")
    for p, w in wrong.most_common():
        print(f"{p:4s}{n[p]:7d}{w:6d} wrong {100 * w / n[p]:5.1f}%   " + ", ".join(f"{q} {c}" for q, c in what[p].most_common(6)))
    print("a vowel more:", added.most_common(12))


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "l2arctic":
        l2arctic(a[1], a[2], a[3:])
    elif a[0] in ("epadb", "marks"):
        epadb(a[1], a[2], a[3], a[4], sound=a[0] == "epadb")
    else:
        count(a[1:])
