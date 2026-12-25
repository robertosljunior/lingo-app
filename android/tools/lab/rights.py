"""May this recording teach, and is nobody on both sides? The guard of every network that learns from speech here (P1-03).

usage: python rights.py check <folder with list.jsonl...>          the proof: who, which session and which sentence is where. Ends with 1 when something crosses
       python rights.py reserve <folder with list.jsonl...>        writes the sentences of the exams down, as short numbers, in data/reserved.txt.gz
       python rights.py items <out.tsv> <folder...>                the list itself: one line for each recording, with origin, licence and place

The sources, their licences and whether they may teach are in data/speech_sources.json. What is not there does not exist, and what may not teach is
refused as soon as it stands anywhere but in an exam. Some may teach only what is not for sale: then the network says so, see [not_for_sale]. inner.py asks this file before it learns anything, and learns nothing when the answer is no.

Four things may never cross from the recordings that teach to those that judge: a person, a session, a sentence of the exam, and anything of the pilot
with Brazilians (docs/android-next/piloto-pt-br.md), which is an exam from its first day to its last and may not even be in the same folder.
A voice that was made from a reader is that reader: LibriTTS-R and LibriSpeech count them with the same numbers, and data/libritts_readers.txt says
which reader each voice of Piper was made from (from the file that comes with it, en_US-libritts_r-medium.onnx.json).
"""
from __future__ import annotations

import collections
import gzip
import hashlib
import json
import os
import re
import sys

HERE = os.path.dirname(os.path.abspath(__file__))
with open(os.path.join(HERE, "data", "speech_sources.json"), encoding="utf8") as _f:
    SOURCES = json.load(_f)
RESERVED = os.path.join(HERE, "data", "reserved.txt.gz")

with open(os.path.join(HERE, "data", "libritts_readers.txt"), encoding="utf8") as _f:
    READERS = _f.read().split()

# The reader behind each voice of Piper en_GB vctk, from the file that comes with it (en_GB-vctk-medium.onnx.json).
with open(os.path.join(HERE, "data", "vctk_voices.txt"), encoding="utf8") as _f:
    VOICES = _f.read().split()

# What tools/pilot writes into every folder it owns, and how it calls people and recordings.
PILOT = "PILOTO.json"
PILOT_NAMES = re.compile(r"(?i)pilot|(^|[^a-z0-9])P\d\d([^0-9]|$)")

Item = collections.namedtuple("Item", "id source part side person session sentence speech noise style folder")


class Refused(SystemExit):
    """Nothing is taught with this."""


def plain(text):
    return " ".join(re.findall(r"[a-z]+(?:'[a-z]+)*", text.lower().replace("’", "'")))


def number(sentence):
    return hashlib.sha256(plain(sentence).encode()).hexdigest()[:10]


def pilot_sentences():
    """What everybody will read in the pilot: nobody may have taught it before."""
    with open(os.path.join(HERE, "..", "pilot", "sentences.tsv"), encoding="utf8") as f:
        return [l.rstrip().split("\t")[1] for l in f if l.strip() and not l.startswith("#")]


def pilot_above(folder):
    """The pilot marks its folders. Whoever works inside one, or around one, is stopped."""
    at = os.path.abspath(folder)
    for _, _, files in os.walk(at):
        if PILOT in files:
            return True
    while True:
        if os.path.exists(os.path.join(at, PILOT)):
            return True
        up = os.path.dirname(at)
        if up == at:
            return False
        at = up


def source_of(row):
    """(source, person, session) of a line of list.jsonl; the lists are written by habits.py and judge.py."""
    kind, who = row.get("kind"), str(row.get("who") or "?")
    if kind == "learner":
        return "speechocean762", f"speechocean762 {who}", f"speechocean762 {who}"
    if kind == "native":
        return "librispeech", f"librivox {who}", f"librivox {who} {row.get('session', '')}".strip()
    if kind == "swap":
        # A voice is always the same person, whatever it says; every sentence is a session of its own.
        if row.get("voice") == "british":
            return "piper-vctk", f"vctk {VOICES[int(who)] if who.isdigit() and int(who) < len(VOICES) else '?'}", None
        return "piper-libritts", f"librivox {READERS[int(who)] if who.isdigit() and int(who) < len(READERS) else '?'}", None
    if kind == "archive":
        return "speech-accent-archive", f"archive {who}", f"archive {who}"
    if kind == "vctk":
        return "vctk", f"vctk {who}", None
    if kind == "marked":
        return row.get("source"), f"{row.get('source')} {who}", None
    return row.get("source"), who, row.get("session")


def items(folders):
    for f in folders:
        if pilot_above(f):
            raise Refused(f"{f} belongs to the pilot with Brazilians: it is an exam, and never teaches")
        with open(os.path.join(f, "list.jsonl"), encoding="utf8") as lines:
            rows = [json.loads(l) for l in lines]
        for r in rows:
            source, person, session = source_of(r)
            part = r.get("part", "all")
            s = SOURCES.get(source)
            yield Item(r["id"], source, part, (s or {}).get("parts", {}).get(part), person, session, r.get("ref", r["text"]), (s or {}).get("speech"), (s or {}).get("noise"), r.get("style"), f)


def reserved():
    if not os.path.exists(RESERVED):
        return set()
    with gzip.open(RESERVED) as f:
        return set(f.read().decode().split())


def not_for_sale(all_):
    """The sources whose licence travels with whatever they teach. A network that heard one of them is no part of anything with a price, and it is not published
    without the owner saying so; an empty list binds nobody."""
    return sorted({f"{i.source}, {SOURCES[i.source]['licence']}" for i in all_ if i.side == "dev" and SOURCES.get(i.source, {}).get("only what is not for sale")})


def wrong(all_, exam_sentences=None):
    """Every reason not to teach with this, in plain words; an empty list is the permission."""
    out = []
    say = lambda what, i: out.append(f"{i.id}: {what}")  # noqa: E731
    kept = reserved() if exam_sentences is None else exam_sentences
    sides = {k: collections.defaultdict(set) for k in ("person", "session", "sentence")}
    for i in all_:
        s = SOURCES.get(i.source)
        if PILOT_NAMES.search(f"{i.id} {i.source} {i.person}"):
            say("a name of the pilot with Brazilians", i)
        if s is None:
            say(f"nobody wrote down where “{i.source}” comes from", i)
            continue
        for need in ("from", "licence", "consent", "speech", "noise"):
            if not s.get(need):
                say(f"{i.source} has no {need}", i)
        if i.side is None:
            say(f"{i.source} has no part “{i.part}”", i)
            continue
        if i.side == "dev" and not s["may teach"]:
            say(f"{i.source} may not teach ({s['licence']})", i)
        if i.person.endswith("?"):
            say("nobody knows who speaks", i)
        if i.side == "dev" and number(i.sentence) in kept:
            say(f"a sentence of the exam: “{plain(i.sentence)}”", i)
        sides["person"][i.person].add(i.side)
        if i.session:
            sides["session"][i.session].add(i.side)
        sides["sentence"][plain(i.sentence)].add(i.side)
    for what, m in sides.items():
        for k, v in m.items():
            if len(v) > 1:
                out.append(f"{what} “{k}” is on both sides")
    return out


def permitted(folders, clean=False):
    """
    The recordings that may teach, or no way on. With [clean], those that say a sentence of the exam are left out first and counted: that is no fault
    of anybody, two people may read the same sentence.
    """
    all_ = list(items(folders))
    left = 0
    if clean:
        kept = reserved()
        if not kept:
            raise Refused("the sentences of the exams were never written down (rights.py reserve)")
        n = len(all_)
        all_ = [i for i in all_ if i.side != "dev" or number(i.sentence) not in kept]
        left = n - len(all_)
    bad = wrong(all_)
    if any(i.side != "dev" for i in all_):
        bad.append("recordings of an exam among those that teach")
    if bad:
        raise Refused("nothing is taught with this:\n" + "\n".join(bad[:20]) + (f"\nand {len(bad) - 20} more" if len(bad) > 20 else ""))
    return all_, left


def apart(teach, judge):
    """For one turn of a cross check: whoever judges was never heard while learning. Names what crosses."""
    out = []
    for what in ("person", "session", "sentence"):
        get = (lambda i: plain(i.sentence)) if what == "sentence" else (lambda i: getattr(i, what))  # noqa: B023
        both = ({get(i) for i in teach} & {get(i) for i in judge}) - {None}
        if both:
            out.append(f"{len(both)} {what}s on both sides, such as “{sorted(both)[0]}”")
    return out


def proof(all_):
    """What stands where, and how much of it is on both sides: a table of zeros is the proof."""
    n = collections.defaultdict(lambda: [0, set(), set(), set()])
    for i in all_:
        r = n[i.source, i.part, i.side]
        r[0] += 1
        r[1].add(i.person), r[2].add(i.session), r[3].add(plain(i.sentence))
    print(f"{'source':22s} {'part':11s} {'side':5s} {'licence':17s} {'teach?':6s} recordings people sentences")
    for (s, p, side), (k, people, _, sentences) in sorted(n.items(), key=str):
        about = SOURCES.get(s, {})
        print(f"{str(s):22s} {str(p):11s} {str(side):5s} {about.get('licence', '?'):17s} {'yes' if about.get('may teach') else 'no':6s} {k:10d} {len(people):6d} {len(sentences):9d}")
    dev, exam = [i for i in all_ if i.side == "dev"], [i for i in all_ if i.side == "exam"]
    if dev and exam:
        for what, get in (("people", lambda i: i.person), ("sessions", lambda i: i.session), ("sentences", lambda i: plain(i.sentence))):
            a, b = {get(i) for i in dev} - {None}, {get(i) for i in exam} - {None}
            print(f"{what:9s} teach {len(a):6d}, judge {len(b):6d}, on both sides {len(a & b)}")


def main():
    a = sys.argv[1:]
    if a[0] == "reserve":
        all_ = [i for i in items(a[1:]) if i.side == "exam"]
        lines = sorted({number(t) for t in [i.sentence for i in all_] + pilot_sentences()})
        with open(RESERVED, "wb") as f:
            f.write(gzip.compress(("\n".join(lines) + "\n").encode(), 9, mtime=0))
        return print(len(lines), "different sentences are reserved: those of", len(all_), "recordings of the exams, and those of the pilot")
    if a[0] == "items":
        with open(a[1], "w", encoding="utf8", newline="\n") as f:
            f.write("\t".join(Item._fields[:-1]) + "\tlicence\tmay teach\n")
            for i in items(a[2:]):
                s = SOURCES.get(i.source, {})
                f.write("\t".join(str(v) for v in i[:-1]) + f"\t{s.get('licence')}\t{'yes' if s.get('may teach') else 'no'}\n")
        return None
    all_ = list(items(a[1:]))
    proof(all_)
    bad = wrong(all_)
    print("\n".join(bad[:40]) + (f"\nand {len(bad) - 40} more" if len(bad) > 40 else "") if bad else "nothing crosses, and everything that teaches may")
    sys.exit(bool(bad))


if __name__ == "__main__":
    main()
