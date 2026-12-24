"""Runs the acoustic model and the pitch tracker over one shard of speechocean762.

usage: python posteriors.py <dataset dir> <model.onnx> <out.npz> <shard> <shards>
"""
from __future__ import annotations

import os
import sys
import time

import numpy as np
import onnxruntime as ort
import soundfile as sf

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import prosody  # noqa: E402


def main():
    root, model, out, shard, shards = sys.argv[1], sys.argv[2], sys.argv[3], int(sys.argv[4]), int(sys.argv[5])
    items = []
    for sp in ("train", "test"):
        for l in open(os.path.join(root, sp, "wav.scp")):
            u, p = l.split()
            items.append((u, os.path.join(root, *p.split("/"))))
    items = sorted(items)[shard::shards]
    s = ort.InferenceSession(model, providers=["CPUExecutionProvider"])
    res, audio, tm, tp = {}, 0.0, 0.0, 0.0
    for u, p in items:
        a, sr = sf.read(p, dtype="float32")
        assert sr == 16000
        x = ((a - a.mean()) / np.sqrt(a.var() + 1e-7)).astype(np.float32)[None]
        t = time.time()
        res["lp_" + u] = s.run(None, {"audio": x})[0][0].astype(np.float16)
        tm += time.time() - t
        t = time.time()
        f0, db = prosody.track(a)
        tp += time.time() - t
        res["f0_" + u] = f0.astype(np.float32)
        res["db_" + u] = db.astype(np.float32)
        audio += len(a) / sr
    np.savez_compressed(out, **res)
    print(f"{len(items)} clips, {audio / 60:.1f} min audio, model RTF {tm / audio:.3f}, pitch RTF {tp / audio:.3f}")


if __name__ == "__main__":
    main()
