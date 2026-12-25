"""Two networks that hear links, asked at once: python links_both.py <one.onnx> <other.onnx> <out.onnx>

They learned from the same readers, with other luck and other examples of slow speech (links_gpu.py), and are wrong in
different places. The answer is the plain mean of both, and the app sees one network with the same inputs and output.
"""
import sys

import numpy as np
import onnx
import onnxruntime as ort
from onnx import TensorProto, compose, helper

a, b, out = sys.argv[1:4]
one, two = onnx.load(a), onnx.load(b)
assert [i.name for i in one.graph.input] == [i.name for i in two.graph.input], "other inputs"
names = [i.name for i in one.graph.input]
end = one.graph.output[0].name
assert end == two.graph.output[0].name and len(one.graph.output) == 1
one, two = (compose.add_prefix(m, p, rename_inputs=False, rename_outputs=True, rename_nodes=True, rename_edges=True, rename_initializers=True, rename_value_infos=True, rename_functions=True) for m, p in ((one, "one_"), (two, "two_")))
g = helper.make_graph(
    list(one.graph.node) + list(two.graph.node) + [helper.make_node("Add", ["one_" + end, "two_" + end], ["both"], name="add"), helper.make_node("Mul", ["both", "half"], [end], name="mean")],
    "links", list(one.graph.input), [helper.make_tensor_value_info(end, TensorProto.FLOAT, [d.dim_param or d.dim_value or None for d in one.graph.output[0].type.tensor_type.shape.dim])],
    list(one.graph.initializer) + list(two.graph.initializer) + [helper.make_tensor("half", TensorProto.FLOAT, [], [.5])],
)
ops = {o.domain: max(o.version, *(p.version for p in two.opset_import if p.domain == o.domain)) for o in one.opset_import}
assert all(o.version == p.version for o in one.opset_import for p in two.opset_import if o.domain == p.domain), "other versions of the operators"
m = helper.make_model(g, opset_imports=[helper.make_opsetid(d, v) for d, v in ops.items()], functions=list(one.functions) + list(two.functions))
m.ir_version = min(one.ir_version, 10)
onnx.checker.check_model(m)
onnx.save(m, out)

rng = np.random.default_rng(1)
sound = rng.normal(0, .05, (1, 48000)).astype(np.float32)
at = {"a": [40, 120, 300], "b": [52, 130, 330], "first": [3, 9, 20], "second": [8, 30, 2]}
say = {}
for f in (a, b, out):
    s = ort.InferenceSession(f)
    feed = {i.name: sound if i.name == "sound" else np.array([at[i.name]], np.int64).reshape([1 if isinstance(d, str) or d == 1 else -1 for d in i.shape][:1] + [-1]) if len(i.shape) == 2 else np.array(at[i.name], np.int64) for i in s.get_inputs()}
    say[f] = s.run(None, feed)[0].ravel()
print("largest difference from the mean of both:", np.abs(say[out] - (say[a] + say[b]) / 2).max(), "| inputs", names, "| output", end)
