"""Teaches a network small enough for a phone to agree with larger ones that are not.

usage: python distill.py <scenes.jsonl> <scenarios.txt> <out dir> <student base> <teacher dir> [more teachers]
       [--epochs 5] [--rate 8e-5] [--batch 128] [--pairs 500]

The teachers (made by train.py from larger bases) say how sure they are of every goal of a place with every sentence
said there, also of the pairs that writer and judge could not agree on. That is ten times more to learn from, and
"almost" stays "almost" instead of becoming yes or no. The scenes of the app are kept out of it: they are the exam.
"""
import argparse
import json
import os
import random
import sys

import numpy as np
import torch

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import train as T  # noqa: E402


def everything(path, forbidden, most, rng):
    """(goal as the network reads it, sentence) of each place, and some sentences from elsewhere."""
    scenes = [json.loads(l) for l in open(path, encoding="utf8")]
    elsewhere = [r[1] for s in scenes for r in s if T.plain(r[1]) not in forbidden]
    out = []
    for s in scenes:
        ways, said = {}, []
        for goal, x, kind, p in s:
            if T.plain(goal) in forbidden or T.plain(x) in forbidden:
                continue
            ways.setdefault(goal, [])
            said.append(x)
            if kind == "yes" and p > .5:
                ways[goal].append(x)
        said = list(dict.fromkeys(said))
        here = [(g, x) for g in ways for x in said]
        # What does the thing is rare among all the pairs, and is what matters most: it is never left out.
        own = [(g, x) for g in ways for x in ways[g]]
        here = own + rng.sample(here, min(len(here), max(0, most - len(own)))) + [(g, x) for g in ways for x in rng.sample(elsewhere, 6)]
        for g, x in here:
            w = [y for y in ways[g] if y != x]
            out.append((T.shown(g, rng.sample(w, min(len(w), rng.choice([0, 1, 2, 2, 3, 3])))), x))
    return out


def main():
    a = argparse.ArgumentParser()
    a.add_argument("data")
    a.add_argument("scenes")
    a.add_argument("out")
    a.add_argument("student")
    a.add_argument("teachers", nargs="+")
    a.add_argument("--epochs", type=int, default=5)
    a.add_argument("--rate", type=float, default=8e-5)
    a.add_argument("--batch", type=int, default=128)
    a.add_argument("--pairs", type=int, default=500)
    a = a.parse_args()
    rng = random.Random(6)
    torch.manual_seed(6)
    book = T.M.scenes(a.scenes)
    pairs = everything(a.data, T.exam_words(book), a.pairs, rng)
    print(len(pairs), "pairs to agree on", flush=True)
    sure = np.zeros(len(pairs))
    for t in a.teachers:
        teacher = T.Reader(t)
        sure += np.array(teacher.score(pairs)) / len(a.teachers)
        print("teacher", os.path.basename(t))
        T.exam(book, teacher.score, True)
        T.as_in_the_app(book, teacher.score)
        del teacher
        torch.cuda.empty_cache()
    soft = 1 / (1 + np.exp(-sure))
    print(f"the teachers say yes to {np.mean(soft > .5):.0%}, and are unsure (0.1 to 0.9) of {np.mean((soft > .1) & (soft < .9)):.0%}", flush=True)
    student = T.Reader(a.student)
    # learn() pulls the targets slightly inwards; the teachers' own doubt is kept.
    student.learn([(g, x, float(y)) for (g, x), y in zip(pairs, soft)], lambda g, _: g, a.epochs, a.batch, a.rate, rng)
    print("student", a.student)
    T.report(book, student.score)
    student.save(a.out)


if __name__ == "__main__":
    main()
