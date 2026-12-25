"""The whole pilot rehearsed with people who do not exist: tones for voices, dice for ears (P1-02, P1-07).

python -m unittest discover -s android/tools/pilot        Only the standard library. No recording of anybody is used, nor made.
"""
import collections
import contextlib
import datetime
import io
import json
import math
import os
import random
import re
import struct
import subprocess
import sys
import tempfile
import unittest
import urllib.error
import urllib.request
import wave

HERE = os.path.dirname(os.path.abspath(__file__))
sys.path.insert(0, HERE)
sys.path.insert(0, os.path.join(HERE, "..", "lab"))
import pilot as P  # noqa: E402
import rights as R  # noqa: E402

JUDGE = os.path.join(HERE, "..", "lab", "data", "judge.json")
FREE = ["I usually have a coffee with milk before work.", "We need to finish this report by Thursday.", "My brother lives in a small town near the beach.", "I think the meeting was too long."]


def quietly(f, *a, **k):
    out = io.StringIO()
    with contextlib.redirect_stdout(out):
        r = f(*a, **k)
    return r, out.getvalue()


def tone(path, hertz, seconds=.15, rate=16000, channels=1, extra=b""):
    with wave.open(path, "wb") as w:
        w.setnchannels(channels)
        w.setsampwidth(2)
        w.setframerate(rate)
        w.writeframes(b"".join(struct.pack("<h", int(8000 * math.sin(2 * math.pi * hertz * i / rate))) * channels for i in range(int(seconds * rate))))
    if extra:  # a tag like the ones that recorders leave behind
        with open(path, "r+b") as f:
            b = f.read() + b"LIST" + struct.pack("<I", len(extra)) + extra
            f.seek(0)
            f.write(b[:4] + struct.pack("<I", len(b) - 8) + b[8:])


class Rehearsal(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.home = os.path.join(self.dir.name, "piloto")
        P.TOP = os.path.abspath(self.dir.name)
        self.day = datetime.date(2027, 3, 1)
        self.real, P.today = P.today, lambda: self.day
        self.pilot, _ = quietly(P.new, self.home, JUDGE)
        self.codes = {}

    def tearDown(self):
        P.today, P.TOP = self.real, None
        self.dir.cleanup()

    def again(self):
        return P.Pilot(self.home)

    # -- people and recordings that do not exist -------------------------------------------------

    def cast(self, exam=10, tune=4, pieces=21):
        regions = list(P.REGIONS)
        for n in range(exam + tune):
            (who, code), _ = quietly(P.person, self.pilot, "exam" if n < exam else "tune", regions[n % 5], ["20-29", "30-39", "40-49"][n % 3], "fm"[n % 2], P.LEVELS[n % 4], 3 + n % 5, "2027-02-20")
            self.codes[who] = code
        wav = os.path.join(self.dir.name, "x.wav")
        for n, who in enumerate(self.codes):
            tone(wav, 200 + 10 * n)
            for k, item in enumerate(P.reading()):
                P.bring(self.pilot, who, item, wav)
                if k < pieces - 16:
                    P.bring(self.pilot, who, item, wav, noise=True)
            for k, text in enumerate(FREE):
                P.bring(self.pilot, who, f"B{k + 1:02d}", wav, text)

    def play(self, errors=.3, slip=.03, finds=.8, invents=.02, seed=1, second=()):
        """Throws the dice: what everybody really said, what two people and a third heard, and what the app made of it. [second]: where another judge has a say, who finds everything."""
        rng, self.truth, rows = random.Random(seed), {}, []
        for t in self.pilot.pieces:
            words, asked, links = P.questions(t["text"])
            real = {q["id"]: rng.choices(["certo", "trocado", "faltou", "vogal"], [1 - errors, errors * .6, errors * .2, errors * .2 if q["grows"] else 0])[0] for q in asked}
            border = {str(k): rng.choices(["ligadas", "pausa", "ideias"], [.7, .25, .05])[0] for k in links}
            self.truth[t["code"]] = real, border

            def heard(wrong):
                name = lambda a: {"a": a, **({"por": "S"} if a == "trocado" else {})}  # noqa: E731
                other = lambda q: rng.choice([a for a in ("certo", "trocado", "faltou", "duvida") if a != real[q]])  # noqa: B023, E731
                return {"code": t["code"], "sounds": {q: name(other(q) if rng.random() < wrong else a) for q, a in real.items()},  # noqa: B023
                        "links": {k: rng.choice([x for x in P.TOUCHES if x != v]) if rng.random() < wrong else v for k, v in border.items()}, "clear": "sim"}  # noqa: B023
            for who in (1, 2):
                self.assertIsNone(P.keep(self.pilot, who, heard(slip)))
            said = []
            for k, w in enumerate(words):
                s, added, other = [], [], []
                mine = {int(q["id"].split(".")[1]) for q in asked if q["word"] == k and q["family"] in second}
                for i, (p, _) in enumerate(P.sounds(w)):
                    a = real.get(f"{k}.{i}", "certo")
                    marked = rng.random() < (finds if a in ("trocado", "faltou") else invents)
                    if a == "vogal" and rng.random() < finds:
                        added.append(f"{i} AFTER")
                    s.append(f"{P.MERGE.get(p, p)} {30 if marked else 95} {'WRONG!' if marked else 'GOOD'} -")
                    if i in mine:
                        other.append(f"{i} {'marked' if a in ('trocado', 'faltou') else 'fine'}")
                touch = border.get(str(k))
                said.append({"w": w, "sounds": s, "added": added, **({"second": other} if other else {}), "link": None if touch is None else "APART" if rng.random() < (.9 if touch == "pausa" else .01) else "JOINED"})
            # At one border of each sentence the words cannot touch: the app says nothing there, and nobody may blame it.
            mute = rng.choice(links)
            said[mute]["link"] = None
            rows.append({"id": t["code"], "links": [k for k in links if k != mute], **({"second": list(second)} if second else {}), **({"words": said} if rng.random() > .02 else {"why": "NOISY"})})
        # The third one knows the truth.
        for t, s, l, *_ in P.disputes(self.pilot):
            real, border = self.truth[t["code"]]
            self.assertIsNone(P.keep(self.pilot, 3, {"code": t["code"], "sounds": {k: {"a": real[k], **({"por": "S"} if real[k] == "trocado" else {})} for k in s}, "links": {k: border[k] for k in l}}))
        self.heard = os.path.join(self.dir.name, "heard.jsonl")
        with open(self.heard, "w") as f:
            f.write("".join(json.dumps(r) + "\n" for r in rows))

    # -- from the first number to the last file ---------------------------------------------------

    def test_from_end_to_end(self):
        self.cast()
        self.play()
        self.assertEqual([], P.missing(self.pilot, JUDGE))
        # The adjustment may be looked at as often as wanted, and only at its own four people.
        tune, _ = quietly(P.table, self.pilot, self.heard, "tune")
        self.assertEqual(tune, P.table(self.pilot, self.heard, "tune"))
        self.assertTrue(all(r["people"] <= 4 for r in tune.values()))

        t, printed = quietly(P.exam, self.pilot, self.heard, JUDGE)
        print(printed)
        self.assertNotIn("/2", printed, "nobody else was asked")
        ship = t["snd.ih_iy A"]
        self.assertEqual("passa", ship["verdict"], ship)
        self.assertGreaterEqual(ship["kappa"], .8)
        # Every case of the table is a question to which somebody knew the answer, and the shares are those of the dice.
        self.assertEqual(ship["cases"], sum(ship["tp fp fn tn"]) + ship["without an answer"])
        self.assertAlmostEqual(80, ship["found"][0], delta=12)
        self.assertLess(ship["found"][1], ship["found"][0])
        self.assertGreater(ship["found"][2], ship["found"][0])
        self.assertEqual("sem dados", t["snd.th B"]["verdict"], "four free sentences say too little")
        self.assertIsNone(t["snd.th B"]["found"], "no percentage under twenty cases")
        self.assertEqual("passa", t["mel.link A"]["verdict"], t["mel.link A"])
        # Reading and free speech are never added up.
        self.assertEqual({"leitura", "fala livre"}, {r["track"] for r in t.values()})
        self.assertIn("| snd.ih_iy | leitura | 10 |", printed)

        # P1-07: the second time is refused, also when the result was deleted, and by another run of the program.
        for _ in range(2):
            with self.assertRaisesRegex(P.Stop, "já foi feito"):
                P.exam(self.again(), self.heard, JUDGE)
            path = os.path.join(self.home, "contas", "exame.json")
            if os.path.exists(path):
                with open(path, encoding="utf8") as f:
                    kept = json.load(f)
                os.remove(path)
        self.assertEqual(t, kept["table"])
        with self.assertRaisesRegex(P.Stop, "Nada mais entra"):
            P.bring(self.again(), "P01", "B09", os.path.join(self.dir.name, "x.wav"), "one more")

        # Somebody leaves: the wrong code opens nothing, the right one takes everything, also what was laid out for the app.
        p = self.again()
        copies, _ = quietly(P.export, p, "exam")
        self.assertEqual(250 + 2, len(os.listdir(copies)))
        mine = {x["code"] for x in p.pieces if x["person"] == "P03"}
        with self.assertRaisesRegex(P.Stop, "código"):
            P.remove(p, "P03", "AAAAAAAA")
        self.assertEqual(25, len(mine))
        quietly(P.remove, p, "P03", self.codes["P03"].lower())
        self.assertEqual([], P.traces(self.again(), mine | {"P03-"}))
        self.assertFalse(any(os.path.exists(os.path.join(self.home, "som", c + ".wav")) for c in mine))
        self.assertEqual({"removed": "2027-03-01"}, self.again().people["P03"])
        self.assertEqual(13 * 25, len(os.listdir(os.path.join(self.home, "som"))), "the others stay")
        self.assertFalse(os.path.exists(copies))

        # Ninety days after the report everything goes, and nothing else may be done before.
        p = self.again()
        self.assertEqual(datetime.date(2027, 5, 30), p.due())
        with self.assertRaisesRegex(P.Stop, "Ainda faltam 90 dias"):
            P.expire(p)
        self.day = datetime.date(2027, 5, 30)
        with self.assertRaisesRegex(P.Stop, "O prazo venceu"):
            self.again().in_time()
        quietly(P.export, self.again(), "exam")
        quietly(P.expire, self.again())
        self.assertEqual([], os.listdir(os.path.join(self.home, "som")))
        left = [f for d, _, fs in os.walk(self.home) for f in fs]
        self.assertEqual(sorted(["PILOTO.json", "pessoas.json", "trechos.jsonl", "diario.txt"]), sorted(left))
        self.assertTrue(all(v == {"removed": "2027-05-30"} or v == {"removed": "2027-03-01"} for v in self.again().people.values()))

    def test_the_second_judge_sits_the_same_exam(self):
        """There is one exam, and both judges sit it: the one that decides and the one that only counts (P1-06), each in rows of its own."""
        self.cast()
        self.play(second=("snd.ih_iy", "snd.r"))
        t, printed = quietly(P.exam, self.pilot, self.heard, JUDGE)
        one, two = t["snd.ih_iy A"], t["snd.ih_iy/2 A"]
        self.assertEqual((one["cases"], one["wrong"], one["kappa"]), (two["cases"], two["wrong"], two["kappa"]), "the same recordings and the same ears")
        self.assertAlmostEqual(80, one["found"][0], delta=12)
        self.assertGreater(two["found"][0], one["found"][0] + 5, "it misses only what the app refused to judge")
        self.assertLess(two["false"][0], one["false"][0])
        self.assertIn("snd.r/2 A", t)
        self.assertEqual({"snd.ih_iy/2", "snd.r/2"}, {k.split()[0] for k in t if "/2" in k}, "it has no say anywhere else")
        self.assertIn("| snd.ih_iy/2 | leitura | 10 |", printed)
        self.assertIn("segundo juiz", printed)

    def test_a_word_without_a_score_was_not_judged(self):
        """In free talk the app keeps quiet about little words that everybody blurs. That is no answer, neither a right nor a wrong one."""
        self.cast(exam=1, tune=0)
        self.play(errors=0, slip=0, invents=0)
        with open(self.heard) as f:
            rows = [json.loads(l) for l in f]
        before = quietly(P.table, self.pilot, self.heard, "exam")[0]["snd.nasal_end B"]
        quieted = 0
        for r in rows:
            for w in r.get("words", []):
                if w["w"] == "in":
                    w["score"], quieted = None, quieted + 1
                elif w["w"] == "is":
                    w["score"] = 90
        with open(self.heard, "w") as f:
            f.writelines(json.dumps(r) + "\n" for r in rows)
        after = quietly(P.table, self.pilot, self.heard, "exam")[0]["snd.nasal_end B"]
        self.assertEqual(before["cases"], after["cases"], "it is still asked about")
        self.assertEqual(before["without an answer"] + sum(w["w"] == "in" for r in rows for w in r.get("words", []) if self.track(r["id"]) == "B"), after["without an answer"])
        self.assertTrue(quieted)

    def track(self, code):
        return next(t["track"] for t in self.pilot.pieces if t["code"] == code)

    def test_no_exam_before_everything_is_there(self):
        self.cast(exam=3, tune=1)
        with self.assertRaises(P.Stop) as e:
            P.exam(self.pilot, "nothing.jsonl", JUDGE)
        for want in ("pessoas no exame: 3 de 10", "trechos no exame: 75 de 200", "pessoas no ajuste: 1 de 4", "quem ouve nº 1 ainda tem 100 trechos"):
            self.assertIn(want, str(e.exception))
        self.assertIsNone(P.exam_held(self.pilot), "a refusal does not use the exam up")
        # Another judge than the one that was frozen may not sit it.
        other = os.path.join(self.dir.name, "judge.json")
        with open(other, "w") as f:
            f.write("{}")
        self.assertIn("o juiz de hoje não é o que foi congelado quando o piloto começou", P.missing(self.pilot, other))

    def test_an_app_that_guesses_does_not_pass(self):
        self.cast()
        self.play(finds=.3, invents=.25, seed=2)
        t, _ = quietly(P.exam, self.pilot, self.heard, JUDGE)
        self.assertFalse([k for k, v in t.items() if v["verdict"] == "passa" and k.startswith("snd.") and "extra" not in k])

    def test_two_who_do_not_agree_take_the_sound_out(self):
        self.cast()
        self.play(slip=.45, seed=3)
        t, _ = quietly(P.exam, self.pilot, self.heard, JUDGE)
        self.assertEqual("quem ouviu não concorda", t["snd.ih_iy A"]["verdict"], t["snd.ih_iy A"])

    # -- the two who listen know nothing ------------------------------------------------------------

    def test_the_page_tells_nothing_and_takes_only_whole_answers(self):
        self.cast(exam=1, tune=0)
        s, at = P.serve(self.pilot, 1)
        try:
            get = lambda path: urllib.request.urlopen(at + path, timeout=10).read()  # noqa: E731
            self.assertIn(b"Ouvir e marcar", get(""))
            item = json.loads(get("next"))
            told = json.dumps(item)
            t = next(t for t in self.pilot.pieces if t["code"] == item["code"])
            for secret in ("P01", t["id"], "region", "level", "WRONG", "exam", "ruido"):
                self.assertNotIn(secret, told)
            self.assertEqual(b"RIFF", get("som/" + item["code"])[:4])

            def save(a):
                try:
                    return json.loads(urllib.request.urlopen(urllib.request.Request(at + "save", json.dumps(a).encode()), timeout=10).read())
                except urllib.error.HTTPError as e:
                    return json.loads(e.read())
            whole = {"code": item["code"], "sounds": {q["id"]: {"a": "certo"} for q in item["sounds"]}, "links": {str(k): "ligadas" for k in item["links"]}, "clear": "sim"}
            self.assertIn("falta dizer se dá para entender", save({**whole, "clear": None})["error"])
            self.assertIn("falta responder", save({**whole, "sounds": {}})["error"])
            self.assertIn("trocado por qual som", save({**whole, "sounds": {q["id"]: {"a": "trocado"} for q in item["sounds"]}})["error"])
            self.assertEqual({"ok": True}, save(whole))
            self.assertEqual(24, json.loads(get("next"))["left"])
            for wrong in (at.replace(self.pilot_key(at), "nobody"), at + "som/ffffffffffff"):
                with self.assertRaises(urllib.error.HTTPError):
                    urllib.request.urlopen(wrong, timeout=10)
            with self.assertRaises(urllib.error.HTTPError):  # a page of the internet that found the door
                urllib.request.urlopen(urllib.request.Request(at, headers={"Host": "example.org"}), timeout=10)
            self.assertEqual("127.0.0.1", s.server_address[0])
        finally:
            s.shutdown()
            s.server_close()

    @staticmethod
    def pilot_key(at):
        return at.rstrip("/").rsplit("/", 1)[1]

    def test_the_third_sees_only_what_is_disputed(self):
        self.cast(exam=1, tune=0)
        t = self.pilot.pieces[0]
        words, asked, links = P.questions(t["text"])
        a = {"code": t["code"], "sounds": {q["id"]: {"a": "certo"} for q in asked}, "links": {str(k): "ligadas" for k in links}, "clear": "sim"}
        b = json.loads(json.dumps(a))
        b["sounds"][asked[0]["id"]] = {"a": "trocado", "por": "D"}
        P.keep(self.pilot, 1, a), P.keep(self.pilot, 2, b)
        self.assertIsNone(P.truth(self.pilot, t), "nobody has decided yet")
        s, at = P.serve(self.pilot, 3)
        try:
            item = json.loads(urllib.request.urlopen(at + "next", timeout=10).read())
            self.assertEqual({asked[0]["id"]: [{"a": "certo"}, {"a": "trocado", "por": "D"}]}, item["disputed"]["sounds"])
            self.assertEqual({}, item["disputed"]["links"])
        finally:
            s.shutdown()
            s.server_close()
        self.assertIn("falta decidir", P.keep(self.pilot, 3, {"code": t["code"]}))
        self.assertIsNone(P.keep(self.pilot, 3, {"code": t["code"], "sounds": {asked[0]["id"]: {"a": "certo"}}}))
        self.assertEqual("certo", P.truth(self.pilot, t)["sounds"][asked[0]["id"]]["a"])
        self.assertEqual("aqui os dois concordam", P.keep(self.pilot, 3, {"code": self.pilot.pieces[1]["code"]}))

    # -- who and what may come in -------------------------------------------------------------------

    def test_nothing_that_leads_back_to_somebody(self):
        for a in (dict(age="17-26"), dict(age="34"), dict(age="10-19"), dict(region="Recife"), dict(signed=""), dict(signed="2027-03-02"), dict(level="A1"), dict(part="both")):
            with self.assertRaises(P.Stop, msg=str(a)):
                P.person(self.pilot, **{**dict(part="exam", region="NE", age="30-39", sex="f", level="B1", years=2, signed="2027-02-20"), **a})
        (who, code), printed = quietly(P.person, self.pilot, "exam", "NE", "30-39", "f", "B1", 2, "2027-02-20")
        self.assertEqual("P01", who)
        self.assertIn(code, printed)
        with open(os.path.join(self.home, "pessoas.json"), encoding="utf8") as f:
            text = f.read()
        self.assertNotIn(code, text, "the code is only on the paper")
        self.assertEqual({"part", "region", "age", "sex", "level", "years", "signed", "code"}, set(json.loads(text)["P01"]))

    def test_a_recording_leaves_its_past_behind(self):
        quietly(P.person, self.pilot, "exam", "NE", "30-39", "f", "B1", 2, "2027-02-20")
        wav = os.path.join(self.dir.name, "Maria da Silva 2027.wav")
        tone(wav, 300, extra=b"INFOIARTMaria da Silva")
        with open(wav, "rb") as f:
            self.assertIn(b"Maria", f.read())
        P.bring(self.pilot, "P01", "A01", wav)
        name = os.listdir(os.path.join(self.home, "som"))[0]
        self.assertTrue(re.fullmatch(r"[0-9a-f]{12}\.wav", name))
        self.assertEqual([], P.traces(self.pilot, {"Maria"}))
        with open(os.path.join(self.home, "som", name), "rb") as f:
            self.assertNotIn(b"Maria", f.read())
        tone(wav, 300, rate=44100)
        with self.assertRaisesRegex(P.Stop, "16 kHz"):
            P.bring(self.pilot, "P01", "A02", wav)
        tone(wav, 300)
        with self.assertRaisesRegex(P.Stop, "já está aqui"):
            P.bring(self.pilot, "P01", "A01", wav)
        with self.assertRaisesRegex(P.Stop, "escrever o que foi dito"):
            P.bring(self.pilot, "P01", "B01", wav)

    def test_only_a_disk_of_ones_own(self):
        for bad in (os.path.join(HERE, "piloto"), os.path.join(self.dir.name, "OneDrive", "piloto"), os.path.join(self.dir.name, "Google Drive", "x")):
            with self.assertRaisesRegex(P.Stop, "Aqui não"):
                P.new(bad, JUDGE)
        with self.assertRaisesRegex(P.Stop, "já tem coisas"):
            P.new(self.home, JUDGE)

    def test_what_teaches_stops_at_this_door(self):
        self.cast(exam=1, tune=0)
        out, _ = quietly(P.export, self.pilot, "exam")
        self.assertEqual(self.home, os.path.commonpath([self.home, out]), "the copy does not leave the pilot")
        self.assertEqual(25, len(open_lines(os.path.join(out, "list.jsonl"))))
        self.assertTrue(R.pilot_above(self.home) and R.pilot_above(os.path.join(self.home, "som")) and R.pilot_above(out))
        with self.assertRaisesRegex(R.Refused, "never teaches"):
            R.permitted([out])
        # And no sentence of the pilot is ever taught, whoever says it.
        reserved = R.reserved()
        for k, t in P.reading().items():
            self.assertIn(R.number(t), reserved, f"{k} is not among the reserved sentences")

    # -- counting -----------------------------------------------------------------------------------

    def test_kappa(self):
        # Cohen's own kind of example: 45 + 15 agreements of 100, 60 and 70 times "yes".
        pairs = [("y", "y")] * 45 + [("y", "n")] * 15 + [("n", "y")] * 25 + [("n", "n")] * 15
        self.assertAlmostEqual((.60 - .54) / (1 - .54), P.kappa(pairs))
        self.assertEqual(1.0, P.kappa([("y", "y")] * 5))
        self.assertAlmostEqual(0, P.kappa([("y", "y"), ("y", "n"), ("n", "y"), ("n", "n")]))
        self.assertIsNone(P.kappa([]))

    def test_the_measures_are_those_of_the_plan(self):
        m = P.measures([8, 2, 4, 80, 4, 2])
        self.assertEqual({"precision": 80.0, "found": 50.0, "false": 2.4, "coverage": 94.0}, m, "a wrong sound without an answer was not found")
        self.assertIsNone(P.measures([0, 0, 0, 0, 0, 0])["precision"])

    def test_every_difficulty_is_in_four_sentences(self):
        n = collections.Counter()
        for t in P.reading().values():
            words, asked, links = P.questions(t)
            self.assertTrue(all(P.sounds(w) for w in words), t)
            n.update({q["family"] for q in asked} | ({"snd.extra_vowel"} if any(q["grows"] for q in asked) else set()) | ({"mel.link"} if links else set()))
        self.assertEqual(16, len(P.reading()))
        self.assertEqual({}, {k: v for k, v in n.items() if v < 4})
        self.assertTrue({"snd.ih_iy", "snd.ae", "snd.eh", "snd.th", "snd.dh", "snd.extra_vowel", "snd.final_cons", "snd.ed", "snd.ti", "snd.di", "snd.r", "snd.h", "snd.nasal_end", "mel.link"} <= set(n))


@unittest.skipUnless(os.environ.get("BENCH"), "needs the bench of the app, in BENCH, and its phonetic network, in PHONES")
class WithTheApp(unittest.TestCase):
    """The same way with the app itself at its end: six sentences said by a synthetic voice, two of them wrong on purpose (tools/lab/make_fixtures.py)."""
    SAID = {
        "B01": ("think_good", "I think there are three things on the table."), "B02": ("think_bad", "I think there are three things on the table."), "B03": ("school_good", "The school is next to a big park."),
        "B04": ("school_bad", "The school is next to a big park."), "B05": ("question", "Are you coming home tonight?"), "B06": ("other_text", "My brother bought a yellow bicycle yesterday."),
    }

    def test_the_app_answers_what_the_pilot_asks(self):
        android = os.path.join(HERE, "..", "..")
        with tempfile.TemporaryDirectory() as top:
            P.TOP = os.path.abspath(top)
            try:
                p, _ = quietly(P.new, os.path.join(top, "piloto"), JUDGE)
                quietly(P.person, p, "exam", "NE", "30-39", "f", "B1", 2, "2020-01-10")
                for item, (clip, text) in self.SAID.items():
                    P.bring(p, "P01", item, os.path.join(android, "core", "src", "test", "resources", "speech", clip + ".wav"), text)
                out, _ = quietly(P.export, p, "exam")
                heard = os.path.join(out, "heard.jsonl")
                assets = os.path.join(android, "app", "src", "main", "assets")
                subprocess.run(["java", "-Dlingo.assets=" + assets, "-cp", os.path.join(os.environ["BENCH"], "*"), "app.lingo.core.bench.Bench", os.environ["PHONES"], os.path.join(assets, "habits.json"), os.path.join(out, "list.jsonl"), heard, "-", os.path.join(assets, "inner")], check=True)
                told = P.told(p, heard, "exam")
                by = {t["item"]: (told[t["code"]], P.questions(t["text"])[1]) for t in p.pieces}

                def marks(item, family, what="marked"):
                    said, asked = by[item]
                    return [said["sounds"][q["id"]][what] for q in asked if q["family"] == family]
                self.assertEqual([False] * 3, marks("B01", "snd.th"))
                self.assertTrue(all(marks("B02", "snd.th")), "“sink” for “think” is marked")
                self.assertFalse(any(marks("B03", "snd.extra_vowel", "grew") + [x["grew"] for x in by["B03"][0]["sounds"].values()]))
                self.assertTrue(any(x["grew"] for x in by["B04"][0]["sounds"].values()), "“eschool” is marked")
                self.assertFalse(any(x["judged"] for x in by["B06"][0]["sounds"].values()), "another sentence was said: nothing is judged")
                # The second judge has a say in two difficulties and in nothing else, and no word of these begins with an R. Both are asked about the same sounds.
                twice = [(q["family"], said["sounds"][q["id"]]) for said, asked in by.values() for q in asked if "second" in said["sounds"][q["id"]]]
                self.assertEqual({"snd.ih_iy"}, {f for f, _ in twice})
                self.assertEqual(sum(q["family"] == "snd.ih_iy" for _, asked in by.values() for q in asked), len(twice), "also in the sentence that was refused")
                self.assertTrue(any(s["second"]["judged"] for _, s in twice))
                self.assertFalse(any(x.get("second", {}).get("judged") for x in by["B06"][0]["sounds"].values()))
                links = [x for said, _ in by.values() for x in said["links"].values() if x["asked"]]
                self.assertTrue(links and any(x["judged"] for x in links))
                # Everybody who listens hears a good sentence: whatever the app marks is a false alarm, and the table says so.
                for t in p.pieces:
                    words, asked, borders = P.questions(t["text"])
                    for who in (1, 2):
                        self.assertIsNone(P.keep(p, who, {"code": t["code"], "sounds": {q["id"]: {"a": "certo"} for q in asked}, "links": {str(k): "ligadas" for k in borders}, "clear": "sim"}))
                table = P.table(p, heard, "exam")
                print(P.show(table))
                self.assertGreater(table["snd.th B"]["tp fp fn tn"][1], 0)
                self.assertEqual(0, table["snd.th B"]["tp fp fn tn"][0])
            finally:
                P.TOP = None


def open_lines(path):
    with open(path, encoding="utf8") as f:
        return f.read().splitlines()


if __name__ == "__main__":
    unittest.main()
