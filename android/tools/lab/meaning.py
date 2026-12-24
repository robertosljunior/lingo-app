"""Can a small network tell what a learner means? Compares ways of matching a sentence with the
written examples of the scenes (assets/scenarios.txt).

  goals: each example of a goal is hidden in turn and has to find its goal through the others.
         The other goals of the same scene, and what people say in other scenes, must not pass.
  facts: each question about a scene is hidden in turn and has to find its answer.

The examples were all written for this project by the same author, so this compares methods; it does
not say how the app does with real learners.

usage: python meaning.py <scenarios.txt> <lexicon.bin> <models dir> [name ...]
"""
import gzip
import math
import os
import re
import sys

import numpy as np

MODELS = {
    # name: (repository, file, pooling, prefix)
    "minilm-l6": ("sentence-transformers/all-MiniLM-L6-v2", "onnx/model_qint8_arm64.onnx", "mean", ""),
    "minilm-l3": ("sentence-transformers/paraphrase-MiniLM-L3-v2", "onnx/model_qint8_arm64.onnx", "mean", ""),
    "bge-small": ("Xenova/bge-small-en-v1.5", "onnx/model_quantized.onnx", "cls", ""),
    "gte-tiny": ("TaylorAI/gte-tiny", "onnx/model_quantized.onnx", "mean", ""),
    "arctic-xs": ("Snowflake/snowflake-arctic-embed-xs", "onnx/model_quantized.onnx", "cls", ""),
    "multi-qa": ("sentence-transformers/multi-qa-MiniLM-L6-cos-v1", "onnx/model_qint8_arm64.onnx", "mean", ""),
    "paraphrase-l6": ("sentence-transformers/paraphrase-MiniLM-L6-v2", "onnx/model_qint8_arm64.onnx", "mean", ""),
}


def scenes(path):
    out, cur = [], None
    for l in open(path, encoding="utf8"):
        l = l.strip()
        if l.startswith("## "):
            cur = {"title": l.split("|")[1].strip(), "goals": [], "facts": [], "lines": []}
            out.append(cur)
        elif cur is None or not l or l.startswith("#"):
            continue
        elif re.match(r"[123] ", l):
            cur["goals"].append([x.strip() for x in l[2:].split("|")])
        elif l.startswith("goals:"):
            cur["names"] = [x.strip() for x in l[6:].split("|")]
        elif l.startswith("@ "):
            q, a = l[2:].split("=>")
            cur["facts"].append(([x.strip() for x in q.split("|")], a.strip()))
        elif l.startswith("- "):
            cur["lines"].append(l[2:])
    return out


class Words:
    """Shared words, rare ones count more; the simplest thing that could work."""

    def __init__(self, lexicon):
        self.zipf = {}
        for l in gzip.open(lexicon, "rt", encoding="utf8"):
            w, z, _ = l.rstrip("\n").split("\t")
            self.zipf[w] = (ord(z[0]) - 48) / 5

    def bag(self, s):
        out = {}
        for w in re.findall(r"[a-z]+(?:'[a-z]+)?", s.lower()):
            stem = re.sub(r"(ing|ed|es|s|'s)$", "", w) if len(w) > 4 else w
            out[stem] = max(out.get(stem, 0), max(0.0, 7.2 - self.zipf.get(w, 2.5)) ** 1.5)
        return out

    def matrix(self, a, b):
        x, y = [self.bag(s) for s in a], [self.bag(s) for s in b]
        m = np.zeros((len(x), len(y)))
        for i, p in enumerate(x):
            for j, q in enumerate(y):
                num = sum(p[w] * q[w] for w in p.keys() & q.keys())
                m[i, j] = num / (math.sqrt(sum(v * v for v in p.values()) * sum(v * v for v in q.values())) + 1e-9)
        return m


class Net:
    def __init__(self, name, folder):
        import onnxruntime as ort
        from huggingface_hub import hf_hub_download
        from tokenizers import Tokenizer

        repo, file, self.pool, self.prefix = MODELS[name]
        d = os.path.join(folder, name)
        self.file = hf_hub_download(repo, file, local_dir=d)
        self.tok = Tokenizer.from_file(hf_hub_download(repo, "tokenizer.json", local_dir=d))
        self.tok.no_padding()
        self.tok.enable_truncation(64)
        o = ort.SessionOptions()
        o.intra_op_num_threads = 2
        self.s = ort.InferenceSession(self.file, o)
        self.names = [i.name for i in self.s.get_inputs()]
        self.memo = {}

    def one(self, text):
        if text not in self.memo:
            e = self.tok.encode(self.prefix + text)
            feed = {"input_ids": [e.ids], "attention_mask": [e.attention_mask], "token_type_ids": [e.type_ids]}
            out = self.s.run(None, {k: np.array(v, np.int64) for k, v in feed.items() if k in self.names})[0]
            v = out[0].mean(0) if self.pool == "mean" else out[0][0]
            self.memo[text] = v / np.linalg.norm(v)
        return self.memo[text]

    def matrix(self, a, b):
        return np.stack([self.one(x) for x in a]) @ np.stack([self.one(x) for x in b]).T


def curve(name, good, bad):
    """How many right ones are found when at most 1%, 2% and 5% of the wrong ones pass."""
    good, bad = np.array(good), np.sort(np.array(bad))
    out = []
    for share in (.01, .02, .05):
        t = bad[int(len(bad) * (1 - share))]
        out.append(f"{share:.0%}: {np.mean(good > t):.0%} (limit {t:.2f})")
    print(f"   {name:34s} {len(good)} right, {len(bad)} wrong | " + "  ".join(out))


def main():
    book = scenes(sys.argv[1])
    rng = np.random.default_rng(3)
    asks = lambda s: s.endswith("?")
    everything = [e for s in book for g in s["goals"] for e in g]
    for name in ["words"] + (sys.argv[4:] or list(MODELS)):
        try:
            m = Words(sys.argv[2]) if name == "words" else Net(name, sys.argv[3])
        except Exception as e:  # a file that moved is not worth stopping for
            print(name, "not available:", str(e)[:120])
            continue
        size = "" if name == "words" else f" {os.path.getsize(m.file) / 1e6:.0f} MB"
        print(f"\n== {name}{size}")
        good, rival, elsewhere, first = [], [], [], []
        for s in book:
            for g, own in enumerate(s["goals"]):
                for i, e in enumerate(own):
                    rest = [x for k, x in enumerate(own) if k != i]
                    a = m.matrix([e], rest).max()
                    others = [max(m.matrix([e], o)[0]) for k, o in enumerate(s["goals"]) if k != g]
                    good.append(a)
                    rival += others
                    first.append(a > max(others))
                strangers = rng.choice([x for x in everything if x not in own], 8, replace=False)
                elsewhere += m.matrix(list(strangers), own).max(1).tolist()
        print(f"   goals: the right one is the closest {np.mean(first):.0%}")
        curve("against other goals of the scene", good, rival)
        curve("against talk from other scenes", good, elsewhere)
        good, bad, first = [], [], []
        for s in book:
            for f, (qs, _) in enumerate(s["facts"]):
                for i, q in enumerate(qs):
                    a = m.matrix([q], [x for k, x in enumerate(qs) if k != i]).max()
                    others = m.matrix([q], [x for k, (o, _) in enumerate(s["facts"]) if k != f for x in o]).max()
                    good.append(a)
                    bad.append(others)
                    first.append(a > others)
        print(f"   facts: the right answer is the closest {np.mean(first):.0%}")
        curve("against other questions", good, bad)
        for a, b in [("How much is it?", "What does it cost?"), ("How much is it?", "I don't need the price"), ("How much is it?", "What is the weather like in London today?"), ("How much is it?", "How old is it?"),
                     ("I'd like a quiet room", "I don't want a quiet room"), ("I have a headache", "My head hurts"), ("What do you mean?", "I don't understand"), ("I went to the beach", "I go to beach with family weekend")]:
            print(f"      {m.matrix([a], [b])[0, 0]:.2f}  {a}  ~  {b}")


if __name__ == "__main__":
    main()
