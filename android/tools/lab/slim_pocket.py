"""Makes the expressive voice (Pocket TTS) fit into a call without changing how it speaks.

usage: python slim_pocket.py <pocket model dir> <folder with grace.wav and marcus.wav> <assets/slim/voices/pocket> [test]
       python slim_pocket.py moods <pocket model dir> <folder with grace-joy.flac and so on> <assets/slim/voices/pocket>

1. For every 80 ms of speech the network hands over what it remembers of the sentence, 49 MB made for
   80 seconds. No sentence of the app is longer than a third of that: LENGTH places are enough. Only
   the declared size changes, the weights stay in the original file (see slim.py).
2. The app always starts from the same recordings, so what the encoder hears in them is written down
   here once, and a table takes the place of the encoder. Its "sound" is the number of the person.
3. The encoder as it was published cuts every recording after 24,960 samples: it heard one second of Grace, and most of that
   was silence. Here it hears all ten. Measured with 48 sentences, blindly by networks (V05-07): words said wrongly from 5.8%
   to 1.1%, naturalness from 3.75 to 4.12. The files that a phone downloads are the same.
4. "moods" adds what the encoder hears in the same two people when they are glad, surprised or welcome somebody (acted.py, P3-08), at half the
   precision. The two rows of every day are not touched: whoever has not asked for moods hears what they always heard.
"""
from __future__ import annotations

import os
import sys
import tempfile

import numpy as np
import onnx
from onnx import TensorProto, helper, numpy_helper

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import slim  # noqa: E402

LENGTH = 512  # voice 125 + words up to 100 + at most 280 frames, see Voices.kt
HEARD = 240000  # samples of a recording that are heard: ten seconds
PEOPLE = ["grace", "marcus"]
MOODS = ["welcome", "pleased", "joy", "surprised"]  # in this order, for each of the two: see Voices.kt


def shorter(src, dst):
    tmp = os.path.join(tempfile.mkdtemp(), "x.onnx")
    slim.slim(src, tmp)
    m = onnx.load(tmp, load_external_data=False)
    n = 0
    for v in list(m.graph.input) + list(m.graph.output):
        d = v.type.tensor_type.shape.dim
        if "state" in v.name and len(d) == 5:
            assert d[2].dim_value == 1000, v
            d[2].dim_value = LENGTH
            n += 1
    assert n == 12, n
    del m.graph.value_info[:]
    slim.write(m, dst)


def recording(folder, person):
    """The first ten seconds at 24 kHz, as much as the encoder ever hears."""
    import soundfile as sf
    from scipy.signal import resample_poly
    x, rate = sf.read(os.path.join(folder, person + ".wav"), dtype="float32")
    x = resample_poly(x, 24000, rate).astype(np.float32)[:HEARD]
    return np.pad(x, (0, HEARD - len(x)))


def whole(src, dst):
    """The encoder without its mistake: it pads or cuts to as many samples as one constant says."""
    m, n = onnx.load(src), 0
    for q in m.graph.node:
        if q.op_type == "Constant" and q.attribute and q.attribute[0].type == 4:
            a = numpy_helper.to_array(q.attribute[0].t)
            if a.size == 1 and np.issubdtype(a.dtype, np.integer) and int(a.reshape(-1)[0]) == 24960:
                q.attribute[0].t.CopyFrom(numpy_helper.from_array(np.full_like(a, HEARD)))
                n += 1
    assert n == 1, n
    onnx.save(m, dst)
    return dst


def table(encoder, recordings, dst):
    import onnxruntime as ort
    s = ort.InferenceSession(encoder)
    rows = [s.run(None, {"audio": recording(recordings, p)[None, None]})[0][0] for p in PEOPLE]
    print({p: r.shape for p, r in zip(PEOPLE, rows)})
    # Voices of different lengths are kept apart: the number picks the branch.
    nodes = [helper.make_node("ReduceMax", ["audio"], ["who"], keepdims=0), helper.make_node("Greater", ["who", "half"], ["second"])]
    branch = lambda i: helper.make_graph([helper.make_node("Identity", [PEOPLE[i]], [f"out{i}"])], f"b{i}", [], [helper.make_tensor_value_info(f"out{i}", TensorProto.FLOAT, None)])  # noqa: E731
    nodes.append(helper.make_node("If", ["second"], ["latents"], then_branch=branch(1), else_branch=branch(0)))
    g = helper.make_graph(nodes, "people", [helper.make_tensor_value_info("audio", TensorProto.FLOAT, [1, 1, "audio_len"])], [helper.make_tensor_value_info("latents", TensorProto.FLOAT, [1, None, 1024])],
                          [numpy_helper.from_array(np.array(0.5, np.float32), "half")] + [numpy_helper.from_array(r[None], p) for p, r in zip(PEOPLE, rows)])
    m = helper.make_model(g, opset_imports=[helper.make_opsetid("", 14)], ir_version=7)
    onnx.checker.check_model(m)
    slim.write(m, dst)


def moods(encoder, recordings, dst):
    """Number 0 and 1 stay what they are; 2 to 9 are the moods."""
    import glob
    import gzip

    import onnxruntime as ort
    import soundfile as sf
    from scipy.signal import resample_poly
    s, rows = ort.InferenceSession(encoder), []
    for p in PEOPLE:
        for m in MOODS:
            x, rate = sf.read(glob.glob(os.path.join(recordings, f"{p}-{m}.*"))[0], dtype="float32")
            x = resample_poly(x, 24000, rate).astype(np.float32) if rate != 24000 else x
            # What is shorter than ten seconds begins again: a silence would be heard as part of the way somebody speaks.
            x = np.concatenate([x, np.zeros(6000, np.float32)])
            x = np.tile(x, HEARD // len(x) + 1)[:HEARD]
            rows.append(s.run(None, {"audio": x[None, None]})[0][0])
    rows = np.stack(rows)
    old = onnx.load_from_string(gzip.open(dst).read())
    old = old if len(old.graph.node) == 3 else None
    assert old is not None, "the moods are in there already: make the table anew first"
    usual = helper.make_graph([n for n in old.graph.node if n.op_type != "ReduceMax"], "usual", [], [helper.make_tensor_value_info("latents", TensorProto.FLOAT, None)])
    usual.output[0].name = "of every day"
    for n in usual.node:
        for i, o in enumerate(n.output):
            if o == "latents":
                n.output[i] = "of every day"
    other = helper.make_graph([
        helper.make_node("Sub", ["who", "two"], ["place"]), helper.make_node("Cast", ["place"], ["row"], to=TensorProto.INT64), helper.make_node("Gather", ["moods", "row"], ["half as exact"], axis=0),
        helper.make_node("Cast", ["half as exact"], ["exact"], to=TensorProto.FLOAT), helper.make_node("Unsqueeze", ["exact", "first"], ["in a mood"])], "mood", [], [helper.make_tensor_value_info("in a mood", TensorProto.FLOAT, None)])
    g = helper.make_graph(
        [helper.make_node("ReduceMax", ["audio"], ["who"], keepdims=0), helper.make_node("Greater", ["who", "between"], ["moody"]), helper.make_node("If", ["moody"], ["latents"], then_branch=other, else_branch=usual)],
        "people", list(old.graph.input), list(old.graph.output),
        list(old.graph.initializer) + [numpy_helper.from_array(np.array(v, np.float32), n) for n, v in (("between", 1.5), ("two", 1.75))] + [numpy_helper.from_array(np.array([0], np.int64), "first"), numpy_helper.from_array(rows.astype(np.float16), "moods")])
    m = helper.make_model(g, opset_imports=[helper.make_opsetid("", 14)], ir_version=7)
    onnx.checker.check_model(m)
    before, after = ort.InferenceSession(old.SerializeToString()), ort.InferenceSession(m.SerializeToString())
    ask = lambda q, i: q.run(None, {"audio": np.full((1, 1, 1), i, np.float32)})[0]  # noqa: E731
    assert all(np.array_equal(ask(before, i), ask(after, i)) for i in range(2)), "the voices of every day have changed"
    assert all(np.abs(ask(after, i + 2)[0] - rows[i]).max() < 1e-2 for i in range(len(rows)))
    slim.write(m, dst)
    print(len(rows), "moods,", os.path.getsize(dst) // 1000, "kB")


def test(d, recordings, new):
    """The same questions to the network before and after; and what the table says against the encoder."""
    import gzip
    import time

    import onnxruntime as ort
    small = os.path.join(d, "lm_main.int8.test.onnx")
    open(small, "wb").write(gzip.open(os.path.join(new, "lm_main.int8.slim")).read())
    kinds = {"tensor(float)": np.float32, "tensor(int64)": np.int64}

    def talk(path, steps=200):
        s = ort.InferenceSession(path)
        names = [i.name for i in s.get_inputs()[2:]]
        state = {i.name: np.zeros([x if isinstance(x, int) else 1 for x in i.shape], kinds[i.type]) for i in s.get_inputs()[2:]}
        r, out, begin = np.random.default_rng(1), [], time.time()
        sound, words = lambda n: r.standard_normal((1, n, 32)).astype(np.float32), lambda n: r.standard_normal((1, n, 1024)).astype(np.float32) * .1  # noqa: E731
        for q, w in [(sound(0), words(125)), (sound(0), words(40))] + [(sound(1), words(0)) for _ in range(steps)]:
            o = s.run(None, {"sequence": q, "text_embeddings": w, **state})
            state = dict(zip(names, o[2:]))
            out.append(np.concatenate([o[0].ravel(), o[1].ravel()]))
        return np.stack(out), time.time() - begin
    (a, ta), (b, tb) = talk(os.path.join(d, "lm_main.int8.onnx")), talk(small)
    os.remove(small)
    print(f"largest difference {np.abs(a - b).max():.1e} in values up to {np.abs(a).max():.1f}; {ta:.1f} s before, {tb:.1f} s now")
    ear = whole(os.path.join(d, "encoder.onnx"), os.path.join(tempfile.mkdtemp(), "encoder.onnx"))
    people, encoder = ort.InferenceSession(gzip.open(os.path.join(new, "people.slim")).read()), ort.InferenceSession(ear)
    for i, p in enumerate(PEOPLE):
        same = np.array_equal(people.run(None, {"audio": np.full((1, 1, 1), i, np.float32)})[0], encoder.run(None, {"audio": recording(recordings, p)[None, None]})[0])
        print(p, "sounds the same to the network:", same)


if __name__ == "__main__":
    d, recordings, out = sys.argv[2:5] if sys.argv[1] == "moods" else sys.argv[1:4]
    if sys.argv[1] == "moods":
        moods(whole(os.path.join(d, "encoder.onnx"), os.path.join(tempfile.mkdtemp(), "encoder.onnx")), recordings, os.path.join(out, "people.slim"))
    elif len(sys.argv) > 4:
        test(d, recordings, out)
    else:
        os.makedirs(out, exist_ok=True)
        shorter(os.path.join(d, "lm_main.int8.onnx"), os.path.join(out, "lm_main.int8.slim"))
        table(whole(os.path.join(d, "encoder.onnx"), os.path.join(tempfile.mkdtemp(), "encoder.onnx")), recordings, os.path.join(out, "people.slim"))
