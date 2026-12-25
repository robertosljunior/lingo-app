"""The second judge says in the app what it said in the laboratory (P1-06).

usage: python beside.py open <phone-en.int8.slim> <out.slim> <layer,...>     the small file of the phonetic network, with one more answer for each of these layers
       python beside.py same <head folder> <folders...>              the marks of the app (Kotlin) against those of this computer, sound by sound. Ends with 1 when a verdict differs
       python beside.py fixture <out.json.gz> <head folder> <folder>  some sounds of the synthetic clips for the test of the app (InnerHeadTest)

A folder is one of the bench of the app, run with a head (core/…/bench/Bench.kt): head.f32 has what the app marked, next to the numbers it marked it by.
"""
from __future__ import annotations

import base64
import gzip
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ctc_gop as G  # noqa: E402
import habits as H  # noqa: E402

WIDTH, SIGNS = 1024, 131


def open_(src, dst, layers):
    """The weights stay in the file that was downloaded, and the small file goes on saying where: only its list of answers grows."""
    import onnx
    from onnx import TensorProto, helper

    import inner
    import slim

    m = onnx.load_model_from_string(gzip.open(src).read())
    made = {o for n in m.graph.node for o in n.output}
    for l in map(int, layers.split(",")):
        name = inner.STATE.format(l - 1)
        assert name in made, name
        m.graph.node.append(helper.make_node("Identity", [name], [f"inner_{l}"], name=f"inner_{l}"))
        m.graph.output.append(helper.make_tensor_value_info(f"inner_{l}", TensorProto.FLOAT, [1, "t", WIDTH]))
    slim.write(m, dst)


def load(head, folder):
    import onnxruntime as ort

    rule = json.load(open(os.path.join(head, "head.json")))
    n = len(rule["layers"]) * WIDTH
    signs = np.fromfile(os.path.join(folder, "signs.f32"), np.float32).reshape(-1, SIGNS)
    # Next to each other: over the sound, and over what is around it, for each layer.
    inner = np.fromfile(os.path.join(folder, "inner.f16"), np.float16).reshape(-1, len(rule["layers"]), 2, WIDTH)[:, :, int(rule["reach"] > 0)].reshape(-1, n).astype(np.float32)
    phone, family, child = (np.zeros(len(signs), t) for t in (np.int64, object, bool))
    for item, row in H.results([folder]):
        for w, k, at in row.get("kept") or []:
            q = row["words"][w]
            phone[at] = G.PIDX[q["sounds"][k].split()[0]] + len(G.PHONES) * q["little"]
            family[at], child[at] = q["kin"][k], bool(item.get("child"))
    s = ort.InferenceSession(os.path.join(head, "head.onnx"), providers=["CPUExecutionProvider"])
    mark = np.concatenate([s.run(None, {"inner": inner[a:a + 4096], "signs": signs[a:a + 4096], "phone": phone[a:a + 4096]})[0] for a in range(0, len(signs), 4096)])
    return rule, signs, inner, phone, family, child, mark


def same(head, *folders):
    away, sounds, other = 0.0, 0, 0
    for f in folders:
        rule, signs, _, _, family, child, mark = load(head, f)
        app = np.fromfile(os.path.join(f, "head.f32"), np.float32)
        assert len(app) == len(mark), f"{f}: {len(app)} marks of the app for {len(mark)} sounds"
        m = np.isfinite(app)  # no place in the recording
        limit = np.array([rule["families"].get(k, {"adult": -9, "child": -9})["child" if c else "adult"] for k, c in zip(family, child)])
        differ = (app < limit) != (mark < limit)
        away, sounds, other = max(away, float(np.abs(app - mark)[m].max())), sounds + int(m.sum()), other + int((differ & m).sum())
        print(f"{f}: {int(m.sum())} sounds, largest difference {np.abs(app - mark)[m].max():.4f}, {int((differ & m).sum())} other verdicts")
    print(f"together {sounds} sounds, largest difference {away:.4f}, {other} other verdicts")
    # The laboratory keeps what the layers heard in half the digits. Whoever stands at the very limit may fall to either side.
    sys.exit(bool(away > .02 or other > sounds / 2000))


def fixture(out, head, folder, most=48):
    rule, signs, inner, phone, family, _, mark = load(head, folder)
    at = np.linspace(0, len(signs) - 1, min(most, len(signs))).astype(int)
    pack = lambda x, t: base64.b64encode(np.ascontiguousarray(x[at]).astype(t).tobytes()).decode()  # noqa: E731
    with gzip.GzipFile(out, "wb", mtime=0) as f:
        f.write(json.dumps({"head": rule["layers"], "sounds": len(at), "phone": phone[at].tolist(), "signs": pack(signs, "<f4"), "inner": pack(inner, "<f2"), "mark": [round(float(v), 5) for v in mark[at]]}).encode())
    print(out, os.path.getsize(out), "bytes,", len(at), "sounds")


if __name__ == "__main__":
    {"open": open_, "same": same, "fixture": fixture}[sys.argv[1]](*sys.argv[2:])
