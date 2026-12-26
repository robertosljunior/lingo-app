"""How the words of SpellingTraps.kt come out when somebody reads them letter by letter, as Portuguese is read: "walk" with its L, "author" with an "au".

usage: python build_misread.py <out.txt>

One line for each way: word, trap, what happens, the place among the sounds of the dictionary, the sound. "+" puts it before that place, "=" in its place:

    walk    l       +2 L        W AO [L] K
    author  au      =0 AW       [AW] TH ER

Only what Brazilians were heard doing (docs/android-next/pos-0.5/erros-de-brasileiros.md) or what the letters leave no doubt about, and only where the place is
clear: a word whose sounds do not show it is left out and named. The short vowels of "money" and "public" are not here: the habits of the judge hear those.
"""
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, os.path.join(HERE, "..", "lab"))
import habits as H  # noqa: E402

TRAPS = os.path.join(HERE, "..", "..", "core", "src", "main", "kotlin", "app", "lingo", "core", "speech", "SpellingTraps.kt")
LEXICON = os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "lexicon.bin")


def words():
    """trap -> its words, as the app has them"""
    s = open(TRAPS, encoding="utf8").read()
    s = s[s.index("val all: List<Trap>"):s.index("private val byWord")]
    out = {}
    for part in re.split(r"\n        Trap\(", s)[1:]:
        texts = re.findall(r'"((?:[^"\\]|\\.)*)"', part)
        out[texts[0]] = " ".join(texts[3:]).split()
    return out


def only(ph, *names, stress=None, last=False):
    """The place of the one sound that has one of these names, or None."""
    at = [i for i, (p, s) in enumerate(ph) if p in names and (stress is None or (s > 0) == stress)]
    return at[-1] if at and last else at[0] if len(at) == 1 else None


def between(ph, before, after):
    """The place of [after] where it comes right behind one of [before]."""
    at = [i for i in range(1, len(ph)) if ph[i - 1][0] in before and ph[i][0] in after]
    return at[0] if len(at) == 1 else None


V = H.VOWELS
GOOD = {"greasy", "house", "appropriate"}  # half of America has a Z in "greasy"; "to house" and "to appropriate" are verbs, and read like that


def ways(trap, w, ph):
    """[(put before or in the place, place, sound)]"""
    names = [p for p, _ in ph]
    if w in GOOD:
        return []
    put = lambda i, *s: [("+", i, x) for x in s] if i is not None else []  # noqa: E731
    turn = lambda i, *s: [("=", i, x) for x in s if i is not None and names[i] != x] if i is not None else []  # noqa: E731
    if trap == "l":  # "uóuk": at the end of a syllable the L of Brazil is a U
        i = between(ph, V, set("K F D V M".split())) if w not in ("sidewalk", "sidewalks", "halfway", "couldn't", "shouldn't", "wouldn't", "salmon", "behalf") else {
            "sidewalk": 5, "sidewalks": 5, "halfway": 2, "couldn't": 2, "shouldn't": 2, "wouldn't": 2, "salmon": 2, "behalf": 4}[w]
        return put(i, "L", "UW")
    if trap == "b":
        i = names.index("M") + 1 if "M" in names and w not in ("subtle",) else between(ph, V, {"T"})
        return put(i, "B")
    if trap == "au":
        return turn(only(ph, "AA", stress=True) if only(ph, "AA", stress=True) is not None else only(ph, "AA"), "AW")
    if trap == "ou":
        return turn(only(ph, "AH", stress=True), "AW", "OW")
    if trap == "ate":
        i = [k for k in range(1, len(ph)) if names[k] == "T" and names[k - 1] in ("AH", "IH") and (k + 1 == len(ph) or names[k + 1] == "L")]
        return turn(i[-1] - 1 if i else None, "EY")
    if trap == "age":
        i = [k for k in range(1, len(ph)) if names[k] == "JH" and names[k - 1] in ("AH", "IH") and k >= len(ph) - 3]
        return turn(i[-1] - 1 if i else None, "EY")
    if trap == "ous":
        i = [k for k in range(1, len(ph)) if names[k] == "S" and names[k - 1] in ("AH", "IH") and k == len(ph) - 1]
        return turn(i[0] - 1 if i else None, "OW", "UW")
    if trap == "s":
        if w == "misunderstand":
            return turn(names.index("S"), "Z")
        at = [k for k, p in enumerate(names) if p == "S" and 0 < k and (k + 1 < len(names) or w.endswith("e"))]
        # "Suitcase", "disappoint": the S that stands between two vowels on paper.
        inside = [k for k in at if names[k - 1] in V | {"R", "N"} and (k + 1 == len(names) or names[k + 1] in V | {"T", "M", "IH"})]
        return turn(inside[-1] if inside and (len(inside) == 1 or w not in ("basis", "crisis", "analysis")) else inside[0] if inside else None, "Z")
    if trap == "tion":
        i = [k for k in range(1, len(ph)) if names[k] == "N" and names[k - 1] == "AH" and names[k - 2] in ("SH", "CH")]
        return turn(i[-1] - 1 if i else None, "OW")
    if trap == "ea":
        return turn(only(ph, "EH", stress=True), "IY")
    if trap == "gu":
        return put(1 if names[0] in ("G", "B") else None, "W")
    if trap == "ui":
        i = only(ph, "UW")
        return put(None if i is None else i + 1, "IY")
    if trap == "k":
        return put(0 if names[0] == "N" else None, "K")
    if trap == "w":
        if names[0] == "R":
            return put(0, "W")
        return put(names.index("S") + 1, "W") if w.startswith(("answer", "sword")) else []
    if trap == "t":
        k = names.index("S") if "S" in names[1:] else names.index("F") if w == "soften" else None
        if w == "wrestler":
            k = names.index("S")
        return put(None if k is None else k + 1, "T")
    if trap == "g":
        k = max(i for i, p in enumerate(names) if p == "N") if w not in ("assignment", "assignments", "designing", "resign") else names.index("N")
        return put(k, "G")
    if trap == "h":
        return put(0, "HH") if names[0] in V else []
    if trap == "s mudo":
        return put(1, "S")
    if trap == "p":
        return put(names.index("T") if w == "receipt" else 0, "P")
    if trap == "ei":
        return turn(only(ph, "IY", stress=True), "EY")
    return None


def main(out):
    lex, lines, left = H.lexicon(LEXICON), [], []
    for trap, ws in words().items():
        for w in ws:
            ph = lex.get(w, [None])[0]
            r = ways(trap, w, ph) if ph else []
            if r is None:
                break
            if not r:
                left.append(f"{w} ({trap}: {' '.join(p for p, _ in ph) if ph else 'not in the dictionary'})")
            lines += [f"{w}\t{trap}\t{how}{at} {s}\t{' '.join(f'[{s}]' if how == '=' and i == at else (f'[{s}] ' if how == '+' and i == at else '') + p for i, (p, _) in enumerate(ph)) + (f' [{s}]' if how == '+' and at == len(ph) else '')}" for how, at, s in r]
    open(out, "w", encoding="utf8", newline="\n").write("\n".join(lines) + "\n")
    print(len({l.split("\t")[0] for l in lines}), "words,", len(lines), "ways; left out:", ", ".join(left))


if __name__ == "__main__":
    main(sys.argv[1])
