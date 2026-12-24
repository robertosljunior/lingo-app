"""Teaches the sentence corrector with what learners really say. For a machine with a graphics card (Colab, T4: an hour).

usage: python grammar_gpu.py <folder of jle.py> <folder of damage.py> <android folder of the app> <out dir>
                             [--steps 6000] [--rank 32] [--rate 5e-4] [--batch 48] [--seed 1]

The corrector of the app (Unbabel/gec-t5_small, Apache-2.0) learned from written texts. In interviews with learners it
mends 38 mistakes in a hundred. Here it goes on learning, only in small added matrices (LoRA), so that it keeps what it
knows, from three kinds of sentences in each batch:
  a quarter  what learners said in interviews, with the corrections of teachers (NICT JLE Corpus, jle.py);
  a third    right sentences broken in the ways a Brazilian breaks them (damage.py);
  the rest   right sentences, of learners and of natives: most of what people say is right, and has to stay as it is.
A word that changes weighs three times a word that stays, or copying would be the cheapest answer.

The sentences of the app (sentences.bin) and of its tests are an exam, so none of them is taught here. Interviews are
split by person. <out dir>/model is the whole network again, for export_grammar.py; the app decides with GrammarBench.
"""
from __future__ import annotations

import argparse
import difflib
import glob
import gzip
import os
import random
import re
import time

import numpy as np
import torch
from huggingface_hub import hf_hub_download
from sentencepiece import SentencePieceProcessor
from transformers import T5ForConditionalGeneration

REPO, PREFIX, END, PAD = "Unbabel/gec-t5_small", "gec: ", 1, 0


def words(s):
    return re.findall(r"[a-z0-9]+(?:'[a-z]+)*", s.lower().replace(" n't", "n't").replace(" '", "'"))


def rows(path):
    return [l.rstrip("\n").split("\t") for l in open(path, encoding="utf8") if l.strip() and not l.startswith("#")]


def forbidden(app):
    """Everything the app uses to measure its grammar."""
    out = {" ".join(words(l.split("\t")[5])) for l in gzip.open(os.path.join(app, "app/src/main/assets/sentences.bin")).read().decode().splitlines() if not l.startswith("#")}
    for f in glob.glob(os.path.join(app, "**", "grammar_*.tsv"), recursive=True):
        for r in rows(f):
            out |= {" ".join(words(c)) for c in r}
    return out


class Teacher:
    def __init__(self, a):
        self.sp = SentencePieceProcessor(model_file=hf_hub_download(REPO, "spiece.model"))
        self.rng = random.Random(a.seed)
        no = forbidden(a.app)
        free = lambda *s: not any(" ".join(words(x)) in no for x in s)  # noqa: E731
        real = [r for r in rows(os.path.join(a.jle, "train.tsv")) if free(r[0], r[1])]
        made = [r for r in rows(os.path.join(a.damage, "made.tsv")) if free(r[0], r[1])]
        calm = [r[0] for r in rows(os.path.join(a.damage, "calm.tsv")) if free(r[0])]
        self.real = [(r[0], r[1]) for r in real if r[2] != "ok"]
        self.made = [(r[0], r[1]) for r in made]
        self.right = [r[0] for r in real if r[2] == "ok"], list(dict.fromkeys(calm + [r[1] for r in made]))
        print(f"{len(self.real)} real mistakes, {len(self.made)} made ones, right sentences: {len(self.right[0])} of learners, {len(self.right[1])} of natives; {len(no)} sentences kept out", flush=True)

    def said(self, s):
        return self.sp.encode(PREFIX + s) + [END]

    def example(self, a, b):
        x, y = self.sp.encode(a), self.sp.encode(b) + [END]
        w = np.ones(len(y), np.float32)
        if a != b:
            for op, i, j, k, m in difflib.SequenceMatcher(None, x + [END], y, autojunk=False).get_opcodes():
                if op != "equal":
                    w[k:max(m, k + 1)] = 3  # where something is left out, the next piece is the decision
        return self.said(a), y, w

    def batch(self, n):
        r = self.rng
        out = []
        for _ in range(n):
            u = r.random()
            if u < .25:
                a, b = r.choice(self.real)
            elif u < .6:
                a, b = r.choice(self.made)
            else:
                a = b = r.choice(self.right[u < .78])
            if r.random() < .15:  # the recogniser does not always write the mark at the end
                a, b = a.rstrip(".?!"), b.rstrip(".?!")
            out.append(self.example(a, b))
        return pad(out)


def pad(examples):
    n, m = max(len(x) for x, _, _ in examples), max(len(y) for _, y, _ in examples)
    ids, out, w = np.zeros((len(examples), n), np.int64), np.full((len(examples), m), -100, np.int64), np.zeros((len(examples), m), np.float32)
    for i, (x, y, v) in enumerate(examples):
        ids[i, :len(x)], out[i, :len(y)], w[i, :len(v)] = x, y, v
    return torch.from_numpy(ids).cuda(), torch.from_numpy(out).cuda(), torch.from_numpy(w).cuda()


@torch.inference_mode()
def answers(model, t, sentences):
    out = [""] * len(sentences)
    order = sorted(range(len(sentences)), key=lambda i: len(sentences[i]))
    for k in range(0, len(order), 128):
        part = order[k:k + 128]
        ids = [t.said(sentences[i]) for i in part]
        x = torch.zeros(len(ids), max(map(len, ids)), dtype=torch.long, device="cuda")
        for i, q in enumerate(ids):
            x[i, :len(q)] = torch.tensor(q)
        got = model.generate(input_ids=x, attention_mask=(x != PAD).long(), max_new_tokens=64, num_beams=1, do_sample=False).tolist()
        for i, q in zip(part, got):
            out[i] = t.sp.decode([v for v in q if 2 < v < t.sp.get_piece_size()])
    return out


def exam(model, t, name, pairs):
    """How many sentences with mistakes come out as the teacher wrote them, or at least changed; and how many right ones are touched."""
    model.eval()
    wrong, right = [p for p in pairs if words(p[0]) != words(p[1])], [p for p in pairs if words(p[0]) == words(p[1])]
    a, b = answers(model, t, [p[0] for p in wrong]), answers(model, t, [p[0] for p in right])
    same = sum(words(x) == words(p[1]) for x, p in zip(a, wrong))
    # Piece by piece: of what the teacher changed, how much was changed in the same way; and what else was.
    hit = asked = extra = 0
    for x, p in zip(a, wrong):
        want, got = edits(p[0], p[1]), edits(p[0], x)
        hit, asked, extra = hit + len(want & got), asked + len(want), extra + len(got - want)
    touched = sum(words(x) != words(p[0]) for x, p in zip(b, right))
    precision, recall = hit / max(1, hit + extra), hit / max(1, asked)
    print(f"    {name:9s} exactly right {same / max(1, len(wrong)):.1%} of {len(wrong)}; changes found {recall:.1%}, of its changes {precision:.1%} are the teacher's; right sentences touched {touched / max(1, len(right)):.1%} of {len(right)}", flush=True)
    return recall, precision, touched / max(1, len(right))


def edits(a, b):
    x, y = words(a), words(b)
    return {(i, j, " ".join(y[k:m])) for op, i, j, k, m in difflib.SequenceMatcher(None, x, y, autojunk=False).get_opcodes() if op != "equal"}


def main():
    a = argparse.ArgumentParser()
    a.add_argument("jle")
    a.add_argument("damage")
    a.add_argument("app")
    a.add_argument("out")
    a.add_argument("--steps", type=int, default=6000)
    a.add_argument("--rank", type=int, default=32)
    a.add_argument("--rate", type=float, default=5e-4)
    a.add_argument("--batch", type=int, default=48)
    a.add_argument("--seed", type=int, default=1)
    a = a.parse_args()
    from peft import LoraConfig, get_peft_model
    torch.manual_seed(a.seed)
    t = Teacher(a)
    model = T5ForConditionalGeneration.from_pretrained(REPO, dtype=torch.float32).cuda()
    choose = [(r[0], r[1]) for r in rows(os.path.join(a.jle, "choose.tsv"))]
    random.Random(4).shuffle(choose)
    mine = random.Random(5).sample(t.made, 600)
    t.made = [p for p in t.made if p not in set(mine)]
    natives = [(s, s) for s in random.Random(6).sample(t.right[1], 1000)]
    held = {s for s, _ in natives} | {p[1] for p in mine}
    t.right = t.right[0], [s for s in t.right[1] if s not in held]
    t.made = [p for p in t.made if p[1] not in held]

    def report(m):
        return exam(m, t, "learners", choose), exam(m, t, "made", mine), exam(m, t, "natives", natives)
    print("before", flush=True)
    report(model)
    model = get_peft_model(model, LoraConfig(r=a.rank, lora_alpha=2 * a.rank, lora_dropout=.05, target_modules=["q", "k", "v", "o", "wi", "wo"]))
    model.print_trainable_parameters()
    mine_only = [p for p in model.parameters() if p.requires_grad]
    opt = torch.optim.AdamW(mine_only, lr=a.rate, weight_decay=.01)
    mean = [p.detach().clone() for p in mine_only]
    t0, total, best = time.time(), 0.0, -1.0
    for step in range(1, a.steps + 1):
        for g in opt.param_groups:
            g["lr"] = a.rate * min(1, step / 300) * (.5 + .5 * np.cos(np.pi * step / a.steps))
        x, y, w = t.batch(a.batch)
        model.train()
        logits = model(input_ids=x, attention_mask=(x != PAD).long(), labels=y).logits
        loss = torch.nn.functional.cross_entropy(logits.transpose(1, 2), y, ignore_index=-100, reduction="none")
        loss = (loss * w).sum() / w.sum()
        opt.zero_grad()
        loss.backward()
        torch.nn.utils.clip_grad_norm_(mine_only, 1.0)
        opt.step()
        with torch.no_grad():
            for m, p in zip(mean, mine_only):
                m.lerp_(p, .002 if step > 500 else .02)
        total += loss.item() if step % 10 == 0 else 0
        if step % 1000 == 0 or step == a.steps:
            print(f"step {step} {(time.time() - t0) / 60:.0f} min, loss {total / 100:.4f}", flush=True)
            total = 0.0
            now = [p.detach().clone() for p in mine_only]
            with torch.no_grad():
                for m, p in zip(mean, mine_only):
                    p.copy_(m)
            (recall, precision, touched), _, (_, _, hurt) = report(model)
            # Correcting what was right does more harm than missing a mistake.
            mark = 1.25 * precision * recall / max(1e-9, .25 * precision + recall) - 2 * hurt - touched
            if mark > best:
                best = mark
                whole = T5ForConditionalGeneration.from_pretrained(REPO, dtype=torch.float32)
                merged = {k.replace("base_model.model.", ""): v for k, v in model.state_dict().items()}
                state = whole.state_dict()
                scale = 2.0
                for k in state:
                    base = merged.get(k, merged.get(k.replace(".weight", ".base_layer.weight")))
                    v = base.float().cpu()
                    name = k.replace(".weight", "")
                    if name + ".lora_A.default.weight" in merged:
                        v = v + scale * (merged[name + ".lora_B.default.weight"].float() @ merged[name + ".lora_A.default.weight"].float()).cpu()
                    state[k] = v
                whole.load_state_dict(state)
                whole.save_pretrained(os.path.join(a.out, "model"))
                print(f"    kept (mark {mark:.3f})", flush=True)
            with torch.no_grad():
                for p, n in zip(mine_only, now):
                    p.copy_(n)
    print("the one that was kept", flush=True)
    report(T5ForConditionalGeneration.from_pretrained(os.path.join(a.out, "model"), dtype=torch.float32).cuda())
    print("grammar done", flush=True)


if __name__ == "__main__":
    main()
