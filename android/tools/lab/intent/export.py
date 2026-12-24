"""Makes the network of intentions small enough to live inside the app, and examines it again.

usage: python export.py <trained dir> <lexicon.bin> <scenarios.txt> <out dir>

Words that nobody says in the app leave the vocabulary, the numbers go to 8 bits, and the exam of
train.py is repeated with exactly the files the app will read.
"""
import json
import os
import sys

import numpy as np
import torch
from onnxruntime import InferenceSession, SessionOptions
from onnxruntime.quantization import QuantType, quantize_dynamic
from transformers import AutoModelForSequenceClassification, AutoTokenizer

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [HERE, os.path.join(HERE, "..")]
import habits as H  # noqa: E402
import meaning as M  # noqa: E402
import train as T  # noqa: E402

COMMON = 3.0  # Zipf: once in a million words


class Sure(torch.nn.Module):
    def __init__(self, net):
        super().__init__()
        self.net = net

    def forward(self, ids, types):
        return torch.sigmoid(self.net(input_ids=ids, token_type_ids=types, attention_mask=torch.ones_like(ids)).logits[:, 0])


def common(lexicon):
    import gzip
    for l in gzip.open(lexicon).read().decode().splitlines():
        w, z, _ = l.split("\t")
        if (ord(z[0]) - 48) / 5 >= COMMON:
            yield w


def main():
    src, lexicon, scenes, out = sys.argv[1:5]
    os.makedirs(out, exist_ok=True)
    tok = AutoTokenizer.from_pretrained(src)
    net = AutoModelForSequenceClassification.from_pretrained(src, attn_implementation="eager").eval()
    names = tok.convert_ids_to_tokens(range(len(tok)))
    keep = {i for i, n in enumerate(names) if n in ("[PAD]", "[UNK]", "[CLS]", "[SEP]") or len(n.removeprefix("##")) == 1 and n.isascii()}
    for w in common(lexicon):
        keep.update(tok.encode(w, add_special_tokens=False))
    keep.update(i for l in open(scenes, encoding="utf8") for i in tok.encode(l, add_special_tokens=False))
    keep = sorted(keep)
    new = {o: n for n, o in enumerate(keep)}
    old = net.get_input_embeddings()
    small = torch.nn.Embedding(len(keep), old.embedding_dim)
    small.weight.data = old.weight.data[keep].clone()
    net.set_input_embeddings(small)
    open(os.path.join(out, "intent-words.txt"), "w", encoding="utf8", newline="\n").write("\n".join(names[i] for i in keep) + "\n")
    big, tiny = os.path.join(out, "full.onnx"), os.path.join(out, "intent.onnx")
    torch.onnx.export(Sure(net).eval(), (torch.randint(5, 200, (1, 24)), torch.zeros(1, 24, dtype=torch.long)), big, input_names=["ids", "types"], output_names=["sure"],
                      dynamic_axes={"ids": {0: "n", 1: "t"}, "types": {0: "n", 1: "t"}, "sure": {0: "n"}}, opset_version=17, dynamo=False)
    quantize_dynamic(big, tiny, weight_type=QuantType.QInt8, per_channel=True)
    print("words", len(names), "->", len(keep), "| size", os.path.getsize(big) >> 20, "->", os.path.getsize(tiny) >> 20, "MB", flush=True)
    unk = new[tok.unk_token_id]
    for name, path in (("full", big), ("8 bits", tiny)):
        o = SessionOptions()
        o.intra_op_num_threads = 2
        s = InferenceSession(path, o, providers=["CPUExecutionProvider"])

        def score(pairs):
            r = []
            for a, b in pairs:
                e = tok(a, b, truncation=True, max_length=128)
                p = float(s.run(None, {"ids": np.array([[new.get(i, unk) for i in e["input_ids"]]], np.int64), "types": np.array([e["token_type_ids"]], np.int64)})[0][0])
                r.append(np.log(max(p, 1e-6) / max(1 - p, 1e-6)))
            return r
        print(name)
        T.exam(M.scenes(scenes), score, True)
        limit, found = T.as_in_the_app(M.scenes(scenes), score)
    # The limit belongs to this network: another one, or the same in other numbers, has another.
    json.dump({"version": 1, "sure": round(float(1 / (1 + np.exp(-limit))), 4), "found": round(found, 3), "unrelated": .02}, open(os.path.join(out, "intent.json"), "w"), indent=1)
    # What Kotlin must repeat, digit by digit.
    pairs = [("Ask the price. How much is it? / What does it cost?", "What do I have to pay for this one?"), ("Ask the price", "I don't need the price."), ("Say where you're from", "I'm from São Paulo, in Brazil!")]
    json.dump([{"goal": a, "said": b, "ids": [new.get(i, unk) for i in tok(a, b)["input_ids"]], "sure": float(1 / (1 + np.exp(-score([(a, b)])[0])))} for a, b in pairs], open(os.path.join(out, "intent-check.json"), "w"), indent=1)
    os.remove(big)


if __name__ == "__main__":
    main()
