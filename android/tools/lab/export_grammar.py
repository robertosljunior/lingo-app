"""Exports the sentence corrector (Unbabel/gec-t5_small, Apache-2.0) for ONNX Runtime on the phone.

usage: [MODEL=<folder>] python export_grammar.py <out dir> [grammar_pairs.tsv] [more sentences.txt]

MODEL is a folder made by grammar_gpu.py; without it the network is taken as it was published.

Writes
  grammar-encoder.int8.onnx   ids[1,n] -> memory[1,n,512]
  grammar-decoder.int8.onnx   ids[1,m], memory[1,n,512] -> logits of the last position[1,vocab]
  grammar-vocab.tsv           piece <tab> log probability, line number = token id
  grammar-check.json          token ids and corrections of the reference implementation, which the
                              Kotlin tokenizer and the greedy loop must reproduce exactly
The decoder has no cache: sentences are short, the graph stays simple and the app keeps no state.
"""
from __future__ import annotations

import json
import os
import sys
import time

import numpy as np
import onnx
import onnxruntime as ort
import torch
from onnxruntime.quantization import QuantType, quantize_dynamic
from huggingface_hub import hf_hub_download
from sentencepiece import SentencePieceProcessor
from transformers import T5ForConditionalGeneration

REPO = "Unbabel/gec-t5_small"
PREFIX = "gec: "


class Encoder(torch.nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, ids):
        return self.m.encoder(input_ids=ids, attention_mask=torch.ones_like(ids)).last_hidden_state


class Decoder(torch.nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, ids, memory):
        h = self.m.decoder(input_ids=ids, encoder_hidden_states=memory, use_cache=False).last_hidden_state[:, -1]
        if self.m.config.tie_word_embeddings:
            h = h * (self.m.config.d_model ** -0.5)
        return self.m.lm_head(h)


def export(module, args, path, names, outs, axes):
    torch.onnx.export(module, args, path, input_names=names, output_names=outs, dynamic_axes=axes, opset_version=17, dynamo=False)
    onnx.checker.check_model(path)
    small = path.replace(".onnx", ".int8.onnx")
    # Unsigned weights: signed ones overflow on x86 processors without VNNI and the output is garbage.
    quantize_dynamic(path, small, weight_type=QuantType.QUInt8, op_types_to_quantize=["MatMul", "Gather"])
    os.remove(path)
    print(small, os.path.getsize(small) >> 20, "MB", flush=True)
    return small


def greedy(enc, dec, ids, limit=96):
    mem = enc.run(None, {"ids": np.asarray([ids], np.int64)})[0]
    out = [0]
    for _ in range(limit):
        n = int(dec.run(None, {"ids": np.asarray([out], np.int64), "memory": mem})[0][0].argmax())
        if n == 1:
            break
        out.append(n)
    return out[1:]


def main():
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    sp = SentencePieceProcessor(model_file=hf_hub_download(REPO, "spiece.model"))
    encode = lambda s: sp.encode(PREFIX + s) + [1]  # noqa: E731
    decode = lambda ids: sp.decode([i for i in ids if 2 < i < sp.get_piece_size()])  # noqa: E731
    model = T5ForConditionalGeneration.from_pretrained(os.environ.get("MODEL", REPO), dtype=torch.float32, attn_implementation="eager").eval()
    ids = torch.tensor([encode("She work in a hospital.")])
    with torch.no_grad():
        mem = Encoder(model)(ids)
        e = export(Encoder(model), (ids,), os.path.join(out, "grammar-encoder.onnx"), ["ids"], ["memory"], {"ids": {1: "n"}, "memory": {1: "n"}})
        d = export(Decoder(model), (torch.tensor([[0, 5, 6]]), mem), os.path.join(out, "grammar-decoder.onnx"), ["ids", "memory"], ["logits"],
                   {"ids": {1: "m"}, "memory": {1: "n"}})
    with open(os.path.join(out, "grammar-vocab.tsv"), "w", encoding="utf8", newline="\n") as f:
        for i in range(sp.get_piece_size()):
            kind = "u" if sp.is_unknown(i) else "c" if sp.is_control(i) or sp.is_unused(i) else "n"
            f.write(f"{sp.id_to_piece(i)}\t{sp.get_score(i):.5f}\t{kind}\n")

    so = ort.SessionOptions()
    so.intra_op_num_threads = 2
    enc, dec = (ort.InferenceSession(p, so, providers=["CPUExecutionProvider"]) for p in (e, d))
    pairs = []
    if len(sys.argv) > 2:
        for l in open(sys.argv[2], encoding="utf8"):
            c = l.rstrip("\n").split("\t")
            if len(c) >= 2:
                pairs.append((c[0], c[1], c[2].split("|") if len(c) > 2 else [c[1]]))
    extra = [l.strip() for l in open(sys.argv[3], encoding="utf8") if l.strip()] if len(sys.argv) > 3 else []
    norm = lambda s: "".join(c for c in s.lower() if c.isalnum() or c == " ").split()  # noqa: E731
    check, same, good, calm, t_int8 = [], 0, 0, 0, 0.0
    for kind, s, right in pairs + [("extra", s, []) for s in extra]:
        ids = encode(s)
        t = time.time()
        got = greedy(enc, dec, ids)
        t_int8 += time.time() - t
        text = decode(got)
        with torch.no_grad():
            ref = decode(model.generate(torch.tensor([ids]), max_new_tokens=96, num_beams=1, do_sample=False)[0].tolist())
        same += text == ref
        if right:
            hit = any(norm(text) == norm(r) for r in right)
            calm += hit if kind == "ok" else 0
            good += hit if kind != "ok" else 0
        check.append({"text": s, "ids": ids, "out": got, "fixed": text})
    n_ok = sum(k == "ok" for k, _, _ in pairs)
    print(f"int8 equals the original on {same}/{len(check)}; fixes {good}/{len(pairs) - n_ok}; leaves alone {calm}/{n_ok}; {1000 * t_int8 / max(len(check), 1):.0f} ms per sentence")
    json.dump(check, open(os.path.join(out, "grammar-check.json"), "w", encoding="utf8"), ensure_ascii=False)


if __name__ == "__main__":
    main()
