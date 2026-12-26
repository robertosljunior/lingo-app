"""What counts as a mistake in marks made by phoneticians, and what is only an accent (marked.py). python -m unittest discover -s android/tools/lab/tests

Nothing here is a recording: the marks are made up.
"""
import os
import sys
import unittest

sys.path.insert(0, os.path.join(os.path.dirname(os.path.abspath(__file__)), ".."))
import habits as H  # noqa: E402
import marked as M  # noqa: E402

LEX = H.lexicon(os.path.join(os.path.dirname(os.path.abspath(__file__)), "..", "..", "..", "app", "src", "main", "assets", "lexicon.bin"))


def said(text, *sounds):
    """The answers for a sentence. Each sound is written as it should be, or "IH>IY", "T>-" for none, "S+IY" for one more after it."""
    row = []
    for s in sounds:
        meant, _, heard = s.partition(">")
        meant, _, more = meant.partition("+")
        row.append(M.Said(meant, heard or meant, [more] if more else []))
    truth = M.truth_of(text.split(), row, LEX)
    return [[h for _, h, _, _ in word] for word in truth] if truth else None


class Marked(unittest.TestCase):
    def test_another_sound_is_a_mistake(self):
        # Before an NG nobody tells the two "i" apart, not even natives.
        self.assertEqual([["DH", "AH"], ["SH", "IY", "P"], ["W", "IY", "L"], ["S", None, "NG", "K"]], said("the ship will sink", "DH", "AH", "SH", "IH>IY", "P", "W", "IH>IY", "L", "S", "IH>IY", "NG", "K"))
        self.assertEqual([["B", "IH", "K"], ["AY", "S"]], said("big eyes", "B", "IH", "G>K", "AY", "Z>S"))

    def test_an_accent_has_no_answer(self):
        self.assertEqual([["W", None, "K"]], said("work", "W", "ER>AH", "K"), "as in London")
        self.assertEqual([["K", "AA", None]], said("car", "K", "AA", "R>-"))
        self.assertEqual([["L", "AE", "S", None], ["W", "IY", "K"]], said("last week", "L", "AE", "S", "T>-", "W", "IY", "K"))
        self.assertEqual([["L", "EH", "T"], ["IH", "T"]], said("let it", "L", "EH", "T>DX", "IH", "T"), "a T that is only a touch is right")
        self.assertEqual([["HH", None, "T"]], said("hot", "HH", "AA>O", "T"))
        self.assertEqual([[None, "AY"]], said("buy", "B>BH", "AY"), "a B that hardly closes")

    def test_a_weak_vowel_teaches_nothing(self):
        self.assertEqual([[None, "B", "AW", "T"]], said("about", "AH>AA", "B", "AW", "T"))
        self.assertEqual("AA", said("cup", "K", "AH>AA", "P")[0][1], "a strong one does")

    def test_the_last_sound_of_a_word_before_a_vowel_is_missed(self):
        self.assertEqual("-", said("ate it", "EY", "T>-", "IH", "T")[0][1])
        self.assertIsNone(said("and we", "AE", "N", "D>-", "W", "IY")[0][2])

    def test_a_vowel_more_stands_beside_its_sound(self):
        truth = M.truth_of(["big", "dog"], [M.Said("B", "B", []), M.Said("IH", "IH", []), M.Said("G", "G", ["IY"]), M.Said("D", "D", []), M.Said("AO", "AO", []), M.Said("G", "G", [])], LEX)
        self.assertEqual(["IY"], truth[0][2][3])

    def test_marks_of_another_sentence_are_no_marks(self):
        self.assertIsNone(said("the ship will sink", "K", "AE", "T", "S"))

    def test_the_marks_of_arctic(self):
        row = M.events([
            {"canonical_raw": "sil", "perceived_raw": "sil", "error_type": "silence"}, {"canonical_raw": "sil", "perceived_raw": "IH", "error_type": "addition"},
            {"canonical_raw": "S", "perceived_raw": "S", "error_type": "correct"}, {"canonical_raw": "K", "perceived_raw": "K", "error_type": "correct"},
            {"canonical_raw": "UW1", "perceived_raw": "UH", "error_type": "substitution"}, {"canonical_raw": "L", "perceived_raw": "sil", "error_type": "deletion"}, {"canonical_raw": "Z", "perceived_raw": "Z*", "error_type": "substitution"}])
        self.assertEqual([("S", "S", ["IH"]), ("K", "K", []), ("UW", "UH", []), ("L", "-", []), ("Z", None, [])], [tuple(r) for r in row])


if __name__ == "__main__":
    unittest.main()
