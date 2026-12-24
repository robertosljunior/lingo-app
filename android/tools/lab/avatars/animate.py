"""Turns one synthetic portrait into a rig the phone can animate in real time.

usage: python animate.py <LivePortrait dir> <yunet.onnx> <portrait.png> <out dir>

A phone cannot run a talking-head network at 30 frames per second, so the network runs here, once:
LivePortrait (MIT) renders the same fictional person with the mouth, eyes, brows and head in about
thirty reference positions and RAFT (BSD) measures how every pixel moved. The rig keeps only those
motion fields plus small patches for what was hidden before (teeth, tongue, closed eyelids).

On the phone, positions are mixed by adding motion, not by fading pictures, so lips travel instead
of ghosting and the skin keeps the full detail of the portrait.

Writes face.webp, patches.webp, rig.bin, rig.json and preview.jpg.
"""
from __future__ import annotations

import json
import os
import struct
import sys
import time

import cv2
import numpy as np
import torch

N = 512  # working frame around the head
GRID = 128  # motion fields are stored every 4 pixels
PATCH = {"mouth": (160, 128), "eyes": (224, 80)}

OPEN = [0, 32, 64, 96, 128]
SHAPE = {"round": dict(woo=16), "mid": {}, "wide": dict(eee=11, smile=0.25)}


def states():
    s = []
    for i, m in enumerate(OPEN):
        for j, (name, extra) in enumerate(SHAPE.items()):
            if i == 0 and name == "mid":
                continue
            s.append((f"mouth_{i}_{j}", "mouth", dict(mouth=m, **extra)))
    s += [("press", "mouth", dict(mouth=-22)),
          ("smile", "none", dict(smile=0.9)), ("serious", "none", dict(smile=-0.3)),
          ("brow_up", "none", dict(brow=14)), ("brow_down", "none", dict(brow=-12)),
          ("blink_half", "eyes", dict(eyes=0.45)), ("blink", "eyes", dict(eyes=0.0)),
          ("gaze_left", "none", dict(gaze_x=-13)), ("gaze_right", "none", dict(gaze_x=13)),
          ("gaze_up", "none", dict(gaze_y=9)), ("gaze_down", "none", dict(gaze_y=-9)),
          ("yaw_minus", "head", dict(yaw=-9)), ("yaw_plus", "head", dict(yaw=9)),
          ("pitch_minus", "head", dict(pitch=-7)), ("pitch_plus", "head", dict(pitch=7)),
          ("roll_minus", "head", dict(roll=-7)), ("roll_plus", "head", dict(roll=7))]
    return s


class Studio:
    def __init__(self, root, yunet):
        sys.path.insert(0, root)
        from src.config.inference_config import InferenceConfig
        from src.live_portrait_wrapper import LivePortraitWrapper
        from src.utils import camera, crop, retargeting_utils
        from src.utils.human_landmark_runner import LandmarkRunner

        self.crop, self.camera, self.ratios = crop, camera, retargeting_utils
        self.w = LivePortraitWrapper(InferenceConfig(flag_force_cpu=True, flag_use_half_precision=False))
        self.marks = LandmarkRunner(ckpt_path=os.path.join(root, "pretrained_weights/liveportrait/landmark.onnx"), onnx_provider="cpu", device_id=0)
        self.marks.warmup()
        self.yunet = yunet
        from torchvision.models.optical_flow import Raft_Large_Weights, raft_large

        self.raft = raft_large(weights=Raft_Large_Weights.C_T_SKHT_V2, progress=False).eval()

    def landmarks(self, rgb):
        h, w = rgb.shape[:2]
        det = cv2.FaceDetectorYN.create(self.yunet, "", (w, h), 0.6)
        _, faces = det.detect(rgb[..., ::-1].copy())
        f = max(faces, key=lambda q: q[2] * q[3])
        p = f[4:14].reshape(5, 2)  # right eye, left eye, nose, right and left mouth corner of the person
        lmk = p[[0, 1, 2, 3, 4]].astype(np.float32)
        for _ in range(3):
            lmk = self.marks.run(rgb, lmk)
        return lmk

    def open_person(self, rgb):
        self.lmk = self.landmarks(rgb)
        c = self.crop.crop_image(rgb, self.lmk, dsize=N, scale=2.3, vy_ratio=-0.125, flag_do_rot=False)
        self.M_c2o = c["M_c2o"]
        self.lmk_crop = c["pt_crop"]
        x = self.w.prepare_source(c["img_crop"])
        self.info = self.w.get_kp_info(x)
        self.f_s = self.w.extract_feature_3d(x)
        self.x_s = self.w.transform_keypoint(self.info)
        self.eye0 = torch.from_numpy(self.ratios.calc_eye_close_ratio(self.lmk[None])).float()
        return c["img_crop"]

    def render(self, mouth=0, eee=0, woo=0, smile=0, brow=0, eyes=None, gaze_x=0, gaze_y=0, pitch=0, yaw=0, roll=0):
        i = self.info
        e = i["exp"].clone()

        def add(k, a, v):
            e[0, k, a] += v

        add(20, 1, -.01 * smile), add(14, 1, -.02 * smile), add(17, 1, .0065 * smile), add(17, 2, .003 * smile)
        add(13, 1, -.00275 * smile), add(16, 1, -.00275 * smile), add(3, 1, -.0035 * smile), add(7, 1, -.0035 * smile)
        add(19, 1, .001 * mouth), add(19, 2, .0001 * mouth), add(17, 1, -.0001 * mouth)
        add(20, 2, -.001 * eee), add(20, 1, -.001 * eee), add(14, 1, -.001 * eee)
        add(14, 1, .001 * woo), add(3, 1, -.0005 * woo), add(7, 1, -.0005 * woo), add(17, 2, -.0005 * woo)
        add(11, 0, gaze_x * (.0007 if gaze_x > 0 else .001)), add(15, 0, gaze_x * (.001 if gaze_x > 0 else .0007))
        add(11, 1, -.001 * gaze_y), add(15, 1, -.001 * gaze_y)
        lid = -gaze_y / 2
        add(11, 1, -.001 * lid), add(13, 1, .0003 * lid), add(15, 1, -.001 * lid), add(16, 1, .0003 * lid)
        if brow > 0:
            add(1, 1, .001 * brow), add(2, 1, -.001 * brow)
        elif brow < 0:
            add(1, 0, -.001 * brow), add(2, 0, .001 * brow), add(1, 1, .0003 * brow), add(2, 1, -.0003 * brow)
        R = self.camera.get_rotation_matrix(i["pitch"] + pitch, i["yaw"] + yaw, i["roll"] + roll)
        x_d = i["scale"][..., None] * (i["kp"] @ R + e)
        x_d[:, :, :2] += i["t"][:, None, :2]
        if eyes is not None:
            target = torch.cat([self.eye0, torch.tensor([[float(self.eye0.mean()) * eyes]])], 1)
            x_d = x_d + self.w.retarget_eye(self.x_s, target)
        x_d = self.w.stitching(self.x_s, x_d)
        return self.w.parse_output(self.w.warp_decode(self.f_s, self.x_s, x_d)["out"])[0]

    def flow(self, a, b):
        t = lambda z: torch.from_numpy(z.astype(np.float32) / 127.5 - 1).permute(2, 0, 1)[None]  # noqa: E731
        with torch.no_grad():
            return self.raft(t(a), t(b), num_flow_updates=12)[-1][0].permute(1, 2, 0).numpy()


def sample(img, x, y):
    return cv2.remap(img, x.astype(np.float32), y.astype(np.float32), cv2.INTER_LINEAR, borderMode=cv2.BORDER_REPLICATE)


GX, GY = np.meshgrid(np.arange(N, dtype=np.float32), np.arange(N, dtype=np.float32))


def fade(margin=56):
    d = np.minimum(np.minimum(GX, N - 1 - GX), np.minimum(GY, N - 1 - GY))
    t = np.clip(d / margin, 0, 1)
    return t * t * (3 - 2 * t)


def carry(flow, trust, head):
    """A turning head uncovers background nobody has a picture of. Instead of tearing, the (blurred)
    background next to the head goes along and slowly comes to rest."""
    out, done = np.zeros_like(flow), np.zeros(flow.shape[:2], np.float32)
    w = (trust * head).astype(np.float32)
    for s in (3, 8, 20, 48):
        n, d = cv2.GaussianBlur(flow * w[..., None], (0, 0), s), cv2.GaussianBlur(w, (0, 0), s)
        part = np.clip(d * 6, 0, 1) * (1 - done)
        out += n / np.maximum(d, 1e-4)[..., None] * part[..., None]
        done += part
    away = cv2.distanceTransform((head < 0.5).astype(np.uint8), cv2.DIST_L2, 5)
    return out * np.exp(-((away / 46.0) ** 2))[..., None]


def box(points, w, h, grow):
    lo, hi = points.min(0), points.max(0)
    c = (lo + hi) / 2
    s = max((hi[0] - lo[0]) * grow / w, (hi[1] - lo[1]) * grow / h)
    return [float(c[0] - s * w / 2), float(c[1] - s * h / 2), float(s * w), float(s * h)]


def main():
    root, yunet, portrait, out = sys.argv[1:5]
    os.makedirs(out, exist_ok=True)
    torch.set_num_threads(os.cpu_count() or 4)
    rgb = cv2.imread(portrait)[..., ::-1].copy()
    st = Studio(root, yunet)
    src = st.open_person(rgb)
    lm = st.lmk_crop
    # 203 landmarks: 0-23 one eye, 24-47 the other, 48-107 lips, 108-144 jaw line, 145-164 and 165-184 brows
    rects = {"mouth": box(lm[48:108], *PATCH["mouth"], 1.9), "eyes": box(lm[0:48], *PATCH["eyes"], 1.28)}
    t = time.time()
    base = st.render()
    print(f"one render {time.time() - t:.1f}s; portrait {rgb.shape}; reconstruction error {np.abs(base.astype(float) - src).mean():.2f}", flush=True)
    low = lambda z, s=14: cv2.GaussianBlur(z.astype(np.float32), (0, 0), s) + 1  # noqa: E731
    tone = np.clip(low(src) / low(base), 0.8, 1.25)

    edge = fade()
    region = {}
    for k, r in rects.items():
        m = np.zeros((N, N), np.float32)
        cv2.ellipse(m, (int(r[0] + r[2] / 2), int(r[1] + r[3] / 2)), (int(r[2] * .43), int(r[3] * .43)), 0, 0, 360, 1, -1)
        region[k] = cv2.GaussianBlur(m, (0, 0), 6)
    turns, head = {}, np.zeros((N, N), np.uint8)
    for name, group, p in states():
        if group == "head":
            img = st.render(**p)
            back, forth = st.flow(img, base), st.flow(base, img)
            turns[name] = (img, back, forth)
            head |= (np.hypot(forth[..., 0], forth[..., 1]) > 1.6).astype(np.uint8)
    head = cv2.morphologyEx(head, cv2.MORPH_CLOSE, cv2.getStructuringElement(cv2.MORPH_ELLIPSE, (31, 31)))
    n, parts, stats, _ = cv2.connectedComponentsWithStats(head)
    head = (parts == 1 + int(np.argmax(stats[1:, cv2.CC_STAT_AREA]))).astype(np.uint8)
    head = cv2.erode(head, np.ones((5, 5), np.uint8)).astype(np.float32)

    fields, patches, meta, sheet = [], [], [], []
    for name, group, p in states():
        t = time.time()
        if name in turns:
            img, back, forth = turns[name]
        else:
            img = st.render(**p)
            back = st.flow(img, base)  # for a pixel of the new picture, where it was in the portrait
            forth = st.flow(base, img)
        fx, fy = back[..., 0], back[..., 1]
        loop = np.hypot(fx + sample(forth[..., 0], GX + fx, GY + fy), fy + sample(forth[..., 1], GX + fx, GY + fy))
        warped = sample(base, GX + fx, GY + fy)
        err = np.abs(warped.astype(np.float32) - img).mean(2)
        # Where the correspondence is unreliable, take the motion of the surroundings.
        trust = np.clip(1.6 - loop, 0.02, 1)
        num = cv2.GaussianBlur(back * trust[..., None], (0, 0), 3)
        den = cv2.GaussianBlur(trust, (0, 0), 3)
        f = carry(back, np.clip(1.6 - loop, 0, 1), head) if group == "head" else num / den[..., None]
        f = f * edge[..., None]
        if group == "eyes" or name.startswith("gaze"):
            f = f * np.clip(region["eyes"] * 1.6, 0, 1)[..., None]
        small = cv2.resize(f, (GRID, GRID), interpolation=cv2.INTER_AREA)
        scale = float(max(np.abs(small).max(), 0.25))
        fields.append(np.clip(np.round(small / scale * 127), -127, 127).astype(np.int8))
        row = {"name": name, "group": group, "scale": round(scale, 5), "patch": -1}
        if group in rects:
            f_full = cv2.resize(small, (N, N), interpolation=cv2.INTER_LINEAR)
            seen = sample(base, GX + f_full[..., 0], GY + f_full[..., 1]).astype(np.float32)
            miss = np.abs(seen - img).mean(2)
            a = np.clip((cv2.GaussianBlur(miss, (0, 0), 1.2) - 7) / 16, 0, 1)
            a = np.maximum(a, np.clip((loop - 1.2) / 2.5, 0, 1) * (err > 5))
            a = cv2.morphologyEx(a.astype(np.float32), cv2.MORPH_CLOSE, np.ones((9, 9), np.uint8))
            a = np.clip(cv2.GaussianBlur(cv2.dilate(a, np.ones((3, 3), np.uint8)), (0, 0), 1.6) * region[group], 0, 1)
            col = np.clip(img.astype(np.float32) * tone, 0, 255)
            r = rects[group]
            w, h = PATCH[group]
            M = np.float32([[r[2] / w, 0, r[0]], [0, r[3] / h, r[1]]])
            take = lambda z: cv2.warpAffine(z.astype(np.float32), M, (w, h), flags=cv2.INTER_AREA | cv2.WARP_INVERSE_MAP)  # noqa: E731,B023
            row["patch"] = len(patches)
            patches.append((group, np.dstack([take(col), take(a) * 255]).astype(np.uint8)))
            row["hidden"] = round(float(a.mean()), 4)
        meta.append(row)
        sheet.append((name, img))
        print(f"{name:12s} motion {np.abs(small).max():5.1f}px loop {np.percentile(loop, 95):.2f} {time.time() - t:.1f}s", flush=True)

    # Patches of both sizes share one atlas, one row per state.
    W = max(w for w, _ in PATCH.values())
    H = sum(PATCH[g][1] for g, _ in patches)
    atlas = np.zeros((H, W, 4), np.uint8)
    y = 0
    place = []
    for g, q in patches:
        atlas[y:y + q.shape[0], :q.shape[1]] = q
        place.append([0, y, q.shape[1], q.shape[0]])
        y += q.shape[0]
    cv2.imwrite(os.path.join(out, "face.webp"), rgb[..., ::-1], [cv2.IMWRITE_WEBP_QUALITY, 90])
    cv2.imwrite(os.path.join(out, "patches.webp"), atlas[..., [2, 1, 0, 3]], [cv2.IMWRITE_WEBP_QUALITY, 88])
    with open(os.path.join(out, "rig.bin"), "wb") as fh:
        fh.write(struct.pack("<4sII", b"RIG1", len(fields), GRID))
        for f in fields:
            fh.write(f.tobytes())
    M = np.asarray(st.M_c2o)
    rig = {"version": 1, "frame": N, "grid": GRID, "image": [rgb.shape[1], rgb.shape[0]], "toImage": [float(M[0, 0]), float(M[0, 2]), float(M[1, 2])],
           "atlas": [W, H], "rects": rects, "states": meta, "places": place,
           "chin": float(lm[108:145, 1].max()), "eyes": [float(v) for v in lm[0:48].mean(0)], "mouth": [float(v) for v in lm[48:108].mean(0)]}
    json.dump(rig, open(os.path.join(out, "rig.json"), "w"))

    # The same maths as the shader, to look at the result before it reaches a phone.
    by = {m["name"]: i for i, m in enumerate(meta)}
    full = {m["name"]: cv2.resize(f.astype(np.float32) / 127 * m["scale"], (N, N), interpolation=cv2.INTER_LINEAR) for f, m in zip(fields, meta)}

    def compose(head, face, layers):
        x, y2 = GX.copy(), GY.copy()
        d = sum((full[k] * v for k, v in head.items()), np.zeros((N, N, 2), np.float32))
        x, y2 = x + d[..., 0], y2 + d[..., 1]
        d = sum((full[k] * v for k, v in face.items()), np.zeros((N, N, 2), np.float32))
        d = np.dstack([sample(d[..., 0], x, y2), sample(d[..., 1], x, y2)])
        col = sample(src, x + d[..., 0], y2 + d[..., 1]).astype(np.float32)
        for k, v in layers.items():
            g, q = patches[meta[by[k]]["patch"]]
            r = rects[g]
            w, h = PATCH[g]
            p = cv2.remap(q, ((x - r[0]) / r[2] * w).astype(np.float32), ((y2 - r[1]) / r[3] * h).astype(np.float32), cv2.INTER_LINEAR, borderMode=cv2.BORDER_CONSTANT)
            a = p[..., 3:].astype(np.float32) / 255 * v
            col = col * (1 - a) + p[..., :3] * a
        return np.clip(col, 0, 255).astype(np.uint8)

    demo = [("rest", {}, {}, {}), ("smile", {}, {"smile": 1}, {}), ("aa", {}, {"mouth_4_1": 1}, {"mouth_4_1": 1}), ("ee", {}, {"mouth_1_2": 1}, {"mouth_1_2": 1}),
            ("oo", {}, {"mouth_1_0": 1}, {"mouth_1_0": 1}), ("oh", {}, {"mouth_3_0": 1}, {"mouth_3_0": 1}), ("half aa", {}, {"mouth_2_1": .5}, {"mouth_2_1": .5}),
            ("press", {}, {"press": 1}, {"press": 1}), ("blink", {}, {"blink": 1}, {"blink": 1}), ("half", {}, {"blink_half": 1}, {"blink_half": 1}),
            ("left", {"yaw_minus": 1}, {}, {}), ("right+aa", {"yaw_plus": 1}, {"mouth_3_1": 1}, {"mouth_3_1": 1}), ("nod", {"pitch_plus": 1}, {"smile": .6}, {}),
            ("up", {"pitch_minus": 1}, {"gaze_up": 1}, {}), ("tilt+ee", {"roll_plus": 1}, {"mouth_2_2": 1, "brow_up": 1}, {"mouth_2_2": 1}), ("look", {}, {"gaze_left": 1}, {})]
    cells = []
    for title, h, f, l in demo:
        c = compose(h, f, l)
        cv2.putText(c, title, (12, 34), cv2.FONT_HERSHEY_SIMPLEX, 1, (255, 255, 255), 5)
        cv2.putText(c, title, (12, 34), cv2.FONT_HERSHEY_SIMPLEX, 1, (0, 0, 0), 2)
        cells.append(c)
    grid = np.vstack([np.hstack(cells[i:i + 4]) for i in range(0, 16, 4)])
    cv2.imwrite(os.path.join(out, "preview.jpg"), grid[..., ::-1], [cv2.IMWRITE_JPEG_QUALITY, 88])
    raw = np.vstack([np.hstack([q for _, q in sheet[i:i + 8]] + [np.zeros((N, N, 3), np.uint8)] * (8 - len(sheet[i:i + 8]))) for i in range(0, len(sheet), 8)])
    cv2.imwrite(os.path.join(out, "network.jpg"), cv2.resize(raw, None, fx=.5, fy=.5, interpolation=cv2.INTER_AREA)[..., ::-1], [cv2.IMWRITE_JPEG_QUALITY, 85])
    for n in sorted(os.listdir(out)):
        print(n, os.path.getsize(os.path.join(out, n)) >> 10, "KB")


if __name__ == "__main__":
    main()
