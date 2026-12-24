package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.speech.Phone
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.WordResult
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Znow", "zmall": three in ten times with real Brazilians, and until now without a name in the app. */
class SnowTest {
    private fun word(w: String, heardAs: Phone?) = TestData.lexicon.find(w)!!.pronunciations.first().sounds.let { s ->
        WordResult(w, w, 50, s.mapIndexed { i, x -> SoundResult(x.phone, x.symbol, x.stress, if (i == 0) 20 else 95, if (i == 0) SoundVerdict.WRONG else SoundVerdict.GOOD, true, heardAs = if (i == 0) heardAs else null, startMs = 80 * i, endMs = 80 * i + 70) }, "", 0, 0)
    }

    @Test
    fun aVoicedSHasItsOwnAdvice() {
        for (w in listOf("snow", "small", "sleep")) {
            assertEquals(w, "snd.snow", SoundDiagnosis.skillFor(word(w, Phone.Z), 0)!!.id)
            assertEquals("O /s/ de “$w” soou como /z/, de “zoo”.", SoundDiagnosis.message(word(w, Phone.Z), 0, Skills["snd.snow"]!!).replace(Phone.Z.example, "zoo"))
        }
        assertNotEquals("before a T nobody hums", "snd.snow", SoundDiagnosis.skillFor(word("stop", Phone.Z), 0)!!.id)
        assertNotEquals("lost is not hummed", "snd.snow", SoundDiagnosis.skillFor(word("snow", null), 0)!!.id)
    }

    @Test
    fun itsLessonsAreFullOfSnow() {
        val skill = Skills["snd.snow"]!!
        repeat(25) { seed ->
            val m = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed)).create(ModuleFactory.Request(skill, 2.5, false, 0L))
            val said = m.steps.filter { it.sentenceId != null }
            assertTrue("$seed: ${m.steps.map { it.text }}", said.size >= 3)
            for (s in said) assertTrue(s.text, s.text.lowercase().split(' ', '"').any { w -> listOf("sm", "sn", "sl").any(w::startsWith) })
        }
    }
}
