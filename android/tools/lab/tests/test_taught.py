"""Does the experiment with marked mistakes find what is there, and nothing where nothing is? (taught.py) Needs numpy and torch.

Nothing here is a recording: the numbers of every sound are drawn, and the answer is hidden in some of them.
"""
import json
import os
import sys
import tempfile
import unittest

import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import accents as A  # noqa: E402
import rights as R  # noqa: E402
import taught as T  # noqa: E402

KIN = {"TH": "snd.th", "IH": "snd.ih_iy"}


def folder(home, name, kind, people, rng, planted, part, sentences=40, each=12):
    """[planted]: how strongly the layer gives a wrong sound away. The judge of today finds every fourth, and blames one fine sound in fifty."""
    f = os.path.join(home, name)
    os.makedirs(f)
    items, rows, signs, inner = [], [], [], []
    for n in range(len(people) * each):
        who, words, truth, kept = people[n % len(people)], [], [], []
        text = "think ship " + "".join(chr(97 + (n // len(people) * 7 + n) % sentences // 26 ** e % 26) for e in range(2)) + "x"
        for k, sounds in enumerate((["TH", "IH", "NG", "K"], ["SH", "IH", "P"], ["K"])):
            marks, told, heard = [], [], []
            for i, p in enumerate(sounds):
                bad = kind in ("learner", "marked", "archive") and p != "K" and rng.random() < .15
                alarm = rng.random() < (.25 if bad else .02)
                marks.append(0.2 if bad else 2.0)
                heard.append([p, "T" if bad else p, "", []])
                told.append(f"{p} 50 {'WRONG!' if alarm else 'GOOD'} -")
                kept.append([k, i, len(signs)])
                signs.append(rng.normal(0, 1, 131))
                x = rng.normal(0, 1, (1, 2, 1024))
                x[0, :, :40] += (3.0 if bad else 0) * planted
                inner.append(x)
            truth.append(heard if kind in ("marked", "archive") else [sounds, marks, 5])
            words.append({"w": text.split()[k], "little": False, "score": 50, "said": [], "hard": [], "sounds": told, "slips": [], "kin": [KIN.get(p, "snd.sk") for p in sounds]})
        i = {"id": f"{name}-{n + 1}", "wav": "", "text": text, "kind": kind, "who": who, "part": part}
        i.update({"learner": {"child": n % 4 == 0, "truth": truth, "marks": {}}, "native": {"style": "clean", "session": "1"}, "marked": {"source": "epadb", "truth": truth, "language": "Spanish"},
                  "vctk": {"home": True, "accent": "England", "line": n, "own": False, "odd": True}, "at home": {"kind": "archive", "home": True, "accent": "England", "country": "", "language": "english", "odd": True},
                  "archive": {"home": False, "truth": truth, "piece": n % each, "accent": "", "country": "brazil", "language": "portuguese", "odd": True}}[kind])
        items.append(i)
        rows.append({"id": i["id"], "overall": 80, "words": words, "kept": kept})
    for file, v in (("list.jsonl", items), ("heard.jsonl", rows)):
        with open(os.path.join(f, file), "w") as out:
            out.write("".join(json.dumps(x) + "\n" for x in v))
    np.asarray(signs, np.float32).tofile(os.path.join(f, "signs.f32"))
    np.asarray(inner, np.float16).tofile(os.path.join(f, "inner.f16"))
    with open(os.path.join(f, "layers.json"), "w") as out:
        json.dump({"layers": [7]}, out)
    return f


class Taught(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory(ignore_cleanup_errors=True)
        self.kept, R.RESERVED = R.RESERVED, os.path.join(self.dir.name, "reserved.txt.gz")
        import gzip
        with gzip.open(R.RESERVED, "wb") as f:
            f.write(b"0000000000\n")

    def tearDown(self):
        R.RESERVED = self.kept
        self.dir.cleanup()

    def everybody(self, planted, home="data"):
        rng, h = np.random.default_rng(3), os.path.join(self.dir.name, home)
        teach = [v for v in R.VOICES if A.half(v) == "teach"][:10]
        return [folder(h, "teachers", "learner", [f"{n:04d}" for n in range(15)], rng, planted, "train"), folder(h, "marked", "marked", [f"spkr{n}" for n in range(20)], rng, planted, "train"),
                folder(h, "natives", "native", [str(8000 + n) for n in range(10)], rng, planted, "dev-clean"), folder(h, "readers", "vctk", teach, rng, planted, "teach")]

    def test_what_is_hidden_there_is_found_at_the_same_price(self):
        h = T.Heard(self.everybody(1.0))
        z, _ = T.marks(h, "both 7", 0)
        today = T.tell(h.d, h.d.today, h.judged)
        for mode in T.MODES:
            new = T.tell(h.d, T.fair(h, z, mode), h.judged)
            self.assertGreater(new["found, marked"], today["found, marked"] + 30, mode)
            self.assertLess(new["false, readers"], today["false, readers"] + 1.5, mode)

    def test_where_nothing_is_nothing_is_found(self):
        h = T.Heard(self.everybody(0.0))
        z, _ = T.marks(h, "both 7", 0)
        new, today = (T.tell(h.d, a, h.judged) for a in (T.fair(h, z, "kin"), h.d.today))
        self.assertLess(new["found, marked"], today["found, marked"] + 6)

    def test_nobody_is_judged_by_what_heard_them_or_their_sentence(self):
        h = T.Heard(self.everybody(1.0))
        d = h.d
        for k in range(T.FOLDS):
            use, mine = h.teaches(k, ("teachers", "marked", "readers")), h.judged & (h.turn == k)
            self.assertFalse({*d.who[use]} & {*d.who[mine]})
            same = np.isin(d.source, ("marked", "readers"))
            self.assertFalse({*d.sentence[use[same[use]]]} & {*d.sentence[mine & same]})
        self.assertTrue((h.judged & (d.source == "marked")).any())

    def test_readers_and_their_voices_stand_on_one_side(self):
        teach, exam = ([v for v in R.VOICES if A.half(v) == p] for p in ("teach", "exam"))
        self.assertEqual((29, 28), (len(teach), len(exam)))
        for v in teach:
            self.assertEqual(0, R.VOICES.index(v) % 2, "their voice may teach")
        src = folder(os.path.join(self.dir.name, "all"), "vctk", "vctk", [teach[0], exam[0], next(v for v in R.VOICES if A.half(v) is None)], np.random.default_rng(1), 0, "all")
        kept = os.path.join(self.dir.name, "e")
        T.readers(src, kept)
        with open(os.path.join(kept, "list.jsonl")) as f:
            self.assertEqual({exam[0]}, {json.loads(l)["who"] for l in f})
        for f in (src, kept):
            with self.assertRaises(R.Refused):
                R.permitted([f])

    def exam_after(self, planted):
        """The whole way: sound by sound, the network with its limits, and one look at people who taught nothing. Here every sound goes on: whether the
        rule lets it hangs on a handful of false alarms, so small is this world."""
        fold, at = self.everybody(planted), lambda name: os.path.join(self.dir.name, name)
        T.families(at("families.json"), "both 7, kin", fold)
        with open(at("families.json")) as f:
            self.each = json.load(f)
        with open(at("all.json"), "w") as f:
            json.dump({"goes on": list(self.each["families"])}, f)
        T.teach(at("head"), "both 7, kin", at("all.json"), fold)
        rng, h = np.random.default_rng(8), at("exam")
        T.exam(at("exam.json"), at("head"), [folder(h, "archive", "archive", [f"portuguese{n}" for n in range(20)], rng, planted, "all"), folder(h, "home", "at home", [f"english{n}" for n in range(12)], rng, planted, "all"),
                                             folder(h, "learners", "learner", [f"9{n:03d}" for n in range(12)], rng, planted, "test"), folder(h, "clean", "native", [str(9000 + n) for n in range(8)], rng, planted, "test-clean")])
        with open(at("exam.json")) as f, open(os.path.join(at("head"), "head.json")) as g:
            return json.load(f), json.load(g)

    def test_what_helps_passes_the_exam_and_carries_the_licences(self):
        r, rule = self.exam_after(1.0)
        self.assertEqual(["snd.ih_iy", "snd.sk", "snd.th"], sorted(r["passes"]))
        self.assertGreater(min(v["points"][1] for v in self.each["families"].values()), 50, "and each was seen to help before")
        (today, new, went, mixed), (paid, pays, *_) = r["groups"]["Brazil"]["found %"], r["groups"]["natives, England"]["false %"]
        self.assertGreater(mixed, today + 20)
        self.assertLess(pays, paid + 1.5)
        self.assertEqual(1, len(rule["not for sale"]), "EpaDB taught it, and its licence goes along")
        self.assertIn("CC BY-NC", rule["not for sale"][0])

    def test_what_does_not_help_does_not_pass(self):
        r, _ = self.exam_after(0.0)
        self.assertEqual([], r["passes"])
        self.assertEqual([], self.each["goes on"])

    def test_the_second_round_asks_each_by_their_own_ruler(self):
        """Children are judged as today, the learners of the teachers have no say, and all the rest of the way is the same."""
        import importlib
        os.environ["ROUND"] = "2"
        try:
            importlib.reload(T)
            self.assertEqual(("marked", "voices"), T.TRUTHS)
            h = T.Heard(self.everybody(1.0, "again"))
            r, teaching = T.ruler(h.d), T.ruler(h.d, 1)
            self.assertEqual({-1.0}, set(r[h.d.source == "teachers"]))
            self.assertEqual({1.0}, set(r[h.d.source != "teachers"]))
            self.assertEqual({-1.0, 1.0}, set(teaching[h.d.source == "readers"]), "natives are fine by both")
            self.assertEqual({1.0}, set(teaching[h.d.source == "marked"]))
            for trial in ("asked 7", "asked 7 full"):
                z, _ = T.marks(h, trial, 0)
                new, today = T.tell(h.d, T.fair(h, z, "kin"), h.judged), T.tell(h.d, h.d.today, h.judged)
                self.assertGreater(new["found, marked"], today["found, marked"] + 30, trial)
                self.assertNotIn("false, teachers", new)
            fold, at = h.d.folders, lambda name: os.path.join(self.dir.name, name)
            with open(at("all.json"), "w") as f:
                json.dump({"goes on": list(h.d.families)}, f)
            T.teach(at("head"), "asked 7 full, kin", at("all.json"), fold)
            rng, home = np.random.default_rng(8), at("exam")
            T.exam(at("exam.json"), at("head"), [folder(home, "archive", "archive", [f"portuguese{n}" for n in range(20)], rng, 1.0, "all"), folder(home, "home", "at home", [f"english{n}" for n in range(12)], rng, 1.0, "all"),
                                                 folder(home, "learners", "learner", [f"9{n:03d}" for n in range(12)], rng, 1.0, "test")])
            with open(at("exam.json")) as f:
                r = json.load(f)
            self.assertEqual(["snd.ih_iy", "snd.sk", "snd.th"], sorted(r["passes"]))
            today, new, *_ = r["groups"]["teachers, children"]["found %"]
            self.assertEqual(today, new, "no phonetician has marked a child")
        finally:
            del os.environ["ROUND"]
            importlib.reload(T)

    def test_a_lower_price_finds_less_and_costs_less(self):
        h = T.Heard(self.everybody(.5))
        z, _ = T.marks(h, "both 7", 0)
        full, half = (T.tell(h.d, T.fair(h, z, "free", f), h.judged) for f in (1.0, .5))
        self.assertLessEqual(half["false, marked"], full["false, marked"] + .3)
        self.assertLessEqual(half["found, marked"], full["found, marked"] + 3)


if __name__ == "__main__":
    unittest.main()
