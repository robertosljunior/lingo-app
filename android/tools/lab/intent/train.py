"""Teaches a small network whether a sentence fulfils a goal, and examines it on the app's own scenes.

It reads the goal and up to three ways to reach it, as the app has for its scenes ("Ask the price. How
much is it? / What does it cost?"), and the sentence. Goals invented by the learner come without ways,
so it practises that too. In the exam the sentence being tried is never among the ways.

usage: python train.py <scenes.jsonl> <scenarios.txt> <out dir> [base model]
"""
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

EPOCHS, BATCH, RATE = 4, 64, 5e-5


def shown(goal, ways):
    """The first text of the pair. Intention.kt writes the same."""
    return goal + ". " + " / ".join(ways) if ways else goal


def pairs(path, forbidden, rng):
    """(goal, sentence, 0..1) of every pair on which writer and judge agree, and strangers from other scenes."""
    scenes, out = [json.loads(l) for l in open(path, encoding="utf8")], []
    plain = lambda s: re.sub(r"\W+", " ", s.lower()).strip()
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


def main():
    data, scenes, out = sys.argv[1:4]
    base = sys.argv[4] if len(sys.argv) > 4 else "sentence-transformers/all-MiniLM-L6-v2"
    rng = random.Random(5)
    torch.manual_seed(5)
    book = M.scenes(scenes)
    plain = lambda s: re.sub(r"\W+", " ", s.lower()).strip()
    forbidden = {plain(x) for s in book for x in s["names"] + [e for g in s["goals"] for e in g]}
    rows, ways = pairs(data, forbidden, rng)

    def with_some(goal, said):
        w = [x for x in ways.get(goal, []) if x != said]
        return shown(goal, rng.sample(w, min(len(w), rng.choice([0, 1, 2, 2, 3, 3]))))

    tok = AutoTokenizer.from_pretrained(base)
    net = AutoModelForSequenceClassification.from_pretrained(base, num_labels=1).cuda()

    def feed(ps):
        return tok([a for a, _ in ps], [b for _, b in ps], return_tensors="pt", padding=True, truncation=True, max_length=128).to("cuda")

    @torch.inference_mode()
    def score(ps):
        net.eval()
        return [v for i in range(0, len(ps), 256) for v in net(**feed(ps[i:i + 256])).logits[:, 0].float().tolist()]

    steps = EPOCHS * (len(rows) // BATCH)
    opt = torch.optim.AdamW(net.parameters(), lr=RATE, weight_decay=.01)
    plan = torch.optim.lr_scheduler.OneCycleLR(opt, RATE, total_steps=steps + 1, pct_start=.1)
    loss = torch.nn.BCEWithLogitsLoss()
    for epoch in range(EPOCHS):
        rng.shuffle(rows)
        net.train()
        total = 0.0
        for i in range(0, len(rows) - BATCH + 1, BATCH):
            b = rows[i:i + BATCH]
            with torch.autocast("cuda", dtype=torch.float16):
                z = net(**feed([(with_some(g, s), s) for g, s, _ in b])).logits[:, 0]
            e = loss(z.float(), torch.tensor([y for *_, y in b], device="cuda") * .94 + .03)
            opt.zero_grad()
            e.backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1.0)
            opt.step()
            plan.step()
            total += e.item()
        print(f"epoch {epoch + 1}: loss {total / (len(rows) // BATCH):.3f}", flush=True)
    print("only the goal:")
    exam(book, score, False)
    print("the goal and two or three ways to reach it:")
    p, kind, wrong, missed = exam(book, score, True)
    print("passes and should not?")
    for v, a in wrong:
        print(f"  {v:5.2f} [{a[0]}] {a[1]}")
    print("missed:")
    for v, a in missed:
        print(f"  {v:5.2f} [{a[0]}] {a[1]}")
    os.makedirs(out, exist_ok=True)
    net.save_pretrained(out)
    tok.save_pretrained(out)


if __name__ == "__main__":
    main()
