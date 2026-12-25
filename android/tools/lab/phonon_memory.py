"""How much memory the new voices take, and whether they stay as fast when their weights are read straight from the file (V05-08).

usage: python phonon_memory.py <folder of phonon.py fetch> [seconds of sound]

Five ways to open the same two graphs, each in a process of its own: as they come, with the small files of slim.py that leave the
weights where they were downloaded, and both of them with and without the second copy that ONNX Runtime arranges for speed.
What counts is the memory that belongs to the process alone: pages of a file can be forgotten by the system at any time.
"""
import os
import subprocess
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
KINDS = ["whole", "whole, no copy", "file", "file, no copy", "file, no copy, no arena"]
KIND = {"tensor(float)": np.float32, "tensor(int64)": np.int64}


def own():
    """Megabytes that nobody else can use."""
    try:
        return int(next(x for x in open("/proc/self/status") if x.startswith("RssAnon")).split()[1]) / 1e3
    except OSError:
        import psutil
        return psutil.Process().memory_info().private / 1e6


def one(folder, kind, seconds):
    import onnxruntime as ort
    start = own()

    def session(name):
        o = ort.SessionOptions()
        o.intra_op_num_threads, o.inter_op_num_threads, o.enable_mem_pattern = 2, 1, False
        o.enable_cpu_mem_arena = "no arena" not in kind
        if "no copy" in kind:
            o.add_session_config_entry("session.disable_prepacking", "1")
        return ort.InferenceSession(os.path.join(folder, "onnx", name + ("-slim.onnx" if kind.startswith("file") else ".onnx")), o, providers=["CPUExecutionProvider"])
    t = time.time()
    flow, codec = session("flow_lm"), session("mimi_decoder")
    opened, waited = own(), time.time() - t
    now = lambda n: n.replace("past_key_values.", "present.") if n.startswith("past_key_values.") else n.replace("past_", "present_", 1)  # noqa: E731
    empty = lambda s: {i.name: np.zeros([d if isinstance(d, int) else 0 for d in i.shape], KIND[i.type]) for i in s.get_inputs() if i.name.startswith("past")}  # noqa: E731
    outs, r = {id(s): [o.name for o in s.get_outputs()] for s in (flow, codec)}, np.random.default_rng(1)

    def step(past, ids=0, voice=0, latent=0):
        f = np.float32
        d = dict(zip(outs[id(flow)], flow.run(None, {"text_ids": np.ones((1, ids), np.int64), "voice_latents": (r.standard_normal((1, 512, voice)) * .1).astype(f), "latent": r.standard_normal((1, latent, 32)).astype(f),
                                                     "noise": r.standard_normal((1, 32)).astype(f), "num_speakers": np.ones(1, np.int64), "duration_delta": np.zeros(1, f), **past})))
        return {k: d[now(k)] for k in past}, d["latent_out"]
    voice, _ = step(empty(flow), voice=125)
    most, times = own(), []
    for turn in range(4):
        q, s = step(voice, ids=30)[0], empty(codec)
        a = b = 0.0
        for i in range(int(seconds * 12.5)):
            t = time.time()
            q, latent = step(q, latent=1)
            a += time.time() - t
            t = time.time()
            d = dict(zip(outs[id(codec)], codec.run(None, {"latent": latent.reshape(1, 1, 32), **s})))
            s = {k: d[now(k)] for k in s}
            b += time.time() - t
            if i % 10 == 0:
                most = max(most, own())
        if turn:
            times.append((a / seconds, b / seconds))
    f, c = np.median(times, 0)
    print(f"{kind:26} open {opened - start:4.0f} MB in {waited:.2f} s | most while speaking {most - start:4.0f} MB | work for a second of sound: words {f:.3f} s, sound {c:.3f} s, together {f + c:.3f} s", flush=True)


if __name__ == "__main__":
    folder, seconds = sys.argv[1], float(sys.argv[2]) if len(sys.argv) > 2 else 8.0
    if len(sys.argv) > 3:
        one(folder, sys.argv[3], seconds)
    else:
        for n in ("flow_lm", "mimi_decoder"):
            subprocess.run([sys.executable, os.path.join(HERE, "slim.py"), os.path.join(folder, "onnx", n + ".onnx"), os.path.join(folder, "onnx", n + "-slim.onnx")], check=True)
        for k in KINDS:
            subprocess.run([sys.executable, __file__, folder, str(seconds), k], check=True)
