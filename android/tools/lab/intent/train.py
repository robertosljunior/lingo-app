"""Teaches a small network whether a sentence fulfils a goal, and examines it on the app's own scenes.

It reads the goal and up to three ways to reach it, as the app has for its scenes ("Ask the price. How
much is it? / What does it cost?"), and the sentence. Goals invented by the learner come without ways,
so it practises that too. In the exam the sentence being tried is never among the ways.

usage: python train.py <scenes.jsonl> <scenarios.txt> <out dir> [base model] [--epochs 4] [--rate 5e-5] [--batch 64]
"""
import argparse
import json
import os
import random
import re
import sys

import numpy as np
import torch
from transformers import AutoModelForSequenceClassification, AutoTokenizer

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import meaning as M  # noqa: E402

PLAIN = re.compile(r"[^a-z0-9]+")


def plain(s):
    return PLAIN.sub(" ", s.lower()).strip()


def shown(goal, ways):
    """The first text of the pair. Intention.kt writes the same."""
    return goal + ". " + " / ".join(ways) if ways else goal


def pairs(path, forbidden, rng):
    """(goal, sentence, 0..1) of every pair on which writer and judge agree, and strangers from other scenes."""
    scenes, out = [json.loads(l) for l in open(path, encoding="utf8")], []
    dropped = 0
    ways = {}
    for s in scenes:
        for goal, said, kind, p in s:
            if kind == "yes" and p > .5 and plain(said) not in forbidden:
                ways.setdefault(goal, []).append(said)
    for s in scenes:
        for goal, said, kind, p in s:
            if plain(goal) in forbidden or plain(said) in forbidden:
                continue
            if kind == "yes" and p > .5:
                out.append((goal, said, 1.0))
            elif kind != "yes" and p < .2:
                out.append((goal, said, 0.0))
            else:
                dropped += 1
    every = [(i, r[1]) for i, s in enumerate(scenes) for r in s if r[2] == "yes"]
    for i, s in enumerate(scenes):
        for g in {r[0] for r in s}:
            for j, x in rng.sample(every, 3):
                if i != j and plain(g) not in forbidden:
                    out.append((g, x, 0.0))
    print(f"{len(scenes)} scenes, {len(out)} pairs, {dropped} dropped for disagreement, {np.mean([y for *_, y in out]):.0%} right")
    return out, ways


def exam(book, score, with_ways):
    """The same questions as meaning.py: does each example reach its goal, and do the others stay out?"""
    rng = np.random.default_rng(3)
    every = [e for s in book for g in s["goals"] for e in g]
    ask, kind = [], []
    for s in book:
        for g, own in enumerate(s["goals"]):
            for e in own:
                for k, name in enumerate(s["names"]):
                    ask.append((shown(name, [x for x in s["goals"][k] if x != e] if with_ways else []), e))
                    kind.append("own" if k == g else "rival")
            for x in rng.choice([x for x in every if x not in own], 8, replace=False):
                ask.append((shown(s["names"][g], own if with_ways else []), x))
                kind.append("other")
    p, kind = np.array(score(ask)), np.array(kind)
    for k in ("rival", "other"):
        M.curve(f"against {k}", p[kind == "own"], p[kind == k])
    wrong = sorted(((v, a) for v, a, k in zip(p, ask, kind) if k != "own"), reverse=True)
    missed = sorted((v, a) for v, a, k in zip(p, ask, kind) if k == "own")
    return p, kind, wrong[:25], missed[:25]


def as_in_the_app(book, score, strangers=.02, quiet=False):
    """What the learner lives: of the three goals of the scene the likeliest is taken, if it is likely enough.

    Returns the limit at which one unrelated sentence in fifty ticks a goal, and how many right sentences pass there."""
    rng = np.random.default_rng(8)
    every = [(i, e) for i, s in enumerate(book) for g in s["goals"] for e in g]
    ask, what = [], []
    for i, s in enumerate(book):
        for g, own in enumerate(s["goals"]):
            for e in own:
                ask += [(shown(name, [x for x in s["goals"][k] if x != e]), e) for k, name in enumerate(s["names"])]
                what.append(g)
        for j in rng.choice(len(every), 40, replace=False):
            if every[j][0] != i:
                ask += [(shown(name, s["goals"][k]), every[j][1]) for k, name in enumerate(s["names"])]
                what.append(-1)
    p, what = np.array(score(ask)).reshape(-1, 3), np.array(what)
    best, top = p.argmax(1), p.max(1)
    own = what >= 0
    limit = float(np.quantile(top[~own], 1 - strangers))
    if not quiet:
        print("as in the app, the best of three goals:")
        for q in (.005, .01, .02, .03, .05):
            z = float(np.quantile(top[~own], 1 - q))
            print(f"   unrelated sentences {q:.1%}: right goal {np.mean((best == what)[own] & (top[own] > z)):.1%}, another goal of the scene {np.mean((best != what)[own] & (top[own] > z)):.1%} (limit {z:.2f})", flush=True)
    return limit, float(np.mean((best == what)[own] & (top[own] > limit)))


def exam_words(book):
    """Everything the exam will ask: none of it may be in the lessons."""
    return {plain(x) for s in book for x in s["names"] + [e for g in s["goals"] for e in g]}


class Reader:
    """A network that reads a goal and a sentence, on the graphics card."""

    def __init__(self, base):
        self.tok = AutoTokenizer.from_pretrained(base)
        self.net = AutoModelForSequenceClassification.from_pretrained(base, num_labels=1, ignore_mismatched_sizes=True).cuda()

    def feed(self, ps):
        return self.tok([a for a, _ in ps], [b for _, b in ps], return_tensors="pt", padding=True, truncation=True, max_length=128).to("cuda")

    @torch.inference_mode()
    def score(self, ps):
        self.net.eval()
        out, order = [0.0] * len(ps), sorted(range(len(ps)), key=lambda i: len(ps[i][0]) + len(ps[i][1]))
        for i in range(0, len(order), 256):
            part = order[i:i + 256]
            with torch.autocast("cuda", dtype=torch.float16):
                z = self.net(**self.feed([ps[k] for k in part])).logits[:, 0]
            for k, v in zip(part, z.float().tolist()):
                out[k] = v
        return out

    def learn(self, rows, text, epochs, batch, rate, rng):
        """rows: (goal, sentence, 0..1); [text] turns a goal and a sentence into what the network reads as the first of the two."""
        opt = torch.optim.AdamW(self.net.parameters(), lr=rate, weight_decay=.01)
        plan = torch.optim.lr_scheduler.OneCycleLR(opt, rate, total_steps=epochs * (len(rows) // batch) + 1, pct_start=.1)
        # In 16 bits the smallest corrections would become zero: they are made larger on the way back.
        scaler, loss = torch.amp.GradScaler("cuda"), torch.nn.BCEWithLogitsLoss()
        for epoch in range(epochs):
            rng.shuffle(rows)
            self.net.train()
            total = 0.0
            for i in range(0, len(rows) - batch + 1, batch):
                b = rows[i:i + batch]
                with torch.autocast("cuda", dtype=torch.float16):
                    z = self.net(**self.feed([(text(g, s), s) for g, s, _ in b])).logits[:, 0]
                e = loss(z.float(), torch.tensor([y for *_, y in b], device="cuda") * .94 + .03)
                opt.zero_grad()
                scaler.scale(e).backward()
                scaler.unscale_(opt)
                torch.nn.utils.clip_grad_norm_(self.net.parameters(), 1.0)
                before = scaler.get_scale()
                scaler.step(opt)
                scaler.update()
                if scaler.get_scale() >= before:
                    plan.step()
                total += e.item()
            print(f"epoch {epoch + 1}: loss {total / (len(rows) // batch):.3f}", flush=True)

    def save(self, out):
        os.makedirs(out, exist_ok=True)
        self.net.save_pretrained(out)
        self.tok.save_pretrained(out)


def report(book, score):
    print("only the goal:")
    exam(book, score, False)
    print("the goal and two or three ways to reach it:")
    _, _, wrong, missed = exam(book, score, True)
    as_in_the_app(book, score)
    print("passes and should not?")
    for v, a in wrong:
        print(f"  {v:5.2f} [{a[0]}] {a[1]}")
    print("missed:")
    for v, a in missed:
        print(f"  {v:5.2f} [{a[0]}] {a[1]}", flush=True)


def main():
    a = argparse.ArgumentParser()
    a.add_argument("data")
    a.add_argument("scenes")
    a.add_argument("out")
    a.add_argument("base", nargs="?", default="sentence-transformers/all-MiniLM-L6-v2")
    a.add_argument("--epochs", type=int, default=4)
    a.add_argument("--rate", type=float, default=5e-5)
    a.add_argument("--batch", type=int, default=64)
    a = a.parse_args()
    data, scenes, out = a.data, a.scenes, a.out
    rng = random.Random(5)
    torch.manual_seed(5)
    book = M.scenes(scenes)
    forbidden = exam_words(book)
    rows, ways = pairs(data, forbidden, rng)

    def with_some(goal, said):
        w = [x for x in ways.get(goal, []) if x != said]
        return shown(goal, rng.sample(w, min(len(w), rng.choice([0, 1, 2, 2, 3, 3]))))

    reader = Reader(a.base)
    reader.learn(rows, with_some, a.epochs, a.batch, a.rate, rng)
    report(book, reader.score)
    reader.save(out)


if __name__ == "__main__":
    main()
