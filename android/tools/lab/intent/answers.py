"""Can the network of intentions also find what the other person should answer?

usage: python answers.py <trained dir> <scenarios.txt>

Each scene knows a handful of facts, each with two or three ways to ask it. One way is hidden at a time and asked
as if a learner had said it: the network has to choose the fact among those of the scene, or to say that none fits.
Questions of other scenes are asked too: those must be admitted ("I'm not sure about that one"), because a wrong
answer is worse than none. The rules of Gist.kt do this today: 14% right, 2.7% wrong, the rest admitted.
"""
import os
import re
import sys

import numpy as np
import torch
from transformers import AutoModelForSequenceClassification, AutoTokenizer

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import train as T  # noqa: E402


def facts(path):
    scenes = []
    for line in open(path, encoding="utf8"):
        line = line.strip()
        if line.startswith("## "):
            scenes.append([])
        elif line.startswith("@ "):
            ask, answer = line[2:].split("=>")
            scenes[-1].append(([q.strip() for q in ask.split("|")], answer.strip()))
    return scenes


def same(a, b):
    """The same answer written twice, as AnswersTest.kt counts it."""
    x, y = ({w[:5] for w in re.findall(r"[a-z]{3,}", s.lower())} for s in (a, b))
    return len(x & y) * 2 >= min(len(x), len(y))


def main():
    src, path = sys.argv[1:3]
    scenes = facts(path)
    tok = AutoTokenizer.from_pretrained(src)
    where = "cuda" if torch.cuda.is_available() else "cpu"
    net = AutoModelForSequenceClassification.from_pretrained(src).to(where).eval()

    @torch.inference_mode()
    def score(pairs):
        out = []
        for i in range(0, len(pairs), 256):
            b = pairs[i:i + 256]
            out += net(**tok([a for a, _ in b], [q for _, q in b], return_tensors="pt", padding=True, truncation=True, max_length=128).to(where)).logits[:, 0].float().tolist()
        return np.array(out)

    rng = np.random.default_rng(4)
    every = [(i, q) for i, s in enumerate(scenes) for ways, _ in s for q in ways]
    asked = []  # (pairs of this question, index of the right fact or -1, scene)
    for i, s in enumerate(scenes):
        for k, (ways, _) in enumerate(s):
            for q in ways:
                asked.append(([[w for w in x if w != q] for x, _ in s], k, i, q))
        for j in rng.choice(len(every), 12, replace=False):
            if every[j][0] != i:
                asked.append(([x for x, _ in s], -1, i, every[j][1]))
    for name, form in (("only the ways", lambda w: " / ".join(w)), ("as a goal", lambda w: T.shown("Ask this", w))):
        pairs, at = [], []
        for ways, _, _, q in asked:
            at.append((len(pairs), len(pairs) + len(ways)))
            pairs += [(form(w), q) for w in ways]
        p = score(pairs)
        best = [(int(np.argmax(p[a:b])), float(np.max(p[a:b]))) for a, b in at]
        print(name)
        for limit in (-2, -1, 0, 1, 1.5, 2, 2.5, 3):
            right = wrong = none = strange = strangers = 0
            for (ways, k, i, _), (g, v) in zip(asked, best):
                if k < 0:
                    strangers += 1
                    strange += v > limit
                elif v <= limit:
                    none += 1
                elif g == k or same(scenes[i][g][1], scenes[i][k][1]):
                    right += 1
                else:
                    wrong += 1
            n = right + wrong + none
            print(f"  limit {limit:4}: right {right / n:.1%}  wrong {wrong / n:.1%}  admitted {none / n:.1%} | questions of other scenes answered {strange / strangers:.1%}", flush=True)
        shown = [(v, q, scenes[i][g][1]) for (ways, k, i, q), (g, v) in zip(asked, best) if k >= 0 and g != k and not same(scenes[i][g][1], scenes[i][k][1])]
        for v, q, a in sorted(shown, reverse=True)[:12]:
            print(f"    {v:5.2f} {q} -> {a[:80]}")


if __name__ == "__main__":
    main()
