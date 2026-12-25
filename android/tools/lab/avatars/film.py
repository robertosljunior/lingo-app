"""Draws faces as the shader of the app does, so that what looks odd can be found, measured and shown again (V05-26).

usage: python film.py grid <people folder> <out folder> [id ...]           every face in 24 extreme and mixed positions
       python film.py close <people folder> <out folder> [id ...]          eight of them from near, the head alone
       python film.py film <people folder> <id> <poses.tsv> <out folder>   the pictures of a scene acted by FaceBench
       python film.py measure <people folder> <out.json> [id ...]          tears, folds and jumps, in numbers

The arithmetic is that of FaceMix and of the fragment shader in avatar/Avatar.kt, sample by sample; only the grain of the
camera is left out, because it hides what is looked for. Pictures of invented people; nothing here shows a learner.

FaceMix remembers which mouth it showed last, so the poses of a scene have to be mixed in their order.
"""
from __future__ import annotations

import json
import os
import struct
import sys

import numpy as np
import torch
from PIL import Image, ImageDraw

# OLD=1 draws as version 0.4 did: pictures of the mouth fade over each other where they are.
OLD = os.environ.get("OLD") == "1"
MEET = 0 if OLD else 1


def quick(t):
    """Between two pictures there is hardly a moment in which both are seen: from a third to two thirds of the way."""
    t = min(max((t - 1 / 3) * 3, 0), 1)
    return t * t * (3 - 2 * t)


def eased(t):
    t = min(max(t, 0), 1)
    return t * t * (3 - 2 * t)


def between(t):
    """The same in the middle fifth of the way, since P0-06."""
    return eased((t - .4) * 5)


# How far a face may go where a movement does not hold on it, as Limits in FaceMix.kt; 1 is as far as anybody's.
LIMITS = {"turn": 1., "open": 1., "round": 1., "wide": 1., "smile": 1., "gaze": 1., "half": True, "still": False}
LAUGH, STAYS, STAYS_OPEN, NEXT = 2., .68, .12, ((1.45, 1.2, 1.55), (2.5, 2.5, 2.6), (3.5, 3.5, 3.5))

HEAD = {"yaw": ("yaw_minus", "yaw_plus", .62), "pitch": ("pitch_minus", "pitch_plus", .85), "roll": ("roll_minus", "roll_plus", .7)}


class Rig:
    """[before]: as version 0.5 mixed its pictures, to compare with."""

    def __init__(self, folder, before=False):
        self.before, self.row, self.column = before, 1, 1
        self.info = json.load(open(os.path.join(folder, "rig.json")))
        raw = open(os.path.join(folder, "rig.bin"), "rb").read()
        magic, n, grid = struct.unpack("<4sII", raw[:12])
        assert magic == b"RIG1" and n == len(self.info["states"]) and grid == self.info["grid"]
        f = np.frombuffer(raw[12:], np.int8).reshape(n, grid, grid, 2).astype(np.float32) / 127
        self.fields = torch.from_numpy(f).permute(0, 3, 1, 2)
        self.wall = None
        if os.path.exists(os.path.join(folder, "wall.webp")):
            self.wall = torch.from_numpy(np.asarray(Image.open(os.path.join(folder, "wall.webp")).convert("RGB"), np.float32) / 255).permute(2, 0, 1)[None]
        face = np.asarray(Image.open(os.path.join(folder, "face.webp")).convert("RGBA"), np.float32) / 255
        face = np.dstack([face[..., :3] * face[..., 3:], face[..., 3:]])
        self.face = torch.from_numpy(face).permute(2, 0, 1)[None]
        p = np.asarray(Image.open(os.path.join(folder, "patches.webp")).convert("RGBA"), np.float32) / 255
        p = np.dstack([p[..., :3] * p[..., 3:], p[..., 3:]])  # Android hands it over multiplied
        self.patches = torch.from_numpy(p).permute(2, 0, 1)[None]
        self.layer = {s["name"]: i for i, s in enumerate(self.info["states"])}
        self.limits = {**LIMITS, **({} if before else self.info.get("limits", {}))}

    def mix(self, p):
        """What [Mix] sends to the graphics chip for a pose."""
        if self.before or OLD:
            return self.mix_before(p)
        head, face, layers, li = [], [], [], self.limits
        if li["still"]:
            return head, face, layers

        def turn(name, w):
            if w >= .002 and len(head) < 3:
                head.append((self.layer[name], w * self.info["states"][self.layer[name]]["scale"]))

        def see(name, seen):
            i = self.layer[name]
            s = self.info["states"][i]
            if seen >= .004 and s["patch"] >= 0 and len(layers) < 7:
                layers.append((s["patch"], s["group"], seen, i))

        def add(name, w, seen=None):
            """[w] of its motion, and [seen] of its picture."""
            i = self.layer[name]
            if w >= .004 and len(face) < 12:
                face.append((i, w * self.info["states"][i]["scale"]))
            see(name, w if seen is None else seen)
        v = {k: p.get(k, 0.0) * most * li["turn"] for k, (_, _, most) in HEAD.items()}
        far = sum(q * q for q in v.values()) ** .5
        for k, (minus, plus, _) in HEAD.items():
            q = v[k] * (.75 / far if far > .75 else 1)
            turn(plus if q > 0 else minus, abs(q))
        press, shape = p.get("press", 0.0), p.get("shape", 0.0)
        free = 1 - press
        o = min(min(max(p.get("open", 0.0) * free * .72 * li["open"], 0), 1) * 4, 2.88 - (2.88 - LAUGH) * eased(shape * free * li["wide"] * 2))
        s = 1 + min(max(shape * free * (li["round"] * (1 - eased((o - 1.7) / .5)) if shape < 0 else li["wide"]), -1), 1) * min(1, o / .5)
        if abs(s - self.column) >= STAYS:
            self.column = int(s + .5)
        if self.column == 2:
            o = min(o, LAUGH)
        i, j = min(3, int(o)), min(1, int(s))
        u, w = o - i, s - j
        for x, y, q in ((i, j, (1 - u) * (1 - w)), (i, j + 1, (1 - u) * w), (i + 1, j, u * (1 - w)), (i + 1, j + 1, u * w)):
            if x != 0 or y != 1:
                add(f"mouth_{x}_{y}", q, 0)
        shut = eased((press - .35) / .4)
        add("press", press, shut)
        while self.row < 4 and o > NEXT[self.row - 1][self.column] + STAYS_OPEN:
            self.row += 1
        while self.row > 1 and o < NEXT[self.row - 2][self.column] - STAYS_OPEN:
            self.row -= 1
        see(f"mouth_{self.row}_{self.column}", (1 - shut) * eased((o - .04) / .3))
        smile, brow, b = p.get("smile", 0.0), p.get("brow", 0.0), min(max(p.get("blink", 0.0), 0), 1)
        add("smile", smile * li["smile"]) if smile >= 0 else add("serious", min(1, -smile / .3))
        add("brow_up", brow) if brow >= 0 else add("brow_down", -brow)
        if not li["half"]:
            if b >= .5:
                add("blink", 1.)
        elif b < .5:
            add("blink_half", b * 2, between(b * 2))
        else:
            add("blink_half", (1 - b) * 2, 1 - between(b * 2 - 1))
            add("blink", b * 2 - 1, between(b * 2 - 1))
        gx, gy = p.get("gazeX", 0.0), p.get("gazeY", 0.0)
        add("gaze_right" if gx > 0 else "gaze_left", abs(gx) * (1 - b) * li["gaze"])
        add("gaze_up" if gy > 0 else "gaze_down", abs(gy) * (1 - b) * li["gaze"])
        return head, face, layers

    def mix_before(self, p):
        """As versions 0.4 and 0.5 did it: one picture fades into the next."""
        head, face, layers = [], [], []

        def turn(name, w):
            if w >= .002 and len(head) < 3:
                head.append((self.layer[name], w * self.info["states"][self.layer[name]]["scale"]))

        def add(name, w, seen=None):
            """[w] of its motion, and [seen] of its picture."""
            seen = w if seen is None or OLD else seen
            i = self.layer[name]
            s = self.info["states"][i]
            if w >= .004 and len(face) < 12:
                face.append((i, w * s["scale"]))
            if seen >= .004 and s["patch"] >= 0 and len(layers) < 7:
                layers.append((s["patch"], s["group"], seen, i))
        for k, (minus, plus, most) in HEAD.items():
            v = p.get(k, 0.0)
            turn(plus if v > 0 else minus, abs(v) * most)
        press, free = p.get("press", 0.0), 1 - p.get("press", 0.0)
        o, s = min(max(p.get("open", 0.0) * free * .72, 0), 1) * 4, min(max(p.get("shape", 0.0) * free, -1), 1) + 1
        if not OLD:
            # Closed lips are closed: nobody shows the teeth of an "ee" without opening the mouth.
            s = 1 + (s - 1) * min(1, o / .5)
        i, j = min(3, int(o)), min(1, int(s))
        u, v = o - i, s - j
        a, b = quick(u), quick(v)
        for x, y, w, seen in ((i, j, (1 - u) * (1 - v), (1 - a) * (1 - b)), (i, j + 1, (1 - u) * v, (1 - a) * b), (i + 1, j, u * (1 - v), a * (1 - b)), (i + 1, j + 1, u * v, a * b)):
            if x != 0 or y != 1:
                add(f"mouth_{x}_{y}", w, seen)
        add("press", press, quick(press))
        smile, brow, b = p.get("smile", 0.0), p.get("brow", 0.0), min(max(p.get("blink", 0.0), 0), 1)
        add("smile", smile) if smile >= 0 else add("serious", min(1, -smile / .3))
        add("brow_up", brow) if brow >= 0 else add("brow_down", -brow)
        if b < .5:
            add("blink_half", b * 2, quick(b * 2))
        else:
            add("blink_half", (1 - b) * 2, 1 - quick(b * 2 - 1))
            add("blink", b * 2 - 1, quick(b * 2 - 1))
        gx, gy = p.get("gazeX", 0.0), p.get("gazeY", 0.0)
        add("gaze_right" if gx > 0 else "gaze_left", abs(gx) * (1 - b))
        add("gaze_up" if gy > 0 else "gaze_down", abs(gy) * (1 - b))
        return head, face, layers

    def field(self, at, some):
        """The sum of some motion fields at each place of the frame."""
        if not some:
            return torch.zeros_like(at)
        f = sum(self.fields[i] * w for i, w in some)[None]
        return sample(f, at[None] / self.info["frame"])[0].permute(1, 2, 0)

    def draw(self, p, w=540, h=720, radius=0.0, meet=MEET, mixed=None, box=None):
        """[mixed]: what [mix] made of this pose in its turn; without it the pose is taken for the next one. [box]: only this piece of the portrait, in its own pixels."""
        q = self.info
        iw, ih = q["image"]
        k = min(max(w / iw, h / ih), w / (iw * (.44 if radius > 0 else .5)))
        shown = (w / k, h / k)
        y, x = torch.meshgrid((torch.arange(h) + .5) / h, (torch.arange(w) + .5) / w, indexing="ij")
        s, tx, ty = q["toImage"]
        hidden = max(0., ih - shown[1])
        top = hidden * .35 if OLD else max(hidden * .35, min(hidden, q["chin"] * s + ty + .05 * ih - shown[1]))
        px = torch.stack([(iw - shown[0]) * .5 + x * shown[0], top + y * shown[1]], -1)
        if box is not None:
            px = torch.stack([box[0] + x * (box[2] - box[0]), box[1] + y * (box[3] - box[1])], -1)
        at = (px - torch.tensor([tx, ty])) / s
        t = ((at[..., 1] - (q["chin"] - 10)) / 140).clamp(0, 1)
        at[..., 1] += 0 if self.limits["still"] else p.get("breath", 0.0) * 1.5 * t * t * (3 - 2 * t)
        head, face, layers = mixed or self.mix(p)
        turned = at + self.field(at, head)
        sway = self.field(turned, face)
        moved = turned + sway
        size = torch.tensor([float(iw), float(ih)])
        c = sample(self.face, ((moved * s + torch.tensor([tx, ty])) / size)[None])[0]
        a, c = c[3], c[:3]
        inside = torch.zeros(4, h, w)
        aw, ah = q["atlas"]
        for n, group, weight, i in layers:
            r, place = q["rects"][group], q["places"][n]
            # Each patch shows its own state. On the way between two of them it has to go along, or lips and teeth are seen twice.
            z = turned
            for _ in range(meet):
                z = turned + sway - self.field(z, [(i, q["states"][i]["scale"])])
            z = (z - torch.tensor(r[:2])) / torch.tensor(r[2:])
            ok = ((z > 0) & (z < 1)).all(-1)
            uv = (torch.tensor(place[:2], dtype=torch.float32) + .5 + z * (torch.tensor(place[2:], dtype=torch.float32) - 1)) / torch.tensor([float(aw), float(ah)])
            inside += sample(self.patches, uv[None])[0] * weight * ok
        c = c * (1 - inside[3].clamp(max=1)) + inside[:3]
        if self.wall is not None:
            # Teeth and lids are the person too: where a patch lies there is no wall to be seen.
            c = c + sample(self.wall, (px / size)[None])[0] * (1 - torch.maximum(a, inside[3].clamp(max=1)))
        if shown[1] > ih:
            t = ((px[..., 1] - (ih - 90)) / 84).clamp(0, 1)
            c = c * (1 - t * t * (3 - 2 * t)) + torch.tensor([.027, .043, .118])[:, None, None] * t * t * (3 - 2 * t)
        return (c.clamp(0, 1) * 255).byte().permute(1, 2, 0).numpy(), (at, turned, moved)


def sample(img, uv):
    """GL_LINEAR with CLAMP_TO_EDGE."""
    return torch.nn.functional.grid_sample(img, uv * 2 - 1, mode="bilinear", padding_mode="border", align_corners=False)


SMILE = {"smile": .3}
GRID = [
    ("em repouso", SMILE), ("vira a esq. tudo", {"yaw": -1, **SMILE}), ("vira a dir. tudo", {"yaw": 1, **SMILE}), ("baixa tudo", {"pitch": 1, **SMILE}), ("sobe tudo", {"pitch": -1, **SMILE}), ("inclina tudo", {"roll": 1, **SMILE}),
    ("esq.+baixa+inclina", {"yaw": -1, "pitch": 1, "roll": -1}), ("dir.+sobe+inclina", {"yaw": 1, "pitch": -1, "roll": 1}), ("a aberto", {"open": 1}), ("a aberto, rindo", {"open": 1, "smile": .9}), ("i largo", {"open": .35, "shape": 1}), ("u redondo", {"open": .35, "shape": -1}),
    ("labios juntos", {"press": 1}), ("juntos sorrindo", {"press": 1, "smile": .8}), ("sorriso", {"smile": 1}), ("serio", {"smile": -.3}), ("meio piscar", {"blink": .5}), ("olhos fechados", {"blink": 1}),
    ("olha a esq.", {"gazeX": -1}), ("olha a dir.", {"gazeX": 1}), ("olha acima", {"gazeY": 1}), ("olha abaixo", {"gazeY": -1}), ("olha dir. piscando", {"gazeX": 1, "gazeY": -.6, "blink": .5}), ("rindo de verdade", {"open": .8, "smile": 1, "blink": .42, "pitch": -.6, "brow": .35}),
]


def grid(people, out, ids):
    os.makedirs(out, exist_ok=True)
    for i in ids or sorted(os.listdir(people)):
        r = Rig(os.path.join(people, i))
        cells = []
        for title, p in GRID:
            im = Image.fromarray(r.draw(p, 270, 330)[0])
            ImageDraw.Draw(im).text((6, 4), title, fill=(255, 255, 255), stroke_width=2, stroke_fill=(0, 0, 0))
            cells.append(np.asarray(im))
        Image.fromarray(np.vstack([np.hstack(cells[k:k + 6]) for k in range(0, 24, 6)])).save(os.path.join(out, i + ".jpg"), quality=88)
        print(i, flush=True)


CLOSE = ("em repouso", "a aberto, rindo", "i largo", "u redondo", "juntos sorrindo", "meio piscar", "esq.+baixa+inclina", "rindo de verdade")


def close(people, out, ids):
    os.makedirs(out, exist_ok=True)
    by = dict(GRID)
    for i in ids or sorted(os.listdir(people)):
        r = Rig(os.path.join(people, i))
        s, tx, ty = r.info["toImage"]
        cells = []
        for title in CLOSE:
            # The whole portrait at its own size, cut around the head.
            w, h = r.info["image"]
            im = r.draw(by[title], w, h)[0]
            a, b = int(tx + 96 * s), int(ty + 64 * s)
            im = Image.fromarray(im[max(0, b):b + int(400 * s), max(0, a):a + int(330 * s)]).resize((396, 480), Image.LANCZOS)
            ImageDraw.Draw(im).text((6, 4), title, fill=(255, 255, 255), stroke_width=2, stroke_fill=(0, 0, 0))
            cells.append(np.asarray(im))
        Image.fromarray(np.vstack([np.hstack(cells[:4]), np.hstack(cells[4:])])).save(os.path.join(out, i + ".jpg"), quality=90)
        print(i, flush=True)


def poses(path):
    rows = [l.rstrip("\n").split("\t") for l in open(path, encoding="utf8")]
    return [{k: (v if k == "mood" else float(v)) for k, v in zip(rows[0], r)} for r in rows[1:]]


def film(people, i, path, out):
    os.makedirs(out, exist_ok=True)
    r = Rig(os.path.join(people, i))
    for n, p in enumerate(poses(path)):
        Image.fromarray(r.draw(p, 360, 440)[0]).save(os.path.join(out, f"{n:05d}.jpg"), quality=90)


def measure(people, out, ids):
    """For each face, how much the picture is folded or torn at the edges of what it can do."""
    result = {}
    for i in ids or sorted(os.listdir(people)):
        r, row = Rig(os.path.join(people, i)), {}
        for title, p in GRID:
            _, (at, turned, moved) = r.draw(p, 512, 640)
            step = float(at[0, 1, 0] - at[0, 0, 0])
            # How the area around each place changes: under 0 the skin is folded over itself, far from 1 it is stretched or squeezed.
            dx, dy = (moved[:, 1:] - moved[:, :-1])[:-1] / step, (moved[1:] - moved[:-1])[:, :-1] / step
            area = dx[..., 0] * dy[..., 1] - dx[..., 1] * dy[..., 0]
            row[title] = {"folded": round(float((area < 0).float().mean()) * 100, 3), "most": round(float(area.max()), 2), "least": round(float(area.min()), 2), "torn": round(float(((area > 2.2) | (area < .35)).float().mean()) * 100, 3)}
        result[i] = row
        worst = sorted(row.items(), key=lambda q: -q[1]["torn"])[:3]
        print(f"{i:8s} " + "; ".join(f"{k}: {v['torn']:.2f}% stretched or squeezed, area {v['least']} to {v['most']}" for k, v in worst), flush=True)
    json.dump(result, open(out, "w"), indent=1)


if __name__ == "__main__":
    a = sys.argv[1:]
    {"grid": lambda: grid(a[1], a[2], a[3:]), "close": lambda: close(a[1], a[2], a[3:]), "film": lambda: film(a[1], a[2], a[3], a[4]), "measure": lambda: measure(a[1], a[2], a[3:])}[a[0]]()
