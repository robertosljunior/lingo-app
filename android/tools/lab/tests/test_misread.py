"""Do the limits for words that were read letter by letter keep the rules of misread.py? Needs numpy. The numbers are drawn, nobody is recorded."""
import json
import os
import sys
import tempfile
import unittest

import numpy as np

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import misread as M  # noqa: E402

rng = np.random.default_rng(4)


def rows(group, n, gain, ear, way=("l", "L"), added=True):
    """[ear]: how much likelier the second ear finds the sound that gives the word away, in nats."""
    return [M.Seen(way, added, group, f"{group} {i % 9}", float(rng.normal(gain, 1.5)), float(np.log(.02) + max(-6, rng.normal(ear, 1.5))), float(np.log(.02)), "walk") for i in range(n)]


class Misread(unittest.TestCase):
    def test_what_both_ears_tell_apart_is_found_and_natives_are_left_alone(self):
        v = rows("slips", 60, 2, 3) + rows("right", 60, -6, -3) + rows("Ireland", 200, -6, -3) + rows("North America", 200, -7, -3)
        found, w, f, t, sure = M.limit(v)
        self.assertGreater(found, .8)
        self.assertGreaterEqual(sure, t)
        slips, right, homes = M.split(v)
        self.assertLessEqual(np.mean(M.values([r for h in homes.values() for r in h], w, f) > t), .01)
        self.assertLessEqual(np.mean(M.values(right, w, f) > t), .03)

    def test_what_nobody_can_tell_apart_is_not_told(self):
        v = rows("slips", 60, -6, -3) + rows("right", 60, -6, -3) + rows("Ireland", 300, -6, -3)
        self.assertLess(M.limit(v)[0], M.LEAST)

    def test_one_family_of_accents_is_enough_to_raise_the_limit(self):
        slips, right, home = rows("slips", 60, 2, 1), rows("right", 60, -6, -3), rows("North America", 400, -6, -3)
        plain = M.limit(slips + right + home)
        scots = rows("Scotland", 80, 1, 1)  # they say it nearly so themselves
        held = M.limit(slips + right + home + scots)
        self.assertLess(held[0], plain[0] - .2)
        self.assertLessEqual(np.mean(M.values(scots, *held[1:3]) > held[3]), .02)

    def test_rare_ways_share_a_limit_with_their_kind(self):
        kept, seen, permitted = M.seen, None, M.R.permitted
        some = rows("slips", 40, 2, 3) + rows("right", 40, -6, -3) + rows("Ireland", 100, -6, -3)
        some += rows("slips", 9, 2, 3, ("b", "B")) + rows("slips", 9, 2, 3, ("k", "K")) + rows("slips", 9, 2, 3, ("gu", "W")) + rows("right", 23, -6, -3, ("b", "B")) + rows("Ireland", 90, -6, -3, ("k", "K"))
        some += rows("slips", 12, 2, 3, ("ou", "AW"), False)  # too few, and alone in their kind
        with tempfile.TemporaryDirectory() as d:
            try:
                M.seen, M.R.permitted = lambda folders, fine=None: iter(some), lambda folders, clean=True: ([], 0)
                M.decide(os.path.join(d, "out.json"), [])
            finally:
                M.seen, M.R.permitted = kept, permitted
            with open(os.path.join(d, "out.json")) as f:
                told = {(l["trap"], l["sound"]): l for l in json.load(f)}
        self.assertEqual({("l", "L"), ("b", "B"), ("gu", "W")}, set(told), "a K before “know” was never counted in a Brazilian")
        self.assertTrue(told["l", "L"]["alone"])
        self.assertEqual(told["b", "B"]["limit"], told["gu", "W"]["limit"])

    def test_only_what_was_counted_in_brazilians(self):
        c = M.counted()
        self.assertTrue({"l", "b", "au", "ou", "ate", "ous", "s", "tion", "ea", "gu", "ui", "ei"} <= c, c)
        self.assertFalse({"k", "w", "h", "p", "g", "t", "s mudo", "age"} & c, c)

    def test_the_table_of_the_app_is_read_as_the_app_reads_it(self):
        t = M.ways(os.path.join(M.HERE, "..", "..", "app", "src", "main", "assets", "misread.txt"))
        self.assertIn(("l", True, 2, "L"), t["walk"])
        self.assertIn(("au", False, 0, "AW"), t["author"])


if __name__ == "__main__":
    unittest.main()
