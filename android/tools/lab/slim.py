"""Makes a small model whose weights are read straight from the file that was downloaded.

usage: python slim.py <model.onnx> <out.onnx, or out.slim to have it compressed> [smallest weight left outside, in bytes]

A model that is loaded the usual way sits in memory twice: once as it comes in the file and once
rearranged for speed. The small one only says where in the original each weight begins, so the system
maps the file, shares it and can forget any page of it when memory is short. It has to lie next to the
original and works only with that very file, whose SHA-256 it carries. The app finds them in
assets/slim, under the name of the file they belong to.
"""
from __future__ import annotations

import gzip
import hashlib
import os
import sys

import onnx
from onnx import TensorProto


def varint(b, i):
    r = s = 0
    while True:
        x = b[i]
        i += 1
        r |= (x & 0x7F) << s
        if not x & 0x80:
            return r, i
        s += 7


def fields(b, i, end):
    """(number, wire type, start, end) of every field of a protobuf message."""
    while i < end:
        key, i = varint(b, i)
        w = key & 7
        if w == 0:
            _, j = varint(b, i)
        elif w == 2:
            n, i = varint(b, i)
            j = i + n
        else:
            j = i + {5: 4, 1: 8}[w]
        yield key >> 3, w, i, j
        i = j


def raw(b, i, end):
    """Name of a tensor and where its bytes are."""
    name, at = None, None
    for f, w, s, e in fields(b, i, end):
        if f == 8 and w == 2:
            name = bytes(b[s:e]).decode()
        if f == 9 and w == 2:
            at = (s, e - s)
    return name, at


def places(b):
    weights, constants = {}, {}
    for f, _, s, e in fields(b, 0, len(b)):
        if f != 7:  # the graph
            continue
        for g, _, s2, e2 in fields(b, s, e):
            if g == 5:
                name, at = raw(b, s2, e2)
                weights[name] = at
            elif g == 1:  # a node; constants keep their tensor in an attribute
                out, kind, tensor = None, None, None
                for h, w3, s3, e3 in fields(b, s2, e2):
                    if h == 2:
                        out = bytes(b[s3:e3]).decode()
                    elif h == 4:
                        kind = bytes(b[s3:e3]).decode()
                    elif h == 5:
                        for a, w4, s4, e4 in fields(b, s3, e3):
                            if a == 5 and w4 == 2:
                                tensor = raw(b, s4, e4)[1]
                if kind == "Constant" and tensor:
                    constants[out] = tensor
    return weights, constants


def slim(src, dst, least=4096):
    data = open(src, "rb").read()
    b = memoryview(data)
    weights, constants = places(b)
    m = onnx.load(src)
    moved = 0

    def outside(t, at):
        nonlocal moved
        assert bytes(b[at[0]:sum(at)]) == t.raw_data, t.name
        t.ClearField("raw_data")
        t.data_location = TensorProto.EXTERNAL
        for k, v in (("location", os.path.basename(src)), ("offset", at[0]), ("length", at[1])):
            t.external_data.add(key=k, value=str(v))
        moved += at[1]

    for t in m.graph.initializer:
        at = weights.get(t.name)
        if at and at[1] >= least:
            outside(t, at)
    nodes = []
    for n in m.graph.node:
        at = constants.get(n.output[0]) if n.op_type == "Constant" else None
        if at and at[1] >= least:
            t = m.graph.initializer.add()
            t.CopyFrom(n.attribute[0].t)
            t.name = n.output[0]
            outside(t, at)
        else:
            nodes.append(n)
    if len(nodes) != len(m.graph.node):
        nodes = [onnx.NodeProto.FromString(n.SerializeToString()) for n in nodes]
        del m.graph.node[:]
        m.graph.node.extend(nodes)
    m.metadata_props.add(key="slim_of", value=hashlib.sha256(data).hexdigest())
    print(f"{os.path.basename(src)}: {moved / 1e6:.1f} of {len(data) / 1e6:.1f} MB stay outside")
    write(m, dst)


def write(m, dst):
    out = m.SerializeToString()
    if not dst.endswith(".onnx"):
        out = gzip.compress(out, 9, mtime=0)
    open(dst, "wb").write(out)
    print(f"{os.path.basename(dst)} has {len(out) / 1e6:.2f} MB")


if __name__ == "__main__":
    slim(sys.argv[1], sys.argv[2], int(sys.argv[3]) if len(sys.argv) > 3 else 4096)
