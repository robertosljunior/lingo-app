package app.lingo.core.speech

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MisreadingsTest {
    private val table = TestData.asset("misread.txt").readLines()
    private fun right(word: String) = TestData.lexicon.find(word)!!.pronunciations.first().sounds.map { it.phone }

    /** The table was written by a tool, from the words that the lessons have. It has to fit the dictionary of the app, or a good word would be compared with nonsense. */
    @Test
    fun everyWayFitsTheDictionaryAndTheLessons() {
        val wrong = ArrayList<String>()
        for (l in table) {
            val (word, trap, how) = l.split('\t')
            val (place, sound) = how.split(' ')
            val m = Misread(trap, place[0] == '+', place.drop(1).toInt(), Phone.valueOf(sound))
            val r = right(word)
            if (SpellingTraps.of(word) == null) wrong += "$word is in no lesson"
            if (if (m.added) m.at > r.size else m.at >= r.size || r[m.at] == m.sound) wrong += "$l does not fit $r"
            else if (m.of(r).size != r.size + (if (m.added) 1 else 0) || m.of(r)[m.at] != m.sound || m.instead(r).isEmpty()) wrong += "$l gives ${m.of(r)}"
            // What is right in some accent can be no misreading.
            if (Pronouncer(TestData.lexicon, TestData.homographs).variants(word, null, AccentTarget.ANY).any { v -> v.pronunciation.sounds.map { it.phone } == m.of(r) }) wrong += "$l is good English"
        }
        assertTrue(wrong.joinToString(), wrong.isEmpty())
        assertTrue("${table.size}", table.size > 400)
        assertEquals("W AA L K", Misreadings(table.asSequence(), "[]").of("Walk").first().of(right("walk")).joinToString(" "))
    }

    private val told = Misreadings(table.asSequence(), """[{"trap":"l","sound":"L","limit":0.0,"sure":6.0,"weight":1.0,"floor":0.02},{"trap":"au","sound":"AW","limit":0.0,"sure":6.0,"weight":1.0,"floor":0.02}]""")

    private fun read(text: String, arpa: String, m: Misreadings? = told): Map<String, ReadAsWritten> =
        (Spoken(arpa).judged(text, misreadings = m) as SpeechAssessment.Assessed).words.mapNotNull { w -> w.readAs?.let { w.word.lowercase() to it } }.toMap()

    @Test
    fun aWordReadLetterByLetterIsHeard() {
        assertEquals(mapOf("walk" to ReadAsWritten("l", Phone.L, true)), read("We walk to work now.", "W IY | W AA L K | T UW | W ER K | N AW"))
        assertEquals(setOf("author"), read("The author is here.", "DH AH | AW TH ER | IH Z | HH IY R").keys)
        assertEquals("nobody misread anything", emptyMap<String, ReadAsWritten>(), read("We walk to work now.", "W IY | W AA K | T UW | W ER K | N AW"))
        assertEquals("a slip of the vowel is no L", emptyMap<String, ReadAsWritten>(), read("We walk to work now.", "W IY | W OW K | T UW | W ER K | N AW"))
        assertEquals("said with an L where it belongs", emptyMap<String, ReadAsWritten>(), read("I need some milk now.", "AY | N IY D | S AH M | M IH L K | N AW"))
    }

    /** A way of misreading that the lab has not measured is heard by nobody, and without the table nothing changes. */
    @Test
    fun whatWasNotMeasuredIsNotTold() {
        assertEquals(emptyMap<String, ReadAsWritten>(), read("The guitar is here.", "DH AH | G W IH T AA R | IH Z | HH IY R"))
        assertEquals(emptyMap<String, ReadAsWritten>(), read("We walk to work now.", "W IY | W AA L K | T UW | W ER K | N AW", null))
        val m = told.of("walk").first()
        val ear = FloatArray(Phone.COUNT) { -8f }.also { it[Phone.L.ordinal] = -0.1f }
        assertNull("the recording speaks against it", told.judged(m, right("walk"), -40.0, ear))
        assertEquals(false, told.judged(m, right("walk"), -1.0, ear)?.certain)
    }
}
