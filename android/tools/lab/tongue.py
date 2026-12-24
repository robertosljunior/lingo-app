"""Is this Portuguese? A child who is stuck says "não sei", and the recogniser writes some English nobody said.

usage: python tongue.py hear <models.json of the app> <out.npz> <what> <folder, tar or parquet files ...>
       python tongue.py decide <out folder> <folder with fit-*.npz, check-*.npz and judge-*.npz>
       python tongue.py brazilians <folder>   downloads the 24 who were in no other exam

The first half of the recogniser turns every 80 ms of sound into 1024 numbers before any word is written. Their average
over the moments with a voice, and how much each one moves there, know the language, although nobody taught it: a very small
network on top of them is enough, and costs the phone nothing. Another witness is how sure the recogniser was of its words.
What decides are pieces of one to four seconds, the length of an answer on a call:
  Portuguese   FLEURS pt_br (Google, CC BY 4.0), readers from Brazil: the train part sets the numbers, the others judge
  English      FLEURS en_us, LibriSpeech, learners (speechocean762), and meetings of people of many countries (AMI, CC BY 4.0):
               fit and check with other people
  the hard one English spoken by Brazilians (Speech Accent Archive, CC BY-NC-SA 4.0): only ever judged, never fitted
Taking somebody's accent for Portuguese would hurt more than missing a sentence, so the limit is set by the English side: of
a thousand English pieces by people the numbers were not made from, five may be taken for Portuguese. The bar for the app are
other people altogether: at most ten in a thousand, and nine of ten Portuguese pieces found.

Five exams showed that shorter answers hold too little: of those under two seconds a quarter was missed, of the longer ones a
tenth or less. So the app has no opinion below LEAST seconds of speech, and the limit is made without them. As the check
people had been looked at five times by then, the verdict belongs to others who were in no exam before, with the same bar:
FLEURS pt_br dev, LibriSpeech dev-other, 22 more Brazilians, and conversations in English between people of many countries
(EdAcc, Edinburgh, CC BY-SA 4.0, only judged).

The sixth exam (24 December 2026): 95% of the Portuguese found, no Brazilian and no reader taken for it, but 1.4% of the pieces
from conversations. Nobody who only ever heard people reading knows how talk sounds, so the meetings joined those who teach,
and other conversations of EdAcc judge.
"""
from __future__ import annotations

import collections
import glob
import io
import json
import os
import random
import re
import sys
import tarfile
import time

import numpy as np

sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))

SR, MOMENT = 16000, 1280
LEAST = 2.0  # seconds from the first moment with a voice to the last
# Speech Accent Archive, from Brazil, and not among the 33 of brazilians.py.
OTHERS = "39 43 44 45 47 48 49 50 51 52 53 54 55 56 58 59 60 61 62 63 66 67 68 69"


def recordings(what, paths):
    """(name, person, sound) of every recording, from folders or straight out of tar files."""
    import soundfile as sf
    from scipy.signal import resample_poly

    def ready(x, rate):
        x = x if x.ndim == 1 else x.mean(1)
        return x.astype(np.float32) if rate == SR else resample_poly(x.astype(np.float64), SR // 25, rate // 25).astype(np.float32)
    for p in paths:
        if os.path.isdir(p):
            files = sorted(f for f in glob.glob(os.path.join(p, "**", "*"), recursive=True) if f.lower().endswith((".wav", ".flac", ".mp3")))
            for f in files:
                try:
                    x, rate = sf.read(f, dtype="float32")
                except Exception as e:  # noqa: BLE001  one broken file is not worth a failed run
                    print("unreadable", os.path.basename(f), e, flush=True)
                    continue
                stem = os.path.splitext(os.path.basename(f))[0]
                # speechocean762 writes the speaker in the first five of nine figures.
                yield os.path.basename(f), stem[:5] if stem.isdigit() and len(stem) == 9 else stem.split("-")[0], ready(x, rate)
            continue
        if p.endswith(".parquet"):
            import pyarrow.parquet as pq
            table = pq.ParquetFile(p)
            who = "speaker" if "speaker" in table.schema_arrow.names else "speaker_id"
            for batch in table.iter_batches(64, columns=[who, "text", "audio"]):
                for r in batch.to_pylist():
                    # A word of another language in the middle of the English is marked, and nobody asks about it here.
                    if "foreign" in r["text"].lower() or len(re.sub("<[^>]*>", " ", r["text"]).split()) < 4:
                        continue
                    x, rate = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float32")
                    yield r[who], r[who], ready(x, rate)
            continue
        with tarfile.open(p) as t:
            for m in t:
                if m.isfile() and m.name.lower().endswith((".wav", ".flac")):
                    x, rate = sf.read(io.BytesIO(t.extractfile(m).read()), dtype="float32")
                    yield os.path.basename(m.name), os.path.basename(m.name).split("-")[0], ready(x, rate)


def numbers(heard, pcm):
    """Average and spread of each of the 1024 numbers over the moments with a voice, and seconds from the first to the last. As in Tongue.kt."""
    n = heard.shape[1]
    loud = np.array([np.sqrt(np.mean(pcm[i * MOMENT:(i + 1) * MOMENT] ** 2) + 1e-12) if i * MOMENT < len(pcm) else 0 for i in range(n)])
    voice = np.flatnonzero(loud > .1 * loud.max())
    h = heard[:, voice]
    return np.r_[h.mean(1), h.std(1)], (voice[-1] - voice[0] + 1) * MOMENT / SR


def brazilians(folder):
    import urllib.request

    def get(url):
        for k in range(5):
            try:
                with urllib.request.urlopen(urllib.request.Request(url, headers={"User-Agent": "python-urllib"}), timeout=120) as r:
                    return r.read()
            except OSError as e:
                print("again", e, flush=True)
                time.sleep(5 * 2 ** k)
        raise SystemExit("the archive does not answer")
    os.makedirs(folder, exist_ok=True)
    there = json.loads(get("https://api.osf.io/v2/nodes/yh23d/files/osfstorage/698a8f0a9a43a780c6c72b76/?page%5Bsize%5D=100&filter%5Bname%5D=portuguese"))["data"]
    want = {f"portuguese{k}.mp3" for k in OTHERS.split()}
    for f in there:
        if f["attributes"]["name"] in want:
            open(os.path.join(folder, f["attributes"]["name"]), "wb").write(get(f["links"]["download"]))
    print(len(os.listdir(folder)), "of", len(want), "Brazilians")


def hear(catalog, out, what, *paths):
    import eval_ears as E
    import habits as H
    import onnxruntime as ort
    from everyday import fetch
    from sure import hear as words_of
    fetch(next(p["files"] for p in json.load(open(catalog, encoding="utf8"))["packs"] if p["id"] == "ears"), lambda p: True)
    real = ort.InferenceSession
    ort.InferenceSession = lambda p, *a, **k: real(p.replace("encoder.slim", "encoder.int8"), *a, **k)
    ears = E.Ears("ears", E.front("nemo"))
    rng, nrng = random.Random(what), np.random.default_rng(len(what))
    items = list(recordings(what, paths))
    rng.shuffle(items)
    rows, who, long, sure = [], [], [], []
    # Short answers are the hard ones: the half that teaches has more of them. The exam stays as it was.
    teaching = what.startswith("fit")
    most = int(os.environ.get("MOST", 4800 if teaching else 2400))
    for name, person, x in items:
        if len(rows) >= most:
            break
        loud = np.flatnonzero(np.abs(x) > .02 * max(1e-4, np.abs(x).max()))
        x = x[loud[0]:loud[-1] + 1] if len(loud) else x
        at, taken = 0, 0
        while at + SR < len(x) and taken < (6 if teaching else 4):
            n = int((rng.uniform(1.0, 2.2) if teaching and rng.random() < .55 else rng.uniform(1.0, 4.0)) * SR)
            piece = x[at:at + n]
            at += n + SR // 2
            if len(piece) < SR or np.sqrt((piece ** 2).mean()) < 1e-3:
                continue
            piece = piece / max(1e-4, np.abs(piece).max()) * rng.uniform(.1, .7)
            if rng.random() < .5:
                piece = H.room(piece.astype(np.float64), nrng).astype(np.float32)
            piece = np.concatenate([np.zeros(SR // 5, np.float32), piece.astype(np.float32), np.zeros(SR // 5, np.float32)]) + nrng.standard_normal(len(piece) + 2 * (SR // 5)).astype(np.float32) * 2e-4
            seen = []
            said = words_of(ears, piece, seen)
            row, spoken = numbers(seen[0], piece)
            rows.append(row)
            sure.append(np.mean([p for _, p in said]) if said else 0.0)
            who.append(person)
            long.append(spoken)
            taken += 1
        if len(rows) % 200 < 2:
            print(what, len(rows), flush=True)
    os.makedirs(os.path.dirname(os.path.abspath(out)), exist_ok=True)
    np.savez(out, x=np.c_[np.asarray(rows, np.float32), np.asarray(sure, np.float32)], who=np.asarray(who), long=np.asarray(long, np.float32))
    print(out, len(rows), "pieces of", len(set(who)), "recordings or people", flush=True)


def decide(out, folder):
    who = {}

    def of(part):
        got = {}
        for f in sorted(glob.glob(os.path.join(folder, "**", f"{part}-*.npz"), recursive=True)):
            z = np.load(f, allow_pickle=False)
            name = os.path.basename(f)[len(part) + 1:-4]
            got[name] = z["x"], z["long"]
            if part == "fit":
                who[name] = [str(p) for p in z["who"]]
        return got
    fit, check, judge = of("fit"), of("check"), of("judge")
    X = np.concatenate([x for x, _ in fit.values()]).astype(np.float64)
    y = np.concatenate([np.full(len(x), k.startswith("portuguese")) for k, (x, _) in fit.items()]).astype(float)
    w = np.concatenate([np.full(len(x), (.5 if k.startswith("portuguese") else .5 / (len(fit) - 1)) / len(x)) for k, (x, _) in fit.items()])
    mu, sd = np.average(X, 0, w), np.sqrt(np.average((X - np.average(X, 0, w)) ** 2, 0, w)) + 1e-6
    import torch
    torch.set_num_threads(os.cpu_count() or 2)
    Z, Y, W = torch.tensor(((X - mu) / sd).astype(np.float32)), torch.tensor(y.astype(np.float32)), torch.tensor((w / w.mean()).astype(np.float32))

    class Cut(torch.nn.Module):
        def __init__(self):
            super().__init__()
            self.mu, self.sd = torch.nn.Buffer(torch.tensor(mu.astype(np.float32))), torch.nn.Buffer(torch.tensor(sd.astype(np.float32)))
            self.a, self.b = torch.nn.Linear(Z.shape[1], 48), torch.nn.Linear(48, 1)
            self.d, self.e = torch.nn.Dropout(.5), torch.nn.Dropout(.3)

        def rest(self, z):
            return self.b(self.e(torch.relu(self.a(self.d(z)))))[:, 0]

        def forward(self, numbers):
            return self.rest((numbers - self.mu) / self.sd)

    class Three(torch.nn.Module):
        """Three small ones make fewer mistakes than one large one: each is wrong about other people."""

        def __init__(self, all):
            super().__init__()
            self.all = torch.nn.ModuleList(all)

        def forward(self, numbers):
            return sum(m(numbers) for m in self.all) / len(self.all)

    def learn(rows):
        return Three([one(rows, seed) for seed in range(3)]).eval()

    def one(rows, seed):
        torch.manual_seed(seed)
        m = Cut()
        o = torch.optim.AdamW(m.parameters(), 1e-3, weight_decay=.1)
        idx = np.flatnonzero(rows)
        for e in range(30):
            m.train()
            for b in np.array_split(np.random.default_rng(e + 100 * seed).permutation(idx), len(idx) // 128):
                loss = (torch.nn.functional.binary_cross_entropy_with_logits(m.rest(Z[b] + .1 * torch.randn(len(b), Z.shape[1])), Y[b], reduction="none") * W[b]).mean()
                o.zero_grad()
                loss.backward()
                o.step()
        return m.eval()

    def score(m, x):
        with torch.no_grad():
            return m(torch.tensor(x.astype(np.float32))).numpy()
    # The limit is chosen on people that the network was not made from: on its own examples everything looks better than it is.
    fold = np.concatenate([[sum(map(ord, p)) % 4 for p in who[k]] for k in fit])
    apart = np.zeros(len(y))
    for f in range(4):
        apart[fold == f] = score(learn(fold != f), X[fold == f])
    part = np.concatenate([[k] * len(x) for k, (x, _) in fit.items()])
    enough = np.concatenate([long >= LEAST for _, long in fit.values()])
    limit = max(float(np.quantile(apart[(part == k) & enough], .995)) for k in fit if not k.startswith("portuguese"))
    print("limit", round(limit, 2), "| people the network was not made from: Portuguese found", f"{(apart[(y > 0) & enough] > limit).mean():.1%}", f"in {LEAST} s and more")
    m = learn(np.ones(len(y), bool))
    report = {}
    for title, part in (("fit", fit), ("check", check), ("judge", judge)):
        for k, (x, long) in part.items():
            z = score(m, x) > limit
            asked = long >= LEAST
            spans = [("under 2 s", ~asked), ("2 to 3 s", asked & (long < 3)), ("3 s and more", long >= 3)]
            print(f"  {title:5s} {k:12s} {asked.sum():5d} pieces of {LEAST} s and more, taken for Portuguese {z[asked].mean():6.2%} | " + ", ".join(f"{n} {z[q].mean():.1%}" for n, q in spans if q.sum()))
            report[f"{title} {k}"] = round(float(z[asked].mean()), 4)
    found = [v for k, v in report.items() if k.startswith(("check portuguese", "judge portuguese"))]
    false = {k: v for k, v in report.items() if not k.startswith("fit") and "portuguese" not in k}
    good = len(judge) == 4 and min(found) >= .9 and max(false.values()) <= .01
    print("GOOD ENOUGH for the app" if good else "NOT good enough for the app")
    os.makedirs(out, exist_ok=True)
    example = torch.tensor(X[:1].astype(np.float32))
    torch.onnx.export(m, (example,), os.path.join(out, "tongue.onnx"), input_names=["numbers"], output_names=["portuguese"], opset_version=17, dynamo=False)
    json.dump({"version": 3, "limit": round(limit, 4), "least": LEAST, "report": report}, open(os.path.join(out, "tongue.json"), "w"))


if __name__ == "__main__":
    v = sys.argv
    hear(*v[2:]) if v[1] == "hear" else brazilians(v[2]) if v[1] == "brazilians" else decide(*v[2:4])
