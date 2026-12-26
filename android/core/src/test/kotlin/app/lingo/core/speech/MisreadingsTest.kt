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

    /** The limits of the app itself, from tools/lab/misread.py: what they hear, and what they cannot hear and therefore never call good. */
    @Test
    fun theLimitsOfTheApp() {
        val app = Misreadings(table.asSequence(), TestData.asset("misread.json").readText())
        fun word(text: String, arpa: String, w: String) = (Spoken(arpa).judged(text, misreadings = app) as SpeechAssessment.Assessed).words.first { it.word.equals(w, true) }
        for ((text, bad, good) in listOf(
            Triple("The author is here.", "DH AH | AW TH ER | IH Z | HH IY R", "DH AH | AA TH ER | IH Z | HH IY R"), Triple("My head is fine.", "M AY | HH IY D | IH Z | F AY N", "M AY | HH EH D | IH Z | F AY N"),
            Triple("It is a private room.", "IH T | IH Z | AH | P R AY V EY T | R UW M", "IH T | IH Z | AH | P R AY V AH T | R UW M"), Triple("My country is big.", "M AY | K AW N T R IY | IH Z | B IH G", "M AY | K AH N T R IY | IH Z | B IH G"),
        )) {
            val w = SpokenText.words(text).first { SpellingTraps.of(it) != null }
            assertEquals("$text, misread", true, word(text, bad, w).readAs?.certain)
            // Of "country" with the vowel of "go" nobody can be sure, so nobody is told that they read it well either.
            word(text, good, w).let { assertEquals("$text, read well", null to (w != "country"), it.readAs to it.readWell) }
            assertTrue("the word pays for it", word(text, bad, w).score!! < word(text, good, w).score!!)
        }
        word("We walk to work now.", "W IY | W AA K | T UW | W ER K | N AW", "walk").let { assertEquals("nobody can tell “uóuk”, and nobody is praised for it", null to false, it.readAs to it.readWell) }
        assertEquals("never counted in Brazilians", emptyList<String>(), table.map { it.split('\t') }.filter { SpellingTraps[it[1]]!!.measured == null }.map { it[0] }.filter { w -> app.of(w).any { m -> SpellingTraps[m.trap]!!.measured == null && app.measured(m) } })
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
        // "Table" where "double" stands: neither its vowel nor the one of "loud" was said, so nobody can be sure of either.
        val third = FloatArray(Phone.COUNT) { -8f }.also { it[Phone.EY.ordinal] = -0.1f; it[Phone.L.ordinal] = -3f }
        assertEquals(false, told.judged(m, right("walk"), 20.0, third)?.certain)
        assertEquals(true, told.judged(m, right("walk"), 20.0, ear)?.certain)
    }

    /** Children hear only what is sure, and so does everybody who talks. A trap that this version does not know has nothing to say. */
    @Test
    fun whatIsOnlySuspectedStaysOnThePage() {
        val doubtful = Misreadings(table.asSequence(), """[{"trap":"l","sound":"L","limit":0.0,"sure":99.0,"weight":1.0,"floor":0.02}]""")
        fun walk(child: Boolean) = (Spoken("W IY | W AA L K | T UW | W ER K | N AW").judged("We walk to work now.", child = child, misreadings = doubtful) as SpeechAssessment.Assessed)
        assertEquals(false, walk(false).words[1].readAs?.certain)
        assertNull(walk(true).words[1].readAs)
        assertNull((app.lingo.core.learning.InPassing.eased(walk(false)) as SpeechAssessment.Assessed).words[1].readAs)
        assertNull(ReadAsWritten("of tomorrow", Phone.L, true).tip("walk"))
    }
}
