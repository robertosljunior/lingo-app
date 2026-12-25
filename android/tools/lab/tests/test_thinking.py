"""Pieces of talk with an "uh" are cut where the "uh" is, and what is said about them is counted where it belongs (P1-05). The meeting is made up."""
import json
import os
import sys
import tempfile
import unittest
import zipfile

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import thinking as T  # noqa: E402


def words(*said):
    """(word, seconds, silence after it)"""
    t, out = 1.0, []
    for w, long, quiet in said:
        out.append((w, t, t + long))
        t += long + quiet
    return out


def notes(path, said):
    ns = 'xmlns:nite="http://nite.sourceforge.net/"'
    with zipfile.ZipFile(path, "w") as z:
        z.writestr("corpusResources/meetings.xml", f'<root {ns}><meeting observation="M1"><speaker nxt_agent="A" global_name="P1"/></meeting></root>')
        z.writestr("corpusResources/participants.xml", f'<root {ns}><participant global_name="P1" native_language="English"/></root>')
        z.writestr("words/M1.A.words.xml", f"<root {ns}>" + "".join(f'<w starttime="{a}" endtime="{b}">{w}</w>' for w, a, b in said) + "</root>")


class Thinking(unittest.TestCase):
    def setUp(self):
        self.dir = tempfile.TemporaryDirectory()

    def tearDown(self):
        self.dir.cleanup()

    def test_where_somebody_thinks(self):
        path = os.path.join(self.dir.name, "notes.zip")
        notes(path, words(("I", .1, 0), ("think", .3, 0), ("we", .1, 0), ("kept", .3, .05), ("uh", .4, .5), ("the", .1, 0), ("big", .2, .02), ("um", .5, .02), ("key", .3, 0), ("at", .1, .6), ("home", .3, 0)))
        said, tongue = T.meetings(path)
        self.assertEqual("English", tongue["P1"])
        w = said["M1", "P1"]
        found = {(kind, w[i].text, w[j].text) for kind, i, j, _ in T.places(w)}
        self.assertIn(("uh, silence", "kept", "the"), found)
        self.assertIn(("uh, and on", "big", "key"), found)
        self.assertIn(("silence", "at", "home"), found)
        self.assertIn(("plain", "think", "we"), found)
        self.assertNotIn("the", {a for _, a, _ in found}, "nothing can be added to a vowel")
        kind, i, j, uh = next(p for p in T.places(w) if p[0] == "uh, silence")
        a, b = T.around(w, i, j)
        self.assertEqual("I think we kept the big", " ".join(t.text for t in w[a:i + 1] + w[j:b + 1]), "up to the next one, and nobody said uh")

    def test_only_what_belongs_to_the_place_is_counted(self):
        folder = os.path.join(self.dir.name, "talk")
        os.makedirs(folder)
        sounds = lambda n: ["AH 90 GOOD -"] * n  # noqa: E731
        with open(os.path.join(folder, "list.jsonl"), "w") as f:
            f.write(json.dumps({"id": "a", "text": "I kept the big key at", "kind": "talk", "what": "uh, silence", "tongue": "English", "at": 1, "uh": "uh", "length": 300, "who": "x"}) + "\n")
        with open(os.path.join(folder, "heard.jsonl"), "w") as f:
            word = lambda w, n, little=False, said=(), **more: {"w": w, "sounds": sounds(n), "little": little, "said": list(said), **more}  # noqa: E731
            f.write(json.dumps({"id": "a", "words": [
                word("i", 1, True, ["snd.glide!"]), word("kept", 4, lasts=["3 AH 60 260 400"]), word("the", 2, True, ["snd.dh"]), word("big", 3, said=["snd.sk"], lasts=["2 IY 60 80 60"]),
                word("key", 2, said=["snd.sk!"]), word("at", 2, True, ["snd.uh"], lasts=["1 AH 60 50 60"])]}) + "\n")
        out = os.path.join(self.dir.name, "out.json")
        T.read(out, [folder])
        with open(out) as f:
            whole = json.load(f)
        r = whole["uh, silence, natives"]
        self.assertEqual((1, 0.0, 100.0), (r["places"], r["told %"]["200"], r["told %"]["300"]), "the uh was held for 260 ms")
        self.assertEqual({"after a word": [260] * 5}, r["held"], "what follows another word, or the cut, is another matter")
        b = whole["words told about"]["talking, natives"]
        self.assertEqual((4, 75.0, 50.0, 25.0), (b["words"], *(b[k][0] for k in ("as judged", "little words only when sure", "all words only when sure"))), "the, big and key; the first and the last word were cut")

    def test_the_length_is_asked_only_where_it_tells_something(self):
        long = lambda place, vowel: T.suspects({"sounds": ["S 90 GOOD -", "K 90 GOOD -"], "lasts": [f"{place} {vowel} 60 400 60"]})[0]  # noqa: E731
        self.assertFalse(T.told(long(1, "AH"), 200), "somebody thinks")
        self.assertTrue(T.told(long(1, "IY"), 200), "nobody thinks with an ee")
        self.assertTrue(T.told(long(0, "EH"), 200), "eschool")
        self.assertFalse(T.told(T.suspects({"sounds": ["S 90 GOOD -", "K 90 GOOD -"], "lasts": ["0 AH 260 60 60"]})[0], 200), "too far away to be a part of the word")


if __name__ == "__main__":
    unittest.main()
