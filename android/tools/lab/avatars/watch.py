"""All twenty faces in one and the same scene, for whoever looks for what is wrong with them (P0-06, P0-07).

usage: python watch.py say <models> <british.txt> <american.txt> <sounds of the app> <out>          what each of them says and does
       (then FaceBench acts each <out>/<who>/<who>.tsv into <out>/<who>/<who>.poses, with the code of the app)
       python watch.py look <people folder> <out> <sheets folder> [id ...]                          pictures to look at, and numbers
       python watch.py both <people folder before> <people folder> <out> <sheets folder> [id ...]   the same moments, before and after
       python watch.py table <sheets folder>                                                        the numbers of everybody

Everybody greets, listens and nods, thinks, speaks with their own voice, is cut off in the middle of a word, listens again and laughs.
What is drawn is what the shader of the app draws (film.py), and who acts is the code of the app. For each person there are four sheets:
the whole scene; the eyes in a blink and in a glance, picture by picture; the mouth where the lips meet, at its widest and where the
sound is cut; and the head at the farthest points that it reaches in the scene. It shows how a face looks, and nothing about a phone.

The numbers only tell where to look first:
  edge     how much the skin of a picture of the mouth differs from the face around it, where one ends and the other begins (0 to 255)
  flicker  how much the mouth of a picture differs from the middle of the one before and the one after, in the worst twentieth (0 to 255)
  bent     how far what is stiff, such as glasses and the forehead with its hair line, is stretched to one side, in the worst twentieth (%)
  halo     how much of the outline of the head changes its brightness against the wall while the head moves (0 to 255)
Counted, in all pictures of the scene, by which pictures of the mouth are laid on the face and how much of each:
  two      two mouths are seen at once, each of them at least a fifth
  shine    together they are more than one
  bare     the lips are apart and less than half of what lies between them is there: that looks swollen
  eyes     an eye is open and closed at once: a picture of a lid that is neither there nor gone
"""
from __future__ import annotations

import glob
import json
import multiprocessing as mp
import os
import subprocess
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path[:0] = [HERE, os.path.dirname(HERE)]

FPS, W, H = 30, 360, 440
# As fast as the voices of the app give their sound to the lips.
RATE = 24000
# Lips that meet, wide and round mouths, and long open ones.
LINES = ["Hi! It's so good to see you.", "Maybe Bob and Pam bought a big map, but my mum moved it.", "Three green trees! Who knew you two would choose blue shoes?", "I can't believe how far apart our cars are parked."]
SHE, CHILDREN = ("aoife", "amina", "camila", "dorothy", "elena", "grace", "isla", "leila", "lily", "lindiwe", "mei", "olivia", "priya", "sofia", "zoe"), ("camila", "lily", "noah", "rohan", "zoe")


def say(models, british, american, sounds, out):
    import soundfile as sf
    import voice_listen as V
    os.makedirs(out, exist_ok=True)
    cast = V.Cast(models, british, american, out, whole=True)

    def at_rate(x, rate):
        from scipy.signal import resample_poly
        q = int(np.gcd(RATE, int(rate)))
        return resample_poly(np.asarray(x, np.float64), RATE // q, int(rate) // q)

    def write(path, x):
        sf.write(path, np.clip(x, -1, 1), RATE, subtype="PCM_16")
    for who in sorted(cast.old):
        here = os.path.join(out, who)
        os.makedirs(here, exist_ok=True)
        does, t = [(0., "mood", "IDLE"), (.6, "nod", "")], 1.2

        def speak(k, mood, cut=None):
            nonlocal t
            x, rate = cast.streamed(who, LINES[k]) if who in cast.new else cast.listed(who, LINES[k], cast.old[who]["kind"] == "pocket")
            x = V.level(at_rate(x, rate))
            write(os.path.join(here, f"{k}.wav"), x)
            does.extend([(t - .05, "mood", mood), (t, "say", f"{k}.wav")])
            t += len(x) / RATE if cut is None else cut
            does.append((t, "cut" if cut else "mood", "" if cut else "LISTENING"))
            if cut:
                does.append((t, "mood", "LISTENING"))
        speak(0, "GREETING")
        t += 5
        does.append((t, "mood", "THINKING"))
        t += 2.4
        for k in (1, 2):
            speak(k, "SPEAKING")
            t += .45
        speak(3, "SPEAKING", cut=1.25)
        t += 3
        some = sorted(glob.glob(os.path.join(sounds, ("laugh_child" if who in CHILDREN else "laugh_woman" if who in SHE else "laugh_man") + "_*.ogg")))
        x, rate = sf.read(some[sorted(cast.old).index(who) % len(some)], dtype="float64", always_2d=True)
        x = .5 * V.level(at_rate(x.mean(1), rate))
        write(os.path.join(here, "laugh.wav"), x)
        does += [(t, "mood", "LAUGHING"), (t, "say", "laugh.wav"), (t + len(x) / RATE, "mood", "LISTENING")]
        t += len(x) / RATE + 1.2
        with open(os.path.join(here, who + ".tsv"), "w", encoding="utf8") as o:
            # With their text, for lips that know what is said.
            o.writelines(f"{max(0, a):.3f}\t{b}\t{c}" + (f"\t{LINES[int(c[0])]}" if c[:1].isdigit() else "") + "\n" for a, b, c in sorted(does, key=lambda d: d[0]) + [(t, "end", "")])
        # Everything that is heard, for a film.
        heard = np.zeros(int(t * RATE) + 1)
        for a, b, c in does:
            if b == "say":
                x, _ = sf.read(os.path.join(here, c))
                end = min([q for q, w, _ in does if w == "cut" and q > a] + [9e9])
                x = x[:max(0, int(min(end - a, len(x) / RATE) * RATE))]
                heard[int(a * RATE):int(a * RATE) + len(x)] += x[:len(heard) - int(a * RATE)]
        write(os.path.join(here, "sound.wav"), heard)
        print(who, round(t, 1), "s", flush=True)


def title(im, text):
    from PIL import ImageDraw
    ImageDraw.Draw(im).text((5, 3), text, fill=(255, 255, 255), stroke_width=2, stroke_fill=(0, 0, 0))
    return np.asarray(im)


def moments(ps):
    """Where to look: numbers of pictures, by what happens there."""
    g = lambda k: np.array([p[k] for p in ps])  # noqa: E731
    blink, gaze, opened, press, mood = g("blink"), np.hypot(g("gazeX"), g("gazeY")), g("open"), g("press"), [p["mood"] for p in ps]
    talks = np.array([m in ("SPEAKING", "GREETING") for m in mood])
    n = len(ps)

    def around(k, before=3, many=8):
        a = min(max(0, int(k) - before), n - many)
        return list(range(a, a + many))
    out = {}
    shut = [k for k in range(8, n - 8) if blink[k] > .8 >= blink[k - 1]]
    out["pisca"] = around(shut[0], 2) if shut else around(0)
    # A blink while the eyes look away: the lids have a picture of eyes that look ahead.
    aside = [k for k in shut if gaze[k] > .35]
    out["pisca olhando de lado"] = around(aside[0], 2) if aside else around(int(np.argmax(gaze)), 4)
    jump = np.abs(np.diff(g("gazeX")))
    jump[blink[1:] > .2] = 0
    out["muda o olhar"] = around(int(np.argmax(jump)), 3)
    q = np.where(talks[2:-2], np.minimum(opened[:-4], opened[4:]) - opened[2:-2] + press[2:-2], -9)
    out["junta os labios"] = around(int(np.argmax(q)) + 2, 4)
    out["boca mais aberta"] = around(int(np.argmax(np.where(talks, opened, -1))), 4)
    out["mais larga"] = around(int(np.argmax(np.where(talks, g("shape") * np.minimum(1, opened * 4), -1))), 4)
    out["mais redonda"] = around(int(np.argmax(np.where(talks, -g("shape") * np.minimum(1, opened * 4), -1))), 4)
    # The sound is cut in the middle of a word: the last time that somebody stops speaking.
    ends = [k for k in range(1, n) if talks[k - 1] and not talks[k]]
    out["cortada"] = around(ends[-1], 2) if ends else around(0)
    out["ri"] = around(max((k for k in range(n) if mood[k] == "LAUGHING"), key=lambda k: opened[k], default=0), 4)
    return out


def far(ps):
    out = {}
    for k, name in (("yaw", "vira"), ("pitch", "baixa e sobe"), ("roll", "inclina")):
        v = np.array([p[k] for p in ps])
        out[f"{name} {v.max():+.2f}"], out[f"{name} {v.min():+.2f}"] = int(v.argmax()), int(v.argmin())
    all_ = np.array([np.hypot(np.hypot(p["yaw"] * .62, p["pitch"] * .85), p["roll"] * .7) for p in ps])
    out["mais longe de todos"] = int(all_.argmax())
    out["mais perto do retrato"] = int(all_.argmin())
    return out


def crop(r, p, part, mixed=None):
    """A piece of the portrait at its own size: the head, the eyes or the mouth."""
    from PIL import Image
    s, tx, ty = r.info["toImage"]
    x0, y0, x1, y1 = {"head": (56, 0, 456, 480), "eyes": (rect(r, "eyes", .12)), "mouth": (rect(r, "mouth", .10))}[part]
    box = [int(x0 * s + tx), int(y0 * s + ty), int(x1 * s + tx), int(y1 * s + ty)]
    size = {"head": (360, 432), "eyes": (360, 130), "mouth": (190, 152)}[part]
    return Image.fromarray(r.draw(p, box[2] - box[0], box[3] - box[1], mixed=mixed, box=box)[0]).resize(size, Image.LANCZOS)


def rect(r, name, more):
    x, y, w, h = r.info["rects"][name]
    return x - w * more, y - h * more, x + w * (1 + more), y + h * (1 + more)


def numbers(r, ps, mixes):
    """See the head of this file."""
    import torch
    s, tx, ty = r.info["toImage"]
    iw, ih = r.info["image"]
    # The whole portrait, so that its places are easily found again.
    wide = 270
    high, k = round(wide * ih / iw), wide / iw

    def part(name):
        x0, y0, x1, y1 = rect(r, name, 0)
        return slice(max(0, int((y0 * s + ty) * k)), int((y1 * s + ty) * k)), slice(max(0, int((x0 * s + tx) * k)), int((x1 * s + tx) * k))
    pictures, bent = [], []
    for p, m in zip(ps, mixes):
        im, (at, turned, _) = r.draw(p, wide, high, mixed=m)
        pictures.append(im)
        # Stiff things: how the area of the eyes is stretched in one direction more than in the other. Only by the turns of the head: lids and brows are meant to move.
        step = float(at[0, 1, 0] - at[0, 0, 0])
        dx, dy = (turned[:, 1:] - turned[:, :-1])[:-1] / step, (turned[1:] - turned[:-1])[:, :-1] / step
        ya, xa = part("eyes")
        sv = torch.linalg.svdvals(torch.stack([dx[ya, xa], dy[ya, xa]], -1).reshape(-1, 2, 2))
        bent.append(float(torch.quantile(sv[:, 0] / sv[:, 1].clamp(min=.1), .9)) - 1)
    im = np.stack(pictures).astype(np.float32)
    out = {"bent": 100 * float(np.quantile(bent, .95)), "bent at": int(np.argmax(bent))}
    # The mouth: a picture and the middle of its neighbours.
    a, b = part("mouth")
    m = im[:, a, b].mean(3)
    d = np.abs(m[1:-1] - (m[:-2] + m[2:]) / 2).mean((1, 2))
    out["flicker"], out["flicker at"] = float(np.quantile(d, .95)), int(np.argmax(d)) + 1
    # Where a picture of the mouth ends: how unlike it is to the face below it.
    edge = {}
    for n, st in enumerate(r.info["states"]):
        if st["group"] != "mouth":
            continue
        x, y, w, h = r.info["places"][st["patch"]]
        patch = r.patches[0, :, y:y + h, x:x + w].numpy()
        alpha = patch[3]
        ring = (alpha > .15) & (alpha < .85)
        rx, ry, rw, rh = r.info["rects"]["mouth"]
        gx, gy = np.meshgrid(rx + (np.arange(w) + .5) / w * rw, ry + (np.arange(h) + .5) / h * rh)
        f = torch.from_numpy(np.stack([gx, gy], -1).astype(np.float32))
        f = f + r.field(f, [(n, st["scale"])])
        face = torch.nn.functional.grid_sample(r.face, ((f * s + torch.tensor([tx, ty])) / torch.tensor([float(iw), float(ih)]))[None] * 2 - 1, mode="bilinear", padding_mode="border", align_corners=False)[0, :3].numpy()
        own = patch[:3] / np.maximum(alpha, .05)
        edge[st["name"]] = float(np.abs(own - face).mean(0)[ring].mean() * 255) if ring.any() else 0.
    out["edge"], out["edge of"] = max(edge.values()), max(edge, key=edge.get)
    # The outline against the wall.
    al = r.face[0, 3].numpy()
    ys, xs = np.nonzero((al[:int(al.shape[0] * .55)] > .05) & (al[:int(al.shape[0] * .55)] < .95))
    line = im[:, np.minimum((ys * high / al.shape[0]).astype(int), high - 1), np.minimum((xs * wide / al.shape[1]).astype(int), wide - 1)].mean(2)
    out["halo"] = float(np.abs(np.diff(line, axis=0)).mean(1).max()) if len(ys) else 0.
    return out


def counted(ps, mixes):
    """See the head of this file."""
    out = dict(two=0, shine=0, bare=0, eyes=0)
    for p, (_, _, layers) in zip(ps, mixes):
        mouths = [w for _, group, w, _ in layers if group == "mouth"]
        lids = sum(w for _, group, w, _ in layers if group != "mouth")
        out["two"] += sum(w > .2 for w in mouths) > 1
        out["shine"] += sum(mouths) > 1.02
        out["bare"] += p["open"] * (1 - p["press"]) * 2.88 > .35 and sum(mouths) < .5
        out["eyes"] += .15 < lids < .85
    return out


def job(a):
    people, scene, who, sheets, also = a
    import torch
    torch.set_num_threads(1)
    import film as F
    from PIL import Image
    r = F.Rig(os.path.join(people, who))
    ps = F.poses(os.path.join(scene, who, who + ".poses"))
    mine = r
    where = moments(ps)
    n = len(ps)
    os.makedirs(sheets, exist_ok=True)

    def save(name, rows):
        wide = max(q.shape[1] for q in rows)
        Image.fromarray(np.vstack([np.pad(q, ((0, 0), (0, wide - q.shape[1]), (0, 0))) for q in rows])).save(os.path.join(sheets, f"{who}-{name}.jpg"), quality=88)
    versions = [("", mine)] if also is None else [("antes ", F.Rig(os.path.join(also, who), before=True)), ("depois ", mine)]
    # Every face remembers its last mouth: all poses in their order, once.
    mixes = {v: [v.mix(p) for p in ps] for _, v in versions}
    even = np.linspace(8, n - 2, 24).astype(int)
    if also is None:
        cells = [title(Image.fromarray(r.draw(ps[k], 190, 232, mixed=mixes[r][k])[0]), f"{k / FPS:.1f} s {ps[k]['mood'].lower()}") for k in even]
        save("1-cena", [np.hstack(cells[q:q + 8]) for q in range(0, 24, 8)])
    save("2-olhos", [np.hstack([title(crop(v, ps[k], "eyes", mixes[v][k]), f"{tag}{name} {k}" if i == 0 else str(k)) for i, k in enumerate(where[name][q:q + 4])]) for name in ("pisca", "pisca olhando de lado", "muda o olhar") for q in (0, 4) for tag, v in versions])
    save("3-boca", [np.hstack([title(crop(v, ps[k], "mouth", mixes[v][k]), f"{tag}{name} {k}" if i == 0 else str(k)) for i, k in enumerate(where[name])]) for name in ("junta os labios", "boca mais aberta", "mais larga", "mais redonda", "cortada", "ri") for tag, v in versions])
    ends = far(ps)
    heads = [np.hstack([title(crop(v, ps[k], "head", mixes[v][k]), f"{tag}{name} q{k}") for name, k in list(ends.items())[q:q + 4]]) for q in (0, 4) for tag, v in versions]
    save("4-cabeca", heads)
    def tell(v):
        return {k: (round(q, 2) if isinstance(q, float) else q) for k, q in {**numbers(v, ps, mixes[v]), **counted(ps, mixes[v])}.items()}
    row = {"who": who, "pictures": n, **tell(mine), **({"before": tell(versions[0][1])} if also else {}), "moments": {k: v[0] for k, v in where.items()}}
    json.dump(row, open(os.path.join(sheets, who + ".json"), "w"), indent=0)
    # The whole scene with its sound, for people.
    if os.environ.get("FILM") and also is None:
        pipe = subprocess.Popen(["ffmpeg", "-v", "error", "-y", "-f", "rawvideo", "-pix_fmt", "rgb24", "-s", f"{W}x{H}", "-r", str(FPS), "-i", "-", "-i", os.path.join(scene, who, "sound.wav"), "-c:v", "libx264", "-preset", "veryfast", "-crf", "24", "-pix_fmt", "yuv420p",
                                 "-c:a", "aac", "-b:a", "96k", "-movflags", "+faststart", "-shortest", os.path.join(sheets, who + ".mp4")], stdin=subprocess.PIPE)
        for p, m in zip(ps, mixes[r]):
            pipe.stdin.write(r.draw(p, W, H, mixed=m)[0].tobytes())
        pipe.stdin.close()
        assert pipe.wait() == 0
    print(who, {k: v for k, v in row.items() if k != "moments"}, flush=True)


def look(people, scene, sheets, some, also=None):
    who = some or sorted(w for w in os.listdir(scene) if os.path.exists(os.path.join(scene, w, w + ".poses")))
    with mp.Pool(min(len(who), int(os.environ.get("AT_ONCE", os.cpu_count() or 2)))) as pool:
        pool.map(job, [(people, scene, w, sheets, also) for w in who], chunksize=1)
    table(sheets)


def table(sheets):
    rows = [json.load(open(f)) for f in sorted(glob.glob(os.path.join(sheets, "*.json")))]
    print(f"{'':9s}{'edge':>7s} {'of':12s}{'flicker':>8s} {'picture':>8s}{'bent %':>8s} {'picture':>8s}{'halo':>7s}{'two':>6s}{'shine':>6s}{'bare':>6s}{'eyes':>6s}{'of':>7s}")
    whole = {}
    for row in rows:
        for tag, q in (("antes", row.get("before")), ("depois" if "before" in row else "", row)):
            if q:
                print(f"{row['who']:9s}{q['edge']:7.1f} {q['edge of']:12s}{q['flicker']:8.2f} {q['flicker at']:8d}{q['bent']:8.1f} {q['bent at']:8d}{q['halo']:7.1f}{q['two']:6d}{q['shine']:6d}{q['bare']:6d}{q['eyes']:6d}{row['pictures']:7d}  {tag}")
                a = whole.setdefault(tag, dict(two=0, shine=0, bare=0, eyes=0, pictures=0))
                for k in a:
                    a[k] += row["pictures"] if k == "pictures" else q[k]
    for tag, a in whole.items():
        print(f"{'todos':69s}{a['two']:6d}{a['shine']:6d}{a['bare']:6d}{a['eyes']:6d}{a['pictures']:7d}  {tag}")


if __name__ == "__main__":
    a = sys.argv[1:]
    {"say": lambda: say(*a[1:6]), "look": lambda: look(a[1], a[2], a[3], a[4:]), "both": lambda: look(a[2], a[3], a[4], a[5:], also=a[1]), "table": lambda: table(a[1])}[a[0]]()
