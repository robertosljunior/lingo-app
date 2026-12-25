"""The guard of the data that teaches (P1-03). python -m unittest discover -s android/tools/lab/tests

Nothing here is a recording: the lists are made up.
"""
import json
import os
import sys
import tempfile
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import rights as R  # noqa: E402


def learner(n, who, text, part="train"):
    return {"id": f"made-up-{n}", "kind": "learner", "who": who, "part": part, "text": text}


class Rights(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()
        self.kept, R.RESERVED = R.RESERVED, os.path.join(self.dir.name, "reserved.txt.gz")

    def tearDown(self):
        R.RESERVED = self.kept
        self.dir.cleanup()

    def folder(self, name, rows):
        f = os.path.join(self.dir.name, name)
        os.makedirs(f)
        with open(os.path.join(f, "list.jsonl"), "w", encoding="utf8") as out:
            out.write("".join(json.dumps(r) + "\n" for r in rows))
        return f

    def reasons(self, *folders):
        return "\n".join(R.wrong(list(R.items(folders))))

    def test_what_may_teach_does(self):
        f = self.folder("a", [learner(1, "0001", "The cat sat down."), {"id": "made-up-2", "kind": "native", "who": "84", "session": "121123", "part": "dev-clean", "text": "go do you hear"},
                              {"id": "made-up-3", "kind": "swap", "voice": "british", "who": "4", "part": "fit", "text": "i think so"}])
        self.assertEqual("", self.reasons(f))
        self.assertEqual(3, len(R.permitted([f])[0]))

    def test_an_exam_never_teaches(self):
        f = self.folder("a", [learner(1, "0002", "One.", part="test")])
        with self.assertRaises(R.Refused):
            R.permitted([f])
        g = self.folder("b", [{"id": "made-up-9", "kind": "archive", "who": "portuguese1", "text": "please call stella"}])
        with self.assertRaises(R.Refused):
            R.permitted([g])

    def test_without_the_right_to_teach_there_is_no_way_on(self):
        source = R.SOURCES["speech-accent-archive"]
        source["parts"]["all"] = "dev"
        try:
            self.assertIn("may not teach (CC BY-NC-SA 4.0)", self.reasons(self.folder("a", [{"id": "made-up-1", "kind": "archive", "who": "portuguese1", "text": "please call stella"}])))
        finally:
            source["parts"]["all"] = "exam"
        self.assertIn("nobody wrote down where", self.reasons(self.folder("b", [{"id": "made-up-2", "kind": "found on a website", "who": "x", "text": "hello"}])))
        self.assertIn("nobody knows who speaks", self.reasons(self.folder("c", [{"id": "made-up-3", "kind": "learner", "part": "train", "text": "hello"}])))

    def test_what_is_not_for_sale_teaches_and_says_so(self):
        f = self.folder("a", [learner(1, "0001", "The cat sat down."), {"id": "made-up-2", "kind": "marked", "source": "epadb", "who": "spkr1", "part": "train", "text": "we ran out of shampoo"},
                              {"id": "made-up-3", "kind": "marked", "source": "l2-arctic", "who": "ABA", "part": "exam", "text": "will we ever forget it"}])
        may, _ = R.permitted([f])
        self.assertEqual(["epadb, CC BY-NC 4.0", "l2-arctic, CC BY-NC 4.0"], R.not_for_sale(may))
        self.assertEqual([], R.not_for_sale([i for i in may if i.source == "speechocean762"]), "what the app has today is bound by nobody")
        self.assertEqual("epadb spkr1", may[1].person)

    def test_nobody_is_on_both_sides(self):
        f = self.folder("a", [learner(1, "0001", "The cat sat down."), learner(2, "0001", "Another one.", part="test")])
        self.assertIn("person “speechocean762 0001” is on both sides", self.reasons(f))
        # The first voice was made from reader 3922: a recording of that reader is the same person. Voice 251 and reader 251 are two.
        g = self.folder("b", [{"id": "made-up-3", "kind": "swap", "voice": "american", "who": "0", "part": "fit", "text": "i think so"},
                              {"id": "made-up-4", "kind": "native", "who": "3922", "session": "134686", "part": "test-clean", "text": "he hoped there would be stew"}])
        self.assertIn("person “librivox 3922” is on both sides", self.reasons(g))
        h = self.folder("c", [{"id": "made-up-5", "kind": "swap", "voice": "american", "who": "251", "part": "fit", "text": "i think so"},
                              {"id": "made-up-6", "kind": "native", "who": "251", "session": "118436", "part": "test-clean", "text": "he hoped there would be stew"}])
        self.assertEqual("", self.reasons(h))
        self.assertIn("nobody knows who speaks", self.reasons(self.folder("d", [{"id": "made-up-7", "kind": "swap", "voice": "american", "who": "904", "part": "fit", "text": "i think so"}])))

    def test_a_sentence_of_the_exam_is_kept_for_the_exam(self):
        exam = self.folder("exam", [learner(1, "0002", "She sells sea shells.", part="test")])
        teach = self.folder("teach", [learner(2, "0001", "she sells sea-shells"), learner(3, "0003", "Something else.")])
        self.assertIn("sentence “she sells sea shells” is on both sides", self.reasons(exam, teach))
        sys.argv = ["rights.py", "reserve", exam]
        R.main()
        self.assertIn("a sentence of the exam", self.reasons(teach))
        with self.assertRaises(R.Refused):
            R.permitted([teach])
        left, out = R.permitted([teach], clean=True)
        self.assertEqual((["made-up-3"], 1), ([i.id for i in left], out))

    def test_the_pilot_never_gets_in(self):
        home = os.path.join(self.dir.name, "disk")
        f = os.path.join(home, "gravacoes")
        os.makedirs(f)
        with open(os.path.join(f, "list.jsonl"), "w") as out:
            out.write(json.dumps(learner(1, "0001", "The cat sat down.")) + "\n")
        self.assertEqual(1, len(R.permitted([f])[0]))
        open(os.path.join(home, R.PILOT), "w").close()
        with self.assertRaises(R.Refused):
            R.permitted([f])
        # And when somebody copied a recording out of it: the names give it away.
        for bad in ({"id": "P03-A07", "who": "0001"}, {"id": "made-up-1", "who": "P11"}, {"id": "piloto-1", "who": "7"}):
            g = self.folder("copy" + bad["id"] + bad["who"], [{**learner(1, "0001", "The cat sat down."), **bad}])
            self.assertIn("pilot with Brazilians", self.reasons(g))
            with self.assertRaises(R.Refused):
                R.permitted([g])

    def test_turns_of_a_cross_check_share_nobody(self):
        i = list(R.items([self.folder("a", [learner(1, "0001", "One two."), learner(2, "0002", "One two."), learner(3, "0003", "Three.")])]))
        self.assertEqual([], R.apart([i[0]], [i[2]]))
        self.assertEqual(["1 sentences on both sides, such as “one two”"], R.apart([i[0]], [i[1]]))
        self.assertEqual(3, len(R.apart([i[0]], [i[0]])))


if __name__ == "__main__":
    unittest.main()
