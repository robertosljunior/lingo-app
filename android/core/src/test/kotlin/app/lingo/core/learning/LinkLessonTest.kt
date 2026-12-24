package app.lingo.core.learning

import app.lingo.core.TestData
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.SentenceScores
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.Touch
import app.lingo.core.speech.WordResult
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Saying words in one breath: what is measured, what is learned from it, and the lesson that follows. */
class LinkLessonTest {
    private val speech = ConnectedSpeech(TestData.lexicon)
    private val link = Skills["mel.link"]!!

    /** [text] with every word glued to the one before it, except [alone]. */
    private fun said(text: String, vararg alone: String, touch: Touch = Touch.JOINED) = LinksHeard.of(
        speech,
        SpeechAssessment.Assessed(
            text, Strictness.NORMAL,
            SpokenText.tokens(text).flatMap { t -> t.words.map { t to it } }.mapIndexed { i, (t, w) -> WordResult(t.written, w, 90, emptyList(), "", 0, 0, at = t.start, touch = if (i == 0) null else if (w.lowercase() in alone) Touch.APART else touch) },
            SentenceScores(90, 90, 90, 90), FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.NATURAL), null, 1.0, "test",
        ),
    )

    @Test
    fun onePlaceSaysLittle() {
        fun outcome(h: LinksHeard) = EvidenceMaker.fromLinks(h, "x", Setting.CONVERSATION, 0).singleOrNull()?.outcome
        assertEquals(1.0, outcome(said("Pick it up at eight."))!!, 0.0)
        assertTrue(outcome(said("Pick it up at eight.", "it", "up", "at", "eight"))!! < 0.1)
        assertTrue(outcome(said("Pick it up at eight.", "up"))!! in 0.6..0.9)
        assertNull("nothing here could touch twice", outcome(said("Hello, Tom!")))
        assertNull("the sound could not tell", outcome(said("Pick it up at eight.", touch = Touch.UNSURE)))
    }

    /** A sentence comes back in a lesson only when it was right and stood in a row. */
    @Test
    fun ownSentencesComeBackJoined() {
        val h = said("I live in an old apartment.", "in", "an", "old", "apartment")
        assertNull(EvidenceMaker.fromLinks(h, "I live in an old apartment.", Setting.CONVERSATION, 0).single().said)
        val e = EvidenceMaker.fromLinks(h, "I live in an old apartment.", Setting.CONVERSATION, 0, model = true).single()
        assertEquals("I live in an old apartment.", e.said)
        repeat(40) { seed ->
            val m = ModuleFactory(TestData.bank, TestData.pairs, TestData.lexicon, Random(seed)).create(ModuleFactory.Request(link, 2.5, false, 0L, listOf(OwnExample(e.said!!, null)), 3))
            val linked = m.steps.filter { it.kind == StepKind.LINKED }
            assertEquals("the first one is theirs", "I live in an old apartment.", linked.first().text)
            assertTrue(linked.size >= 2)
            linked.forEach { s -> assertTrue(s.text, speech.of(s.text).links.size >= 2 && ConnectedSpeech.JOIN in s.spoken!!) }
            assertTrue("mostly sentences", m.steps.count { ' ' in it.text } >= m.steps.size - 1)
        }
    }

    /** Good sounds in a row of single words are not enough here: the piece that broke is said alone, and then the sentence again. */
    @Test
    fun theGapIsPractisedAndNothingElse() {
        val s = Step(StepKind.LINKED, "Could you pick it up at the station?", spoken = speech.of("Could you pick it up at the station?").marked)
        val f = LessonFlow(LearningModule("mel.link-1", "mel.link", "", "", emptyList(), listOf(s, Step(StepKind.ANSWER, "And you?")), 2, 0), speech, Random(1))
        val next = f.next(StepResult(92, apart = listOf("pick" to "it")))!!
        assertEquals(StepKind.CHUNK, next.kind)
        assertEquals("you pick it up", next.text)
        assertEquals("“pick” e “it” saíram separadas. Primeiro só este pedaço.", f.remark)
        assertEquals("then the whole sentence", s.text, f.next(StepResult(95))!!.text)
        // Joined, or tried often enough: the lesson goes on.
        assertEquals(StepKind.ANSWER, f.next(StepResult(95))!!.kind)
    }

    @Test
    fun aPieceStopsAtAComma() {
        val text = "When you get up, open it."
        val f = LessonFlow(LearningModule("mel.link-1", "mel.link", "", "", emptyList(), listOf(Step(StepKind.LINKED, text)), 2, 0), speech, Random(1))
        assertEquals("open it", f.next(StepResult(92, apart = listOf("open" to "it")))!!.text)
    }

    @Test
    fun nobodyIsKeptInTheSameSentenceForEver() {
        repeat(30) { seed ->
            val f = LessonFlow(LearningModule("mel.link-1", "mel.link", "", "", emptyList(), List(3) { Step(StepKind.LINKED, listOf("Pick it up at eight.", "Take it off at once.", "Put it on again.")[it]) }, 2, 0), speech, Random(seed))
            var n = 0
            while (f.current != null) {
                val pair = f.current!!.text.split(' ').let { it[0] to it[1] }
                f.next(StepResult(90, apart = listOf(pair)))
                assertTrue("it never ends", ++n < 25)
            }
        }
    }
}
