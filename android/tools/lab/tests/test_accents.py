"""Is every accent held under the same ceiling? (accents.py, rule 5) Needs numpy. The numbers are drawn, nobody is recorded."""
import json
import os
import sys
import tempfile
import unittest

import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import accents as A  # noqa: E402

rng = np.random.default_rng(2)
NAMES = ("ER>OW@STRESS", "ER>EH@STRESS", "UH>UW@STRESS")


def drawn(n, middle, people=8):
    """What the first ear says, and how much the second one leans to the other sound."""
    return [(f"p{i % people}", [float(rng.normal(middle, 1.5)), -1.0, -1.0 + float(rng.normal(middle / 4, .5))]) for i in range(n)]


class Accents(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        habit = lambda s, b, limit: {"sound": s, "becomes": b, "where": "STRESS", "little": False, "limit": limit, "sure": limit + 4, "found": .7, "ear": {"weight": 1, "floor": .02}}  # noqa: E731
        self.path = os.path.join(self.dir.name, "habits.json")
        with open(self.path, "w") as f:
            json.dump({"habits": [habit("ER", "OW", -3.0), habit("ER", "EH", -3.0), habit("UH", "UW", -3.0), {**habit("S", "Z", -3.0), "where": "HUMMING"}, {**habit("ER", "OW", -3.0), "becomes": "AA", "little": True}], "ear": {"weight": 1, "floor": .02}}, f)
        self.kept = A.evidence, A.R.permitted

    def tearDown(self):
        A.evidence, A.R.permitted = self.kept
        self.dir.cleanup()

    def renewed(self, ev):
        A.evidence, A.R.permitted = lambda folders, fine=None: ev, lambda folders, clean=True: ([], 0)
        out = os.path.join(self.dir.name, "new.json")
        A.renew(self.path, out, [])
        with open(out) as f:
            return {(h["sound"], h["becomes"]): h for h in json.load(f)["habits"]}

    def world(self, **south):
        """Everybody is far below the limit, but for whom the test says otherwise."""
        ev = {}
        for n in NAMES:
            ev[n, False] = {"North America": drawn(200, -9), "Scotland": drawn(200, -9), "England and the south": drawn(200, south.get(n[:2] + n[3:5], -9)), "voices, slips": drawn(60, 3)}
        ev["S>Z@HUMMING", False] = {"North America": drawn(80, -9), "voices, slips": drawn(60, 3)}
        return A.collections.defaultdict(lambda: A.collections.defaultdict(list), {k: A.collections.defaultdict(list, v) for k, v in ev.items()})

    def test_the_accent_that_was_doubted_is_doubted_no_more(self):
        ev = self.world(EROW=-3)
        was = {(h["sound"], h["becomes"]): h for h in json.load(open(self.path))["habits"]}
        now = self.renewed(ev)
        h = now["ER", "OW"]
        doubted = lambda g, h: float((A.H.values([v for _, v in ev["ER>OW@STRESS", False][g]], h["ear"]["weight"], h["ear"]["floor"]) > h["limit"]).mean())  # noqa: E731
        self.assertGreater(doubted("England and the south", was["ER", "OW"]), .3)
        self.assertLessEqual(doubted("England and the south", h), .03)
        self.assertGreater(doubted("voices, slips", h), .5)
        self.assertEqual(was["UH", "UW"], now["UH", "UW"], "whoever kept the rule stays as they were examined")

    def test_a_habit_that_finds_next_to_nothing_below_the_ceiling_goes(self):
        now = self.renewed(self.world(EREH=6))
        self.assertNotIn(("ER", "EH"), now)
        self.assertIn(("ER", "OW"), now, "and leaves its share of the ceiling to the others")

    def test_what_is_the_accent_itself_has_no_say(self):
        ev = self.world()
        ev["UH>UW@STRESS", False]["Scotland"] = drawn(200, 4)
        ev["ER>OW@STRESS", False]["India"] = drawn(200, 4)
        was = {(h["sound"], h["becomes"]): h for h in json.load(open(self.path))["habits"]}
        now = self.renewed(ev)
        self.assertEqual([was[k] for k in (("UH", "UW"), ("ER", "OW"))], [now[k] for k in (("UH", "UW"), ("ER", "OW"))])

    def test_what_tells_nothing_apart_at_home_is_gone(self):
        self.assertNotIn(("ER", "AA"), self.renewed(self.world()), "the vowel of the little words, rule 5e")

    def test_readers_of_the_two_halves_are_never_the_same(self):
        halves = {v: A.half(v) for v in A.R.VOICES}
        self.assertEqual({"teach", "exam", None}, set(halves.values()))
        self.assertIsNone(A.half("p999"))


if __name__ == "__main__":
    unittest.main()
