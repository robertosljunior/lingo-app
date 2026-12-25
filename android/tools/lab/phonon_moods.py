"""Moods for the voices that people liked best (P3-08). For a machine with a graphics card.

usage: python phonon_moods.py pairs <texts.txt> <out folder> <utterances>       the small voice speaks with many voices: its sound and the numbers it was made of
       python phonon_moods.py encoder <pairs folder> <encoder.pt> <minutes>     learns to hear those numbers in a sound
       python phonon_moods.py refs <people> <refs folder>                       ten seconds of each person, as they sound in the app
       python phonon_moods.py act <people> <refs folder> <out folder> <tries>   a large voice acts as each person (see acted.py)
       python phonon_moods.py tune <people> <acted folder> <encoder.pt> <out folder>   looks for the beginning from which the small voice speaks like that
       python phonon_moods.py say <people> <tuned folder> <out folder>          lines that nobody has used, in every mood

Phonon (Gradium, Apache 2.0) speaks in the way of ten seconds that it is given as 125 x 512 numbers. The part that makes such numbers from a recording is
not published, so nobody can be copied with it, and nobody is here either: the voices are the invented ones that come with it. What is sought is only
another mood of the same voice. The weights stay as they are. The numbers are moved, a little, until the small voice says the acted sentences the way they
were acted, by its own training loss; they are kept close to where they began, so that the person stays the person.

The acted sentences come from Chatterbox (MIT) in the voice of that very person, see acted.py. For the loss they have to be written in the numbers of the
codec, whose encoder is not published either: a small one is learnt here from what the voice itself says, sound and numbers side by side.
"""
from __future__ import annotations

import glob
import json
import os
import random
import sys
import time

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
MODEL, REVISION = "gradium/phonon-31m-en", None
RATE, FRAME = 24000, 1920
MOODS = ("welcome", "pleased", "joy", "surprised", "doubt", "support", "objects", "firm")


def load():
    import torch
    from transformers import AutoProcessor, GradiumPhononTTSForConditionalGeneration
    dev = "cuda" if torch.cuda.is_available() else "cpu"
    proc = AutoProcessor.from_pretrained(MODEL, revision=REVISION, device_map=dev)
    net = GradiumPhononTTSForConditionalGeneration.from_pretrained(MODEL, revision=REVISION, dtype=torch.float32, device_map=dev).eval()
    for p in net.parameters():
        p.requires_grad_(False)
    return proc, net, dev


def voices(names=None):
    """Every voice for English, or those that are named, as numbers."""
    from huggingface_hub import hf_hub_download, list_repo_files
    from safetensors.torch import load_file
    files = [f for f in list_repo_files("gradium/phonon-voices") if f.startswith("voices/")]
    out = {}
    for f in files:
        n = os.path.basename(f).split(".")[0]
        if names is None or n in names:
            out[n] = load_file(hf_hub_download("gradium/phonon-voices", f))["speaker_wavs"][0].T.float()
    return out


def asked(proc, texts, prompts, dev):
    talk = [[{"role": "user", "content": [{"type": "audio"}, {"type": "text", "text": t}]}] for t in texts]
    return proc.apply_chat_template(talk, tokenize=True, return_dict=True, add_generation_prompt=True, padding=True, processor_kwargs={"audio_prompt_latents": list(prompts)}).to(dev)


def spoken(proc, net, texts, prompts, dev, seed=0):
    """Sound and numbers of each text."""
    import torch
    torch.manual_seed(seed)
    with torch.no_grad():
        o = net.generate(**asked(proc, texts, prompts, dev))
        lat, mask = o.audio_latents, o.audio_latents_mask
        audio = proc.decode(lat, mask)
    n = mask.sum(1).long().tolist() if mask is not None else [lat.shape[1]] * len(texts)
    return [(np.asarray(a.detach().float().cpu() if torch.is_tensor(a) else a, np.float32).reshape(-1), lat[i, :n[i]].float().cpu()) for i, a in enumerate(audio)]


def pairs(texts, out, count, first="0"):
    import torch
    os.makedirs(out, exist_ok=True)
    proc, net, dev = load()
    vs = list(voices().values())
    lines = [l.strip() for l in open(texts, encoding="utf8") if 4 <= len(l.split()) <= 26]
    r = random.Random(1 + int(first))
    done, t = int(first), time.time()
    while done < int(count):
        some = [r.choice(lines) for _ in range(32)]
        if done % 480 == 0:
            torch.cuda.empty_cache()
        got = spoken(proc, net, some, [r.choice(vs) for _ in some], dev, seed=done)
        torch.save([(torch.from_numpy((np.clip(x, -1, 1) * 32767).astype(np.int16)), z.half()) for x, z in got if len(z) > 8], os.path.join(out, f"{done:06d}.pt"))
        done += len(got)
        if done % 480 == 0:
            print(done, "spoken", round(sum(len(x) for x, _ in got) / RATE, 1), "s in the last ones,", round(time.time() - t), "s so far", flush=True)


def encoder():
    import torch
    from torch import nn

    class Block(nn.Module):
        def __init__(self, c):
            super().__init__()
            self.a, self.b = nn.Conv1d(c, c // 2, 3, padding=1), nn.Conv1d(c // 2, c, 1)

        def forward(self, x):
            return x + self.b(nn.functional.elu(self.a(nn.functional.elu(x))))

    class Ear(nn.Module):
        """A sound at 24 kHz becomes 32 numbers for each 80 ms: the way back through the codec."""

        def __init__(self):
            super().__init__()
            layers, c = [nn.Conv1d(1, 64, 7, padding=3)], 64
            for s, n in ((4, 128), (5, 256), (6, 512)):
                layers += [Block(c), nn.ELU(), nn.Conv1d(c, n, 2 * s, stride=s, padding=(s + 1) // 2)]
                c = n
            self.front = nn.Sequential(*layers, Block(c), nn.ELU())
            self.down = nn.Conv1d(c, c, 32, stride=16, padding=8)
            self.body = nn.TransformerEncoder(nn.TransformerEncoderLayer(c, 8, 1536, dropout=0, batch_first=True, norm_first=True, activation="gelu"), 4)
            self.out = nn.Linear(c, 32)

        def forward(self, x):
            n = x.shape[-1] // FRAME
            h = self.down(self.front(x[:, None, :n * FRAME]))
            h = nn.functional.interpolate(h, n) if h.shape[-1] != n else h
            h = h.transpose(1, 2)
            p = torch.arange(n, device=x.device, dtype=torch.float32)[:, None] / 10000 ** (torch.arange(0, 512, 2, device=x.device) / 512)
            return self.out(self.body(h + torch.cat([p.sin(), p.cos()], 1) * .1))
    return Ear()


def learn(folder, dst, minutes):
    import torch
    proc, net, dev = load()
    mean, std = net.latent_mean.to(dev), net.latent_std.to(dev)
    data = [p for f in sorted(glob.glob(os.path.join(folder, "*.pt"))) for p in torch.load(f)]
    data = [p for p in data if len(p[1]) >= 26]
    held, data = data[:200], data[200:]
    print(len(data), "to learn from,", round(sum(len(x) for x, _ in data) / RATE / 3600, 2), "hours", flush=True)
    ear = encoder().to(dev)
    o = torch.optim.AdamW(ear.parameters(), 4e-4, betas=(.8, .99), weight_decay=1e-3)
    end, t, k = float(minutes) * 60, time.time(), 0
    r = random.Random(2)

    def some(rows, n, frames=26):
        xs, zs = [], []
        for x, z in (r.sample(rows, n) if n else rows):
            f = min(len(z), len(x) // FRAME)
            a = r.randrange(f - frames + 1)
            y = x[a * FRAME:(a + frames) * FRAME].float() / 32767
            xs.append(y), zs.append(z[a:a + frames].float())
        return torch.stack(xs).to(dev), (torch.stack(zs).to(dev) - mean) / std
    while time.time() - t < end:
        x, z = some(data, 32)
        # Another recording is louder, softer or a little noisy, and still the same speech.
        x = x * (10 ** (torch.rand(len(x), 1, device=dev) * .6 - .4)) if k % 2 else x
        if k % 3 == 0:
            x = x + torch.randn_like(x) * 10 ** (torch.rand(len(x), 1, device=dev) * -1.5 - 2.5)
        for g in o.param_groups:
            g["lr"] = 4e-4 * min(1, k / 400) * max(.03, .5 * (1 + np.cos(np.pi * min(1, (time.time() - t) / end))))
        with torch.autocast("cuda", torch.float16, enabled=dev == "cuda"):
            h = ear(x)
        loss = (h.float() - z).square().mean()
        o.zero_grad()
        loss.backward()
        torch.nn.utils.clip_grad_norm_(ear.parameters(), 1)
        o.step()
        k += 1
        if k % 500 == 0:
            with torch.no_grad():
                x, z = some(held, 64)
                print(k, "steps, loss", round(float(loss), 4), "held out", round(float((ear(x) - z).square().mean()), 4), round((time.time() - t) / 60, 1), "min", flush=True)
                torch.save(ear.state_dict(), dst)
    torch.save(ear.state_dict(), dst)


def cast(people):
    from voice_listen import timbres
    t = timbres()
    return {w: t[w] for w in (t if people == "all" else people.split(","))}


def sentences(text):
    import re
    return [p for p in re.split(r"(?<=[.!?])\s+", text) if p]


def refs(people, out):
    """A child is the voice of a grown-up said slower and played faster: the recording is what the ear hears."""
    import soundfile as sf

    import acted
    os.makedirs(out, exist_ok=True)
    proc, net, dev = load()
    who_has = cast(people)
    vs = voices({t["voice"] for t in who_has.values()})
    for who, t in who_has.items():
        x = np.concatenate([np.append(y, np.zeros(RATE // 4, np.float32)) for y, _ in spoken(proc, net, sentences(acted.MOODS["plain"][0]), [vs[t["voice"]]] * 3, dev, seed=3)])
        x = pitched(x, t["pitch"])
        sf.write(os.path.join(out, who + ".wav"), x / np.abs(x).max() * .7, RATE, subtype="PCM_16")
        print(who, t["voice"], round(len(x) / RATE, 1), "s", flush=True)


def pitched(x, by):
    """Played faster by so much: tone and resonance go up together."""
    from scipy.signal import resample_poly
    return x if by == 1 else resample_poly(x, 100, round(100 * by)).astype(np.float32)


def act(people, refs, out, tries):
    """The same as acted.make, for the voices of today: a few recordings of each mood and of the plain way."""
    import torch

    import acted
    os.makedirs(out, exist_ok=True)
    m = acted.turbo()
    path = os.path.join(out, "clips.json")
    clips = json.load(open(path)) if os.path.exists(path) else []
    have = {c["file"] for c in clips}
    for who in cast(people):
        for mood in ("plain",) + MOODS:
            texts = acted.MOODS[mood] + acted.MORE.get(mood, [])
            for k in range(int(tries)):
                name = f"{who}-{mood}-{k:02d}.flac"
                if name in have:
                    continue
                text = texts[k % len(texts)]
                torch.manual_seed(1000 + k)
                x = m.generate(text, audio_prompt_path=os.path.join(refs, who + ".wav"), temperature=(.8, .7, .9)[k // len(texts) % 3])
                acted.save(out, name, x.squeeze().float().cpu().numpy(), m.sr)
                clips.append({"who": who, "mood": mood, "arm": "acted", "text": text.split("] ")[-1], "file": name})
        json.dump(clips, open(path, "w"), indent=0)
        print(who, "acted", flush=True)


def tune(people, folder, ear_path, out, steps="400", hold="0.02"):
    import soundfile as sf
    import torch
    from scipy.signal import resample_poly
    os.makedirs(out, exist_ok=True)
    proc, net, dev = load()
    ear = encoder().to(dev).eval()
    ear.load_state_dict(torch.load(ear_path, map_location=dev))
    mean, std = net.latent_mean.to(dev), net.latent_std.to(dev)
    who_has = cast(people)
    neutral = voices({t["voice"] for t in who_has.values()})
    rows = json.load(open(os.path.join(folder, "judged.json" if os.path.exists(os.path.join(folder, "judged.json")) else "clips.json")))
    latent = net.config.audio_latent_token_id

    def numbers(path, pitch):
        x, rate = sf.read(path, dtype="float32")
        x = resample_poly(x, RATE, rate).astype(np.float32) if rate != RATE else x
        x = pitched(x, 1 / pitch)
        x = x / max(1e-3, np.abs(x).max()) * .7
        with torch.no_grad():
            return ear(torch.from_numpy(x[:len(x) // FRAME * FRAME])[None].to(dev))[0] * std + mean

    def batch(clips, prompt):
        inputs = [asked(proc, [c["text"]], [prompt], dev) for c in clips]
        ids = [torch.cat([i["input_ids"][0], torch.full((len(c["z"]),), latent, device=dev, dtype=torch.long)]) for i, c in zip(inputs, clips)]
        n, f = max(map(len, ids)), max(len(c["z"]) for c in clips)
        pad = net.config.pad_token_id if getattr(net.config, "pad_token_id", None) is not None else 0
        a = torch.full((len(ids), n), pad, device=dev, dtype=torch.long)
        m, z, zm = torch.zeros_like(a), torch.zeros(len(ids), f, 32, device=dev), torch.zeros(len(ids), f, device=dev, dtype=torch.long)
        for k, (i, c) in enumerate(zip(ids, clips)):
            a[k, :len(i)], m[k, :len(i)], z[k, :len(c["z"])], zm[k, :len(c["z"])] = i, 1, c["z"], 1
        return {"input_ids": a, "attention_mask": m, "labels": z, "labels_mask": zm}
    report = []
    for who, t in who_has.items():
        v0 = neutral[t["voice"]].to(dev)
        for mood in ("plain",) + MOODS:
            clips = [c for c in rows if c["who"] == who and c["mood"] == mood and c.get("wrong", 0) <= 1 and c.get("same", 1) > .5]
            clips = [{**c, "z": numbers(os.path.join(folder, c["file"]), t["pitch"])} for c in clips]
            if len(clips) < 3:
                print(who, mood, "too few recordings that hold:", len(clips), flush=True)
                continue
            held, clips = clips[-2:], clips[:-2]
            b, bh = batch(clips, v0), batch(held, v0)
            v = v0.clone().requires_grad_(True)
            size = float(v0.std())
            o = torch.optim.Adam([v], lr=size * .03)
            best = (1e9, v0.clone(), 0)

            def loss(q, vv):
                p = vv[None].expand(len(q["input_ids"]), -1, -1)
                return net(**q, audio_prompt_latents=p).loss
            with torch.no_grad():
                torch.manual_seed(0)
                first = np.mean([float(loss(bh, v0)) for _ in range(8)])
            for k in range(int(steps)):
                l = loss(b, v) + float(hold) * ((v - v0) / size).square().mean()
                o.zero_grad()
                l.backward()
                o.step()
                if k % 20 == 19:
                    with torch.no_grad():
                        torch.manual_seed(0)
                        h = np.mean([float(loss(bh, v)) for _ in range(8)])
                    if h < best[0]:
                        best = (h, v.detach().clone(), k + 1)
            moved = float(((best[1] - v0) / size).square().mean() ** .5)
            torch.save(best[1].cpu(), os.path.join(out, f"{who}-{mood}.pt"))
            report.append({"who": who, "mood": mood, "clips": len(clips), "before": round(float(first), 4), "after": round(best[0], 4), "step": best[2], "moved": round(moved, 3)})
            print(report[-1], flush=True)
            json.dump(report, open(os.path.join(out, "report.json"), "w"), indent=0)


def say(people, tuned, out, seeds="2"):
    import torch

    import acted
    os.makedirs(out, exist_ok=True)
    proc, net, dev = load()
    who_has = cast(people)
    neutral = voices({t["voice"] for t in who_has.values()})
    clips = []
    for who, t in who_has.items():
        froms = [("plain", "recording", neutral[t["voice"]])] + [(m, "tuned", torch.load(p)) for m in ("plain",) + MOODS for p in [os.path.join(tuned, f"{who}-{m}.pt")] if os.path.exists(p)]
        for mood, arm, v in froms:
            for s in range(int(seeds)):
                for i, (x, _) in enumerate(spoken(proc, net, acted.LINES, [v] * len(acted.LINES), dev, seed=s)):
                    name = f"{who}-{mood}-{arm}--{i:02d}-{s}.flac"
                    acted.save(out, name, pitched(x, t["pitch"]), RATE)
                    clips.append({"who": who, "mood": mood, "arm": arm if arm == "recording" else "tuned " + mood, "text": acted.LINES[i], "file": name})
        print(who, "spoke", flush=True)
    json.dump(clips, open(os.path.join(out, "clips.json"), "w"), indent=0)


if __name__ == "__main__":
    {"pairs": pairs, "encoder": learn, "refs": refs, "act": act, "tune": tune, "say": say}[sys.argv[1]](*sys.argv[2:])
