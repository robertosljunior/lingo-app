"""When do people who listen say "mm-hmm"? Rules, a line through the numbers and a small network, on the same pauses (P3-14, P3-15).

The speech is that of the AMI meetings: adults who agreed to it, CC BY 4.0 (Carletta 2007, https://groups.inf.ed.ac.uk/ami/corpus/).
Nothing of this app, of its learners or of any child is in here, and it only ever teaches a moment: never what is said, nor how
somebody feels.

  python moments.py check   <ami_public_manual_1.6.2.zip>                       where it comes from, what is allowed, who is in which part
  python moments.py sound   <ami_public_manual_1.6.2.zip> <out folder>           how everybody sounded, 10 ms at a time (edinburghcstr/ami, ihm)
  python moments.py pauses  <ami_public_manual_1.6.2.zip> <out folder>           every pause of whoever has the floor, and what the others did
  python moments.py learn   <out folder> [seeds]                                 rules, line and network; thresholds are chosen on "dev"
  python moments.py learn_text <out folder> [seeds]                              the same with the line in hand, as the app has it
  python moments.py exam    <out folder>                                         once, on people nobody has seen
  python moments.py export  <out folder> <model.onnx> <golden.json>              for the phone, with made-up inputs and their answers
  python moments.py agree   <first.tsv> <second.tsv>                             do two people who listened mean the same?
  python moments.py try     <empty folder>                                       the whole way with invented meetings, in a minute
"""
import collections
import hashlib
import io
import json
import math
import os
import re
import sys
import xml.etree.ElementTree as ET
import zipfile

import numpy as np

ANN = "b56e5babb2496b8795deeeda7e71178d7fbc9963f94276cf2a3f4b56ebbc9f9d"
NITE = "{http://nite.sourceforge.net/}"
KINDS = ["bck", "stl", "fra", "inf", "el.inf", "sug", "off", "el.sug", "ass", "el.ass", "und", "el.und", "be.pos", "be.neg", "oth"]
# What the app knows about the line it is playing itself.
ACTS = {"inf": 0, "sug": 1, "off": 1, "ass": 2, "be.pos": 2, "be.neg": 2, "el.inf": 3, "el.sug": 3, "el.ass": 3, "el.und": 3, "und": 4, "oth": 4}
MINOR = {"bck", "stl", "fra"}
# "Mm-hmm", and "yeah" or "right" while the other goes on: the app has sounds for both. What it means is not what is learnt here.
BRIEF = {"ass", "und", "be.pos"}

DETECT = .15   # a silence is a pause after so long: this is when somebody has to decide
SAFE = .30     # the shortest sound of a listener that the app has
AFTER = .60    # an answer that comes later belongs to another moment
BEFORE = .30   # people begin a little before the other has finished
FRAMES, HOP = 20, .1   # the last two seconds, a tenth at a time
WAIT, SIGN, TAKE = 0, 1, 2
STILL = 1e9


# ---------------------------------------------------------------------------------------------------- the corpus

def corpus(path):
    """meeting -> {"people": {agent: name}, "roles": .., "words": {agent: [(start, end, text, mark, act)]}, "acts": {agent: [(start, end, kind, words)]}}"""
    z = zipfile.ZipFile(path)
    names = {d.get(NITE + "id"): d.get("name") for d in ET.fromstring(z.read("ontologies/da-types.xml")).iter("da-type")}
    out = {}
    for m in ET.fromstring(z.read("corpusResources/meetings.xml")).iter("meeting"):
        who = m.get("observation")
        if f"dialogueActs/{who}.A.dialog-act.xml" not in z.NameToInfo:
            continue
        x = {"people": {}, "roles": {}, "words": {}, "acts": {}, "scenario": m.get("type") == "scenario"}
        for s in m.iter("speaker"):
            a = s.get("nxt_agent")
            x["people"][a], x["roles"][a] = s.get("global_name"), s.get("role") or ""
            if f"words/{who}.{a}.words.xml" not in z.NameToInfo:
                continue
            place, words = {}, []
            for w in ET.fromstring(z.read(f"words/{who}.{a}.words.xml")):
                i = w.get(NITE + "id")
                if w.tag == "w" and w.get("punc") == "true":
                    if words:
                        words[-1][3] = w.text or ""
                    place[i] = len(words) - 1
                elif w.tag == "w" and w.get("starttime") and w.get("endtime"):
                    place[i] = len(words)
                    words.append([float(w.get("starttime")), float(w.get("endtime")), w.text or "", "", ""])
                else:
                    place[i] = -1
            acts = []
            for d in ET.fromstring(z.read(f"dialogueActs/{who}.{a}.dialog-act.xml")):
                kind = next((names.get(re.search(r"\((.*?)\)", c.get("href")).group(1)) for c in d if c.tag == NITE + "pointer" and c.get("role") == "da-aspect"), None)
                ids = [i for c in d if c.tag == NITE + "child" for i in span(c.get("href"))]
                mine = sorted({place[i] for i in ids if place.get(i, -1) >= 0})
                if not mine or kind is None:
                    continue
                for i in mine:
                    words[i][4] = kind
                acts.append((words[mine[0]][0], words[mine[-1]][1], kind, len(mine)))
            x["words"][a] = sorted(map(tuple, words))
            x["acts"][a] = sorted(acts)
        out[who] = x
    return out


def span(href):
    """"a.xml#id(x.words5)..id(x.words9)" are all from the fifth to the ninth."""
    ends = re.findall(r"id\((.*?)\)", href)
    if len(ends) < 2:
        return ends
    stem = re.match(r"(.*?)(\d+)$", ends[0]).group(1)
    return [f"{stem}{i}" for i in range(int(ends[0][len(stem):]), int(ends[1][len(stem):]) + 1)]


def parts(meetings):
    """Whoever met somebody is in the same part as they are: three parts that share nobody."""
    root = {}

    def find(a):
        while root.setdefault(a, a) != a:
            a = root[a]
        return a
    for m, x in meetings.items():
        for p in x["people"].values():
            root[find("meeting " + m)] = find("person " + p)
    groups = collections.defaultdict(list)
    for m in meetings:
        groups[find("meeting " + m)].append(m)
    # The largest one teaches; the rest are dealt out by a number that nobody chose.
    order = sorted(groups.values(), key=lambda g: (-len(g) if len(g) > 8 else 0, hashlib.sha256(("moments 1" + min(g)).encode()).hexdigest()))
    out, exam, dev = {}, 0, 0
    for g in reversed(order):
        part = "exam" if exam < .23 * len(meetings) else "dev" if dev < .11 * len(meetings) else "train"
        exam += len(g) * (part == "exam")
        dev += len(g) * (part == "dev")
        out.update({m: part for m in g})
    return out


def check(path):
    got = hashlib.sha256(open(path, "rb").read()).hexdigest()
    z = zipfile.ZipFile(path)
    text = z.read("LICENCE.txt").decode("utf8", "replace")
    assert got == ANN, "another file than the one that was read"
    assert "Attribution 4.0 International" in text, "the licence is not the one that was read"
    ms = corpus(path)
    of = parts(ms)
    print("licence CC BY 4.0, notes", got[:16], "·", len(ms), "meetings with acts")
    seen = {p: {k: {v for m in ms if of[m] == p for v in ([m] if k == "meetings" else ms[m]["people"].values())} for k in ("meetings", "people")} for p in ("train", "dev", "exam")}
    for p, s in seen.items():
        print(f"{p:6}", len(s["meetings"]), "meetings,", len(s["people"]), "people")
    for a, b in (("train", "dev"), ("train", "exam"), ("dev", "exam")):
        both = [len(seen[a][k] & seen[b][k]) for k in ("meetings", "people")]
        print(f"in {a} and in {b}: {both[0]} meetings, {both[1]} people")
        assert not any(both)


# ---------------------------------------------------------------------------------------------------- the pauses

def pauses(path, out, tracks=None):
    ms = corpus(path) if isinstance(path, str) else path
    of = parts(ms)
    snd = tracks or {tuple(k.split(" ")): v for k, v in np.load(os.path.join(out, "sound.npz")).items()}
    who(ms, out)
    rows = []
    for m, x in sorted(ms.items()):
        rows += moments(m, x, of[m], snd)
    with open(os.path.join(out, "pauses.jsonl"), "w", encoding="utf8", newline="\n") as f:
        f.writelines(json.dumps(r) + "\n" for r in rows)
    for p in ("train", "dev", "exam"):
        r = [q for q in rows if q["part"] == p]
        n = collections.Counter(label(q) for q in r)
        print(f"{p:6} {len({q['meeting'] for q in r})} meetings, {len(r)} pauses: nobody {n[WAIT]}, a sign {n[SIGN]}, somebody else speaks {n[TAKE]}; long enough for a sign {np.mean([q['safe'] for q in r] or [0]):.0%}")


def label(q):
    v = [l["did"] for l in q["listeners"].values()]
    return TAKE if TAKE in v else SIGN if SIGN in v else WAIT


def quiet(db):
    """(begin, end) in seconds of each silence of at least [DETECT] after somebody has spoken, as an ear beside them would find it."""
    n = len(db)
    top = np.full(n, -30., np.float32)
    for k in range(0, n, 50):
        h = db[max(0, k - 1000):k]
        h = h[h > -90]
        top[k:k + 50] = np.percentile(h, 95) if len(h) > 50 else top[max(0, k - 1)]
    on = db > top - 25
    out, i = [], 0
    edges = np.flatnonzero(np.diff(np.concatenate([[1], on.astype(np.int8), [1]])))
    for a, b in zip(edges[::2], edges[1::2]):
        if b - a >= DETECT * 100 and a >= 30 and on[max(0, a - 50):a].sum() >= 20:
            out.append((a / 100, b / 100 if b < n else STILL))
    return out


def moments(name, x, part, tracks):
    """Each pause of somebody who has been explaining something, as it can be known [DETECT] after it has begun."""
    signs, tries = {}, {}
    for a, v in x["acts"].items():
        signs[a] = [d for d in v if d[2] == "bck" or d[2] in BRIEF and d[3] <= 2 and goes_on(x, a, d)]
        tries[a] = [d for d in v if d not in signs[a]]
    acts = {a: [d for d in v if d[2] not in MINOR and d[3] >= 3] for a, v in tries.items()}
    rows = []
    for s, words in x["words"].items():
        snd = tracks.get((name, x["people"][s]))
        if snd is None or not words:
            continue
        others = [a for a in x["words"] if a != s]
        starts = np.array([w[0] for w in words])
        for e, n in quiet(np.asarray(snd[0], np.float32)):
            i = int(np.searchsorted(starts, e - .02)) - 1
            # The word that has just been said: nobody pauses inside of one.
            if i < 0 or e - words[i][0] > 1.2 or words[i][4] in MINOR or not words[i][4]:
                continue
            lately = sum(max(0, min(b, e) - max(a, e - 3)) for a, b, *_ in words[max(0, i - 30):i + 1])
            # Whoever was last to say something of weight before them had the floor until then.
            since = max((min(d[1], e) for a in others for d in acts[a] if d[0] < e - BEFORE), default=0.)
            began = next((v[0] for v in words[max(0, i - 400):i + 1] if v[0] >= since), e)
            if lately < 1. or e - began < 1.5 or any(d[0] < e - BEFORE and d[1] > e - BEFORE for a in others for d in tries[a]):
                continue
            t = e + DETECT
            taken = min((d[0] for a in others for d in tries[a] if d[0] >= e - BEFORE), default=STILL)
            held = {a: max((d[1] for d in acts[a] if d[1] <= began + .5), default=-1.) for a in others}
            before = max(held, key=held.get)
            listeners = {}
            for a in others:
                sign = any(e - BEFORE <= d[0] <= t + AFTER for d in signs[a])
                take = any(e - BEFORE <= d[0] <= t + AFTER for d in tries[a])
                listeners[a] = {
                    "did": TAKE if take else SIGN if sign else WAIT, "role": x["roles"].get(a, ""), "last": a == before and held[a] >= 0,
                    "sign": e - max((d[0] for d in signs[a] if d[0] < e - BEFORE), default=-60.), "spoke": e - max((d[1] for d in tries[a] if d[1] < e), default=-60.),
                }
            rows.append({
                "meeting": name, "part": part, "speaker": s, "at": round(t, 3), "end": round(e, 3), "next": round(n, 3), "hold": round(e - began, 3), "act": ACTS.get(words[i][4], 4), "mark": words[i][3],
                "safe": bool(min(n, taken) - t >= SAFE), "taken": round(taken, 3), "listeners": {a: {k: round(v, 3) if isinstance(v, float) else v for k, v in l.items()} for a, l in listeners.items()},
                # Clauses since they have the floor, for the rules: the app knows the marks of its own lines.
                "clauses": sum(1 for v in words[max(0, i - 400):i + 1] if v[0] >= began and v[3]),
                "busy": [[round(b[0], 2), round(b[1], 2)] for a in others for b in x["words"][a] if b[1] > e - 2.2 and b[0] < e - BEFORE],
            })
    return sorted(rows, key=lambda r: r["at"])


def goes_on(x, a, d):
    """Whoever was speaking has gone on: at least three more words of somebody else in the next two seconds, and none of [a]'s own."""
    if any(d[1] < w[0] < d[1] + 1.5 for w in x["words"][a]):
        return False
    return any(sum(d[0] < w[0] < d[1] + 2 for w in x["words"][s]) >= 3 for s in x["words"] if s != a)


# ---------------------------------------------------------------------------------------------------- the sound

RATE = 16000
STEP = 160


def track(x, device="cpu"):
    """Loudness (dB) and pitch (Hz, 0 where there is none) each 10 ms, from the 40 ms that end there."""
    import torch
    x = torch.as_tensor(np.asarray(x, np.float32), device=device)
    # Half the rate is enough for a voice.
    k = torch.tensor(LOW, dtype=torch.float32, device=device)[None, None]
    y = torch.nn.functional.conv1d(x[None, None], k, padding=len(LOW) // 2, stride=2)[0, 0]
    y = torch.nn.functional.pad(y, (320, 80))
    n = (len(x) + STEP - 1) // STEP
    db, f0 = [], []
    for at in range(0, n, 20000):
        m = min(20000, n - at)
        f = y[at * 80 + 80:].unfold(0, 320, 80)[:m]
        e = (f * f).mean(1)
        db.append(10 * torch.log10(e + 1e-10))
        s = torch.fft.rfft(f, 1024)
        r = torch.fft.irfft(s * s.conj(), 1024)[:, :130]
        c = torch.cumsum(torch.nn.functional.pad(f * f, (1, 0)), 1)
        lags = torch.arange(130, device=device)
        # How alike the frame is to itself so much later, whatever its loudness.
        norm = c[:, 320 - lags] + (c[:, 320:321] - c[:, lags])
        q = 2 * r / (norm + 1e-9)
        q = q[:, 14:127]
        top = (q[:, 1:-1] > q[:, :-2]) & (q[:, 1:-1] >= q[:, 2:])
        v = torch.where(top, q[:, 1:-1], torch.full_like(q[:, 1:-1], -1))
        best = v.max(1).values
        first = (v >= .9 * best[:, None]).float().argmax(1)
        f0.append(torch.where((best > .6) & (db[-1] > -55), 8000. / (first + 15), torch.zeros_like(best)))
    return torch.cat(db).cpu().numpy().astype(np.float32), torch.cat(f0).cpu().numpy().astype(np.float32)


LOW = [0.5 * (.54 + .46 * math.cos(math.pi * (n - 7) / 7.5)) * (1. if n == 7 else math.sin(math.pi * (n - 7) / 2) / (math.pi * (n - 7) / 2)) for n in range(15)]
LOW = [v / sum(LOW) for v in LOW]


COPY = ("edinburghcstr/ami", "46f28f2503e2ec48f8867a84eef356c70476beab")


def sound(path, out):
    """One file at a time: what was read is thrown away at once, and only loudness and pitch stay."""
    import pyarrow.parquet as pq
    import soundfile as sf
    import torch
    from huggingface_hub import HfApi, hf_hub_download
    dev = "cuda" if torch.cuda.is_available() else "cpu"
    os.makedirs(out, exist_ok=True)
    want = set(corpus(path))
    files = [f for f in HfApi().list_repo_files(COPY[0], repo_type="dataset", revision=COPY[1]) if f.startswith("ihm/") and f.endswith(".parquet")]
    tracks, n = {}, 0
    for f in sorted(files):
        p = hf_hub_download(COPY[0], f, repo_type="dataset", revision=COPY[1], local_dir=os.path.join(out, "copy"))
        q = pq.ParquetFile(p)
        for g in range(q.num_row_groups):
            for r in q.read_row_group(g).to_pylist():
                if r["meeting_id"] not in want:
                    continue
                x, rate = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float32")
                assert rate == RATE, rate
                # A few pieces of the corpus have no sound in them.
                if len(x) < RATE // 20:
                    continue
                put(tracks, (r["meeting_id"], r["speaker_id"]), r["begin_time"], *track(x if x.ndim == 1 else x.mean(1), dev))
                n += 1
        q.close()
        os.remove(p)
        print(f, n, "pieces", flush=True)
        if f.endswith("0-of-00042.parquet"):
            keep(tracks, out)
    keep(tracks, out)


def put(tracks, key, begin, db, f0):
    at = int(round(begin / HOP * 10))
    d, f = tracks.get(key, (np.full(0, -100, np.float32), np.zeros(0, np.float32)))
    if len(d) < at + len(db):
        more = at + len(db) - len(d)
        d, f = np.append(d, np.full(more, -100, np.float32)), np.append(f, np.zeros(more, np.float32))
    d[at:at + len(db)], f[at:at + len(f0)] = db, f0
    tracks[key] = d, f


def keep(tracks, out):
    os.makedirs(out, exist_ok=True)
    np.savez_compressed(os.path.join(out, "sound.npz"), **{f"{m} {p}": np.stack([d, f]).astype(np.float16) for (m, p), (d, f) in tracks.items()})
    print(len(tracks), "voices,", round(sum(len(d) for d, _ in tracks.values()) / 360000, 1), "hours")


# ---------------------------------------------------------------------------------------------------- what is known at that moment

SEEN = ["spoke", "loud", "voiced", "pitch", "others"]
KNOWN = ["hold", "sign", "their sign", "their words", "had it before", "inform", "suggest", "assess", "ask", "other act", "no sound"]
# What the app knows besides, because the line is its own: how the clause ends, how many there were, and how long the pause will be.
WRITTEN = ["comma", "stop", "clauses", "long enough"]


def numbers(q, listener, db, f0):
    """@return (20 tenths of a second × [SEEN], [KNOWN]), all of it known at q["at"]: nothing of what comes after is looked at."""
    x, silent = seen(q, db, f0)
    return x, known(q, listener, silent)


def seen(q, db, f0):
    at = int(round(q["at"] * 100))
    lo = max(0, at - 1000)
    d, f = db[lo:at], f0[lo:at]
    if len(d) < 1000:
        d, f = np.append(np.full(1000 - len(d), -100, np.float32), d), np.append(np.zeros(1000 - len(f), np.float32), f)
    heard = d[d > -90]
    # How loud and how high this person is, as far as the last ten seconds tell.
    top = float(np.percentile(heard, 95)) if len(heard) else -30.
    v = f[f > 0]
    mid = float(np.median(v)) if len(v) > 20 else 0.
    x = np.zeros((FRAMES, len(SEEN)), np.float32)
    for k in range(FRAMES):
        a = 1000 - (FRAMES - k) * 10
        w, p = d[a:a + 10], f[a:a + 10]
        level = float(w.mean())
        on = p[p > 0]
        x[k, 0] = float((w > top - 25).mean())
        x[k, 1] = max(-1., min(1., (level - top) / 30 + .5))
        x[k, 2] = float((p > 0).mean())
        x[k, 3] = max(-1., min(1., math.log2(float(np.median(on)) / mid))) if len(on) >= 3 and mid > 0 else 0.
        # Tenths of a second in which somebody else was making a sound, up to where this pause begins.
        begin, end = q["at"] - (FRAMES - k) * HOP, q["at"] - (FRAMES - k - 1) * HOP
        x[k, 4] = 1. if any(b[0] < end and b[1] > begin for b in q["busy"]) else 0.
    return x, len(heard) == 0


def known(q, listener, silent):
    l = q["listeners"][listener]
    last = min(o["sign"] for o in q["listeners"].values())
    return np.array([long(q["hold"]), long(last), long(l["sign"]), long(l["spoke"]), float(l["last"]), *[float(q["act"] == i) for i in range(5)], float(silent)], np.float32)


def written(q):
    return np.array([float(q["mark"] in (",", ";", ":")), float(q["mark"] in (".", "!", "?")), min(1., q["clauses"] / 10), float(q["safe"])], np.float32)


def long(seconds):
    """Seconds, up to a minute, on a scale where the first ones count most: 0 to 1."""
    return math.log1p(min(60., max(0., seconds))) / math.log(61)


def table(out, part, without=(), text=False):
    """Everything of one part: one row for each listener of each pause. [text]: with what the app knows of its own lines."""
    kept = os.path.join(out, f"{part}.npz")
    rows = [q for l in open(os.path.join(out, "pauses.jsonl"), encoding="utf8") for q in [json.loads(l)] if q["part"] == part]
    if not os.path.exists(kept):
        gather(out, rows, kept)
    X, Y, C, S, G = [np.load(kept)[k] for k in "XYCSG"]
    X, Y = X.copy(), Y.copy()
    if text:
        Y = np.concatenate([Y, np.stack([written(q) for q in rows])[G]], 1)
    if "sound" in without:
        X[:, :, 1:4] = 0
    if "talk" in without:
        Y[:] = 0
        X[:, :, 4] = 0
    return X, Y, C, S, G, rows


def gather(out, rows, kept):
    ms, now = {}, None
    snd = np.load(os.path.join(out, "sound.npz"))
    names = json.load(open(os.path.join(out, "people.json"), encoding="utf8"))
    X, Y, C, S, G = [], [], [], [], []
    for i, q in enumerate(rows):
        if q["meeting"] != now:
            now = q["meeting"]
            ms.clear()
        key = f"{now} {names[now][q['speaker']]}"
        if key not in ms:
            ms[key] = snd[key].astype(np.float32) if key in snd.files else np.stack([np.full(100, -100, np.float32), np.zeros(100, np.float32)])
        x, silent = seen(q, *ms[key])
        for a in sorted(q["listeners"]):
            X.append(x), Y.append(known(q, a, silent)), C.append(q["listeners"][a]["did"]), S.append(q["safe"]), G.append(i)
    np.savez(kept, X=np.stack(X), Y=np.stack(Y), C=np.array(C), S=np.array(S), G=np.array(G))


# ---------------------------------------------------------------------------------------------------- rules, line, network

def rules(qs, known=False, apart=8., clauses=2, seed=0):
    """What the app does today: after two clauses, one sign for each time somebody has the floor, eight seconds apart; [known]: it has the sound of the line already and sees how long the pause is."""
    rnd = np.random.default_rng(seed)
    out, last, turn = [], {}, {}
    for q in qs:
        m = q["meeting"]
        began = (q["speaker"], round(q["end"] - q["hold"], 1))
        yes = q["clauses"] >= clauses and q["mark"] != "" and q["act"] != 3 and q["at"] - last.get(m, -99) >= apart and turn.get(m) != began and (not known or q["safe"])
        if yes:
            last[m], turn[m] = q["at"], began
        out.append(rnd.choice(sorted(q["listeners"])) if yes else None)
    return out


def flat(X, Y):
    """For the line: the last half second by itself, and the two seconds as a whole."""
    return np.concatenate([X[:, -6:].reshape(len(X), -1), X.mean(1), X[:, -12:-2].mean(1) - X[:, :8].mean(1), Y], 1)


def network(kind, text=False):
    import torch
    from torch import nn

    facts = len(KNOWN) + (len(WRITTEN) if text else 0)

    class Gru(nn.Module):
        def __init__(self):
            super().__init__()
            self.g = nn.GRU(len(SEEN), 32, batch_first=True)
            self.h = nn.Sequential(nn.Linear(32 + facts, 32), nn.ReLU())
            self.did, self.safe = nn.Linear(32, 3), nn.Linear(32, 1)

        def forward(self, x, y):
            h = self.h(torch.cat([self.g(x)[0][:, -1], y], 1))
            return torch.softmax(self.did(h), 1), torch.sigmoid(self.safe(h))[:, 0]

    class Line(nn.Module):
        def __init__(self):
            super().__init__()
            n = 6 * len(SEEN) + 2 * len(SEEN) + facts
            self.did, self.safe = nn.Linear(n, 3), nn.Linear(n, 1)

        def forward(self, x, y):
            z = torch.cat([x[:, -6:].flatten(1), x.mean(1), x[:, -12:-2].mean(1) - x[:, :8].mean(1), y], 1)
            return torch.softmax(self.did(z), 1), torch.sigmoid(self.safe(z))[:, 0]
    return Gru() if kind == "network" else Line()


def fit(kind, train, dev, seed, weights=(1., 1.5, 1.), text=False):
    import torch
    torch.manual_seed(seed)
    device = "cuda" if torch.cuda.is_available() else "cpu"
    net = network(kind, text).to(device)
    opt = torch.optim.AdamW(net.parameters(), 3e-3 if kind == "line" else 2e-3, weight_decay=1e-3)
    X, Y, C, S = [torch.as_tensor(np.asarray(v)).to(device) for v in train[:4]]
    A, B, D, E = [torch.as_tensor(np.asarray(v)).to(device) for v in dev[:4]]
    w = torch.tensor(weights, device=device)

    def loss(x, y, c, s):
        did, safe = net(x, y)
        return -(w[c] * torch.log(did[torch.arange(len(c), device=device), c] + 1e-7)).mean() + .5 * torch.nn.functional.binary_cross_entropy(safe, s.float())
    best, state, left = 1e9, None, 6
    for epoch in range(60):
        net.train()
        order = torch.randperm(len(X), device=device)
        for i in range(0, len(X), 512):
            j = order[i:i + 512]
            opt.zero_grad()
            loss(X[j], Y[j], C[j], S[j]).backward()
            torch.nn.utils.clip_grad_norm_(net.parameters(), 1.)
            opt.step()
        net.eval()
        with torch.no_grad():
            v = float(loss(A, B, D, E))
        if v < best - 1e-4:
            best, left, state = v, 6, {k: t.detach().cpu().clone() for k, t in net.state_dict().items()}
        else:
            left -= 1
            if left == 0:
                break
    net.load_state_dict(state)
    return net.cpu().eval(), best, epoch + 1


def says(net, t):
    import torch
    with torch.no_grad():
        did, safe = net(torch.as_tensor(t[0]), torch.as_tensor(t[1]))
    return did.numpy(), safe.numpy()


def choose(did, safe, t, sign, quiet, apart=8.):
    """One listener or nobody for each pause: somebody has to want it more than [sign], and the pause has to be safe more than [quiet]."""
    G, qs = t[4], t[5]
    out, last = [], {}
    first = np.searchsorted(G, np.arange(len(qs)))
    for i, q in enumerate(qs):
        a = first[i]
        names = sorted(q["listeners"])
        p = did[a:a + len(names), SIGN]
        k = int(p.argmax())
        yes = p[k] >= sign and safe[a:a + len(names)].mean() >= quiet and q["at"] - last.get(q["meeting"], -99) >= apart
        if yes:
            last[q["meeting"]] = q["at"]
        out.append(names[k] if yes else None)
    return out


def pick(did, t, sign, apart=8.):
    """With the whole line in hand: the pauses that are long enough, the best ones first, eight seconds apart, each taken by who wants it most."""
    G, qs = t[4], t[5]
    first = np.searchsorted(G, np.arange(len(qs)))
    best = []
    for i, q in enumerate(qs):
        names = sorted(q["listeners"])
        p = did[first[i]:first[i] + len(names), SIGN]
        if q["safe"] and p.max() >= sign:
            best.append((float(p.max()), i, names[int(p.argmax())]))
    out, taken = [None] * len(qs), collections.defaultdict(list)
    for _, i, who in sorted(best, reverse=True):
        q = qs[i]
        if all(abs(q["at"] - a) >= apart for a in taken[q["meeting"]]):
            taken[q["meeting"]].append(q["at"])
            out[i] = who
    return out


def measure(chosen, qs, picks=None):
    """[picks]: counts of each meeting, to draw meetings again and again."""
    use = np.ones(len(qs)) if picks is None else np.array([picks.get(q["meeting"], 0) for q in qs], float)
    got = np.array([c is not None for c in chosen])
    lab = np.array([label(q) for q in qs])
    signed = np.array([any(l["did"] == SIGN for l in q["listeners"].values()) for q in qs])
    # It would have covered words of whoever speaks, or of somebody who begins to.
    bad = np.array([not q["safe"] for q in qs])
    n = (got * use).sum()
    right = (got & signed & (lab != TAKE)) @ use
    return {
        "signs": float(n), "each 100 pauses": float(100 * n / use.sum()), "right": float(right / n) if n else None, "found": float(right / max(1e-9, (signed & (lab != TAKE)) @ use)),
        "in the way": float((got & bad) @ use / n) if n else None, "in the way, each 100 pauses": float(100 * ((got & bad) @ use) / use.sum()), "somebody else spoke": float((got & (lab == TAKE)) @ use / n) if n else None,
    }


def between(a, b, qs, what, times=2000, seed=5):
    """Difference of two ways of choosing, with 95 of 100 draws of whole meetings."""
    ms = {m: i for i, m in enumerate(sorted({q["meeting"] for q in qs}))}
    of = np.array([ms[q["meeting"]] for q in qs])
    lab = np.array([label(q) for q in qs])
    signed = np.array([any(l["did"] == SIGN for l in q["listeners"].values()) for q in qs])
    good = {"right": signed & (lab != TAKE), "in the way": np.array([not q["safe"] for q in qs])}[what]
    # Everything is counted once for each meeting; a draw only adds those numbers up.
    count = [(np.bincount(of[g], minlength=len(ms)), np.bincount(of[g & good], minlength=len(ms))) for c in (a, b) for g in [np.array([x is not None for x in c])]]
    rnd = np.random.default_rng(seed)
    out = []
    for _ in range(times):
        d = np.bincount(rnd.integers(0, len(ms), len(ms)), minlength=len(ms))
        (n, k), (m, l) = [(d @ x, d @ y) for x, y in count]
        if n and m:
            out.append(k / n - l / m)
    return [round(float(np.percentile(out, p)), 4) for p in (2.5, 50, 97.5)]


def tune(did, safe, t, signs):
    """The threshold that makes as many signs as [signs] and is right most often; or, [signs] None, that is right 85 times of 100 if there is one."""
    best = None
    for quiet in (0., .4, .5, .6, .7, .8):
        for s in np.unique(np.round(np.quantile(did[:, SIGN], np.linspace(.5, .9995, 60)), 4)):
            m = measure(choose(did, safe, t, s, quiet), t[5])
            if not m["signs"] or m["signs"] < 20:
                continue
            ok = m["signs"] >= .9 * signs if signs else m["right"] >= .85
            score = (m["right"] - m["in the way"]) if signs else m["found"]
            if ok and (best is None or score > best[0]):
                best = score, float(s), quiet, m
    return best


def tune_text(did, t, signs):
    """As many signs as the rules that see the pause make, or a few more."""
    best = None
    for s in np.unique(np.round(np.quantile(did[:, SIGN], np.linspace(.2, .995, 80)), 4)):
        m = measure(pick(did, t, s), t[5])
        if m["signs"] >= signs and (best is None or m["signs"] <= best[3]["signs"]):
            best = m["right"], float(s), 0, m
    return best


def learn_text(out, seeds="3"):
    """The same with the line in hand, against rules that have it as well."""
    import torch
    path = os.path.join(out, "learned.json")
    log = json.load(open(path)) if os.path.exists(path) else {}
    train, dev = table(out, "train", text=True), table(out, "dev", text=True)
    a = rules(dev[5], known=True)
    log["rules that see the pause"] = measure(a, dev[5])
    want = log["rules that see the pause"]["signs"]
    print("rules that see the pause", json.dumps(log["rules that see the pause"]), flush=True)
    for kind in ("line", "network"):
        for seed in range(int(seeds)):
            net, loss, epochs = fit(kind, train, dev, seed, text=True)
            same = tune_text(says(net, dev)[0], dev, want)
            log[f"{kind} with the text {seed}"] = {"loss": loss, "epochs": epochs, "as many as the rules": same and {"sign": same[1], **same[3]}}
            torch.save(net.state_dict(), os.path.join(out, f"{kind}-text-{seed}.pt"))
            print(kind, "with the text", seed, json.dumps(log[f"{kind} with the text {seed}"]), flush=True)
    json.dump(log, open(path, "w"), indent=1)


def learn(out, seeds="3"):
    import torch
    log = {}
    train, dev = table(out, "train"), table(out, "dev")
    print("train", train[0].shape, "dev", dev[0].shape, flush=True)
    a = rules(dev[5])
    log["rules"] = measure(a, dev[5])
    log["rules that see the pause"] = measure(rules(dev[5], known=True), dev[5])
    want = log["rules"]["signs"]
    for kind in ("line", "network"):
        for seed in range(int(seeds)):
            net, loss, epochs = fit(kind, train, dev, seed)
            did, safe = says(net, dev)
            same, sure = tune(did, safe, dev, want), tune(did, safe, dev, None)
            log[f"{kind} {seed}"] = {"loss": loss, "epochs": epochs, "as many as the rules": same and {"sign": same[1], "quiet": same[2], **same[3]}, "right 85 times of 100": sure and {"sign": sure[1], "quiet": sure[2], **sure[3]}}
            torch.save(net.state_dict(), os.path.join(out, f"{kind}-{seed}.pt"))
            print(kind, seed, json.dumps(log[f"{kind} {seed}"]), flush=True)
    # The same without the sound of the voice, and without what was going on in the talk: what is it that helps?
    for less in ("sound", "talk"):
        tr, dv = table(out, "train", (less,)), table(out, "dev", (less,))
        net, loss, _ = fit("network", tr, dv, 0)
        same = tune(*says(net, dv), dv, want)
        log[f"network without {less}"] = {"loss": loss, "as many as the rules": same and same[3]}
        print("without", less, json.dumps(log[f"network without {less}"]), flush=True)
    json.dump(log, open(os.path.join(out, "learned.json"), "w"), indent=1)


def exam(out):
    """Opened once: the thresholds are those of "dev"."""
    done = os.path.join(out, "exam.json")
    assert not os.path.exists(done), "the exam was taken already: " + done
    import torch
    log = json.load(open(os.path.join(out, "learned.json")))
    t = table(out, "exam")
    qs = t[5]
    res = {"meetings": len({q["meeting"] for q in qs}), "pauses": len(qs), "with a sign": int(sum(label(q) == SIGN for q in qs)), "somebody else spoke": int(sum(label(q) == TAKE for q in qs))}
    a, k = rules(qs), rules(qs, known=True)
    res["nobody ever"] = measure([None] * len(qs), qs)
    res["rules"], res["rules that see the pause"] = measure(a, qs), measure(k, qs)
    for kind in ("line", "network"):
        for seed in range(9):
            x = log.get(f"{kind} {seed}")
            if not x:
                continue
            net = network(kind)
            net.load_state_dict(torch.load(os.path.join(out, f"{kind}-{seed}.pt")))
            net.eval()
            did, safe = says(net, t)
            r = {}
            for way in ("as many as the rules", "right 85 times of 100"):
                if x[way]:
                    c = choose(did, safe, t, x[way]["sign"], x[way]["quiet"])
                    r[way] = {**measure(c, qs), "right, more than the rules": between(c, a, qs, "right"), "in the way, more than the rules": between(c, a, qs, "in the way")}
            want = np.array(t[2])
            r["each class"] = {n: f1(did.argmax(1) == i, want == i) for i, n in enumerate(("wait", "sign", "take"))}
            r["safe pause"] = auc(safe, t[3])
            r["a sign, or not"] = auc(did[:, SIGN], want == SIGN)
            res[f"{kind} {seed}"] = r
    t = table(out, "exam", text=True)
    for kind in ("line", "network"):
        for seed in range(9):
            x = log.get(f"{kind} with the text {seed}")
            if not x:
                continue
            net = network(kind, True)
            net.load_state_dict(torch.load(os.path.join(out, f"{kind}-text-{seed}.pt")))
            net.eval()
            did, safe = says(net, t)
            c = pick(did, t, x["as many as the rules"]["sign"])
            res[f"{kind} with the text {seed}"] = {**measure(c, qs), "right, more than the rules that see the pause": between(c, k, qs, "right"), "a sign, or not": auc(did[:, SIGN], np.array(t[2]) == SIGN)}
    json.dump(res, open(done, "w"), indent=1)
    print(json.dumps(res, indent=1))


def f1(got, want):
    r = float((got & want).sum())
    p, q = r / max(1, got.sum()), r / max(1, want.sum())
    return {"right": round(p, 3), "found": round(q, 3), "f1": round(2 * p * q / max(1e-9, p + q), 3)}


def auc(score, want):
    """How often a yes gets more than a no. .5 is chance."""
    want = np.asarray(want, bool)
    order = np.argsort(np.argsort(score, kind="stable"), kind="stable") + 1.
    return round(float((order[want].sum() - want.sum() * (want.sum() + 1) / 2) / max(1, want.sum() * (~want).sum())), 3)


def export(out, model, golden, kind="network", seed="0"):
    import onnxruntime
    import torch
    net = network(kind)
    net.load_state_dict(torch.load(os.path.join(out, f"{kind}-{seed}.pt")))
    net.eval()
    x, y = torch.zeros(2, FRAMES, len(SEEN)), torch.zeros(2, len(KNOWN))
    torch.onnx.export(net, (x, y), model, input_names=["seen", "known"], output_names=["did", "safe"], dynamic_axes={k: {0: "n"} for k in ("seen", "known", "did", "safe")}, opset_version=17, dynamo=False)
    s = onnxruntime.InferenceSession(model, providers=["CPUExecutionProvider"])
    cases = made_up()
    for c in cases:
        a, b = numbers(c["pause"], c["listener"], np.array(c["db"], np.float32), np.array(c["f0"], np.float32))
        did, safe = s.run(None, {"seen": a[None], "known": b[None]})
        with torch.no_grad():
            p, q = net(torch.as_tensor(a[None]), torch.as_tensor(b[None]))
        assert np.abs(did - p.numpy()).max() < 1e-4 and np.abs(safe - q.numpy()).max() < 1e-4
        c.update(seen=[[round(float(v), 5) for v in r] for r in a], known=[round(float(v), 5) for v in b], did=[round(float(v), 5) for v in did[0]], safe=round(float(safe[0]), 5))
    json.dump({"seen": SEEN, "known": KNOWN, "cases": cases}, open(golden, "w"))
    print(model, os.path.getsize(model), "bytes", hashlib.sha256(open(model, "rb").read()).hexdigest()[:16], "·", len(cases), "made-up moments")


def made_up():
    """Nobody's voice: curves that a voice could have, silence, and a voice that was never heard."""
    out = []
    for i, (speaks, falls) in enumerate(((True, True), (True, False), (False, False))):
        n = 1200
        t = np.arange(n) / 100
        db = np.where((t % 2.5 < 2.2) & (t < 11.8), -25 + 4 * np.sin(7 * t), -70.) if speaks else np.full(n, -100.)
        f0 = np.where((db > -35) & (t % .3 < .22), 180 + 30 * np.sin(3 * t) - (40 * np.clip(t - 11, 0, 1) if falls else 0), 0.) if speaks else np.zeros(n)
        q = {"at": 11.95, "end": 11.8, "hold": 7.5 + i, "act": i, "busy": [[9.9, 10.4]] if i == 1 else [], "listeners": {"A": {"sign": 9. + i, "spoke": 30., "last": i == 0, "did": 0}, "B": {"sign": 60., "spoke": 12., "last": False, "did": 0}}}
        out.append({"pause": q, "listener": "AB"[i % 2], "db": [round(float(v), 2) for v in db], "f0": [round(float(v), 2) for v in f0]})
    return out


# ---------------------------------------------------------------------------------------------------- two people who listened

def agree(a, b):
    """Two sheets with: moment, act (wait, sign or take), first and last second in which it would still be fine."""
    x, y = [{r[0]: r[1:] for r in (l.rstrip("\n").split("\t") for l in open(p, encoding="utf8")) if r[0] != "moment"} for p in (a, b)]
    both = sorted(x.keys() & y.keys())
    u, v = [x[k][0] for k in both], [y[k][0] for k in both]
    res = {"moments": len(both), "kappa": kappa(u, v)}
    for c in ("wait", "sign", "take"):
        res[c] = {"times": [u.count(c), v.count(c)], "kappa": kappa([w == c for w in u], [w == c for w in v])}
        if res[c]["kappa"] is not None and res[c]["kappa"] < .6:
            res[c]["look at it again"] = True
    times = [abs(float(x[k][1]) - float(y[k][1])) for k in both if x[k][0] == y[k][0] == "sign"]
    res["begin, seconds apart"] = {"p50": float(np.percentile(times, 50)), "p95": float(np.percentile(times, 95))} if times else None
    print(json.dumps(res, indent=1))
    return res


def kappa(a, b):
    n = len(a)
    if n == 0:
        return None
    same = sum(x == y for x, y in zip(a, b)) / n
    chance = sum(a.count(c) * b.count(c) for c in set(a) | set(b)) / n / n
    return None if chance == 1 else round((same - chance) / (1 - chance), 3)


# ---------------------------------------------------------------------------------------------------- invented meetings

def invent(meetings=24, seed=1):
    """People who sign after a fall of the voice and never otherwise: whoever learns has to find that out."""
    rnd = np.random.default_rng(seed)
    ms, tracks = {}, {}
    for m in range(meetings):
        name = f"ZZ{m // 4:02d}{'abcd'[m % 4]}"
        people = {a: f"{a}{m // 4:02d}" for a in "ABCD"}
        x = {"people": people, "roles": {a: "" for a in "ABCD"}, "words": {a: [] for a in "ABCD"}, "acts": {a: [] for a in "ABCD"}, "scenario": True}
        db, f0 = {a: np.full(40000, -100., np.float32) for a in "ABCD"}, {a: np.zeros(40000, np.float32) for a in "ABCD"}
        t = 1.
        while t < 380:
            s = "ABCD"[rnd.integers(4)]
            for _ in range(rnd.integers(3, 8)):
                begin, n = t, rnd.integers(6, 14)
                falls = rnd.random() < .4
                for i in range(n):
                    e = t + .22
                    x["words"][s].append((t, e, "word", "," if i == n - 1 else "", "inf"))
                    a, b = int(t * 100), int(e * 100)
                    db[s][a:b] = -25 + rnd.normal(0, 2, b - a)
                    f0[s][a:b] = 180 + rnd.normal(0, 4, b - a) - (50 if falls and i >= n - 3 else 0)
                    t = e + .01
                x["acts"][s].append((begin, t, "inf", int(n)))
                if falls and rnd.random() < .85:
                    l = [a for a in "ABCD" if a != s][rnd.integers(3)]
                    x["words"][l].append((t + .2, t + .5, "mm-hmm", "", "bck"))
                    x["acts"][l].append((t + .2, t + .5, "bck", 1))
                t += .8 if falls else rnd.uniform(.2, .9)
            t += .6
        for a in "ABCD":
            x["words"][a].sort(), x["acts"][a].sort()
            tracks[name, people[a]] = db[a], f0[a]
        ms[name] = x
    return ms, tracks


def attempt(out):
    ms, tracks = invent()
    keep(tracks, out)
    pauses(ms, out)
    learn(out, "1")
    learn_text(out, "1")
    exam(out)
    export(out, os.path.join(out, "moments.onnx"), os.path.join(out, "golden.json"))
    r = json.load(open(os.path.join(out, "exam.json")))
    assert r["network 0"]["as many as the rules"]["right"] > r["rules"]["right"] + .2, "it did not find what was hidden there"
    x = np.sin(2 * np.pi * 200 * np.arange(RATE) / RATE) * .1
    db, f0 = track(x)
    assert abs(np.median(f0[20:80]) - 200) < 3 and abs(np.median(db) + 23) < 1, (np.median(f0[20:80]), np.median(db))
    print("it finds what is there")


def who(ms, out):
    json.dump({m: x["people"] for m, x in ms.items()}, open(os.path.join(out, "people.json"), "w"))


if __name__ == "__main__":
    c, *a = sys.argv[1:] or [""]
    {"check": check, "pauses": pauses, "sound": sound, "learn": learn, "learn_text": learn_text, "exam": exam, "export": export, "agree": agree, "try": attempt}.get(c, lambda *_: print(__doc__))(*a)
