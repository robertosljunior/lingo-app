package app.lingo.core.speech

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Three" with a T is "tree", and "think" with a T is still "think". */
class AnotherWordTest {
    private val known = TestData.asset("known_words.txt").readText().lines().filter { it.isNotBlank() }
    private val another = AnotherWord(TestData.lexicon, known.asSequence())

    private fun word(w: String, change: (Int, SoundResult) -> SoundResult): WordResult {
        val sounds = TestData.lexicon.find(w)!!.pronunciations.first().sounds.mapIndexed { i, s -> change(i, SoundResult(s.phone, s.symbol, s.stress, 95, SoundVerdict.GOOD, startMs = 0, endMs = 50)) }
        return WordResult(w, w, 50, sounds, "", 0, 100)
    }

    /** @param from the sound that went wrong, the last one of its kind, @param to what was heard instead; nothing is a sound that is gone */
    private fun said(w: String, from: Phone, to: Phone?): String? {
        val at = TestData.lexicon.find(w)!!.pronunciations.first().sounds.indexOfLast { it.phone == from }
        return another.of(word(w) { i, s -> if (i != at) s else if (to == null) s.copy(verdict = SoundVerdict.MISSING) else s.copy(verdict = SoundVerdict.WRONG, heardAs = to) }, at)
    }

    private fun more(w: String, where: SoundResult.ExtraVowel, vowel: Phone? = null): String? {
        val at = if (where == SoundResult.ExtraVowel.BEFORE) 0 else TestData.lexicon.find(w)!!.pronunciations.first().sounds.lastIndex
        return another.of(word(w) { i, s -> if (i == at) s.copy(extraVowel = where, vowel = vowel) else s }, at)
    }

    /** The judge has one name for the vowels of "far" and "for", and whoever listens has two: "farm" without its M is not "for". */
    @Test
    fun whatWasNotTouchedStaysWhatItWas() {
        assertEquals("far", said("farm", Phone.M, null))
        assertEquals("core", said("corn", Phone.N, null))
        assertEquals("store", said("storm", Phone.M, null))
        for ((w, never) in listOf("dark" to "door", "court" to "car", "heart" to "for")) assertTrue("$w > ${said(w, TestData.lexicon.find(w)!!.pronunciations.first().sounds.last().phone, null)}", said(w, TestData.lexicon.find(w)!!.pronunciations.first().sounds.last().phone, null) != never)
    }

    /** "Part-ee" is "party", and "part-uh" is nothing. */
    @Test
    fun whichVowelWasAddedMatters() {
        assertEquals("party", more("part", SoundResult.ExtraVowel.AFTER, Phone.IY))
        assertEquals("party", more("part", SoundResult.ExtraVowel.AFTER))
        assertNull(more("part", SoundResult.ExtraVowel.AFTER, Phone.AH))
        assertTrue(more("real", SoundResult.ExtraVowel.AFTER, Phone.AH) != "really")
        assertNull("another vowel of a port", more("port", SoundResult.ExtraVowel.AFTER, Phone.IY).takeIf { it == "party" })
    }

    @Test
    fun whatArrivesIsAnotherWord() {
        for ((case, other) in listOf(
            Triple("three", Phone.TH, Phone.T) to "tree", Triple("sit", Phone.IH, Phone.IY) to "seat", Triple("leave", Phone.IY, Phone.IH) to "live", Triple("eat", Phone.IY, Phone.IH) to "it", Triple("hear", Phone.HH, null) to "ear",
            Triple("bad", Phone.AE, Phone.EH) to "bed", Triple("find", Phone.D, null) to "fine", Triple("went", Phone.T, null) to "when", Triple("red", Phone.R, Phone.HH) to "head", Triple("wash", Phone.SH, Phone.CH) to "watch", Triple("seem", Phone.M, Phone.N) to "seen",
        )) assertEquals("${case.first}: ${case.second} as ${case.third}", other, said(case.first, case.second, case.third))
        assertEquals("ready", more("read", SoundResult.ExtraVowel.AFTER) ?: more("red", SoundResult.ExtraVowel.AFTER))
    }

    /** An accent, and everybody understands. */
    @Test
    fun whatIsNoWordStaysTheOneThatWasMeant() {
        for ((w, from, to) in listOf(Triple("think", Phone.TH, Phone.T), Triple("month", Phone.TH, Phone.F), Triple("mother", Phone.DH, Phone.D), Triple("snow", Phone.S, Phone.Z), Triple("video", Phone.D, Phone.JH)))
            assertNull("$w: $from as $to", said(w, from, to))
        assertNull(more("school", SoundResult.ExtraVowel.BEFORE))
        assertNull(more("big", SoundResult.ExtraVowel.AFTER))
    }

    /** That is how natives say them, whatever word it makes; and a sound that was fine makes none. */
    @Test
    fun littleWordsAndGoodSoundsMakeNoOtherWord() {
        assertNull(said("and", Phone.D, null))
        assertNull(said("his", Phone.HH, null))
        assertNull(another.of(word("three") { _, s -> s }, 0))
        assertNull("something is wrong, and nobody knows what", another.of(word("three") { i, s -> if (i == 0) s.copy(verdict = SoundVerdict.WRONG) else s }, 0))
    }

    /** Nobody thinks of a word they hardly know, and names are not in the list. */
    @Test
    fun onlyWordsThatSomebodyThinksOf() {
        val words = known.toSet()
        assertEquals("in order, once each", known.sorted().distinct(), known)
        for (name in listOf("brad", "matt", "john", "london", "maria", "ed")) assertTrue(name, name !in words)
        for (w in known.filter { it.length in 3..5 }) for (to in listOf(Phone.IY, Phone.EH, Phone.T, Phone.S)) {
            val i = w.hashCode().mod(TestData.lexicon.find(w)!!.pronunciations.first().sounds.size)
            val other = another.of(word(w) { k, s -> if (k == i) s.copy(verdict = SoundVerdict.WRONG, heardAs = to) else s }, i) ?: continue
            assertTrue("$w > $other", other in words && other != w && TestData.lexicon.find(other)!!.zipf >= TestData.lexicon.find(w)!!.zipf - 1)
        }
    }
}
