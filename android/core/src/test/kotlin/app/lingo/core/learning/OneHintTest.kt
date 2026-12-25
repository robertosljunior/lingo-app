package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.SentenceScores
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.Touch
import app.lingo.core.speech.WordResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** One thing at a time, the most useful one, and nothing that nobody is sure of (P2-04). */
class OneHintTest {
    private val speech = ConnectedSpeech(TestData.lexicon)
    private val text = "I will think about it, but not today."

    /** @param wrong the first sound of these words went wrong; @param sure whether the app is certain about that; @param alone words that did not touch the one before them */
    private fun assessed(text: String, wrong: Set<String> = emptySet(), sure: Boolean = true, score: Int = 40, alone: Set<String> = emptySet()): SpeechAssessment.Assessed {
        val words = SpokenText.tokens(text).map { t ->
            val w = t.words.first()
            val bad = w in wrong
            val sounds = TestData.lexicon.find(w)!!.pronunciations.first().sounds.mapIndexed { i, s -> SoundResult(s.phone, s.symbol, s.stress, if (bad && i == 0) 15 else 95, if (bad && i == 0) SoundVerdict.WRONG else SoundVerdict.GOOD, bad && i == 0 && sure, startMs = 0, endMs = 50) }
            WordResult(t.written, w, if (bad) score else 92, sounds, "", 0, 100, at = t.start, touch = if (t.start == 0) null else if (w in alone) Touch.APART else Touch.JOINED)
        }
        return SpeechAssessment.Assessed(text, Strictness.NORMAL, words, SentenceScores(80, 80, 80, 80), FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.NATURAL), null, 1.0, "test")
    }

    private fun hint(a: SpeechAssessment.Assessed, missing: List<String> = emptyList(), linking: Boolean = false, of: String = text) = OneHint.of(of, a, missing, LinksHeard.of(speech, a), linking)

    @Test
    fun whatIsMissingComesFirst() {
        val h = hint(assessed(text, wrong = setOf("think")), listOf("not", "today"))!!
        assertEquals("Não ouvi “not” e “today”.", h.say)
        assertTrue(h.piece!!, "not" in h.piece!!)
        assertEquals("a contraction is said as it is written", "Não ouvi “don't”.", hint(assessed("I don't like cold coffee."), listOf("do", "not"), of = "I don't like cold coffee.")!!.say)
        assertEquals("Não ouvi “at”, “eight” e “please”.", hint(assessed("Call me at eight please."), listOf("at", "eight", "please"), of = "Call me at eight please.")!!.say)
    }

    /** The piece is something people say, and both the voice and the learner can be heard there. */
    @Test
    fun aSoundThatWentWrongIsHeardInItsPiece() {
        // The lesson takes the commas out before it listens.
        val a = assessed(text.replace(",", ""), wrong = setOf("think"))
        val h = hint(a)!!
        assertTrue(h.say, "“think”" in h.say)
        assertEquals("think about it", h.piece)
        assertEquals(listOf("think", "about", "it"), h.words!!.map { a.words[it].written })
        assertEquals("think", a.words[h.word!!].written)
        assertNotNull(h.todo)
        assertNull("a short sentence is its own piece", hint(assessed("I think so.", wrong = setOf("think")), of = "I think so.")!!.piece)
    }

    @Test
    fun theWorstOfTwoIsTold() {
        val a = assessed(text, wrong = setOf("today"), score = 55).let { b -> b.copy(words = b.words.map { w -> if (w.word == "think") assessed(text, wrong = setOf("think"), score = 30).words.first { it.word == "think" } else w }) }
        assertTrue(hint(a)!!.say, "“think”" in hint(a)!!.say)
    }

    /** "It did not come out clearly" is all that can be said, and it is not said about a word that came out well enough. */
    @Test
    fun whatIsOnlySuspectedIsNotToldAsAMistake() {
        val h = hint(assessed(text, wrong = setOf("think"), sure = false))!!
        assertEquals("“think” ainda não ficou claro para mim.", h.say)
        assertEquals("think about it", h.piece)
        assertNull(hint(assessed(text, wrong = setOf("think"), sure = false, score = 75)))
    }

    @Test
    fun wordsThatStandApart() {
        val s = "Could you pick it up at eight?"
        val a = assessed(s, wrong = setOf("eight"), alone = setOf("it"))
        assertTrue("a sound first", "“eight”" in hint(a, of = s)!!.say)
        val h = hint(a, linking = true, of = s)!!
        assertEquals("“pick” e “it” saíram separadas.", h.say)
        assertEquals("you pick it up", h.piece)
        assertEquals(listOf("you", "pick", "it", "up"), h.words!!.map { a.words[it].written })
        assertEquals("“pick” e “it” saíram separadas.", hint(assessed(s, alone = setOf("it")), of = s)!!.say)
    }

    @Test
    fun aboutAGoodSentenceThereIsNothingToSay() = assertNull(hint(assessed(text)))
}
