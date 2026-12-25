"""Is an "uh" taken for the vowel that Portuguese adds to a word? Asked of people who talk, in the AMI meetings (P1-05).

usage: python thinking.py cut <notes> <out folder> <shard.parquet...>      pieces of talk, each with the text as if nobody had said "uh"
       python thinking.py read <out.json> <folder...>                      what the judge told there, and what it would tell with another limit

"I kept, uh … the key", and the text is "I kept the key": that is what a recogniser writes, and what a page asks for. Whatever the judge says there about a
vowel after "kept" is wrong. "I kept-i the key" is another matter: that vowel is short, and it is the learner's. How long is long?

The notes are ami_public_manual_1.6.2.zip (or ami_manual_1.6.1.tar.gz of openslr.org/16): every word and every "uh" with its beginning and its end. The
sound is huggingface.co/datasets/edinburghcstr/ami, the same corpus cut into utterances, each speaker with a microphone of their own. Both CC BY 4.0.

Four kinds of pieces: an "uh" before a silence, an "uh" that runs into the next word, a silence without an "uh", and plain words. And because natives talk
there: of how many of their words would the app tell them something, and of how many when natives read?
"""
from __future__ import annotations

import collections
import io
import json
import os
import re
import sys
import tarfile
import xml.etree.ElementTree as ET
import zipfile

import numpy as np

RATE = 16000
UH = re.compile(r"^(uh+|er+|ah+|eh+|um+|erm+|uhm+)$", re.I)
WORD = re.compile(r"^[A-Za-z]+(?:'[A-Za-z]+)?$")
# Only a word that ends in a consonant can be given a vowel. "The" and "me" end in E as well: those are no such words.
CONSONANT = re.compile(r"([bcdfgkmnpqstvxz]|ch|sh|ll|[aeiou]l|[aeiou][bcdfgkmnpstvz]e)$", re.I)
PAUSE = .25
# How many of each kind out of every shard; of the first all there are, because they are few.
MANY = {"uh, silence": 999, "uh, and on": 24, "silence": 24, "plain": 12}
LIMITS = (80, 100, 120, 140, 160, 180, 200, 250, 300, 9999)

Token = collections.namedtuple("Token", "start end text uh fine")


def notes(path):
    """name -> bytes of every file of the notes, whatever they are packed in."""
    if zipfile.is_zipfile(path):
        z = zipfile.ZipFile(path)
        return {n: (lambda n=n: z.read(n)) for n in z.namelist()}
    t = tarfile.open(path)
    return {m.name: (lambda m=m: t.extractfile(m).read()) for m in t.getmembers() if m.isfile()}


def plainly(e):
    return {k.split("}")[-1]: v for k, v in e.attrib.items()}


def meetings(path):
    """(meeting, person) -> words in the order they were said; person -> mother tongue."""
    files, said, tongue, seat = notes(path), {}, {}, {}
    for n, read in files.items():
        if n.endswith("participants.xml"):
            for p in ET.fromstring(read()).iter():
                a = plainly(p)
                if "native_language" in a:
                    tongue[a.get("global_name") or a.get("id")] = a["native_language"]
        if n.endswith("corpusResources/meetings.xml"):
            for m in ET.fromstring(read()):
                for s in m:
                    seat[plainly(m).get("observation"), plainly(s).get("nxt_agent")] = plainly(s).get("global_name")
    for n, read in files.items():
        m = re.search(r"words/([^/]+)\.([A-Z])\.words\.xml$", n)
        if not m or (m[1], m[2]) not in seat:
            continue
        words = []
        for e in ET.fromstring(read()):
            a = plainly(e)
            if e.tag.split("}")[-1] != "w" or "starttime" not in a or "endtime" not in a or a.get("punc") == "true":
                continue
            t = (e.text or "").strip()
            words.append(Token(float(a["starttime"]), float(a["endtime"]), t, bool(UH.match(t)), a.get("trunc") != "true" and bool(WORD.match(t))))
        said[m[1], seat[m[1], m[2]]] = sorted(words)
    return said, tongue


def around(w, left, right):
    """Up to five words before a place and four after it, as long as they are words and nobody stops between them."""
    a = left
    while a > 0 and left - a < 4 and w[a - 1].fine and not w[a - 1].uh and w[a].start - w[a - 1].end < PAUSE:
        a -= 1
    b = right
    while b + 1 < len(w) and b - right < 3 and w[b + 1].fine and not w[b + 1].uh and w[b + 1].start - w[b].end < PAUSE:
        b += 1
    return a, b


def places(w):
    """(kind, the word before, the word after, the "uh" or none)"""
    for i in range(len(w) - 1):
        if not w[i].fine or w[i].uh or not CONSONANT.search(w[i].text):
            continue
        n = w[i + 1]
        if n.uh and n.start - w[i].end < PAUSE and i + 2 < len(w) and w[i + 2].fine and not w[i + 2].uh:
            gap = w[i + 2].start - n.end
            if PAUSE <= gap < 1.5:
                yield "uh, silence", i, i + 2, n
            elif gap < .1:
                yield "uh, and on", i, i + 2, n
        elif n.fine and not n.uh:
            gap = n.start - w[i].end
            if PAUSE <= gap < 1.5:
                yield "silence", i, i + 1, None
            elif gap < .05:
                yield "plain", i, i + 1, None


def cut(path, out, shards):
    import pyarrow.parquet as pq
    import soundfile as sf
    from scipy.signal import resample_poly
    said, tongue = meetings(path)
    os.makedirs(out, exist_ok=True)
    count = collections.Counter()
    with open(os.path.join(out, "list.jsonl"), "w", encoding="utf8") as lines:
        for shard in shards:
            name = os.path.basename(shard).split("-of-")[0]
            found, rng = collections.defaultdict(list), np.random.default_rng(sum(map(ord, name)))
            for batch in pq.ParquetFile(shard).iter_batches(batch_size=128):
                for row in batch.to_pylist():
                    begin, end = row["begin_time"], row["end_time"]
                    w = [t for t in said.get((row["meeting_id"], row["speaker_id"]), []) if t.start >= begin - .06 and t.end <= end + .06]
                    for kind, i, j, uh in places(w):
                        a, b = around(w, i, j)
                        if b - a - (uh is not None) < 3:
                            continue  # fewer than four words tell too little about where each of them is
                        found[kind].append((row, begin, w[a:i + 1], w[j:b + 1], uh))
            for kind, all_ in found.items():
                for k in sorted(rng.permutation(len(all_))[:MANY[kind]]):
                    row, begin, before, after, uh = all_[k]
                    x, rate = sf.read(io.BytesIO(row["audio"]["bytes"]), dtype="float32", always_2d=True)
                    count[f"{rate} Hz, {x.shape[1]} channels"] += 1
                    x = x.mean(1) if rate == RATE else resample_poly(x.mean(1), RATE, rate).astype(np.float32)
                    piece = x[max(0, int((before[0].start - begin - .12) * RATE)):int((after[-1].end - begin + .15) * RATE)]
                    if len(piece) < RATE // 2 or np.abs(piece).max() < .01:
                        continue
                    id_ = f"talk-{name}-{count['all']:04d}"
                    sf.write(os.path.join(out, id_ + ".wav"), piece / max(1, np.abs(piece).max() / .95), RATE, subtype="PCM_16")
                    lines.write(json.dumps({"id": id_, "wav": id_ + ".wav", "text": " ".join(t.text.lower() if t.text != "I" and not t.text.startswith("I'") else t.text for t in before + after), "kind": "talk", "source": "ami",
                                            "who": f"ami {row['speaker_id']}", "session": f"ami {row['meeting_id']}", "tongue": tongue.get(row["speaker_id"]) or "?", "what": kind, "at": len(before) - 1, "uh": uh and uh.text.lower(),
                                            "length": uh and round(1000 * (uh.end - uh.start)), "gap": round(1000 * (after[0].start - (uh or before[-1]).end))}) + "\n")
                    count["all"] += 1
                    count[kind] += 1
            print(name, dict(count), flush=True)


def wanted(folder):
    with open(os.path.join(folder, "list.jsonl"), encoding="utf8") as f:
        items = {r["id"]: r for r in map(json.loads, f)}
    with open(os.path.join(folder, "heard.jsonl"), encoding="utf8") as f:
        for r in map(json.loads, f):
            yield items[r["id"]], r


Vowel = collections.namedtuple("Vowel", "place vowel near held quiet before")


def suspects(word):
    """Each vowel that nobody asked for: how near it stood, for how long it was held, how far the next sound was, in milliseconds; and whether it stood before the word."""
    return [Vowel(int(k), v, int(n), int(h), int(q), k == "0" and len(word["sounds"]) > 1) for k, v, n, h, q in (s.split() for s in word.get("lasts") or [])]


def told(s, limit):
    """As PronunciationAssessor.attached has it: the length is only asked of an "uh" or "eh" after a word."""
    return s.near < 1000 * PAUSE and (s.before or s.vowel not in ("AH", "EH") or s.held < limit)


def interval(part, whole, who, draws=2000):
    """Share in percent with its interval of 95%, drawing people."""
    people, back = np.unique(who, return_inverse=True)
    a, b = np.bincount(back, part, len(people)), np.bincount(back, whole, len(people))
    w = np.random.default_rng(0).multinomial(len(people), np.full(len(people), 1 / len(people)), draws)
    return [round(100 * float(x), 2) for x in (a.sum() / b.sum(), *np.quantile((w @ a) / np.maximum(w @ b, 1), (.025, .975)))]


def blamed(rows, res):
    """Of how many words somebody would be told something: as the judge has it, without what is said in passing (InPassing.kt), and only where it is sure."""
    rules = {"as judged": lambda w, s: True, "little words only when sure": lambda w, s: s.endswith("!") or not w["little"], "all words only when sure": lambda w, s: s.endswith("!")}
    some = collections.defaultdict(list)
    for item, row in rows:
        if row.get("why") or item.get("child") or item["kind"] == "learner":
            continue
        talk = item["kind"] == "talk"
        group = ("talking, " + ("natives" if item["tongue"] == "English" else "others")) if talk else "reading, natives"
        for w in row["words"][1:-1] if talk else row["words"]:  # the cut goes through the neighbours of a piece
            some[group].append((item["who"], *(any(rule(w, s) for s in w["said"]) for rule in rules.values())))
    print("\nof each hundred words, about how many something would be told:")
    for group, words in sorted(some.items()):
        who, ones = np.array([w[0] for w in words]), np.ones(len(words))
        r = {name: interval(np.array([w[k + 1] for w in words], float), ones, who) for k, name in enumerate(rules)}
        res["words told about"] = {**res.get("words told about", {}), group: {"words": len(words), "people": len(set(who)), **r}}
        print(f"{group:20s} {len(words):6d} words of {len(set(who)):3d} people: " + ", ".join(f"{name} {v[0]} [{v[1]} to {v[2]}]" for name, v in r.items()))


def read(out, folders):
    groups, vowels, res, every = collections.defaultdict(list), collections.defaultdict(list), {}, []
    for f in folders:
        for item, row in wanted(f):
            every.append((item, row))
            kind = {"learner": "read aloud by " + ("children" if item.get("child") else "adults"), "native": "read aloud by natives"}.get(item["kind"]) or item["what"] + (", natives" if item["tongue"] == "English" else ", others")
            if row.get("why"):
                groups[kind].append((item, None, []))
                continue
            # A piece was cut out of a longer sentence: what is heard before its first word and after its last one belongs to the neighbours.
            last = len(row["words"]) - 1
            edge = lambda w, s: item["kind"] == "talk" and (w == 0 and s.before or w == last and not s.before)  # noqa: B023, E731
            here = [s for w, word in enumerate(row["words"]) for s in suspects(word) if not edge(w, s) and (item["kind"] != "talk" or item["what"] == "plain" or w - item["at"] in (0, 1))]
            groups[kind].append((item, last if item["kind"] == "talk" else last + 1, here))
            vowels[kind] += here
    print("of each hundred places, at how many a vowel would be told of, if an uh after a word counted when it was held for less than so many milliseconds:")
    print(f"{'':28s} {'places':>7s} {'refused':>7s} | " + " ".join(f"{l if l < 9999 else 'any':>6}" for l in LIMITS))
    for kind, rows in sorted(groups.items()):
        judged = [r for r in rows if r[1]]
        talk = not kind.startswith("read aloud")
        n = len(judged) if talk and not kind.startswith("plain") else sum(r[1] for r in judged)  # one place in a piece, or as many as there are words
        share = [100 * sum(any(told(s, l) for s in r[2]) if talk and not kind.startswith("plain") else sum(told(s, l) for s in r[2]) for r in judged) / max(n, 1) for l in LIMITS]
        res[kind] = {"places": n, "refused": len(rows) - len(judged), "told %": dict(zip(map(str, LIMITS), [round(s, 2) for s in share])), "people": len({r[0].get("who") for r in rows})}
        print(f"{kind:28s} {n:7d} {len(rows) - len(judged):7d} | " + " ".join(f"{s:6.2f}" for s in share))
    print("\nfor how long those vowels were held, 10/25/50/75/90%, and which ones they were:")
    for kind, v in sorted(vowels.items()):
        for where, before in (("after a word", False), ("before one", True)):
            near = [s for s in v if s.near < 1000 * PAUSE and s.before == before]
            if near:
                res[kind].setdefault("held", {})[where] = held = [int(x) for x in np.percentile([s.held for s in near], (10, 25, 50, 75, 90))]
                print(f"{kind:28s} {len(near):5d} {where:12s}: {held}; {dict(collections.Counter(s.vowel for s in near).most_common())}")
    print("\nthe length by the notes and as it was measured here:")
    pairs = [(item["length"], s.held) for kind, rows in groups.items() if kind.startswith("uh") for item, _, here in rows for s in here if told(s, 9999)]
    if len(pairs) > 2:
        a = np.array(pairs, float)
        print(f"{len(a)} of them; median {np.median(a[:, 0]):.0f} and {np.median(a[:, 1]):.0f} ms, correlation {np.corrcoef(a.T)[0, 1]:.2f}")
    blamed(every, res)
    with open(out, "w", encoding="utf8", newline="\n") as f:
        json.dump(res, f, indent=1)


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "cut":
        cut(a[1], a[2], a[3:])
    else:
        read(a[1], a[2:])
