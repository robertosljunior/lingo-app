"""Puts right what was wrong with the faces of version 0.4 (V05-27), without making them again. Runs after animate.py.

usage: python settle.py cut <people folder> <birefnet_lite.onnx> <folder for the masks> [id ...]
       python settle.py eyes <people folder> <landmark.onnx> <folder for the marks> [id ...]
       python settle.py gaze <people folder> <marks> [id ...]             only the glances, in place
       python settle.py write <people folder> <masks> <marks> <lama.onnx> <out folder> [id ...]

Two causes were found by drawing the faces with film.py:

- Glances: the motion was read from two pictures of the network by optical flow, which often follows only one of the two
  eyes: in fifteen of the twenty faces they went apart (up to 5 px against 0.3), and in others hardly any eye moved. An iris is a disc that slides under the lids, so its motion is written down here
  directly, the same for both eyes: whole for the disc, nothing at the corners, and the upper lid goes along up and down.
- The wall: what is behind a turning head was dragged along, because nobody had a picture of it. Shelves and picture frames
  bent with every movement. Here the person is cut out, and the wall behind them is a picture of its own that never moves.
  Only a rim as wide as the head can move has to be invented.

Networks: BiRefNet lite (MIT) for the mask, the landmarks of LivePortrait (MIT), LaMa (Apache-2.0) for the wall behind the
head. All of them stay in the laboratory.
"""
from __future__ import annotations

import json
import os
import shutil
import struct
import sys

import numpy as np
from PIL import Image, ImageDraw
from scipy import ndimage as nd

# How far an iris goes at gaze 1, in pixels of the frame of 512: about seventeen degrees to the side, ten up or down.
SIDE, UP, DOWN = 5.5, 4.0, 4.0


def session(path):
    import onnxruntime as ort
    o = ort.SessionOptions()
    o.enable_cpu_mem_arena = False
    o.enable_mem_pattern = False
    return ort.InferenceSession(path, o, providers=["CPUExecutionProvider"])


def ids(people, some):
    return some or sorted(os.listdir(people))


def portrait(people, i):
    return Image.open(os.path.join(people, i, "face.webp"))


def cut(people, net, out, some):
    os.makedirs(out, exist_ok=True)
    s = session(net)
    for i in ids(people, some):
        im = portrait(people, i).convert("RGB")
        x = (np.asarray(im.resize((1024, 1024), Image.LANCZOS), np.float32) / 255 - np.array([.485, .456, .406], np.float32)) / np.array([.229, .224, .225], np.float32)
        m = s.run(None, {s.get_inputs()[0].name: x.transpose(2, 0, 1)[None].astype(np.float32)})[0][0, 0]
        if m.min() < 0 or m.max() > 1:
            m = 1 / (1 + np.exp(-m))
        Image.fromarray((np.clip(m, 0, 1) * 255).astype(np.uint8)).resize(im.size, Image.LANCZOS).save(os.path.join(out, i + ".png"))
        print(i, flush=True)


def eyes(people, net, out, some):
    """The 203 landmarks in pixels of the frame, and where each iris is."""
    os.makedirs(out, exist_ok=True)
    s = session(net)
    cells = []
    for i in ids(people, some):
        rig = json.load(open(os.path.join(people, i, "rig.json")))
        n, (k, tx, ty) = rig["frame"], rig["toImage"]
        im = np.asarray(portrait(people, i).convert("RGB"), np.float32)
        y, x = np.mgrid[0:n, 0:n].astype(np.float32)
        frame = np.dstack([nd.map_coordinates(im[..., c], [y * k + ty, x * k + tx], order=1, mode="nearest") for c in range(3)])
        # Three looks, each at the square around what the last one found.
        c, side = np.array([n / 2, n / 2 + 6.0]), n * 1.5 / 2.3
        for _ in range(3):
            v = (np.arange(224) + .5) / 224 * side - side / 2
            part = np.dstack([nd.map_coordinates(frame[..., q], np.meshgrid(c[1] + v, c[0] + v, indexing="ij"), order=1, mode="nearest") for q in range(3)])
            lm = np.asarray(s.run(None, {s.get_inputs()[0].name: (part / 255).transpose(2, 0, 1)[None].astype(np.float32)})[2]).reshape(-1, 2) * side + c - side / 2
            lo, hi = lm.min(0), lm.max(0)
            side = float(max(hi - lo)) * 1.5
            c = (lo + hi) / 2 - [0, .1 * side / 1.5]
        grey = frame.mean(2)
        found = []
        for e in (lm[:24], lm[24:48]):
            mask = Image.new("L", (n, n))
            ImageDraw.Draw(mask).polygon([tuple(p) for p in e], fill=1)
            inside = nd.binary_erosion(np.asarray(mask, bool), iterations=1)
            wide = float(np.hypot(*(e[0] - e[12])))
            mid = e.mean(0)
            # Only the pixels between the lids count, and there are few of them.
            iy, ix = np.nonzero(inside)
            light = grey[iy, ix]
            best = (-1e9, None)
            for r in np.arange(.19, .27, .02) * wide:
                for cy in np.arange(mid[1] - 5, mid[1] + 5.1, 1):
                    for cx in np.arange(mid[0] - wide * .2, mid[0] + wide * .2 + .1, 1):
                        d = np.hypot(ix - cx, iy - cy)
                        a, b = d < r, (d > r + 1) & (d < r + 5)
                        if a.sum() > 40 and b.sum() > 15:
                            q = light[b].mean() - light[a].mean()
                            if q > best[0]:
                                best = (q, (float(cx), float(cy), float(r)))
            found.append(best[1])
        # Both are of one size, whatever the lids hide.
        r = sum(f[2] for f in found) / 2
        found = [(x0, y0, r) for x0, y0, _ in found]
        json.dump({"marks": np.round(lm, 2).tolist(), "iris": found}, open(os.path.join(out, i + ".json"), "w"))
        x0, x1, y0, y1 = lm[:48, 0].min() - 14, lm[:48, 0].max() + 14, lm[:48, 1].min() - 18, lm[:48, 1].max() + 14
        cell = Image.fromarray(frame.astype(np.uint8)).crop((int(x0), int(y0), int(x1), int(y1))).resize((560, 190), Image.LANCZOS)
        d = ImageDraw.Draw(cell)
        to = lambda p: ((p[0] - int(x0)) * 560 / (int(x1) - int(x0)), (p[1] - int(y0)) * 190 / (int(y1) - int(y0)))  # noqa: E731,B023
        for e in (lm[:24], lm[24:48]):
            d.line([to(p) for p in e] + [to(e[0])], fill=(0, 255, 0))
        for cx, cy, r in found:
            d.ellipse([*to((cx - r, cy - r)), *to((cx + r, cy + r))], outline=(255, 0, 0))
        d.text((4, 4), i, fill=(255, 255, 255), stroke_width=2, stroke_fill=(0, 0, 0))
        cells.append(np.asarray(cell))
        print(i, [tuple(round(v, 1) for v in f) for f in found], flush=True)
    cells += [np.zeros_like(cells[0])] * (-len(cells) % 3)
    Image.fromarray(np.vstack([np.hstack(cells[q:q + 3]) for q in range(0, len(cells), 3)])).save(os.path.join(out, "eyes.jpg"), quality=90)


def soft(t):
    t = np.clip(t, 0, 1)
    return t * t * (3 - 2 * t)


def glance(marks, iris, n, dx, dy):
    """Where each place of the frame comes from when both eyes look [dx], [dy] pixels away."""
    y, x = np.mgrid[0:n, 0:n].astype(np.float32)
    out = np.zeros((n, n, 2), np.float32)
    lm = np.array(marks)
    for e, (cx, cy, r) in zip((lm[:24], lm[24:48]), iris):
        left, right = e[:, 0].min(), e[:, 0].max()
        # The outline of the lids above every column, a little further out than the corners.
        order = np.argsort(e[:, 0])
        line = lambda q: np.interp(q, [left, right], [e[e[:, 0].argmin(), 1], e[e[:, 0].argmax(), 1]])  # noqa: E731,B023
        top = nd.gaussian_filter1d(np.interp(x[0], *zip(*[(e[q, 0], e[q, 1]) for q in order if e[q, 1] <= line(e[q, 0]) + .01])), 2)
        low = nd.gaussian_filter1d(np.interp(x[0], *zip(*[(e[q, 0], e[q, 1]) for q in order if e[q, 1] >= line(e[q, 0]) - .01])), 2)
        a, b = cx - r + min(dx, 0) - 1, cx + r + max(dx, 0) + 1
        across = np.where(x < a, soft((x - left + 3) / max(a - left + 3, 4)), np.where(x > b, soft((right + 3 - x) / max(right + 3 - b, 4)), 1))
        if dx:
            w = across * soft((y - top + 7) / 7) * soft((low - y + 7) / 7)
            # The lids slide along their own line, or a lash line that slopes would break where the motion ends.
            slope = np.gradient(top) * (1 - soft((y - top) / 6)) + np.gradient(low) * (1 - soft((low - y) / 6))
            out[..., 0] -= dx * w
            out[..., 1] -= dx * w * slope
        if dy:
            # The upper lid follows the iris, the lower one only a little.
            w = across * soft((y - top + 20) / 18) * soft((low - y + 7) / 9)
            out[..., 1] -= dy * w
    return out


def look(rig, raw, marks):
    """The four glances of a rig, written anew."""
    n, g = rig["frame"], rig["grid"]
    names = [s["name"] for s in rig["states"]]
    for name, dx, dy in (("gaze_left", -SIDE, 0), ("gaze_right", SIDE, 0), ("gaze_up", 0, -UP), ("gaze_down", 0, DOWN)):
        f = glance(marks["marks"], marks["iris"], n, dx, dy)
        small = f.reshape(g, n // g, g, n // g, 2).mean((1, 3))
        scale = float(max(np.abs(small).max(), .25))
        k = names.index(name)
        raw[12 + k * g * g * 2:12 + (k + 1) * g * g * 2] = np.clip(np.round(small / scale * 127), -127, 127).astype(np.int8).tobytes()
        rig["states"][k]["scale"] = round(scale, 5)
    rig["irises"] = [[round(v, 2) for v in f] for f in marks["iris"]]


def gaze(people, marks, some):
    """Only the glances, in place."""
    for i in ids(people, some):
        at = lambda f: os.path.join(people, i, f)  # noqa: E731,B023
        rig, raw = json.load(open(at("rig.json"))), bytearray(open(at("rig.bin"), "rb").read())
        look(rig, raw, json.load(open(os.path.join(marks, i + ".json"))))
        json.dump(rig, open(at("rig.json"), "w"))
        open(at("rig.bin"), "wb").write(raw)


def behind(im, person, net):
    """The wall without the person. Near the body what is known flows in from all sides; behind the head a network goes on
    with the lines of shelves and windows, as they are seen when the head moves away."""
    known = nd.binary_erosion(person < .02, iterations=10, border_value=1)
    w = known.astype(np.float32)
    done, out = w.copy(), im * w[..., None]
    for s in (1.5, 3, 6, 12, 25, 50, 100, 200):
        near = nd.gaussian_filter(w, s)
        f = np.dstack([nd.gaussian_filter(im[..., c] * w, s) for c in range(3)]) / np.maximum(near, 1e-6)[..., None]
        part = np.clip(near * 8, 0, 1) * (1 - done)
        out += f * part[..., None]
        done += part
    out = out / np.maximum(done, 1e-6)[..., None]
    # The upper part of the picture, nearly a square.
    side, wide = min(im.shape[0], im.shape[1]), im.shape[1]
    small = np.asarray(Image.fromarray(im[:side].astype(np.uint8)).resize((512, 512), Image.LANCZOS), np.float32) / 255
    hole = np.asarray(Image.fromarray((~known[:side]).astype(np.uint8) * 255).resize((512, 512), Image.BILINEAR), np.float32) > 0
    x = net.run(None, {"image": (small * ~hole[..., None]).transpose(2, 0, 1)[None].astype(np.float32), "mask": hole[None, None].astype(np.float32)})[0][0].transpose(1, 2, 0)
    x = np.asarray(Image.fromarray(np.clip(x * (1 if x.max() > 2 else 255), 0, 255).astype(np.uint8)).resize((wide, side), Image.BICUBIC), np.float32)
    # From the middle of the picture down there are shoulders, which hardly move: there the simple way does.
    t = 1 - soft((np.arange(side, dtype=np.float32) - side * .82) / (side * .15))[:, None, None]
    out[:side] = x * t + out[:side] * (1 - t)
    return np.where(known[..., None], im, out)


def write(people, masks, marks, lama, to, some):
    net = session(lama)
    for i in ids(people, some):
        src, dst = os.path.join(people, i), os.path.join(to, i)
        os.makedirs(dst, exist_ok=True)
        rig = json.load(open(os.path.join(src, "rig.json")))
        raw = bytearray(open(os.path.join(src, "rig.bin"), "rb").read())
        look(rig, raw, json.load(open(os.path.join(marks, i + ".json"))))
        im = portrait(people, i)
        assert im.mode == "RGB", f"{i} was cut out before"
        im = np.array(im, np.float32)
        # One portrait came with a black bar at the top.
        bar = [k for k in range(14) if np.abs(im[k] - im[14]).mean() > 100]
        if bar:
            im[:max(bar) + 2] = im[max(bar) + 2]
        a = np.asarray(Image.open(os.path.join(masks, i + ".png")), np.float32) / 255
        # What the network is nearly sure of is sure, or a veil of the person would hang on the wall.
        a = soft((a - .04) / .92)
        wall = behind(im, a, net)
        # The colour of a hair without the wall that shines through it, so that both together are the portrait again.
        own = np.where(a[..., None] > .02, (im - (1 - a[..., None]) * wall) / np.maximum(a[..., None], .02), im)
        own = np.clip(own, 0, 255)
        Image.fromarray(np.dstack([own, a * 255]).round().astype(np.uint8), "RGBA").save(os.path.join(dst, "face.webp"), quality=90, alpha_quality=95, method=6)
        Image.fromarray(np.clip(wall, 0, 255).round().astype(np.uint8)).save(os.path.join(dst, "wall.webp"), quality=86, method=6)
        rig["version"] = 2
        json.dump(rig, open(os.path.join(dst, "rig.json"), "w"))
        open(os.path.join(dst, "rig.bin"), "wb").write(raw)
        if os.path.abspath(src) != os.path.abspath(dst):
            shutil.copy(os.path.join(src, "patches.webp"), dst)
        assert struct.unpack("<4sII", raw[:12]) == (b"RIG1", len(rig["states"]), rig["grid"])
        print(i, {f: os.path.getsize(os.path.join(dst, f)) >> 10 for f in ("face.webp", "wall.webp")}, flush=True)


if __name__ == "__main__":
    a = sys.argv[1:]
    {"cut": lambda: cut(a[1], a[2], a[3], a[4:]), "eyes": lambda: eyes(a[1], a[2], a[3], a[4:]), "gaze": lambda: gaze(a[1], a[2], a[3:]), "write": lambda: write(a[1], a[2], a[3], a[4], a[5], a[6:])}[a[0]]()
