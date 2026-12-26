"""The judge of the sounds, frozen as it is, and what it gets right and wrong, sound by sound (P1-01).

usage: python judge.py frozen                                  is it still the judge of data/judge.json? Ends with 1 when a part of it is another one
       python judge.py frozen "<name>"                         writes the judge of today down, with a name
       python judge.py room <folder> <out>                     the recordings of a list once more, in an echoing and noisy room
       python judge.py quiet <librispeech dir> <folder> <out>  and those of natives that were already in a room, as they were recorded
       python judge.py heard <parakeet dir> <folder> <out>     the same recordings with the words that the app would have understood on a call
       python judge.py archive <people> <ear.onnx> <out> <shard> <shards>    Brazilians and natives of the Speech Accent Archive, sentence by sentence
       python judge.py keep <out.tsv.gz> <results...>          writes down every decision, as a short number for each recording
       python judge.py same <kept.tsv.gz> <results...>         were the same decisions made again? Ends with 1 when more than 1 in 200 is another one
       python judge.py table <out.json> <results...>           wrong sounds found, false alarms and coverage, for each sound and each kind of speaker
       python judge.py kinds <out.json> <results...>           where the alarms come from: accent, words, noise, or something that is really there

All of it at once, on GitHub: gh workflow run android-lab-judge.yml --ref <branch>

A results folder has list.jsonl (written by habits.py or here) and heard.jsonl (written by the app: core/…/bench/Bench.kt).

What is true, and who says so:
  learners   speechocean762, test half (CC BY 4.0). Five teachers marked every sound from 0 to 2; "wrong" is under 0.75, as
             everywhere in Lingo. They are Chinese, and these teachers let many a "sink" for "think" pass.
  natives    LibriSpeech test-clean (CC BY 4.0). Whatever is marked is a false alarm.
  archive    Speech Accent Archive (CC BY-NC-SA 4.0: an exam and nothing else). Phoneticians wrote down every sound that 33 Brazilians
             and 40 natives made in the same 69 words. A sound is wrong when they wrote another one, or none, and at most one native
             in twenty was written like that in the same place: what natives do is an accent, or a habit of who transcribes.

Precision, detection, false alarm and coverage are those of pos-0.5/validacao.md. A wrong sound that was not judged was not found.
"""
from __future__ import annotations

import collections
import gzip
import hashlib
import json
import os
import re
import subprocess
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ctc_gop as G  # noqa: E402
import habits as H  # noqa: E402

ROOT = os.path.normpath(os.path.join(HERE, "..", "..", ".."))
A, C = "android/app/src/main/assets/", "android/core/src/main/kotlin/app/lingo/core/"
RECORD = os.path.join(HERE, "data", "judge.json")
# Each file that has a say in a verdict, and what it is for.
PARTS = {
    "networks": [A + n for n in ("ear.onnx", "links.onnx", "tongue.onnx", "slim/phones/phone-en.int8.slim")],
    "limits": [A + n for n in ("calibration.json", "habits.json", "links.json", "tongue.json", "lexicon.bin", "homographs.txt")],
    "alignment and rules": [C + f"speech/{n}.kt" for n in (
        "Breaths Calibration ConnectedSpeech CtcScorer Habits Homographs LetterToSound Lexicon Linking LinksHeard Meeting Phone PitchTracker Pronouncer PronunciationAssessor Reductions ScoringFeatures ShipAndSheep SpeechAssessment "
        "SpokenText Tongue").split()] + [C + f"learning/{n}.kt" for n in ("SoundDiagnosis", "Skill")],
    # It decides nothing in the app, and sits the exam with Brazilians beside the one that does (P1-06, P1-07).
    "second judge": [A + f"inner/{n}" for n in ("head.onnx", "head.json", "phone-en.int8.slim")] + [C + "speech/InnerHead.kt"],
    "exam": [f"android/tools/lab/{n}.py" for n in ("brazilians", "ctc_gop", "habits")] + ["android/core/src/test/kotlin/app/lingo/core/bench/Bench.kt"],
}
SETS = {
    "learners": "speechocean762, test half: 2500 sentences of 125 people. https://www.openslr.org/101, sha256 876c34b828c2ebcc35ba2ff1ba5947d50e6b0162fc4a4af91db0942422b3bdd5, CC BY 4.0",
    "natives": "LibriSpeech test-clean: 40 readers. https://www.openslr.org/12, md5 32fa31d27d2e1cad72775fee3f4849a9, CC BY 4.0",
    "voices": "vits-piper-en_GB-vctk-medium and vits-piper-en_US-libritts_r-medium, speakers and sentences with odd numbers. https://github.com/k2-fsa/sherpa-onnx/releases/tag/tts-models, CC BY 4.0",
    "archive": "Speech Accent Archive, 33 Brazilians and 40 natives; the sha256 of each file is in brazilians.py. https://osf.io/yh23d, CC BY-NC-SA 4.0, only for this exam",
}
WRONG, OFF = .75, 1.5
FRAME = 320


# ---------------------------------------------------------------------------------- what the judge is made of

def made_of():
    """sha256 of every part as Git keeps it: the ends of the lines depend on the computer."""
    def sha(path):
        b = open(os.path.join(ROOT, path), "rb").read()
        if not path.endswith((".onnx", ".bin", ".slim")):
            b = b.replace(b"\r\n", b"\n")
        return hashlib.sha256(b).hexdigest()
    packs = json.load(open(os.path.join(ROOT, A, "models.json"), encoding="utf8"))["packs"]
    f = next(f for p in packs for f in p["files"] if f["path"] == "phones/phone-en.int8.onnx")
    return {"phonetic network": {"url": f["url"], "bytes": f["bytes"], "sha256": f["sha256"]}, **{k: {p: sha(p) for p in v} for k, v in PARTS.items()}}


def frozen(name=None):
    """@param name of the judge that is written down; without one it is compared with the one that was."""
    now = made_of()
    if name:
        r = json.load(open(RECORD, encoding="utf8")) if os.path.exists(RECORD) else {}
        commit = subprocess.run(["git", "-C", ROOT, "rev-parse", "HEAD"], capture_output=True, text=True, check=True).stdout.strip()
        json.dump({**r, "judge": name, "commit": commit, **now, "exams": SETS}, open(RECORD, "w", encoding="utf8", newline="\n"), indent=1, ensure_ascii=False)
        return print("written:", RECORD)
    kept = json.load(open(RECORD, encoding="utf8"))
    other = [f"{k}: {p}" for k, v in now.items() for p, h in v.items() if kept.get(k, {}).get(p) != h]
    print("\n".join(["another one than was frozen:"] + other) if other else f"the judge is the one of {kept['commit'][:7]}, part by part")
    print("Code may change as long as the decisions do not: judge.py same tells." if any("alignment" in o or "exam" in o for o in other) else "")
    sys.exit(bool(other))


# ---------------------------------------------------------------------------------- the recordings, once more

def rows_of(folder):
    return [json.loads(l) for l in open(os.path.join(folder, "list.jsonl"), encoding="utf8")]


def number(item):
    return int(item["id"].rsplit("-", 1)[1])


class Twin(H.Shelf):
    """The same list with other sound or other words. The number of a recording stays, so that both can be laid next to each other."""

    def put(self, item, x, **new):
        self.n = number(item) - 1
        self.add(x, new.pop("text", item["text"]), **{**{k: v for k, v in item.items() if k not in ("id", "wav", "text")}, "twin": item["id"], **new})


def sound(folder, item):
    from scipy.io import wavfile
    rate, x = wavfile.read(os.path.join(folder, item["wav"]))
    assert rate == 16000
    return x.astype(np.float64) / 32768


def room(folder, out):
    shelf = Twin(out)
    for i in rows_of(folder):
        # The same luck on every computer, and another one than the recordings of the older exam had.
        shelf.put(i, H.room(sound(folder, i), np.random.default_rng([7, number(i)])), style="room")
    shelf.close()


def quiet(root, folder, out):
    """Natives who were in a room, as LibriSpeech recorded them: what the noise did shows in the difference."""
    import glob

    import soundfile as sf
    where = {}
    for f in glob.glob(os.path.join(root, "**", "*.trans.txt"), recursive=True):
        for l in open(f):
            u, t = l.strip().split(" ", 1)
            where.setdefault((u.split("-")[0], t.lower()), []).append(os.path.join(os.path.dirname(f), u + ".flac"))
    shelf = Twin(out)
    for i in rows_of(folder):
        if i["style"] == "room":
            files = where[i["who"], i["text"]]
            assert len(files) == 1, i["id"]
            shelf.put(i, sf.read(files[0], dtype="float64")[0], style="clean")
    shelf.close()


def heard(model, folder, out):
    """What the recogniser of the app writes when it hears them, with its marks and capitals, and how sure it is."""
    import eval_ears as E
    if not os.path.exists(os.path.join(model, "encoder.slim.onnx")):
        os.link(os.path.join(model, "encoder.int8.onnx"), os.path.join(model, "encoder.slim.onnx"))
    ears = E.Ears(model, E.front("nemo"))
    shelf = Twin(out)
    for i in rows_of(folder):
        x = sound(folder, i)
        text, sure = listen(ears, x.astype(np.float32))
        shelf.put(i, x, text=text, ref=i["text"], heard=True, sure=round(sure, 3))
    shelf.close()


def listen(ears, x):
    """Transducer.kt: the text, and the mean over its words of how sure the network was of the least sure piece."""
    m = ears.front(x)
    out, _ = ears.enc.run(None, {"audio_signal": m.T[None].astype(np.float32), "length": np.array([len(m)], np.int64)})
    blank = len(ears.tokens) - 1

    def step(y, a, b):
        r = ears.dec.run(None, dict(zip(ears.names, (np.array([[y]], np.int32), np.array([1], np.int32), a, b))))
        return r[0], r[2], r[3]
    g, a, b = step(blank, *[np.zeros((2, 1, 640), np.float32) for _ in range(2)])
    t, here, said, sure = 0, 0, "", []
    while t < out.shape[2]:
        l = ears.joi.run(None, {"encoder_outputs": out[:, :, t:t + 1], "decoder_outputs": g})[0].ravel()
        y, skip = int(l[:blank + 1].argmax()), int(l[blank + 1:].argmax())
        if y != blank:
            piece = ears.tokens[y]
            if re.search(r"\w", piece.replace("▁", "")):
                p = float(1 / np.exp(l[:blank + 1] - l[y]).sum())
                if not sure or piece.startswith("▁"):
                    sure.append(p)
                else:
                    sure[-1] = min(sure[-1], p)
            said += piece
            g, a, b = step(y, a, b)
        here = here + 1 if skip == 0 else 0
        if (y == blank and skip == 0) or here >= 10:
            skip, here = max(1, skip), 0
        t += skip
    return said.replace("▁", " ").strip(), float(np.mean(sure)) if sure else 0.0


# Where one stops in "Please call Stella": the last word of each piece. With at most 15 words they are as long as the sentences of a lesson.
PIECES = [3, 14, 20, 26, 34, 49, 58, 69]


def archive(folder, ear, out, shard, shards):
    """The paragraph cut into its sentences, each with what the phoneticians heard in every sound of it."""
    import brazilians as B
    every = [line.split()[0] for line in B.FILES.split("\n")]
    B.fetch(folder, every)
    listen_, shelf = B.Ear(ear, 0), H.Shelf(out)
    first = np.cumsum([0] + [len(s) for _, s in B.WORDS])
    for n, who in enumerate(every[shard::shards]):
        said = B.read(open(os.path.join(folder, who + ".txt"), encoding="utf8").read())
        place = B.match(said)
        x = B.sound_of(os.path.join(folder, who + ".mp3"))
        frames = len(x) // FRAME
        loud = 10 * np.log10((x[:frames * FRAME].reshape(-1, FRAME) ** 2).mean(1) + 1e-9)
        at = B.spans(listen_.hear(x, [t * FRAME + FRAME // 2 for t in range(frames)]), loud, [([p], k == 0) for p, _, k, _, _ in B.MEANT])
        cuts = [0]
        for w in PIECES[:-1]:
            a, b = at[first[w] - 1], at[first[w]]
            lo, hi = a[1], max(a[1] + 1, b[0])
            # The middle of the quietest tenth of a second between the two words.
            soft = np.convolve(loud, np.ones(5) / 5, "same")[lo:hi + 1]
            cuts.append((lo + int(soft.argmin())) * FRAME + FRAME // 2)
        cuts.append(len(x))
        for k, w in enumerate(PIECES):
            words, truth = B.WORDS[PIECES[k - 1] if k else 0:w], []
            for j in range(PIECES[k - 1] if k else 0, w):
                mine = []
                for i in range(first[j], first[j + 1]):
                    s = said[place[i]] if place[i] is not None else None
                    # A sound of its own right after or before this one, that belongs to no sound of the text: "eschool", "bigui".
                    more = [said[y][0] for y in ([place[i] - 1, place[i] + 1] if place[i] is not None else []) if 0 <= y < len(said) and y not in place]
                    mine.append([B.MEANT[i][0], s[0] if s else "-", "".join(f"{ord(c):04x} " for c in s[1]).strip() if s else "", more])
                truth.append(mine)
            shelf.add(x[cuts[k]:cuts[k + 1]], " ".join(q for q, _ in words), kind="archive", home=who.startswith("english"), who=who, piece=k, truth=truth)
    shelf.close()


# ---------------------------------------------------------------------------------- the same decisions

def decision(row):
    """What the learner would be told, without the points: those may move by one from one processor to another."""
    if row.get("why"):
        return row["why"]
    return [[w["w"], w["said"], [" ".join(s.split()[:1] + s.split()[2:]) for s in w["sounds"]]] for w in row["words"]]


def digest(row):
    return hashlib.sha256(json.dumps(decision(row), separators=(",", ":")).encode()).hexdigest()[:8]


def keep(out, folders):
    lines = sorted(f"{item['id']}\t{digest(row)}" for item, row in H.results(folders))
    assert len({l.split(chr(9))[0] for l in lines}) == len(lines), "two recordings with one name"
    open(out, "wb").write(gzip.compress(("\n".join(lines) + "\n").encode(), 9, mtime=0))
    print(len(lines), "recordings, sha256 of all the decisions", hashlib.sha256("\n".join(lines).encode()).hexdigest())


def same(kept, folders):
    before = dict(l.split("\t") for l in gzip.open(kept).read().decode().splitlines())
    n, other, new = collections.Counter(), collections.defaultdict(list), 0
    for item, row in H.results(folders):
        part = item["id"].rsplit("-", 2)[0]
        if item["id"] not in before:
            new += 1
            continue
        n[part] += 1
        if before[item["id"]] != digest(row):
            other[part].append(item["id"])
    for p, k in sorted(n.items()):
        print(f"{p:24s} {k:6d} recordings, {len(other[p]):4d} with another decision {' '.join(other[p][:6])}")
    a, b = sum(n.values()), sum(map(len, other.values()))
    print(f"all: {a - b} of {a} judged exactly as before ({100 * (a - b) / max(a, 1):.2f}%); {new} recordings that were not written down")
    sys.exit(a == 0 or b * 200 > a)


# ---------------------------------------------------------------------------------- counting

def meet(a, b):
    """Pairs of places where two rows of sounds, or of words, are the same, by the longest way through both."""
    n, m = len(a), len(b)
    d = np.zeros((n + 1, m + 1), int)
    for i in range(1, n + 1):
        for j in range(1, m + 1):
            d[i, j] = d[i - 1, j - 1] + 1 if a[i - 1] == b[j - 1] else max(d[i - 1, j], d[i, j - 1])
    out, i, j = {}, n, m
    while i and j:
        if a[i - 1] == b[j - 1]:
            i, j = i - 1, j - 1
            out[i] = j
        elif d[i - 1, j] >= d[i, j - 1]:
            i -= 1
        else:
            j -= 1
    return out


# [place] is where the sound stands in the word as it should be said, [spot] where the app has it: none when it took another way of saying the word.
Case = collections.namedtuple("Case", "group who id word place spot sound decided wrong mark alarm sure named heard truth variant misheard grew")


def group_of(item):
    k = item["kind"]
    if k == "learner":
        g = "children" if item["child"] else "adults"
    elif k == "archive":
        g = "natives of the archive" if item["home"] else "Brazilians"
    elif k == "native":
        g = "natives, voice of a child" if item["style"] == "small" else "natives"
    elif k == "marked":
        g = "marked, " + item["source"]
    elif k == "vctk":
        g = "readers, " + item["accent"]
    else:
        g = "voices"
    return g + (", in a room" if item.get("style") == "room" and k != "swap" else "") + (", words of the recogniser" if item.get("heard") else "")


def usual(folders):
    """How often natives of the archive were written with another sound at a place: that is no mistake, and nobody is told so."""
    n, seen = collections.Counter(), collections.defaultdict(collections.Counter)
    for f in folders:
        for i in rows_of(f):
            if i["kind"] == "archive" and i["home"] and "truth" in i and not i.get("heard") and i.get("style") != "room":
                for w, word in enumerate(i["truth"]):
                    for k, (p, q, _, _) in enumerate(word):
                        n[i["piece"], w, k] += 1
                        seen[i["piece"], w, k][q] += 1
    return {(at, q): c / n[at] for at, all_ in seen.items() for q, c in all_.items()}


VOICELESS, VOICED = "0325 030a".split(), ["032c"]


def cases(item, row, at_home):
    """One line for every sound that should have been said: what became of it, and what the judge made of it."""
    g, who = group_of(item), item.get("who", "?")
    ref = [re.sub(r"[^a-z']", "", w) for w in item.get("ref", item["text"]).lower().split()]
    # Natives without marks: whatever is said to them is a false alarm.
    truth = None if item["kind"] in ("native", "vctk") or item.get("home") and "truth" not in item else item["truth"]
    assert truth is None or len(truth) == len(ref), item["id"]
    judged = None if row.get("why") else row["words"]
    pair = {} if judged is None else ({i: i for i in range(len(ref))} if not item.get("heard") and len(judged) == len(ref) else meet(ref, [w["w"] for w in judged]))
    for k, w in enumerate(ref):
        q = judged[pair[k]] if k in pair else None
        s = [t.split() for t in q["sounds"]] if q else []
        added = {int(a.split()[0]) for a in (q or {}).get("added") or []}
        meant = [t[0] for t in s] if truth is None else [G.norm_phone(p) for p in truth[k][0]] if item["kind"] == "learner" else [p for p, *_ in truth[k]]
        if q is not None and not s:
            q = None  # a word that no dictionary has
        if truth is None and q is None:
            yield Case(g, who, item["id"], k, 0, None, "?", False, False, 2.0, False, False, False, None, None, False, False, False)
            continue
        where = meet(meant, [t[0] for t in s])
        for i, p in enumerate(meant):
            j = where.get(i)
            verdict = s[j] if j is not None else None
            # Teachers mark sounds, and none of their marks says that a vowel was added: that alarm is counted apart, neither right nor wrong.
            grew = j is not None and j in added
            alarm = verdict is not None and (not verdict[2].startswith("GOOD") or grew and item["kind"] != "learner")
            sure = alarm and (verdict[2].endswith("!") or grew)
            told = None if verdict is None or verdict[3] == "-" else verdict[3]
            if truth is None:
                mark, wrong, real = 2.0, False, p
            elif item["kind"] == "learner":
                mark, real = truth[k][1][i], None
                wrong = mark < WRONG
            else:
                _, real, marks, more = truth[k][i]
                half = {"Z": VOICELESS, "V": VOICELESS, "S": VOICED}.get(real, [])
                # In marked.py what is only an accent has no answer already; in the archive the natives tell.
                rare = item["kind"] == "marked" or at_home.get(((item["piece"], k, i), real), 0) <= .05
                extra = [v for v in more if v in ("IY", "IH", "EH", "AH")] and (i == len(meant) - 1 and p not in H.VOWELS or i == 0 and p == "S")
                wrong = None if any(m in half for m in marks.split()) or real in ("?", None) else bool(real != p and rare or extra)
                mark = None
            yield Case(g, who, item["id"], k, i, j, p, q is not None, wrong, mark, alarm, sure, alarm and real is not None and told == real, told, real, q is not None and j is None, False, grew)
    if item.get("heard") and judged is not None:
        # Words that nobody said: whatever is told about them is about somebody else's mistake.
        back = {v: k for k, v in pair.items()}
        for j, q in enumerate(judged):
            if j in back:
                continue
            added = {int(a.split()[0]) for a in q.get("added") or []}
            for i, t in enumerate(t.split() for t in q["sounds"]):
                alarm = not t[2].startswith("GOOD") or i in added and item["kind"] != "learner"
                yield Case(g, who, item["id"], j, i, i, t[0], True, False, None, alarm, alarm and t[2].endswith("!"), False, None if t[3] == "-" else t[3], None, False, True, i in added)


def every_case(folders):
    at_home = usual(folders)
    for item, row in H.results(folders):
        if item["kind"] != "swap":
            yield from cases(item, row, at_home)


def interval(num, den, who, rng=np.random.default_rng(3), draws=2000):
    """Share in percent with its interval of 95%, drawing people and not sounds: those of one person are alike."""
    if den.sum() == 0:
        return None
    people, back = np.unique(who, return_inverse=True)
    a, b = np.bincount(back, num, len(people)), np.bincount(back, den, len(people))
    w = rng.multinomial(len(people), np.full(len(people), 1 / len(people)), draws)
    n = w @ b
    s = (w @ a)[n > 0] / n[n > 0]
    return [round(100 * float(v), 1) for v in (a.sum() / b.sum(), *np.quantile(s, (.025, .975)))]


def table(out, folders):
    by = collections.defaultdict(list)
    for c in every_case(folders):
        if not c.misheard:
            by[c.group].append(c)
    R = {}
    for g, cs in by.items():
        who = np.array([c.who for c in cs])
        sound_ = np.array([c.sound for c in cs])
        decided, alarm = np.array([c.decided for c in cs]), np.array([c.alarm for c in cs])
        wrong = np.array([c.wrong is True for c in cs])
        fine = np.array([c.wrong is False for c in cs])
        rows = {}
        for p in ["all"] + sorted(set(sound_) - {"?"}):
            m = np.ones(len(cs), bool) if p == "all" else sound_ == p
            i = lambda x: x[m].astype(float)  # noqa: E731
            rows[p] = {
                "sounds": int(m.sum()), "decided": int((m & decided).sum()), "wrong": int((m & wrong).sum()), "found": int((m & wrong & alarm).sum()), "fine": int((m & fine & decided).sum()), "false alarms": int((m & fine & alarm).sum()),
                "found %": interval(i(wrong & alarm), i(wrong), who[m]), "false alarms %": interval(i(fine & alarm), i(fine & decided), who[m]),
                "precision %": interval(i(wrong & alarm), i((wrong | fine) & alarm), who[m]), "coverage %": interval(i(decided), np.ones(int(m.sum())), who[m]),
            }
        R[g] = {"people": len(set(who)), "sounds": rows}
    json.dump(R, open(out, "w"), indent=1)
    show = lambda v: "      -          " if v is None else f"{v[0]:5.1f} [{v[1]:5.1f} {v[2]:5.1f}]"  # noqa: E731
    for g, r in sorted(R.items()):
        print(f"\n{g}: {r['people']} people")
        print("sound  sounds  wrong found |    found %           | fine  false |  false alarms %     |  precision %        | coverage %")
        for p, v in sorted(r["sounds"].items(), key=lambda t: (t[0] != "all", -t[1]["wrong"], -t[1]["false alarms"])):
            print(f"{p:5s} {v['sounds']:6d} {v['wrong']:6d} {v['found']:5d} | {show(v['found %'])} | {v['fine']:6d} {v['false alarms']:5d} | {show(v['false alarms %'])} | {show(v['precision %'])} | {show(v['coverage %'])}")
    return R


def kinds(out, folders):
    """Every alarm in one of four drawers. The first that fits:
      words   it is about a word that was not said: the recogniser wrote another one
      real    who listened wrote it down as well (teachers under 0.75, phoneticians another sound)
      noise   the sound is fine, and the same recording without the noise of the room raises no alarm there
      accent  the sound is fine for who listened, or a native said it, and it was marked in silence too
    """
    by = collections.defaultdict(list)
    for c in every_case(folders):
        by[c.group].append(c)
    calm = {}
    twins = {}
    for f in folders:
        for i in rows_of(f):
            twins[i["id"]] = i.get("twin")
    for cs in by.values():
        for c in cs:
            if not c.misheard:
                calm[c.id, c.word, c.place] = c.alarm
    R = {}
    for g, cs in sorted(by.items()):
        if g == "voices":
            continue
        n = collections.Counter()
        for c in cs:
            n["sounds"] += 1
            n["wrong"] += c.wrong is True
            n["wrong, not judged"] += c.wrong is True and not c.decided
            n["wrong, taken for fine"] += c.wrong is True and c.decided and not c.alarm
            n["doubtful for who listened"] += c.wrong is None
            n["added vowels, about which teachers say nothing"] += c.grew and not c.alarm
            if not c.alarm:
                continue
            n["alarms"] += 1
            n["sure alarms"] += c.sure
            before = "room" in g and calm.get((twins.get(c.id), c.word, c.place))
            # The natives of the older exam were in the room first, and their quiet twins came later.
            if "room" in g and twins.get(c.id) is None:
                back = [i for i, t in twins.items() if t == c.id]
                before = any(calm.get((i, c.word, c.place)) for i in back)
            kind = "words" if c.misheard else "real" if c.wrong else "doubtful" if c.wrong is None else "noise" if "room" in g and not before else "accent"
            n[kind] += 1
            n[kind + ", sure"] += c.sure
            if kind == "accent" and c.mark is not None and c.mark < OFF:
                n["accent, which the teachers called strong"] += 1
        R[g] = {**{k: int(v) for k, v in n.items()}, "people": len({c.who for c in cs})}
        a = max(n["alarms"], 1)
        print(f"{g:44s} {n['sounds']:7d} sounds, {n['alarms']:5d} alarms: real {n['real']:5d} ({100 * n['real'] / a:3.0f}%), accent {n['accent']:5d} ({100 * n['accent'] / a:3.0f}%), noise {n['noise']:5d} ({100 * n['noise'] / a:3.0f}%), "
              f"words {n['words']:5d} ({100 * n['words'] / a:3.0f}%), doubtful {n['doubtful']:3d}, added vowels nobody marked {n['added vowels, about which teachers say nothing']:4d} | wrong sounds {n['wrong']}: taken for fine {n['wrong, taken for fine']}, not judged {n['wrong, not judged']}")
    json.dump(R, open(out, "w"), indent=1)
    return R


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "frozen":
        frozen(a[1] if len(a) > 1 else None)
    elif a[0] == "archive":
        archive(a[1], a[2], a[3], int(a[4]), int(a[5]))
    else:
        {"room": room, "quiet": quiet, "heard": heard, "keep": lambda o, *f: keep(o, f), "same": lambda k, *f: same(k, f), "table": lambda o, *f: table(o, f), "kinds": lambda o, *f: kinds(o, f)}[a[0]](*a[1:])
