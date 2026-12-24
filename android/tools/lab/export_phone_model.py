"""Exports the phoneme recogniser to a compact ONNX file the app can run.

usage: python export_phone_model.py <out dir>

Source: mouthfool/wav2vec2-xls-r-300m-english-phoneme (Apache-2.0), pinned by commit.
Only the format changes: weights go to ONNX and the matrix products are stored as int8.
"""
from __future__ import annotations

import hashlib
import json
import os
import sys
import warnings

import numpy as np
import torch
from huggingface_hub import HfApi, snapshot_download
from onnxruntime.quantization import QuantType, quantize_dynamic
from transformers import AutoModelForCTC

warnings.filterwarnings("ignore")
REPO = "mouthfool/wav2vec2-xls-r-300m-english-phoneme"


class LogProbs(torch.nn.Module):
    def __init__(self, m):
        super().__init__()
        self.m = m

    def forward(self, audio):
        return torch.log_softmax(self.m(audio).logits, -1)


def sha256(path):
    h = hashlib.sha256()
    with open(path, "rb") as f:
        for b in iter(lambda: f.read(1 << 20), b""):
            h.update(b)
    return h.hexdigest()


def main():
    out = sys.argv[1]
    os.makedirs(out, exist_ok=True)
    rev = HfApi().model_info(REPO).sha
    src = snapshot_download(REPO, revision=rev)
    model = AutoModelForCTC.from_pretrained(src, attn_implementation="eager").eval()
    fp32 = os.path.join(out, "fp32.onnx")
    int8 = os.path.join(out, "phone-en.int8.onnx")
    torch.onnx.export(LogProbs(model).eval(), (torch.randn(1, 48000),), fp32, input_names=["audio"],
                      output_names=["logp"], dynamic_axes={"audio": {1: "n"}, "logp": {1: "t"}},
                      opset_version=17, dynamo=False)
    quantize_dynamic(fp32, int8, weight_type=QuantType.QUInt8, op_types_to_quantize=["MatMul"])

    import onnxruntime as ort
    s = ort.InferenceSession(int8, providers=["CPUExecutionProvider"])
    rng = np.random.default_rng(0)
    x = rng.standard_normal((1, 32000)).astype(np.float32)
    y = s.run(None, {"audio": x})[0]
    manifest = {
        "id": "phone-en", "version": 1, "file": os.path.basename(int8), "bytes": os.path.getsize(int8),
        "sha256": sha256(int8), "license": "Apache-2.0", "source": REPO, "sourceRevision": rev,
        "sampleRate": 16000, "frameMs": 20.0, "vocab": int(y.shape[-1]),
        "normalization": "zero mean, unit variance per utterance",
        "tokens": json.load(open(os.path.join(src, "vocab.json"), encoding="utf8")),
    }
    json.dump(manifest, open(os.path.join(out, "phone-en.json"), "w", encoding="utf8"), ensure_ascii=False, indent=1)
    os.remove(fp32)
    print(json.dumps({k: v for k, v in manifest.items() if k != "tokens"}, indent=1))


if __name__ == "__main__":
    main()
