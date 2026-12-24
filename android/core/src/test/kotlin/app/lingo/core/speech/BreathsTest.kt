package app.lingo.core.speech

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BreathsTest {
    private val speech = ConnectedSpeech(TestData.lexicon)
    private fun marked(s: String) = speech.of(s).marked.replace('‿', ' ')

    @Test
    fun aLongSentenceHasAPlaceToBreathe() {
        assertEquals("I stayed at home all day | because it was raining.", marked("I stayed at home all day because it was raining."))
        assertEquals("I got home late | and I called her right away.", marked("I got home late and I called her right away."))
        assertEquals("I bought some bread and butter for our breakfast.", marked("I bought some bread and butter for our breakfast."))
        assertEquals("It was so good to see all of you.", marked("It was so good to see all of you."))
        assertEquals("a comma is a place already", "I was tired, but we went out with them anyway.", marked("I was tired, but we went out with them anyway."))
        assertEquals("a short one is said in one go", "Call me when you arrive.", marked("Call me when you arrive."))
    }

    private fun said(text: String, vararg pauses: Pair<String, Int>, touch: Map<String, Touch> = emptyMap()): SpeechAssessment.Assessed = SpeechAssessment.Assessed(
        text, Strictness.NORMAL, ConnectedSpeech.word.findAll(text).map { m -> WordResult(m.value, m.value.lowercase(), 90, emptyList(), "", 0, 0, pauseBeforeMs = pauses.toMap()[m.value] ?: 0, at = m.range.first, touch = touch[m.value]) }.toList(),
        SentenceScores(90, 90, 90, 90), FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.NATURAL), null, 1.0, "test",
    )

    /** The same silence is fine between two ideas and not in the middle of one. */
    @Test
    fun aPauseIsJudgedByWhereItIs() {
        val good = Breaths.pauses(said("I stayed at home all day because it was raining.", "because" to 400))
        assertEquals(0 to 1, good.broken.size to good.natural)
        val bad = Breaths.pauses(said("I stayed at home all day because it was raining.", "home" to 400))
        assertEquals("at" to "home", bad.broken.single().let { it.first to it.second })
        assertEquals("a comma", 1, Breaths.pauses(said("I was tired, but we went out.", "but" to 500)).natural)
    }

    /** Whoever breathes between two ideas did not miss a link there. */
    @Test
    fun aBreathIsNoMissedLink() {
        val text = "I took it back and I asked them for another one."
        val all = said(text, touch = mapOf("it" to Touch.APART, "back" to Touch.JOINED, "I" to Touch.APART, "and" to Touch.APART))
        val apart = LinksHeard.of(speech, all).apart.map { it.first to it.second }
        assertTrue("$apart", "took" to "it" in apart)
        assertTrue("$apart", apart.none { it.first == "back" })
    }
}
