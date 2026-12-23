package app.lingo.core.speech

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class WordsTest {
    private val lex = TestData.lexicon
    private fun say(s: String) = SpokenText.words(s).joinToString(" ")

    @Test
    fun numbersTimesAndMoneyAreReadAloud() {
        assertEquals("the train leaves at seven thirty p m", say("The train leaves at 7:30 pm.").lowercase())
        assertEquals("it costs twenty five dollars fifty", say("It costs $25.50").lowercase())
        assertEquals("nineteen eighty four", say("1984"))
        assertEquals("two thousand five", say("2005"))
        assertEquals("twenty twenty six", say("2026"))
        assertEquals("on the twenty first of may", say("On the 21st of May").lowercase())
        assertEquals("one hundred percent", say("100%"))
        assertEquals("doctor smith is here", say("Dr. Smith is here.").lowercase())
        assertEquals("one thousand two hundred three", say("1,203"))
    }

    @Test
    fun writtenPositionsPointBackAtTheText() {
        val text = "Mrs. Brown arrives at 9:05, doesn't she?"
        for (t in SpokenText.tokens(text)) assertEquals(t.written, text.substring(t.start, t.end))
        assertEquals(listOf("missus", "brown", "arrives", "at", "nine", "oh", "five", "doesn't", "she"), SpokenText.words(text).map { it.lowercase() })
    }

    @Test
    fun dictionaryKnowsCommonWordsAndNothingElse() {
        assertTrue(lex.size > 120_000)
        for (w in listOf("the", "a", "school", "think", "it's", "Wednesday", "comfortable", "zebra")) assertTrue(w, w in lex)
        for (w in listOf("", "xqzt", "eschool", "'")) assertFalse(w, w in lex)
        assertEquals("ˈθɪŋk".removePrefix("ˈ"), lex.find("think")!!.pronunciations.first().ipa)
        assertEquals("ˈwɔːtɚ", lex.find("water")!!.pronunciations.first().ipa)
    }

    private fun variants(w: String, next: String?, a: AccentTarget) = Pronouncer(lex).variants(w, next, a).map { v -> v.pronunciation.sounds.joinToString(" ") { it.phone.name } }

    @Test
    fun everyStandardAccentIsAccepted() {
        assertTrue("K AA" in variants("car", "stops", AccentTarget.ANY))
        assertTrue("K AA R" in variants("car", "stops", AccentTarget.ANY))
        assertFalse("K AA" in variants("car", "stops", AccentTarget.AMERICAN))
        assertTrue("an R links to a vowel", variants("car", "is", AccentTarget.BRITISH).contains("K AA R"))
        assertTrue("B AA TH" in variants("bath", null, AccentTarget.BRITISH))
        assertFalse("B AA TH" in variants("bath", null, AccentTarget.AMERICAN))
        assertTrue("W AA D ER" in variants("water", null, AccentTarget.AMERICAN))
        assertTrue("DH AH" in variants("the", "car", AccentTarget.ANY))
        assertTrue("N Y UW" in variants("new", null, AccentTarget.ANY))
    }

    @Test
    fun brazilianHabitsAreNeverAccepted() {
        assertFalse(variants("think", null, AccentTarget.ANY).any { it.startsWith("S") || it.startsWith("T ") || it.startsWith("F") })
        assertFalse(variants("tea", null, AccentTarget.ANY).any { it.startsWith("CH") })
        assertFalse(variants("school", null, AccentTarget.ANY).any { it.startsWith("IH") || it.startsWith("EH") })
        assertFalse(variants("red", null, AccentTarget.ANY).any { it.startsWith("HH") })
    }

    @Test
    fun unknownWordsAreLeftOutInsteadOfGuessed() {
        assertTrue(Pronouncer(lex).variants("brigadeiro", null, AccentTarget.ANY).isEmpty())
        assertTrue(LetterToSound.guess("brigadeiro")!!.sounds.size >= 6)
        assertNull(LetterToSound.guess("---"))
    }

    @Test
    fun pitchOfAToneIsMeasured() {
        for (hz in listOf(110.0, 220.0, 330.0)) {
            val pcm = FloatArray(16000) { (0.4 * kotlin.math.sin(2 * Math.PI * hz * it / 16000) + 0.2 * kotlin.math.sin(4 * Math.PI * hz * it / 16000)).toFloat() }
            val t = PitchTracker.track(pcm)
            assertEquals(hz, t.median, 1.5)
            assertTrue(t.voicedShare > 0.95)
        }
        assertEquals(0.0, PitchTracker.track(FloatArray(16000)).voicedShare, 0.0)
    }
}
