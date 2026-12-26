"""Does the app hear that a word was read letter by letter, "walk" with its L and "author" with an "au"? And does it leave alone whoever did not?

usage: python misread.py voices <piper dir> <lexicon.bin> <sentences.bin> <misread.txt> <out dir> <fit|check> <shard> <shards>
       python misread.py decide <out.json> <results...>             the limits, set by those who may
       python misread.py check  <misread.json> <results...>         what they find and whom they accuse, among people, voices and sentences that had no say
       python misread.py marked <misread.json> <results...>         the same in learners whose sounds phoneticians wrote down. Only for the lab: CC BY-NC

After the strong syllable nothing costs Brazilians more words than reading what is written (docs/android-next/pos-0.5/erros-de-brasileiros.md), and no mark of
single sounds shows it: the L of "walk" is a good L. For every word of tools/content/build_misread.py the app hears the sentence once more with the word as it
would be read, and asks the second ear about the sound that gives it away (core/…/speech/Misreadings.kt). A results dir is one of habits.py.

Who decides
  slips    American voices that read one word of a sentence the wrong way (LibriTTS-R, CC BY 4.0): even speakers and sentences to set, odd ones to check
  right    the same sentences by the same voices, as they should be
  natives  29 readers of VCTK and LibriSpeech dev-clean to set; the 28 readers of VCTK kept for exams and test-clean to check

The rules, written before the first result
  1. Each way of misreading has a limit of its own, and its own balance of the two ears, where at least 20 slips and 60 sayings of natives are there.
     The others share one with all ways of their kind, a sound more or another sound, for which the same holds.
  2. At the limit no more than 1 of 100 sayings of natives is accused, all together and in each family of accents with 60 sayings or more, and no more than
     3 of 100 of the voices that read well. "Sure" is where that is 1 of 400 and 1 of 100. Counted on the safe side, as habits.py does.
  3. What finds less than a third of its slips at that price is not told at all.
  4. (Added after the first look at learners, before the check.) Only what somebody has counted in Brazilians is told: the number stands with the trap in
     SpellingTraps.kt. In L2-ARCTIC and EpaDB 6 of 154 good sayings of "know", "knee" and "knew" were accused of a K. Among people of whom half do it, such
     an alarm is right nearly always; of a K before "know" nobody has ever told in a Brazilian, and there it would nearly always be wrong.
  5. Checked once, and once more after a review: the app is only sure now when the second ear hears that very sound best, which can only take warnings away.
     A way stays when natives who had no say are accused in no more than 2 of 100 sayings and at least a third of the slips is found; the ways
     that share a limit are checked together.
"""
from __future__ import annotations

import collections
import glob
import gzip
import json
import os
import random
import re
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import accents as A  # noqa: E402
import habits as H  # noqa: E402
import judge as J  # noqa: E402
import rights as R  # noqa: E402

MOST, SURE = (.01, .03), (.0025, .01)  # natives, voices that read well
LEAST, SLIPS, SAYINGS = 1 / 3, 20, 60


def ways(path):
    """word -> [(trap, added, place, sound)]"""
    out = collections.defaultdict(list)
    for l in open(path, encoding="utf8").read().splitlines():
        w, trap, how, _ = l.split("\t")
        place, sound = how.split(" ")
        out[w].append((trap, place[0] == "+", int(place[1:]), sound))
    return out


def counted():
    """The traps of which somebody has counted how often Brazilians walk into them."""
    s = open(os.path.join(HERE, "..", "..", "core", "src", "main", "kotlin", "app", "lingo", "core", "speech", "SpellingTraps.kt"), encoding="utf8").read()
    texts = r'"(?:[^"\\]|\\.)*"'
    return {m.group(1) for m in re.finditer(r'\n +Trap\(\s*"([^"]+)", ' + texts + ", " + texts + r", (\d+|null),", s) if m.group(2) != "null"}


def voices(folder, lexpath, bank, table, out, part, shard, shards):
    import sherpa_onnx as so
    from scipy.signal import resample_poly
    full, traps = H.spelled(lexpath), ways(table)
    say = {w: "".join(H.say_american(v[0], w in H.SMALL)) for w, v in full.items()}
    sents = [l.split("\t")[5] for l in gzip.open(bank).read().decode().splitlines() if not l.startswith("#")]
    where = collections.defaultdict(list)
    for i, s in enumerate(sents):
        w = re.findall(r"[a-z]+(?:'[a-z]+)?", s.lower())
        if i % 2 == (part == "check") and 4 <= len(w) <= 9 and all(x in say for x in w):
            for k, q in enumerate(w):
                if q in traps:
                    where[q].append((w, k))
    todo = [(q, way) for q in sorted(traps) for way in traps[q]][shard::shards]
    rng, jobs, extra = random.Random(f"misread {part} {shard}"), [], []
    for q, (trap, added, at, sound) in todo:
        ph = [list(x) for x in full[q][0]]
        new = ph[:at] + [[sound, (0 if sound in H.VOWELS else -1) if added else ph[at][1]]] + ph[at + (not added):]
        fake = "zq" + "".join(chr(97 + (len(extra) // 26 ** e) % 26) for e in range(3))
        extra.append(f"{fake} || {' '.join(''.join(H.say_american(new, q in H.SMALL)))}")
        for w, k in rng.sample(where[q], min(2, len(where[q]))):
            jobs.append((trap, sound, w, k, at, fake))
    mine = os.path.join(folder, f"lexicon-misread-{part}-{shard}.txt")
    used = sorted({q for j in jobs for q in j[2]})
    open(mine, "w", encoding="utf8").write("\n".join([f"{q} || {' '.join(say[q])}" for q in used] + extra) + "\n")
    tts = so.OfflineTts(so.OfflineTtsConfig(model=so.OfflineTtsModelConfig(num_threads=os.cpu_count() or 2, vits=so.OfflineTtsVitsModelConfig(
        model=glob.glob(os.path.join(folder, "*.onnx"))[0], tokens=os.path.join(folder, "tokens.txt"), lexicon=mine))))
    speakers = [i for i in range(tts.num_speakers) if i % 2 == (part == "check")]
    shelf = H.Shelf(out)
    for n, (trap, sound, w, k, at, fake) in enumerate(jobs):
        sid, disturbed = rng.choice(speakers), rng.random() < .5
        for good in (True, False):
            o = tts.generate(" ".join(w if good else w[:k] + [fake] + w[k + 1:]) + ".", sid=sid, speed=rng.uniform(.85, 1.05))
            x = resample_poly(np.asarray(o.samples, np.float64), 16000 // 50, o.sample_rate // 50)
            if disturbed:
                x = H.room(x, np.random.default_rng(n))
            shelf.add(x, " ".join(w), kind="swap", voice="american", good=good, habit=f"{trap}>{sound}@READ", little=False, word=k, place=at, style="room" if disturbed else "clean", who=str(sid), part=part)
    shelf.close()
    print(len(jobs), "slips of", len(todo), "ways")


# ---------------------------------------------------------------------------------- what was heard

Seen = collections.namedtuple("Seen", "way added group who gain new old word sure", defaults=(None,))


def seen(folders, fine=None):
    """Every word that could have been misread, once for each way: who spoke, and what speaks for it."""
    added = {(t, s): a for v in ways(os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "misread.txt")).values() for t, a, _, s in v}
    for f in folders:
        for item, row in H.results([f]):
            k = item["kind"]
            if fine is not None and (f, item["id"]) not in fine or row.get("why") or len(row["words"]) != len(item["text"].split()) or k == "native" and item["style"] != "clean":
                continue
            for n, w in enumerate(row["words"]):
                for r in w.get("read") or []:
                    trap, sound, gain, new, old = r.split()
                    way = trap.replace("_", " "), sound
                    if k == "swap":
                        if not item["good"] and (n != item["word"] or item["habit"] != f"{way[0]}>{way[1]}@READ"):
                            continue
                        g = "right" if item["good"] else "slips"
                    elif k in ("vctk", "native"):
                        g = "LibriSpeech" if k == "native" else A.KIN[item["accent"]]
                    else:
                        g = k
                    # What the app itself is sure of, when it wrote that down: more than the balance of the two sounds, see Misreadings.kt.
                    yield Seen(way, added[way], g, f"{k} {item['who']}", float(gain), float(new), float(old), w["w"], w["readAs"] == f"{trap} {sound}!" if w.get("readAs") else None)


def values(rows, w, f):
    a = np.array([(r.gain, r.new, r.old) for r in rows], float).reshape(-1, 3)
    return a[:, 0] + w * np.log((np.exp(a[:, 1]) + f) / (np.exp(a[:, 2]) + f))


def lowest(slips, right, homes, w, f, most):
    """The lowest limit at which natives, every family of them, and the voices that read well stay below their ceilings."""
    all_ = [r for v in homes.values() for r in v]
    t = np.unique(np.r_[values(slips, w, f), values(all_, w, f)])
    t = np.r_[t, t[-1] + 2, t[-1] + 5]
    worst = np.max([H.smooth(values(v, w, f), t) for v in (*[v for v in homes.values() if len(v) >= SAYINGS], all_)], 0)
    ok = (worst <= most[0]) & (H.smooth(values(right, w, f), t) <= most[1])
    return float(t[np.flatnonzero(ok)[0]]) if ok.any() else float("inf")


def split(rows):
    homes = collections.defaultdict(list)
    for r in rows:
        if r.group not in ("slips", "right", "India"):
            homes[r.group].append(r)
    return [r for r in rows if r.group == "slips"], [r for r in rows if r.group == "right"], homes


def limit(rows):
    """What finds most at the price of rule 2."""
    slips, right, homes = split(rows)
    best = (-1.0,)
    for w in (0, .25, .5, 1, 2, 4, 8):
        for f in (.0005, .005, .02, .05):
            t = lowest(slips, right, homes, w, f, MOST)
            found = float(H.smooth(values(slips, w, f), t)[0]) if np.isfinite(t) else 0.0
            if found > best[0]:
                best = found, w, f, t, lowest(slips, right, homes, w, f, SURE)
            if w == 0:
                break
    return best


def pc(rows, w, f, t):
    return f"{100 * float((values(rows, w, f) > t).mean()):.1f}% of {len(rows)}" if rows else "-"


def decide(out, folders):
    fine, left = R.permitted(folders, clean=True)
    print(len(fine), "recordings set the limits;", left, "say a sentence of the exam and have no say")
    rows = list(seen(folders, {(i.folder, i.id) for i in fine}))
    by, kin = collections.defaultdict(list), collections.defaultdict(list)
    for r in rows:
        by[r.way].append(r)
    own = {w for w, v in by.items() if sum(r.group == "slips" for r in v) >= SLIPS and sum(r.group not in ("slips", "right") for r in v) >= SAYINGS}
    for w, v in by.items():
        if w not in own:
            kin[v[0].added] += v
    res, brazilian = [], counted()
    for name, v, them in [(f"{t}>{s}", by[t, s], [(t, s)]) for t, s in sorted(own)] + [("a sound more, the others" if a else "another sound, the others", v, sorted({r.way for r in v})) for a, v in sorted(kin.items())]:
        slips, right, homes = split(v)
        if len(slips) < SLIPS:
            print(f"{name}: only {len(slips)} slips, nothing is told")
            continue
        found, w, f, t, sure = limit(v)
        natives = [r for h in homes.values() for r in h]
        print(f"{name:30s} finds {100 * found:3.0f}% ({pc(slips, w, f, t)}; sure {pc(slips, w, f, sure)}), natives accused {pc(natives, w, f, t)}, right voices {pc(right, w, f, t)} | limit {t:.2f} sure {sure:.2f} weight {w} floor {f}"
              + ("" if found >= LEAST else "   NOT TOLD") + (f" | {', '.join('>'.join(x) for x in them)}" if len(them) > 1 else ""))
        if found >= LEAST:
            print("      never counted in Brazilians, and not told:", ", ".join(sorted({a for a, _ in them} - brazilian)) or "-")
            res += [{"trap": a, "sound": b, "limit": round(t, 2), "sure": round(max(sure, t), 2) if np.isfinite(sure) else 99.0, "weight": w, "floor": f, "found": round(found, 3), "alone": len(them) == 1} for a, b in them if a in brazilian]
    json.dump(res, open(out, "w", encoding="utf8"), indent=1)
    print(len(res), "ways of misreading are told")


def check(limits, folders):
    rule = {(l["trap"], l["sound"]): l for l in json.load(open(limits, encoding="utf8"))}
    by = collections.defaultdict(list)
    for r in seen(folders):
        l = rule.get(r.way)
        if l:
            by[">".join(r.way) if l["alone"] else "a sound more, the others" if r.added else "another sound, the others"].append((r, l))
    stay = []
    for name, v in sorted(by.items()):
        def told(some, key="limit"):
            return float(np.mean([r.sure if key == "sure" and r.sure is not None else values([r], l["weight"], l["floor"])[0] > l[key] for r, l in some])) if some else float("nan")
        slips, right, homes = [x for x in v if x[0].group == "slips"], [x for x in v if x[0].group == "right"], [x for x in v if x[0].group not in ("slips", "right", "India")]
        ok = told(homes) <= .02 and told(slips) >= LEAST
        stay += [name] if ok else []
        print(f"{name:30s} finds {100 * told(slips):5.1f}% of {len(slips)} (sure {100 * told(slips, 'sure'):.1f}%), natives accused {100 * told(homes):.2f}% of {len(homes)} (sure {100 * told(homes, 'sure'):.2f}%), right voices {100 * told(right):.1f}% of {len(right)}   {'STAYS' if ok else 'goes'}")
        c = collections.Counter(r.word for r, l in homes if values([r], l["weight"], l["floor"])[0] > l["limit"])
        if c:
            print("      natives accused of:", ", ".join(f"{w} {n}" for w, n in c.most_common(8)))
    print("stay:", stay)


def marked(limits, folders):
    """Learners of L2-ARCTIC and EpaDB: did the phonetician write the sound that gives it away, and did the app hear it?"""
    rule = {(l["trap"], l["sound"]): l for l in json.load(open(limits, encoding="utf8"))}
    table = ways(os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "misread.txt"))
    n = collections.defaultdict(lambda: [0, 0, 0, 0])
    words = collections.defaultdict(collections.Counter)
    for item, row in H.results(folders):
        if item["kind"] != "marked" or row.get("why") or len(row["words"]) != len(item["truth"]):
            continue
        for k, w in enumerate(row["words"]):
            for r in w.get("read") or []:
                trap, sound, gain, new, old = r.split()
                way = trap.replace("_", " "), sound
                l = rule.get(way)
                how = next(((a, at) for t, a, at, s in table[w["w"]] if (t, s) == way), None)
                truth = item["truth"][k]
                if l is None or how is None or not how[0] and how[1] >= len(truth):
                    continue
                heard = [q for _, q, _, _ in truth] + [m for *_, more in truth for m in more]
                really = sound in heard if how[0] else truth[how[1]][1] == sound
                told = values([Seen(way, how[0], "", "", float(gain), float(new), float(old), "")], l["weight"], l["floor"])[0] > l["limit"]
                a = n[way]
                a[0 if really else 2] += 1
                a[1 if really else 3] += told
                if really or told:
                    words[way][w["w"], "really" if really else "-", "told" if told else "-"] += 1
    for way, (a, b, c, d) in sorted(n.items(), key=lambda t: -t[1][0]):
        print(f"{'>'.join(way):14s} misread {a:4d}, heard {b:4d} | not misread {c:5d}, accused {d:4d}   {dict((' '.join(k), v) for k, v in words[way].most_common(5))}")
    s = np.sum(list(n.values()), 0) if n else [0] * 4
    print(f"all: misread {s[0]}, heard {s[1]}; not misread {s[2]}, accused {s[3]}")
    print("looked at", len({J.group_of(i) for i, _ in H.results(folders) if i['kind'] == 'marked'}), "corpora")


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "voices":
        voices(*a[1:7], int(a[7]), int(a[8]))
    else:
        {"decide": decide, "check": check, "marked": marked}[a[0]](a[1], a[2:])
