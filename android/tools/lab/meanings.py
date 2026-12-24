"""The small table that tells the app which words mean nearly the same, and how much each sign of it counts.

  table  cuts potion-base-8M (MinishLab, MIT: static vectors that learned from bge-base-en-v1.5) down to what a phone needs:
         only the pieces that the words of our dictionary are made of, 128 numbers each instead of 256, 4 bits instead of 32.
         30 MB become 2, and in the exam below nothing is lost
  fit    reads the signs that the app itself wrote down (core/…/bench/AskedBench.kt, "signs") and sets their weights and the
         limit. Weights and limit come from every other scene; the rest only judges

usage: python meanings.py table <potion-base-8M dir> <lexicon.bin> <out: meaning.bin>
       python meanings.py fit   <signs.tsv> [asked.tsv]
"""
import gzip
import re
import struct
import sys

import numpy as np

NUMBERS = 128
SPECIAL = ["[UNK]", "[CLS]", "[SEP]"]


def table(source, lexicon, out):
    from safetensors.numpy import load_file
    from tokenizers import Tokenizer

    cut = Tokenizer.from_file(source + "/tokenizer.json")
    full = load_file(source + "/model.safetensors")
    full = full[list(full)[0]].astype(np.float32)
    text = {i: t for t, i in cut.get_vocab().items()}
    used = set()
    for line in gzip.open(lexicon).read().decode("utf8").splitlines():
        if line and not line.startswith("#"):
            used.update(cut.encode(line.split("\t")[0].lower(), add_special_tokens=False).ids)
    plain = re.compile(r"(##)?[a-z0-9']+")
    # Digits and letters alone are always there, so that nothing is impossible to spell.
    kept = [i for i in range(len(full)) if plain.fullmatch(text.get(i, "")) and (i in used or text[i].removeprefix("##").isdigit() or len(text[i].removeprefix("##")) == 1)]
    e = full[kept]
    _, _, turn = np.linalg.svd(e, full_matrices=False)
    small = e @ turn[:NUMBERS].T
    scale = np.abs(small).max(1) / 7
    scale[scale == 0] = 1
    q = np.clip(np.round(small / scale[:, None]), -7, 7).astype(np.int8) + 8
    names = "\n".join(SPECIAL + [text[i] for i in kept]).encode("utf8")
    blank = len(SPECIAL)
    with open(out, "wb") as f:
        f.write(struct.pack(">4siii", b"LMN1", blank + len(kept), NUMBERS, len(names)))
        f.write(names)
        f.write(np.concatenate([np.zeros(blank), scale]).astype(">f4").tobytes())
        f.write((np.concatenate([np.full((blank, NUMBERS), 8), q])[:, ::2].astype(np.uint8) << 4 | np.concatenate([np.full((blank, NUMBERS), 8), q])[:, 1::2].astype(np.uint8)).tobytes())
    print(len(kept), "pieces,", NUMBERS, "numbers each; kept", f"{(small ** 2).sum() / (e ** 2).sum():.1%} of what they say")


def read(path):
    """scene, right fact (-1: none), kind of question, then one row of signs per fact."""
    rows = []
    for line in open(path, encoding="utf8"):
        scene, right, kind, question, facts = line.rstrip("\n").split("\t")
        x = np.array([[float(v) for v in f.split(",")] for f in facts.split(";")])
        rows.append((int(scene), {int(r) for r in right.split(",")}, kind, question, x))
    return rows


def fit(paths):
    from sklearn.linear_model import LogisticRegression

    rows = [r for p in paths for r in read(p)]
    # An unknown question teaches as well: none of the facts is right.
    teach = [r for r in rows if r[0] % 2 == 0 and r[2] != "elsewhere"]
    x = np.concatenate([r[4] for r in teach])
    y = np.concatenate([[k in r[1] for k in range(len(r[4]))] for r in teach])
    m = LogisticRegression(max_iter=5000).fit(x, y)
    print("weights:", ", ".join(f"{w:.2f}f" for w in m.coef_[0]), "| base:", f"{m.intercept_[0]:.2f}f")
    scored = [(r, m.decision_function(r[4])) for r in rows]

    def count(half, limit, kind):
        right = wrong = n = 0
        for (scene, good, k, _, _), p in scored:
            if scene % 2 != half or k != kind:
                continue
            n += 1
            g = int(np.argmax(p))
            if p[g] > limit:
                right, wrong = right + (g in good), wrong + (g not in good)
        return (100 * right / n, 100 * wrong / n, n) if n else (0, 0, 0)

    kinds = sorted({r[2] for r in rows})
    for limit in np.arange(-1, 3.1, .25):
        print(f"limit {limit:5.2f}", *(f"| {k}: right {a[0]:.1f}% wrong {a[1]:.1f}% ; judged right {b[0]:.1f}% wrong {b[1]:.1f}% of {b[2]}" for k in kinds for a, b in [(count(0, limit, k), count(1, limit, k))]))


if __name__ == "__main__":
    if sys.argv[1] == "table":
        table(*sys.argv[2:5])
    else:
        fit(sys.argv[2:])
