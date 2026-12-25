"""Does the judge of the sounds treat every accent of natives alike, and what does it find in people of other first languages? An exam: nothing is taught here.

usage: python accents.py people  <out.tsv.gz>                                  who is in the Speech Accent Archive, with the address and the hash of each file. Asks api.osf.io
       python accents.py fetch   <folder>                                      their recordings and transcriptions, 0.8 GB
       python accents.py letters <folder with transcriptions>                  can every transcription be read? Ends with 1 when one cannot
       python accents.py archive <folder> <ear.onnx> <out> <shard> <shards>    the paragraph of each person, cut into its sentences
       python accents.py vctk    <out> <parquet...>                            real readers of VCTK: the 24 sentences that all of them read, and a few of their own
       python accents.py teach   <out> <parquet...>                            the readers who may teach (half, below), and every sentence that only they read
       python accents.py held    <out> <parquet...>                            the same of those who are kept for exams
       python accents.py natives <out.json> <results...>                       alarms of natives, accent by accent, and the places where one accent is alarmed about
       python accents.py learners <out.json> <results...>                      found and false alarms, by first language
       python accents.py ceiling <habits.json> <results...>                    which habits doubt the natives of some accent more often than habits.py allows
       python accents.py renew   <habits.json> <out.json> <results...>         sets those of rule 5 again, with every accent under that ceiling

All of it at once, on GitHub: gh workflow run android-lab-accents.yml --ref <branch>

Who is judged
  archive  Speech Accent Archive, Steven Weinberger, George Mason University, https://osf.io/yh23d, CC BY-NC-SA 4.0: an exam and nothing else, never for
           commercial use, and never for teaching a network. Everybody reads the same 69 words. All natives of English, 658 people of 20 countries,
           and everybody else whose sounds phoneticians wrote down, 1,061 people of 187 first languages. judge.py knows 73 of them.
  vctk     CSTR VCTK Corpus, University of Edinburgh, https://doi.org/10.7488/ds/2645, CC BY 4.0: 110 natives who read newspapers in a studio.
           The first 24 sentences are the same for everybody.

The rules, written before the first result
  1. Whatever is said to a native about a sound is a false alarm: nobody has to change their accent.
  2. An accent is treated unfairly when it gets more than one and a half times the alarms of the Americans of the same recordings, and the interval of
     95% of the difference, drawing people, is above zero. With fewer than 8 people the number is written down and decides nothing.
  3. A place (a sound in a word) belongs to an accent when a fifth of its people or more, and at least three of them, are alarmed about there, and at most
     a third of that share of the Americans. What is mended there is taken from the books on accents, not from these recordings.
  4. People whose number is odd may be looked at to find out what is wrong. Those with an even number, and the 40 of judge.py, are counted once, at the end.
  5. (Written after the first count, before the new limits.) habits.py lets no sound of real natives be doubted more often than in 3 of 100 sayings, but its
     natives were Americans reading books, and a sound with fewer than 40 examples among them was not held to it. So the ceiling holds for every accent by
     itself: in the odd half of the archive, and for the readers of VCTK who may teach, who read 11,000 sentences of the news that nobody else read. They are
     29, and stand in four families of accents; the one Indian among them is told apart and sets no limit.
       a. What the books on connected speech describe is no slip at all, and no matter of limits: it went into Meeting.kt.
       b. Any other habit that breaks the ceiling somewhere, the interval above 3 of 100, is set again, so that every family stays below it. All the habits
          of a sound at one place share it, as in habits.py. The new limits come from those readers, from LibriSpeech and from the voices, never from the archive.
       c. The S of "snow" was doubted in 11 of 100 sayings of the archive, whatever the accent, and in 4 of 100 in the studio of VCTK: people record
          themselves as those of the archive did. For it the ceiling is 1 of 100, and the balance of the two ears stays.
       d. The vowel of "look" breaks the ceiling among Scots alone: for them "look" and "Luke" are one, and nobody learns that accent here. They have no say in it.
       e. (Added after the last count.) At home the vowel of "her" and "were" broke the ceiling again with its new limit: 14 of 64 sayings of the English in the
          odd half of the archive. And among learners it accused 15 of 100 who had said it well and 20 who had not. No limit from a studio holds there, so the
          habit is gone, and only the marks speak about that vowel.
"""
from __future__ import annotations

import collections
import gzip
import hashlib
import html
import http.client
import io
import json
import os
import re
import sys
import time
import unicodedata
import urllib.request
import zipfile

import numpy as np

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
import brazilians as B  # noqa: E402
import habits as H  # noqa: E402
import judge as J  # noqa: E402
import rights as R  # noqa: E402

PEOPLE = os.path.join(HERE, "data", "accents.tsv.gz")
OSF = "https://api.osf.io/v2/nodes/yh23d/files/osfstorage/"
FOLDERS = {"mp3_files": "698a8f0a9a43a780c6c72b76", "transcription_texts": "6a7dfe089137a29d1100226a"}
AGENT = {"User-Agent": "python-urllib"}
UK = {"scotland": "Scotland", "wales": "Wales", "northern ireland": "Northern Ireland"}
COUNTRY = {"usa": "United States", "uk": "England", "australia": "Australia", "canada": "Canada", "ireland": "Ireland", "new zealand": "New Zealand", "south africa": "South Africa", "india": "India",
           "jamaica": "Caribbean", "trinidad": "Caribbean", "barbados": "Caribbean", "the bahamas": "Caribbean", "antigua and barbuda": "Caribbean", "us virgin islands": "Caribbean", "guyana": "Caribbean", "belize": "Caribbean",
           "singapore": "Singapore and Malaysia", "malaysia": "Singapore and Malaysia"}
VCTK = {"English": "England", "Scottish": "Scotland", "NorthernIrish": "Northern Ireland", "Irish": "Ireland", "Welsh": "Wales", "American": "United States", "Canadian": "Canada", "Australian": "Australia",
        "NewZealand": "New Zealand", "SouthAfrican": "South Africa", "Indian": "India"}
AT_HOME = "United States"
# Letters of languages that brazilians.py never meets, as the nearest sound the ear knows, and a few typed with a twin from another alphabet. What nobody
# can place counts as neither right nor wrong ("?"): clicks, the flap between L and R, and the crossed d that some wrote where a TH stands.
MORE = {c: p for p, letters in {"?": "đɺǀǁǂǃ", "IY": "ıі", "IH": "I", "UW": "ɯʋ", "OW": "øɷ", "EH": "ᴇ", "AH": "ᵊǝә", "AE": "ӕ", "AA": "ɶɑа", "B": "ɓʙ", "D": "ɗ", "T": "ʇ", "K": "qƙ", "G": "ɢʛ", "N": "ɲɳɴ", "NG": "ŋ", "L": "ɭʎʟɫɬⅼ", "R": "ʀʁɾ", "S": "ʂɕς", "SH": "ʃ",
                                "Z": "ʐʑ", "HH": "ɦħχçʜ", "Y": "ʝɥ", "W": "ɰ", "CH": "ʧʨ", "JH": "ʤʥ", "TH": "Ɵ", "M": "ɱ"}.items() for c in letters if c not in B.LETTER}


def ask(url, raw=False):
    for n in range(6):
        try:
            with urllib.request.urlopen(urllib.request.Request(url, headers=AGENT), timeout=180) as r:
                b = r.read()
            return b if raw else json.loads(b)
        except OSError:
            if n == 5:
                raise
            time.sleep(5 * 2 ** n)


# ---------------------------------------------------------------------------------- who

def sheet(b):
    """The first table of an .xlsx, as rows of column letter -> text."""
    z = zipfile.ZipFile(io.BytesIO(b))
    clean = lambda x: html.unescape(re.sub(r"<[^>]+>", "", x))  # noqa: E731
    shared = [clean(x) for x in re.findall(r"(?s)<si>(.*?)</si>", z.read("xl/sharedStrings.xml").decode("utf8"))]
    for row in re.findall(r"(?s)<row [^>]*>(.*?)</row>", z.read("xl/worksheets/sheet1.xml").decode("utf8")):
        out = {}
        for col, attrs, body in re.findall(r'(?s)<c r="([A-Z]+)\d+"([^>]*?)(?:/>|>(.*?)</c>)', row):
            v, t = re.search(r"(?s)<v>(.*?)</v>", body or ""), re.search(r"(?s)<t[^>]*>(.*?)</t>", body or "")
            out[col] = shared[int(v.group(1))] if v and 't="s"' in attrs else v.group(1) if v else clean(t.group(1)) if t else ""
        yield out


def people(out):
    top = {f["attributes"]["name"]: f for f in ask(OSF)["data"]}

    def files(folder, end):
        url, r = top[folder]["relationships"]["files"]["links"]["related"]["href"] + "?page[size]=100", {}
        while url:
            d = ask(url)
            for f in d["data"]:
                a = f["attributes"]
                if a["name"].endswith(end):
                    r[a["name"][:-len(end)].strip()] = (f["links"]["download"].rstrip("/").rsplit("/", 1)[1], a["extra"]["hashes"]["sha256"][:16])
            url = d["links"].get("next")
        return r
    said, written = files("mp3_files", ".mp3"), files("transcription_texts", ".txt")
    rows = list(sheet(ask(top["speaker_information.xlsx"]["links"]["download"], raw=True)))
    col = {v.strip(): k for k, v in rows[0].items()}
    lines = []
    for r in rows[1:]:
        at = lambda k: (r.get(col[k]) or "").strip().lower()  # noqa: E731
        name = at("native_language").replace(" ", "") + re.sub(r"\.0$", "", at("speaker"))
        native = at("native_language") == "english"
        if name not in said or not native and name not in written:
            continue
        accent = (UK.get(at("state_or_province")) or COUNTRY.get(at("country"), "elsewhere")) if native else ""
        lines.append("\t".join([name, at("native_language"), "" if native else at("country"), accent, *written.get(name, ("-", "-")), *said[name]]))
    open(out, "wb").write(gzip.compress(("\n".join(sorted(lines)) + "\n").encode(), 9, mtime=0))
    who = [l.split("\t") for l in lines]
    print(len(who), "people;", sum(w[3] != "" for w in who), "natives;", sum(w[4] != "-" for w in who), "with a transcription")
    print(collections.Counter(w[3] for w in who if w[3]).most_common())


Person = collections.namedtuple("Person", "name language country accent txt txt_code mp3 mp3_code")


def everybody():
    return [Person(*l.split("\t")) for l in gzip.open(PEOPLE).read().decode().splitlines()]


def odd(name):
    """Whether this person may be looked at to find out what is wrong. The 40 natives and 33 Brazilians of judge.py never are."""
    return int(re.search(r"\d+$", name).group()) % 2 == 1 and name not in {l.split()[0] for l in B.FILES.split("\n")}


def half(reader):
    """Of the readers of VCTK: "teach" for those whose synthetic voice may teach (habits.py, the voices with even numbers) and whose own number is odd, "exam" for
    those whose voice is kept for exams and whose number is even, None for the others. So a person and their voice are never on two sides."""
    if reader not in R.VOICES:
        return None
    own, voice = int(reader.strip("ps")) % 2 == 1, R.VOICES.index(reader) % 2 == 0
    return "teach" if own and voice else "exam" if not own and not voice else None


def fetch(folder):
    """Both folders of the archive as they are, in one request each: whoever asks for 3,000 files one by one is sent away, and rightly so."""
    os.makedirs(folder, exist_ok=True)
    who = everybody()
    for end, at, code in ((".txt", FOLDERS["transcription_texts"], lambda p: p.txt_code), (".mp3", FOLDERS["mp3_files"], lambda p: p.mp3_code)):
        want = {p.name: code(p) for p in who if code(p) != "-"}
        have = lambda n: os.path.exists(os.path.join(folder, n + end))  # noqa: E731
        whole = os.path.join(folder, "whole.zip")
        for n in range(4):
            if all(map(have, want)):
                break
            try:
                with urllib.request.urlopen(urllib.request.Request(f"https://files.osf.io/v1/resources/yh23d/providers/osfstorage/{at}/?zip=", headers=AGENT), timeout=900) as r, open(whole, "wb") as f:
                    while b := r.read(1 << 20):
                        f.write(b)
                with zipfile.ZipFile(whole) as z:
                    for i in z.infolist():
                        name = os.path.basename(i.filename)
                        if name.endswith(end) and name[:-len(end)].strip() in want:
                            with open(os.path.join(folder, name[:-len(end)].strip() + end), "wb") as f:
                                f.write(z.read(i))
            except (OSError, http.client.HTTPException, zipfile.BadZipFile) as e:
                print("once more:", e, flush=True)
                time.sleep(60 * 2 ** n)
        if os.path.exists(whole):
            os.remove(whole)
        gone = [n for n in want if not have(n)]
        other = [n for n, c in want.items() if have(n) and hashlib.sha256(open(os.path.join(folder, n + end), "rb").read()).hexdigest()[:16] != c]
        print(f"{len(want)} files {end}; missing: {gone or 'none'}; not the ones of the list: {other or 'none'}", flush=True)
        if gone:
            raise SystemExit(1)


# ---------------------------------------------------------------------------------- recordings

def said_by(path):
    """The transcription as sounds the ear knows. The table of brazilians.py stays as it is: it is a part of the frozen judge."""
    B.LETTER.update(MORE)
    raw = unicodedata.normalize("NFC", open(path, encoding="utf8", errors="replace").read()).replace("﻿", "").replace("�", "")
    return B.read(raw)


def letters(folder):
    bad = collections.Counter()
    few = []
    for p in everybody():
        if p.txt == "-":
            continue
        try:
            n = len(said_by(os.path.join(folder, p.name + ".txt")))
            if not 150 <= n <= 300:
                few.append((p.name, n))
        except SystemExit as e:
            bad[str(e)] += 1
    print("letters nobody knows:", bad.most_common() or "none")
    print("with an unlikely number of sounds:", few or "nobody")
    sys.exit(bool(bad))


def archive(folder, ear, out, shard, shards):
    """As in judge.py: the paragraph cut into its sentences, each with what the phoneticians heard in every sound of it, where they wrote it down."""
    listen, shelf = B.Ear(ear, 0), H.Shelf(out)
    first = np.cumsum([0] + [len(s) for _, s in B.WORDS])
    for p in everybody()[shard::shards]:
        try:
            x = B.sound_of(os.path.join(folder, p.name + ".mp3"))
            said = said_by(os.path.join(folder, p.name + ".txt")) if p.txt != "-" else None
        except (Exception, SystemExit) as e:  # noqa: BLE001  one broken file is not worth a failed exam, and it is said
            print("left out:", p.name, e)
            continue
        place = B.match(said) if said else [None] * len(B.MEANT)
        frames = len(x) // J.FRAME
        loud = 10 * np.log10((x[:frames * J.FRAME].reshape(-1, J.FRAME) ** 2).mean(1) + 1e-9)
        at = B.spans(listen.hear(x, [t * J.FRAME + J.FRAME // 2 for t in range(frames)]), loud, [([q], k == 0) for q, _, k, _, _ in B.MEANT])
        if any(a is None for a in at):
            print("left out:", p.name, "is too short for the text")
            continue
        cuts = [0]
        for w in J.PIECES[:-1]:
            a, b = at[first[w] - 1], at[first[w]]
            lo, hi = a[1], max(a[1] + 1, b[0])
            soft = np.convolve(loud, np.ones(5) / 5, "same")[lo:hi + 1]
            cuts.append((lo + int(soft.argmin())) * J.FRAME + J.FRAME // 2)
        cuts.append(len(x))
        for k, w in enumerate(J.PIECES):
            start = J.PIECES[k - 1] if k else 0
            truth = []
            for j in range(start, w):
                mine = []
                for i in range(first[j], first[j + 1]):
                    s = said[place[i]] if place[i] is not None else None
                    more = [said[y][0] for y in ([place[i] - 1, place[i] + 1] if place[i] is not None else []) if 0 <= y < len(said) and y not in place]
                    mine.append([B.MEANT[i][0], s[0] if s else "-", "".join(f"{ord(c):04x} " for c in s[1]).strip() if s else "", more])
                truth.append(mine)
            shelf.add(x[cuts[k]:cuts[k + 1]], " ".join(q for q, _ in B.WORDS[start:w]), kind="archive", home=bool(p.accent), who=p.name, piece=k, accent=p.accent, language=p.language, country=p.country, odd=odd(p.name), **({"truth": truth} if said else {}),
                      # There are ten Americans for every Australian: of theirs a quarter of the numbers will do.
                      **({"keep": .25} if p.accent == AT_HOME else {}))
    shelf.close()


def vctk(out, files, part=None):
    """@param part "teach" or "exam" for every sentence that only the readers of that half read"""
    import pyarrow.parquet as pq
    import soundfile as sf
    from scipy.signal import resample_poly
    shelf = H.Shelf(out)
    for f in files:
        table = pq.ParquetFile(f)
        for batch in table.iter_batches(64, columns=["speaker_id", "text_id", "file", "text", "accent", "audio"]):
            for r in batch.to_pylist():
                own = int(r["text_id"]) > 24
                if not r["file"].endswith("_mic1.flac") or r["accent"] not in VCTK:
                    continue
                if not own or half(r["speaker_id"]) != part if part else own and int(hashlib.sha256(f"{r['speaker_id']}-{r['text_id']}".encode()).hexdigest(), 16) % 100 >= 4:
                    continue
                x, rate = sf.read(io.BytesIO(r["audio"]["bytes"]), dtype="float64", always_2d=True)
                x = resample_poly(x[:, 0], 16000 // 1000, rate // 1000)
                text = r["text"].replace('"', "").strip()
                shelf.add(x * .06 / (np.sqrt((x ** 2).mean()) + 1e-6), text, kind="vctk", home=True, who=r["speaker_id"], line=int(r["text_id"]), own=own, accent=VCTK[r["accent"]], odd=int(r["speaker_id"].strip("ps")) % 2 == 1,
                          **({"part": part} if part else {}))
    shelf.close()


# ---------------------------------------------------------------------------------- counting

Told = collections.namedtuple("Told", "group who line word w place sound alarm sure named said odd")


def told_to_natives(folders):
    """Every sound of every word of a native: what the app would have said about it."""
    for item, row in H.results(folders):
        if not item.get("home"):
            continue
        group = "archive" if item["kind"] == "archive" else "vctk, their own sentences" if item["own"] else "vctk, the same sentences"
        if row.get("why"):
            yield Told((group, item["accent"]), item["who"], item.get("line", item.get("piece")), -1, "", 0, "?", None, False, row["why"], (), item["odd"])
            continue
        for k, w in enumerate(row["words"]):
            added = {int(a.split()[0]): a for a in w.get("added") or []}
            for i, s in enumerate(w["sounds"]):
                p, _, verdict, instead = s.split()
                alarm = not verdict.startswith("GOOD") or i in added
                yield Told((group, item["accent"]), item["who"], item.get("line", item.get("piece")), k, w["w"], i, p, alarm, alarm and verdict.endswith("!"), "+" if i in added else instead, tuple(w["said"]), item["odd"])


def share(a, b, who, draws=4000, seed=5):
    """Alarms in a hundred sounds with the interval of 95%, drawing people; and the draws themselves, to compare two groups."""
    names, back = np.unique(who, return_inverse=True)
    x, n = np.bincount(back, a, len(names)), np.bincount(back, b, len(names))
    w = np.random.default_rng(seed).multinomial(len(names), np.full(len(names), 1 / len(names)), draws)
    s = 100 * (w @ x) / np.maximum(w @ n, 1)
    return 100 * x.sum() / max(n.sum(), 1), np.quantile(s, (.025, .975)), s


def natives(out, folders, part=None):
    """@param part "odd" to look for what is wrong, "even" for the count at the end, nothing for everybody"""
    by = collections.defaultdict(list)
    for t in told_to_natives(folders):
        if part is None or t.odd == (part == "odd"):
            by[t.group].append(t)
    R = {"part": part or "everybody"}
    for g in sorted({g for g, _ in by}):
        home = [t for t in by[g, AT_HOME] if t.alarm is not None]
        theirs, _, base = share(np.array([t.alarm for t in home], float), np.ones(len(home)), np.array([t.who for t in home]), seed=6)
        usual_ = collections.defaultdict(set)
        for t in home:
            if t.alarm:
                usual_[t.line, t.w, t.word, t.place].add(t.who)
        americans = len({t.who for t in home})
        print(f"\n{g} ({R['part']}): alarms in 100 sounds of natives\n{'':24s}people  sounds alarms   of 100  [95%]          words of 100 with something said | against the Americans")
        R[g] = {}
        for (h, accent), ts in sorted(by.items(), key=lambda x: -len({t.who for t in x[1]})):
            if h != g:
                continue
            ok = [t for t in ts if t.alarm is not None]
            who = np.array([t.who for t in ok])
            v, (lo, hi), s = share(np.array([t.alarm for t in ok], float), np.ones(len(ok)), who)
            words = {(t.who, t.line, t.word): bool(t.said) for t in ok}
            d = np.quantile(s - base, (.025, .975))
            n = len(set(who))
            ratio = v / max(theirs, 1e-9)
            unfair = accent != AT_HOME and ratio > 1.5 and d[0] > 0
            verdict = "" if accent == AT_HOME else f"{ratio:4.1f} times, difference [{d[0]:+.2f} {d[1]:+.2f}]" + ("" if n >= 8 else "  few people") + ("  UNFAIR" if unfair and n >= 8 else "")
            print(f"{accent:24s}{n:6d}{len(ok):8d}{sum(t.alarm for t in ok):7d}   {v:6.2f}  [{lo:.2f} {hi:.2f}]   {100 * sum(words.values()) / max(len(words), 1):6.1f}                             {verdict}")
            places = []
            if accent != AT_HOME:
                seen, what = collections.defaultdict(set), collections.defaultdict(collections.Counter)
                for t in ok:
                    if t.alarm:
                        seen[t.line, t.w, t.word, t.place].add(t.who)
                        what[t.line, t.w, t.word, t.place][f"{t.sound}>{t.named}"] += 1
                for k, people_ in seen.items():
                    mine, there = len(people_) / n, len(usual_[k]) / max(americans, 1)
                    if len(people_) >= 3 and mine >= .2 and there <= mine / 3:
                        places.append({"line": k[0], "word": k[1], "place": k[3], "what": what[k].most_common(2), "of the accent": round(mine, 2), "of the Americans": round(there, 2)})
                for q in sorted(places, key=lambda q: -q["of the accent"])[:14]:
                    print(f"      {q['word']:14s} {q['what'][0][0]:9s} {100 * q['of the accent']:3.0f}% of them, {100 * q['of the Americans']:3.0f}% of the Americans")
            R[g][accent] = {"people": n, "sounds": len(ok), "alarms": int(sum(t.alarm for t in ok)), "alarms of 100": round(v, 3), "interval": [round(lo, 3), round(hi, 3)], "difference": [round(float(x), 3) for x in d], "unfair": bool(unfair and n >= 8),
                            "words of 100": round(100 * sum(words.values()) / max(len(words), 1), 2), "not judged": len(ts) - len(ok), "places": places}
        # What it is about, whoever says it.
        c = collections.Counter(f"{t.sound}>{t.named}" for (h, _), ts in by.items() if h == g for t in ts if t.alarm)
        print("   what is said most:", ", ".join(f"{k} {v}" for k, v in c.most_common(16)))
    json.dump(R, open(out, "w", encoding="utf8"), indent=1, ensure_ascii=False)


def learners(out, folders):
    """By first language, with what 185 natives do as the measure of what is no mistake (judge.py knew 40)."""
    folders = [f for f in folders if any(i["kind"] == "archive" for i in J.rows_of(f)[:1])]
    n, seen, cs = collections.Counter(), collections.defaultdict(collections.Counter), []
    for f in folders:
        for i in J.rows_of(f):
            if i["home"] and "truth" in i:
                for w, word in enumerate(i["truth"]):
                    for k, (_, q, _, _) in enumerate(word):
                        n[i["piece"], w, k] += 1
                        seen[i["piece"], w, k][q] += 1
    at_home = {(at, q): c / n[at] for at, all_ in seen.items() for q, c in all_.items()}
    for item, row in H.results(folders):
        if "truth" in item:
            for c in J.cases(item, row, at_home):
                cs.append((("natives" if item["home"] else "Brazil" if item["country"] == "brazil" else item["language"]), c))
    R = {}
    groups = collections.defaultdict(list)
    for g, c in cs:
        groups[g].append(c)
        if g not in ("natives", "Brazil"):
            groups["everybody else"].append(c)
        if g in ("spanish", "italian", "french", "romanian", "catalan", "portuguese", "galician"):
            groups["languages like ours"].append(c)

    def line(name, rows):
        who = np.array([c.who for c in rows])
        wrong, alarm = np.array([c.wrong is True for c in rows]), np.array([c.alarm for c in rows])
        fine, decided = np.array([c.wrong is False for c in rows]), np.array([c.decided for c in rows])
        f = lambda x: x.astype(float)  # noqa: E731
        return {"people": len(set(who)), "wrong": int(wrong.sum()), "found": int((wrong & alarm).sum()), "found %": J.interval(f(wrong & alarm), f(wrong), who), "fine": int((fine & decided).sum()), "false alarms": int((fine & alarm).sum()),
                "false alarms %": J.interval(f(fine & alarm), f(fine & decided), who), "right of 100 alarms": J.interval(f(wrong & alarm), f((wrong | fine) & alarm), who)}
    big = [g for g, v in groups.items() if len({c.who for c in v}) >= 15]
    print("natives with a transcription:", max(n.values(), default=0))
    print(f"\n{'':22s}people  wrong  found      %  [95%]        |  false alarms %  [95%]     | of 100 alarms, right")
    for g in sorted(big, key=lambda g: (g not in ("Brazil", "natives", "languages like ours", "everybody else"), -len(groups[g]))):
        r = R[g] = {"all": line(g, groups[g])}
        a = r["all"]
        show = lambda v: "      -        " if v is None else f"{v[0]:5.1f} [{v[1]:4.1f} {v[2]:4.1f}]"  # noqa: E731
        print(f"{g:22s}{a['people']:6d}{a['wrong']:7d}{a['found']:7d}  {show(a['found %'])} |  {show(a['false alarms %'])}  | {show(a['right of 100 alarms'])}")
    for g in ("Brazil", "languages like ours", "everybody else"):
        kinds = collections.defaultdict(list)
        for c in groups[g]:
            kinds[c.sound].append(c)
        print(f"\n{g}, sound by sound\nsound   wrong  found      %  [95%]        | false alarms % | what was said instead: how often, and how often the app says something")
        for p, v in sorted(kinds.items(), key=lambda t: -sum(c.wrong is True for c in t[1])):
            a = line(p, v)
            if a["wrong"] < 10:
                continue
            R[g][p] = a
            instead, got = collections.Counter(c.truth for c in v if c.wrong), collections.Counter(c.truth for c in v if c.wrong and c.alarm)
            print(f"{p:6s}{a['wrong']:7d}{a['found']:7d}  {show(a['found %'])} | {show(a['false alarms %'])} | " + ", ".join(f"{q} {got[q]}/{k}" for q, k in instead.most_common(4)))
            R[g][p]["instead"] = {q: [got[q], k] for q, k in instead.items()}
    json.dump(R, open(out, "w", encoding="utf8"), indent=1, ensure_ascii=False)


# ---------------------------------------------------------------------------------- limits

KIN = {"England": "England and the south", "Wales": "England and the south", "New Zealand": "England and the south", "South Africa": "England and the south", "Australia": "England and the south",
       "Scotland": "Scotland", "Ireland": "Ireland", "Northern Ireland": "Ireland", "United States": "North America", "Canada": "North America", "India": "India"}
OWN = {("UH", "Scotland")}  # rule 5d
GONE = {("ER", "STRESS", True)}  # rule 5e


def evidence(folders, fine=None):
    """(habit, in a little word) -> who spoke -> (person, evidence) of natives by accent, of the right words of voices and of their slips.
    @param fine the recordings that may set a limit, as rights.py lets them through; everybody when it is only about looking"""
    ev = collections.defaultdict(lambda: collections.defaultdict(list))
    for folder, item, row in ((f, *r) for f in folders for r in H.results([f])):
        k = item["kind"]
        if fine is not None and (folder, item["id"]) not in fine or row.get("why") or k == "native" and item["style"] != "clean" or k == "archive" and not (item["home"] and item["odd"]) or k == "vctk" and not item["odd"] or k not in ("native", "vctk", "archive", "swap"):
            continue
        if len(row["words"]) != len(item["text"].split()):
            continue
        g = {"native": "LibriSpeech", "swap": "voices, right" if item.get("good") else "voices, slips", "archive": "archive, " + item.get("accent", "")}.get(k) or KIN[item["accent"]]
        for n, w in enumerate(row["words"]):
            for s in w["slips"]:
                p, name, before, *v = s.split()
                if H.unjudged(p, name, before) or g == "voices, slips" and (n != item["word"] or name != item["habit"]):
                    continue
                ev[name, w["little"]][g].append((f"{k} {item['who']}", [float(x) for x in v]))
    return ev


def limit_of(h, ear):
    e = h.get("ear") or ear
    return (e["weight"], e["floor"]) if h["becomes"] else (0, 1)


def over_the_ceiling(habits, ev):
    """The habits that doubt natives somewhere more often than habits.py allows: (habit, in little words, who, people, sayings, share, interval)."""
    d = json.load(open(habits, encoding="utf8"))
    for h in d["habits"]:
        name = f"{h['sound']}>{h['becomes'] or '-'}@{h['where']}"
        for g, rows in sorted(ev.get((name, h["little"]), {}).items()):
            who = np.array([p for p, _ in rows])
            if g.startswith("voices") or g == "India" or len(set(who)) < 5 or len(rows) < 40 or (h["sound"], g.replace("archive, ", "")) in OWN:
                continue
            over = H.values([v for _, v in rows], *limit_of(h, d["ear"])) > h["limit"]
            v, (lo, hi), _ = share(over.astype(float), np.ones(len(over)), who)
            if v > 100 * H.OFTEN:
                yield h, name, g, len(set(who)), len(rows), v, lo, hi


def ceiling(habits, folders):
    for h, name, g, people_, n, v, lo, hi in over_the_ceiling(habits, evidence(folders)):
        print(f"{name:14s} {'little' if h['little'] else 'other':6s} {g:34s}{people_:4d} people {n:5d} sayings {v:5.1f}% [{lo:.1f} {hi:.1f}]{'  BREAKS IT' if lo > 100 * H.OFTEN else ''}")


def renew(today, out, folders):
    fine, left = R.permitted(folders, clean=True)  # nobody sets a limit who sits an exam
    print(len(fine), "recordings set the limits;", left, "say a sentence of the exam and have no say")
    d = json.load(open(today, encoding="utf8"))
    ev = evidence(folders, {(i.folder, i.id) for i in fine})
    broken = {(h["sound"], h["where"], h["little"]) for h, *_, lo, _ in over_the_ceiling(today, ev) if lo > 100 * H.OFTEN} | {("S", "HUMMING", False)}

    def again(h, sharing, snow):
        """The habit with its new limits, what it does to each family before and now, and how many of the slips it still finds."""
        rows = ev[f"{h['sound']}>{h['becomes'] or '-'}@{h['where']}", h["little"]]
        slips = [v for _, v in rows["voices, slips"]]
        homes = {g: [v for _, v in r] for g, r in rows.items() if not g.startswith("voices") and g != "India" and (h["sound"], g) not in OWN}
        all_ = [v for r in homes.values() for v in r]
        each = {g: r for g, r in homes.items() if len(r) >= 40}

        def lowest(w, f, most):
            """The lowest limit under which every family, and all of them together, stay below the ceiling, counted on the safe side as habits.py does."""
            t = np.unique(np.r_[H.values(slips, w, f), H.values(all_, w, f)])
            t = np.r_[t, t[-1] + 2, t[-1] + 5]
            worst = np.max([H.smooth(H.values(r, w, f), t) for r in (*each.values(), all_)], 0)
            return float(t[np.flatnonzero(worst <= most)[0]])

        def of(w, f, t):
            return " ".join(f"{g} {100 * float((H.values(r, w, f) > t).mean()):.1f}%" for g, r in {**each, "all natives": all_, "SLIPS": slips}.items())
        now, most = limit_of(h, d["ear"]), (H.OFTEN_SURE if snow else H.OFTEN) / sharing
        ways = [now] if snow or h["becomes"] is None else [(w, f) for w in (0, .25, .5, 1, 2, 4, 8, 16) for f in (.0005, .002, .005, .02, .05)]
        w, f = max(ways, key=lambda x: float(H.smooth(H.values(slips, *x), lowest(*x, most))[0]))
        limit, sure = lowest(w, f, most), lowest(w, f, H.OFTEN_SURE / sharing)
        if (w, f) == now:  # never lower than before: a habit that is far below the ceiling has a price of its own in habits.py
            limit, sure = max(limit, h["limit"]), max(sure, h["sure"])
        found = float(H.smooth(H.values(slips, w, f), limit)[0])
        r = {**h, "limit": round(limit, 2), "sure": round(max(limit, sure), 2), "found": round(found, 3), **({} if h["becomes"] is None else {"ear": {"weight": w, "floor": f}})}
        said = [f"{h['sound']}>{h['becomes'] or '-'}@{h['where']} {'little' if h['little'] else 'other'}: {len(slips)} slips, {len(all_)} sayings of natives", f"   before {of(*now, h['limit'])}",
                f"   now    {of(w, f, limit)}", f"   sure   {of(w, f, r['sure'])}", f"   limit {r['limit']}, sure {r['sure']}, ear {r.get('ear')}"]
        return r, found, said
    for sound, where, little in sorted(broken | GONE):
        mine = [h for h in d["habits"] if (h["sound"], h["where"], h["little"]) == (sound, where, little)]
        if (sound, where, little) in GONE:
            print(f"{sound}@{where} {'little' if little else 'other'}: gone with its {len(mine)} habits")
            d["habits"] = [h for h in d["habits"] if h not in mine]
            continue
        while mine:  # all the habits of a sound at one place share the ceiling
            new = [again(h, len(mine), where == "HUMMING") for h in mine]
            worst = min(range(len(mine)), key=lambda i: new[i][1])
            if new[worst][1] >= .15:
                break
            print(f"{sound}>{mine[worst]['becomes'] or '-'}@{where} {'little' if little else 'other'} finds {100 * new[worst][1]:.0f} of 100 slips below the ceiling: like every habit under 15 it is dropped")
            d["habits"].remove(mine.pop(worst))
        for h, (r, _, said) in zip(mine, new if mine else []):
            h.clear()
            h.update(r)
            print(*said, sep="\n")
    json.dump(d, open(out, "w", encoding="utf8"), indent=1)


if __name__ == "__main__":
    a = sys.argv[1:]
    if a[0] == "archive":
        archive(a[1], a[2], a[3], int(a[4]), int(a[5]))
    elif a[0] == "natives":
        part = a[1][2:] if a[1].startswith("--") else None
        natives(a[2 if part else 1], a[3 if part else 2:], part)
    elif a[0] in ("vctk", "teach", "held"):
        vctk(a[1], a[2:], {"teach": "teach", "held": "exam"}.get(a[0]))
    elif a[0] == "ceiling":
        ceiling(a[1], a[2:])
    elif a[0] == "renew":
        renew(a[1], a[2], a[3:])
    elif a[0] == "learners":
        learners(a[1], a[2:])
    else:
        {"people": people, "fetch": fetch, "letters": letters}[a[0]](*a[1:])
