"""Freezes the lines with which voices are compared: python voice_lines.py <assets folder> <out.tsv>

They are lines of the app itself, drawn once with a fixed seed, before any voice was compared with them (V05-02). Two
sets that never mix: "dev", to find out what makes a voice sound artificial, and "kept", which is only read to confirm
what was already decided. The 42 cases of docs/android-next/v0.5-beta/casos.tsv are a third thing: a list of regressions.
"""
from __future__ import annotations

import gzip
import os
import random
import re
import sys

KINDS = {
    # name: how many in each set, and what a line of that kind looks like
    "short": (8, lambda t, n: n <= 5 and t.count(".") + t.count("!") + t.count("?") == 1),
    "question": (10, lambda t, n: n > 5 and t.endswith("?") and len(re.findall(r"[.!?]", t)) == 1 and "," not in t),
    "comma": (10, lambda t, n: n >= 8 and "," in t and len(re.findall(r"[.!?]", t)) == 1),
    "two": (10, lambda t, n: 8 <= n <= 20 and len(re.findall(r"[.!?]", t)) == 2),
    "three": (4, lambda t, n: n >= 9 and len(re.findall(r"[.!?]", t)) == 3),
    "long": (6, lambda t, n: n >= 14 and len(re.findall(r"[.!?]", t)) <= 2),
}


def main():
    assets, out = sys.argv[1:3]
    known = {l.split("\t")[0] for l in gzip.open(os.path.join(assets, "lexicon.bin")).read().decode().splitlines()}
    lines = []
    for f in ("scenarios.txt", "groups.txt"):
        for l in open(os.path.join(assets, f), encoding="utf8"):
            m = re.match(r"^(?:-(?:\w+)?|[ABC][:~=]) (.+)$", l.strip())
            t = m.group(1).replace("’", "'") if m else ""
            # Only what any voice can read as it stands: no blanks to fill in, no numbers, no name that no dictionary has.
            if t and re.fullmatch(r"[A-Z][A-Za-z' ,.!?]+[.!?]", t) and ".." not in t and all(w.lower() in known for w in re.findall(r"[A-Za-z']+", t)):
                lines.append(t)
    lines = sorted(set(lines))
    random.Random(20261224).shuffle(lines)
    rows, used = [], set()
    for kind, (many, fits) in KINDS.items():
        some = [t for t in lines if t not in used and fits(t, len(t.split()))][:2 * many]
        assert len(some) == 2 * many, f"only {len(some)} lines of the kind {kind}"
        used |= set(some)
        for i, t in enumerate(some):
            rows.append((f"{kind}-{i // 2 + 1:02d}{'dk'[i % 2]}", "dev" if i % 2 == 0 else "kept", kind, t))
    with open(out, "w", encoding="utf8", newline="\n") as o:
        o.write("id\tset\tkind\ttext\n")
        for r in sorted(rows, key=lambda r: (r[1], r[0])):
            o.write("\t".join(r) + "\n")
    print(len(lines), "lines to draw from,", len(rows), "drawn")


if __name__ == "__main__":
    main()
