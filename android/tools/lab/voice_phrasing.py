"""Slow speech by groups of sense: does a voice gain by pausing between two ideas, and does it lose anything by it? (P0-04)

usage: python voice_phrasing.py say <who,who> <folder of the models> <british.txt> <american.txt> <texts folder> <out>
       python voice_phrasing.py hear <usual|new> <out> <phone model> <lexicon.bin> <parakeet folder> <links.onnx> <speaker model> <texts folder> <out.json>
       python voice_phrasing.py table <folder with *.json>

<texts folder> is written by the app itself (core/bench/SpokenBench.kt texts), and the new voices are said by it as well (SpokenBench say),
so nothing is checked against a copy. "say" is for the voices that every phone has, asked as Voices.kt asks them.

The same sentences (data/phrase_lines.tsv, sha256 LINES) at three paces: natural (1), slower (0.85) and slow (0.72). At the two slower ones
  plain    is the app of today: the voice draws out what it can and the player does the rest. Where a comma is written, the library
           behind the usual voices leaves a fifth of its pause (silenceScale 0.2);
  whole    the same, with the pauses as long as the voice made them. Only for the usual voices: the new ones never lost theirs;
  paused   with whole pauses, and a comma between two ideas where nothing is written (core/speech/Phrasing.kt).

Heard are: the words, by a recogniser that knows nothing of the text; the silences of 150 ms and more, and after which word each of them
lies: where something is written, between two ideas, or inside one; whether words that touch still do, by the network of the app that
hears it in learners; which word stands out the most; and whether it still sounds like the same person as at the natural pace.

What was asked of "paused" (and of "whole") before anything was measured, next to "plain" at the same pace, for each voice by itself, over
the 24 sentences with a place to breathe, every one of them said twice:
  words    no word more is lost, and the share of wrong words is not more than half a point higher;
  place    not more silences inside an idea than before;
  effect   a silence at 60% of the places between two ideas, and 25 points more of them than before (for "whole": at the written commas);
  person   the likeness to the same voice at the natural pace falls by no more than 0.02;
  focus    the word that should stand out does so in no less than 5 points fewer of the sentences;
  touch    words that touch inside an idea are pulled apart in no more than 2 points more of the places.
A voice that fails one of them keeps the reading of today. Nothing here says that it sounds better: that is for people (P0-03).

The first run (51749937352) put more than half of the pauses of the new voices one word too late: the recogniser of words says that a
word begins up to a third of a second before it is heard, when a long silence lies before it. Since then a silence is placed by the sounds
of the text around it, for all voices and in both ways of reading. What was asked did not change.
"""
from __future__ import annotations

import collections
import csv
import difflib
import glob
import hashlib
import json
import os
import sys

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import ctc_gop as G  # noqa: E402
import habits as H  # noqa: E402
import voice_audit as A  # noqa: E402
import voice_check as C  # noqa: E402

LINES = "ecdb240a817e56e61bd1743644a371d577ce9d11207a2244e79df75cfb546de1"
PACES, READINGS, SR = (1.0, .85, .72), 2, 16000
SILENCE = .15


def lines():
    raw = open(os.path.join(HERE, "data", "phrase_lines.tsv"), "rb").read()
    assert hashlib.sha256(raw).hexdigest() == LINES, "these sentences were chosen before anybody said them"
    return raw


class Usual:
    """The voices that every phone has, asked as Voices.kt asks them."""

    def __init__(self, models, british, american, texts, out):
        self.models, self.cast, self.packs, self.pocket = models, A.cast(), {}, None
        os.makedirs(out, exist_ok=True)
        self.lists = {}
        names = C.rows(os.path.join(texts, "names.tsv"))
        for which, path in (("british", british), ("american", american)):
            # With the words that the app adds for what has two readings.
            self.lists[which] = os.path.join(out, which + ".txt")
            with open(self.lists[which], "w", encoding="utf8", newline="\n") as o:
                o.write(open(path, encoding="utf8").read().rstrip("\n") + "\n" + "".join(f"{r['word']} || {r[which]}\n" for r in names))

    def __call__(self, who, row, pace=1.0, silence=.2):
        """Sound, its rate, and how fast the player has to play it."""
        v = self.cast[who]
        if v["kind"] == "pocket":
            import voice_rivals as R
            self.pocket = self.pocket or R.pocket(self.models, True)
            x, rate = self.pocket[{0: "us woman", 1: "us man"}[v["number"]]](row["letters"], silence)[:2]
            return np.clip(x * v["gain"], -1, 1), rate, pace
        name, which = A.PACKS[v["pack"]]
        if v["pack"] not in self.packs:
            self.packs[v["pack"]] = A.Piper(os.path.join(self.models, f"vits-piper-{name}-int8"), self.lists[which], .6, .75)
        own = float(np.clip(pace, .55, 1.5))
        x, rate = self.packs[v["pack"]](row[which], v["sid"], v["pace"] * own / v["pitch"], silence)
        rate = round(rate * v["pitch"])
        return np.clip(A.tremble(x, rate, v["shake"]) * v["gain"], -1, 1), rate, pace / own


def say(who, models, british, american, texts, out):
    import soundfile as sf
    voice = Usual(models, british, american, texts, out)
    spoken = C.rows(os.path.join(texts, "spoken.tsv"))
    for w in who.split(","):
        with open(os.path.join(out, "clips.tsv"), "a", encoding="utf8", newline="\n") as o:
            if o.tell() == 0:
                o.write("who\tid\thow\tpace\treading\tfile\tstretch\n")
            for r in spoken:
                arms = [("plain", 1.0, .2)] if r["how"] == "plain" else []
                arms += [(how, p, s) for p in PACES[1:] for how, s in ((("plain", .2), ("whole", 1.0)) if r["how"] == "plain" else (("paused", 1.0),))]
                for how, pace, silence in arms:
                    for n in range(READINGS):
                        x, rate, stretch = voice(w, r, pace, silence)
                        f = f"{w}-{r['id']}-{how}-{pace}-{n}.wav"
                        sf.write(os.path.join(out, f), x, int(rate), subtype="PCM_16")
                        o.write("\t".join(map(str, (w, r["id"], how, pace, n, f, round(stretch, 4)))) + "\n")
        print(w, "done", flush=True)


class Place:
    """After which word a silence lies, by where the sounds of the text are heard."""

    def __init__(self, spans, starts):
        found = [(a, b) if a >= 0 else None for a, b in spans]
        edges = list(starts) + [len(spans)]
        self.words = [([q for q in found[a:b] if q] or [None]) for a, b in zip(edges, edges[1:])]

    def __call__(self, begin, end):
        """The number of the word before it; None when it lies inside a word, or before or after all of them."""
        middle, last = (begin + end) / 2 / .02, None
        for n, sounds in enumerate(self.words):
            if sounds[0] is None:
                continue
            if sounds[0][0] + .5 > middle:
                return last
            if sounds[-1][1] + .5 >= middle:
                return None
            last = n
        return None


class Ears:
    def __init__(self, folder, model, lexpath, parakeet, links, speaker, texts):
        import onnxruntime as ort
        import sherpa_onnx as so
        self.folder, self.lex = folder, H.lexicon(lexpath)
        o = ort.SessionOptions()
        o.intra_op_num_threads = 1
        self.ear = ort.InferenceSession(model, o, providers=["CPUExecutionProvider"])
        os.environ["NET"] = links
        import links as K
        self.links = K.NET
        g = lambda p: glob.glob(os.path.join(parakeet, p))[0]  # noqa: E731
        self.asr = so.OfflineRecognizer.from_transducer(encoder=g("encoder*"), decoder=g("decoder*"), joiner=g("joiner*"), tokens=g("tokens.txt"), num_threads=1, model_type="nemo_transducer")
        self.who = so.SpeakerEmbeddingExtractor(so.SpeakerEmbeddingExtractorConfig(model=speaker, num_threads=1, provider="cpu"))
        self.plan = {r["id"]: r for r in C.rows(os.path.join(texts, "plan.tsv"))}
        self.limits = json.load(open(os.path.join(HERE, "..", "..", "app", "src", "main", "assets", "links.json")))

    def words(self, x):
        s = self.asr.create_stream()
        s.accept_waveform(SR, x)
        self.asr.decode_stream(s)
        begins, out = [], []
        for t, k in zip(s.result.timestamps, s.result.tokens):
            if k[:1] in (" ", "▁") or not out:
                begins.append(float(t))
                out.append("")
            out[-1] += k.strip(" ▁")
        return s.result.text, out, begins

    def hear(self, c):
        import soundfile as sf
        from links import envelope
        from prosody import track
        from scipy.signal import resample_poly
        x, rate = sf.read(os.path.join(self.folder, c["file"]), dtype="float32")
        if abs(float(c["stretch"]) - 1) > .02:
            own = os.path.join(self.folder, f"player-{os.getpid()}")
            os.makedirs(own, exist_ok=True)
            x, rate = A.stretched(x, rate, float(c["stretch"]), own)
        q = int(np.gcd(SR, rate))
        bare = resample_poly(x, SR // q, rate // q).astype(np.float32)
        bare = bare / max(1e-3, float(np.abs(bare).max())) * .7
        x = np.pad(bare, 4800)
        text, heard, begins = self.words(x)
        plan = self.plan[c["id"]]
        mine = [C.plain(w) for w in C.WORD.findall(plan["text"])]
        r = {k: c[k] for k in ("who", "id", "how")}
        r |= {"pace": float(c["pace"]), "reading": int(c["reading"]), "text": plan["text"], "heard": [text, self.words(bare)[0]]}
        want = C.understood(plan["text"])
        r["words"], r["wrong"] = len(want), min(A.edit(want, C.understood(t)) for t in r["heard"])
        r["lost"] = sorted(C.lost(r))
        # Which word of the text each heard word is.
        plainly = [C.plain(w).strip(".,!?;:\"") for w in heard]
        at = {}
        for tag, i, j, k, m in difflib.SequenceMatcher(None, mine, plainly, autojunk=False).get_opcodes():
            if tag == "equal" or tag == "replace" and j - i == m - k:
                at.update({k + n: i + n for n in range(j - i)})
        # The sounds of the text, each where it is heard.
        place, spans = None, None
        if all(w in self.lex for w in mine):
            lp = self.ear.run(None, {"audio": ((x - x.mean()) / np.sqrt(x.var() + 1e-7)).astype(np.float32)[None]})[0][0]
            ph, bl = G.fold(lp)
            best = None
            for brit in (False, True):
                ws = [H.british([tuple(p) for p in self.lex[w][0]]) if brit else [tuple(p) for p in self.lex[w][0]] for w in mine]
                seq, starts = H.flat(ws)
                if len(bl) >= len(seq):
                    s = C.likely(ph, bl, [G.PIDX[p] for p in seq])
                    if best is None or s > best[0]:
                        best = s, seq, starts
            if best:
                _, seq, starts = best
                spans = G.viterbi(ph, bl, [G.PIDX[p] for p in seq])
                place = Place(spans, starts)
        # Silences, and after which word of the text they lie. The recogniser of words is asked only when the sounds cannot tell: it gives a
        # word that follows a long silence up to a third of a second too early.
        hop = SR // 100
        e = 10 * np.log10(np.square(x[:len(x) // hop * hop].astype(np.float64)).reshape(-1, hop).mean(1) + 1e-10)
        limit = max(np.percentile(e, 90) - 30, np.percentile(e, 3) + 5)
        on = np.flatnonzero(e > limit)
        r["seconds"] = round((on[-1] + 1 - on[0]) / 100, 2)
        written, breaths = ({int(v) for v in plan[k].split()} for k in ("written", "breaths"))
        r["silences"], run = [], 0
        for k in range(on[0], on[-1] + 1):
            if e[k] <= limit:
                run += 1
                continue
            if run >= SILENCE * 100:
                end = k / 100
                near = [n for n in range(1, len(begins)) if abs(begins[n] - end) < .28]
                n = min(near, key=lambda n: abs(begins[n] - end), default=None)
                before = place(end - run / 100, end) if place else at.get(n - 1) if n is not None else None
                where = "?" if not place and n is not None and before is None else "inside" if before is None else "written" if before in written else "breath" if before in breaths else "inside"
                r["silences"].append([where, round(run / 100, 2), before if before is not None else -1])
            run = 0
        r["places"] = {"written": len(written), "breath": len(breaths)}
        # The sounds, where the words meet.
        if spans:
            found = [s for s in spans if s[0] >= 0]
            slow = (found[-1][1] + 1 - found[0][0]) * 20 / len(seq) >= self.limits["slow"] if found else 0
            said = self.links(x, seq, starts, spans)
            inside = [int(v) for v in plan["links"].split() if int(v) not in written | breaths]
            r["touch"] = [int(said[i + 1] > self.limits["apart"][int(slow)]) for i in inside if i + 1 in said]
        # What stands out: loudness, height and length together, as in voice_check.focus.
        env, (f0, _) = envelope(x), track(x)
        ends = begins[1:] + [len(x) / SR]

        def much(k):
            a, b = begins[k], min(ends[k], begins[k] + .6)
            h = f0[int(a * 100):int(b * 100)]
            h = h[h > 0]
            z = env[int(a * 200):max(int(a * 200) + 1, int(b * 200))]
            return (float(z.max()) if len(z) else -60) / 6 + (12 * np.log2(np.quantile(h, .9)) / 4 if len(h) > 2 else 0) + np.log2(max(.08, b - a) / .08 / max(1, len(plainly[k])))
        focus = int(plan["focus"])
        ranks = {at[k]: much(k) for k in at}
        r["focus"] = None if focus not in ranks or len(ranks) < 3 else int(ranks[focus] >= max(ranks.values()) - 1e-9)
        s = self.who.create_stream()
        s.accept_waveform(SR, bare)
        s.input_finished()
        r["voice"] = [round(float(v), 5) for v in self.who.compute(s)]
        return r


def begin(*a):
    global EARS
    EARS = Ears(*a)


def one(c):
    try:
        return EARS.hear(c)
    except Exception as e:  # noqa: BLE001  one clip that cannot be heard is no reason to lose the others
        print("not heard:", c["file"], repr(e), flush=True)
        return None


def hear(engine, folder, model, lexpath, parakeet, links, speaker, texts, out):
    from concurrent.futures import ProcessPoolExecutor
    clips = C.rows(os.path.join(folder, "clips.tsv"))
    a = (folder, model, lexpath, parakeet, links, speaker, texts)
    with ProcessPoolExecutor(os.cpu_count() or 2, initializer=begin, initargs=a) as pool:
        kept = [r for r in pool.map(one, clips, chunksize=4) if r]
    # Who it sounds like: next to the middle of the same voice at the natural pace, without the sentence itself.
    for w in {r["who"] for r in kept}:
        own = {r["id"]: np.array(r["voice"]) / np.linalg.norm(r["voice"]) for r in kept if r["who"] == w and r["pace"] == 1 and r["reading"] == 0}
        for r in kept:
            if r["who"] == w:
                v, mid = np.array(r["voice"]), np.mean([q for i, q in own.items() if i != r["id"]], axis=0)
                r["like"] = round(float(v @ mid / np.linalg.norm(v) / np.linalg.norm(mid)), 4)
    for r in kept:
        del r["voice"]
        r["engine"] = engine
    json.dump(kept, open(out, "w", encoding="utf8"), ensure_ascii=False, indent=0)
    print(len(kept), "of", len(clips), "heard", flush=True)


def measures(some, place):
    """[place] is where a silence is wanted: "breath" or "written"."""
    n = len(some)
    here = sum(len({s[2] for s in r["silences"] if s[0] == place}) for r in some)
    could = sum(r["places"][place] for r in some)
    touch = [t for r in some for t in r.get("touch", ())]
    focus = [r["focus"] for r in some if r["focus"] is not None]
    long = [s[1] for r in some for s in r["silences"] if s[0] == place]
    return {"n": n, "lost": sum(len(r["lost"]) for r in some), "wrong": 100 * sum(r["wrong"] for r in some) / sum(r["words"] for r in some), "inside": sum(s[0] == "inside" for r in some for s in r["silences"]) / n,
            "there": 100 * here / could if could else float("nan"), "long": 1000 * float(np.median(long)) if long else 0., "like": float(np.median([r["like"] for r in some])), "focus": 100 * float(np.mean(focus)) if focus else float("nan"),
            "touch": 100 * float(np.mean(touch)) if touch else float("nan"), "wpm": 60 * sum(r["words"] for r in some) / sum(r["seconds"] for r in some)}


def judge(a, b):
    """What [b] fails, next to [a]."""
    out = []
    if b["lost"] > a["lost"] or b["wrong"] > a["wrong"] + .5:
        out.append("words")
    if b["inside"] > a["inside"] + 1e-9:
        out.append("place")
    if not (b["there"] >= 60 and b["there"] >= a["there"] + 25):
        out.append("effect")
    if b["like"] < a["like"] - .02:
        out.append("person")
    if b["focus"] < a["focus"] - 5:
        out.append("focus")
    if b["touch"] > a["touch"] + 2:
        out.append("touch")
    return out


def table(folder):
    rows = [r for f in sorted(glob.glob(os.path.join(folder, "**", "*.json"), recursive=True)) for r in json.load(open(f, encoding="utf8")) if isinstance(r, dict) and "silences" in r]
    by = collections.defaultdict(list)
    for r in rows:
        by[r["engine"], r["who"], r["how"], r["pace"], r["id"].split("-")[0]].append(r)
    print(len(rows), "clips\n")
    print("lost: words that nobody heard; wrong: % of words; inside: silences inside an idea, a sentence; there: % of the places with a silence, and its middle length in ms;\n"
          "like: likeness to the same voice at the natural pace; focus: % of sentences in which the right word stands out the most; apart: % of the words that should touch and do not\n")
    head = f"{'':34s}{'n':>4s}{'lost':>6s}{'wrong':>7s}{'inside':>8s}{'there':>7s}{'ms':>6s}{'like':>7s}{'focus':>7s}{'apart':>7s}{'wpm':>6s}"
    verdicts = {}

    def line(title, m):
        print(f"{title:34s}{m['n']:4d}{m['lost']:6d}{m['wrong']:7.2f}{m['inside']:8.3f}{m['there']:7.0f}{m['long']:6.0f}{m['like']:7.3f}{m['focus']:7.0f}{m['touch']:7.1f}{m['wpm']:6.0f}")
    for engine, who in sorted({(k[0], k[1]) for k in by}):
        print(f"\n{who}, {engine}\n{head}")
        natural = by.get((engine, who, "plain", 1.0, "breath"))
        if natural:
            line("  1.0  plain", measures(natural, "breath"))
        for pace in PACES[1:]:
            a = by.get((engine, who, "plain", pace, "breath"))
            b = by.get((engine, who, "paused", pace, "breath"))
            if a and b:
                ma, mb = measures(a, "breath"), measures(b, "breath")
                fails = judge(ma, mb)
                verdicts[engine, who, pace, "paused"] = fails
                line(f"  {pace:<4}  plain", ma)
                line(f"  {pace:<4}  paused", mb)
                print(f"        {'paused wins' if not fails else 'paused stays out: ' + ', '.join(fails)}")
            a, b = by.get((engine, who, "plain", pace, "control")), by.get((engine, who, "whole", pace, "control"))
            if a and b:
                ma, mb = measures(a, "written"), measures(b, "written")
                fails = judge(ma, mb)
                verdicts[engine, who, pace, "whole"] = fails
                line(f"  {pace:<4}  plain, at commas", ma)
                line(f"  {pace:<4}  whole, at commas", mb)
                print(f"        {'whole wins' if not fails else 'whole stays out: ' + ', '.join(fails)}")
    print("\nIN SHORT")
    for how in ("paused", "whole"):
        for pace in PACES[1:]:
            some = {k[:2]: v for k, v in verdicts.items() if k[2:] == (pace, how)}
            if some:
                print(f"{how} at {pace}: wins for {', '.join(f'{w} ({e})' for (e, w), v in some.items() if not v) or 'nobody'}")
                print(f"    fails: {dict(collections.Counter(x for v in some.values() for x in v))}")
    # What a slower pace costs, as the app is today: words that change what is said.
    print("\nWORDS THAT CHANGE THE SENSE, plain, by pace")
    for r in rows:
        if r["how"] == "plain" and any(w.endswith("n't") or w in ("not", "no", "never") for w in r["lost"]):
            print(f"  {r['who']}, {r['engine']}, {r['pace']}: “{r['text']}” was heard as “{r['heard'][0]}”")
    with open(os.path.join(folder, "verdicts.csv"), "w", encoding="utf8", newline="") as o:
        w = csv.writer(o)
        w.writerow(["engine", "who", "pace", "how", "fails"])
        for (e, p, pace, how), v in verdicts.items():
            w.writerow([e, p, pace, how, " ".join(v)])


if __name__ == "__main__":
    a = sys.argv[1:]
    lines()
    {"say": say, "hear": hear, "table": table}[a[0]](*a[1:])
