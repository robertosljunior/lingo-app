"""Does the experiment with the inner layers find what is there, and nothing where nothing is? (P1-04) Needs numpy and torch.

Nothing here is a recording: the numbers of every sound are drawn, and the answer is hidden in some of them.
"""
import json
import os
import sys
import tempfile
import unittest

import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import inner as I  # noqa: E402
import rights as R  # noqa: E402


def folder(home, name, kind, people, rng, planted, part, sentences=60):
    """[planted]: how strongly the layer gives a wrong sound away. The judge of today finds every fourth, and blames one fine sound in fifty."""
    f = os.path.join(home, name)
    os.makedirs(f)
    items, rows, signs, inner = [], [], [], []
    for n in range(len(people) * 12):
        who, w, words = people[n % len(people)], [], []
        text = "think ship " + "".join(chr(97 + (n % sentences) // 26 ** e % 26) for e in range(2)) + "x"
        truth, kept = [], []
        for k, sounds in enumerate((["TH", "IH", "NG", "K"], ["SH", "IH", "P"])):
            marks, told = [], []
            for i, p in enumerate(sounds):
                bad = kind == "learner" and rng.random() < .12
                alarm = rng.random() < (.25 if bad else .02)
                marks.append(0.2 if bad else 2.0)
                told.append(f"{p} 50 {'WRONG!' if alarm else 'GOOD'} -")
                kept.append([k, i, len(signs)])
                signs.append(rng.normal(0, 1, 131))
                x = rng.normal(0, 1, (1, 2, 1024))
                x[0, :, :40] += (3.0 if bad else 0) * planted
                inner.append(x)
            truth.append([sounds, marks, 5])
            words.append({"w": text.split()[k], "little": False, "score": 50, "said": [], "hard": [], "sounds": told, "slips": [], "kin": [{"TH": "snd.th", "IH": "snd.ih_iy"}.get(p, "snd.sk") for p in sounds]})
        truth.append([["K"], [2.0], 10])
        # Now and then a word that no dictionary has: its numbers are kept, and nobody judged it.
        known = n % 5 > 0
        if not known:
            kept.append([2, 0, len(signs)])
            signs.append(rng.normal(0, 1, 131))
            inner.append(rng.normal(0, 1, (1, 2, 1024)))
        words.append({"w": text.split()[2], "little": False, "score": 90 if known else None, "said": [], "hard": [], "sounds": ["K 90 GOOD -"] if known else [], "slips": [], "kin": ["snd.sk"] if known else []})
        i = {"id": f"{name}-{n + 1}", "wav": "", "text": text, "kind": kind, "who": who, "part": part}
        items.append({**i, **({"child": n % 4 == 0, "truth": truth, "marks": {}} if kind == "learner" else {"style": "clean", "session": "1"})})
        rows.append({"id": i["id"], "overall": 80, "words": words, "kept": kept})
    for file, v in (("list.jsonl", items), ("heard.jsonl", rows)):
        with open(os.path.join(f, file), "w") as out:
            out.write("".join(json.dumps(x) + "\n" for x in v))
    np.asarray(signs, np.float32).tofile(os.path.join(f, "signs.f32"))
    np.asarray(inner, np.float16).tofile(os.path.join(f, "inner.f16"))
    with open(os.path.join(f, "layers.json"), "w") as out:
        json.dump({"layers": [6]}, out)
    return f


class Inner(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.kept, R.RESERVED = R.RESERVED, os.path.join(self.dir.name, "reserved.txt.gz")
        exam = os.path.join(self.dir.name, "exam")
        os.makedirs(exam)
        with open(os.path.join(exam, "list.jsonl"), "w") as f:
            f.write(json.dumps({"id": "e-1", "kind": "learner", "who": "9999", "part": "test", "text": "nobody else says this"}) + "\n")
        sys.argv = ["rights.py", "reserve", exam]
        R.main()

    def tearDown(self):
        R.RESERVED = self.kept
        self.dir.cleanup()

    def world(self, planted):
        rng = np.random.default_rng(1)
        a = folder(self.dir.name, f"teachers{planted}", "learner", [f"{k:04d}" for k in range(20)], rng, planted, "train", sentences=240)
        b = folder(self.dir.name, f"natives{planted}", "native", [str(300 + k) for k in range(10)], rng, planted, "dev-clean", sentences=1)
        for file in ("list.jsonl",):  # natives read other books than learners
            p = os.path.join(b, file)
            rows = [json.loads(l) for l in open(p)]
            for n, r in enumerate(rows):
                r["text"] = f"think ship {'abcdefghij'[n % 10]}{'abcdefghijklmnop'[n // 10]}y"
            with open(p, "w") as f:
                f.write("".join(json.dumps(r) + "\n" for r in rows))
        return I.Data([a, b])

    def test_a_layer_that_knows_is_heard(self):
        d = self.world(1.0)
        turn = d.turns()
        z = I.in_turns(d, "6", 0, turn)
        new = I.fair(d, z, d.alarm, turn)
        before, after = I.tell(d, d.alarm), I.tell(d, new)
        self.assertLess(before["teachers, adults"], 40)
        self.assertGreater(after["teachers, adults"], 85)
        self.assertLess(after["fine, adults"], before["fine, adults"] + 1.5)
        v = I.verdict(d, "snd.ih_iy", [new.astype(float)] * 3, d.alarm)
        self.assertTrue(v["goes on"], v)

    def test_a_layer_that_knows_nothing_does_not_win(self):
        d = self.world(0.0)
        turn = d.turns()
        z = I.in_turns(d, "6", 0, turn)
        new = I.fair(d, z, d.alarm, turn)
        self.assertLess(I.tell(d, new)["teachers, adults"], 15)
        for f in d.families:
            self.assertFalse(I.verdict(d, f, [new.astype(float)] * 3, d.alarm)["goes on"], f)

    def test_habits_beside_a_head_are_paid_from_the_same_purse(self):
        """What the habits cost is taken off first, and the head gets what is left."""
        z, w = np.arange(100.0), np.ones(100)
        habit = np.zeros(100, bool)
        habit[90:94] = True
        self.assertEqual(10.0, I.limit_for(z, w, .10))
        self.assertEqual(6.0, I.limit_for(z, w, .10, habit), "four of the ten are spent")
        self.assertEqual(-np.inf, I.limit_for(z, w, .03, habit), "the habits alone cost more: the head says nothing")
        d = self.world(1.0)
        turn = d.turns()
        habit = np.zeros(d.n, bool)
        habit[np.flatnonzero(d.wrong)[::3]] = True
        z = I.in_turns(d, "6 as marks" if "6 as marks" in I.AGAIN else "6+signs as marks", 0, turn)
        new = I.fair(d, z, d.today, turn, habit)
        self.assertTrue(new[habit].all())
        self.assertGreater(I.tell(d, new)["teachers, adults"], 80)

    def test_todays_recipe_with_a_layer_next_to_the_signs(self):
        d = self.world(1.0)
        turn = d.turns()
        plain = I.told(d, I.by_recipe(d, [], 0, turn, [])[0], turn)
        z, _ = I.by_recipe(d, [6], 0, turn)
        new = I.told(d, z, turn)
        self.assertGreater(I.tell(d, new)["teachers, adults"], I.tell(d, plain)["teachers, adults"] + 30, "the layer knows, and the signs do not")
        out = os.path.join(self.dir.name, "head")
        with open(os.path.join(self.dir.name, "chosen.json"), "w") as f:
            json.dump({"goes on": ["snd.ih_iy"]}, f)
        I.recipe_teach(out, "6 pressed", os.path.join(self.dir.name, "chosen.json"), d.folders)
        with open(os.path.join(out, "inner.json")) as f:
            self.assertEqual(([6], True, ["snd.ih_iy"]), (lambda r: (r["layers"], r["beside habits"], r["goes on"]))(json.load(f)))
        # And the exam, with people whom nobody has heard before.
        rng = np.random.default_rng(9)
        held = [folder(self.dir.name, "held-learners", "learner", [f"{k:04d}" for k in range(500, 512)], rng, 1.0, "test"), folder(self.dir.name, "held-natives", "native", [str(900 + k) for k in range(6)], rng, 1.0, "test-clean")]
        I.exam(os.path.join(self.dir.name, "exam.json"), out, held)
        with open(os.path.join(self.dir.name, "exam.json")) as f:
            r = json.load(f)
        self.assertGreater(r["head everywhere"]["teachers, adults"], r["today"]["teachers, adults"] + 20)
        self.assertEqual([True, False], [r["families"][f]["won in validation"] for f in ("snd.ih_iy", "snd.sk")])
        self.assertEqual(["snd.ih_iy"], r["passes"], "whoever did not go on from the validation has no exam to pass")
        self.assertLess(r["head where it won"]["teachers, adults"], r["head everywhere"]["teachers, adults"], "elsewhere the judge of today stays")

    def test_the_price_is_never_more_than_today(self):
        z, w = np.array([.1, .2, .3, .4, .5]), np.ones(5)
        for most, under in ((0, 0), (.19, 0), (.2, 1), (.5, 2), (1, 5)):
            self.assertEqual(under, int((z < I.limit_for(z, w, most)).sum()), most)


if __name__ == "__main__":
    unittest.main()
