package app.lingo.speak.audio

import app.lingo.core.talk.SpeakingUp
import app.lingo.core.talk.TurnDetector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 67. With headphones the learner interrupts by speaking, and not a moment of what they say is lost on the way. */
class EarTest {
    /** Every frame of 32 ms is filled with its own number, so a hole or a repetition shows. */
    private class Counting(private val each: (Int) -> Unit = {}) : Microphone {
        var opened = 0
        var closed = 0
        private var at = 0
        override fun open() {
            opened++
        }

        override fun read(frame: FloatArray) {
            each(at)
            frame.fill(at++.toFloat())
        }

        override fun close() {
            closed++
        }
    }

    /** A voice in the frames of [spoken], and nothing anywhere else. */
    private class Told(private vararg val spoken: IntRange) : VoiceMeter {
        override fun reset() = Unit
        override fun of(frame: FloatArray) = if (spoken.any { frame[0].toInt() in it }) 0.95f else 0.02f
        override fun close() = Unit
    }

    private fun frames(pcm: FloatArray) = (pcm.indices step Listener.WINDOW).map { pcm[it].toInt() }
    private fun turn() = TurnDetector(3.0, false)

    @Test
    fun theFirstWordOfAnInterruptionIsKept() = runBlocking {
        lateinit var ear: Listener.Ear
        var told = 0
        // The others need a while to stop after they noticed.
        val mic = Counting { if (told > 0 && it == 60) ear.handOver() }
        val listener = Listener(Told(40..90)) { mic }
        ear = listener.ear()
        ear.watch { told++ }
        assertEquals("told once", 1, told)
        val said = frames(listener.listen(turn(), 9000, { false }, ear = ear) { }!!)
        assertEquals("nothing is missing and nothing comes twice", (said.first()..said.last()).toList(), said)
        assertTrue("from ${said.first()}", said.first() in 20..40)
        assertTrue("to ${said.last()}", said.last() in 90..100)
        assertEquals("one microphone for both", 1, mic.opened)
        assertEquals(1, mic.closed)
    }

    @Test
    fun aCoughDoesNotStopAnybody() = runBlocking {
        lateinit var ear: Listener.Ear
        var told = 0
        val mic = Counting { if (it == 80) ear.handOver() }
        val listener = Listener(Told(30..35, 72..75, 120..160)) { mic }
        ear = listener.ear()
        ear.watch { told++ }
        assertEquals(0, told)
        val said = frames(listener.listen(turn(), 9000, { false }, ear = ear) { }!!)
        assertTrue("the little sounds before were no answer: ${said.first()}", said.first() > 100)
    }

    @Test
    fun whoeverBeginsWithTheLastWordOfTheOtherIsHeardFromTheStart() = runBlocking {
        lateinit var ear: Listener.Ear
        var told = 0
        val mic = Counting { if (it == 80) ear.handOver() }
        val listener = Listener(Told(75..130)) { mic }
        ear = listener.ear()
        ear.watch { told++ }
        assertEquals("too short to interrupt", 0, told)
        val said = frames(listener.listen(turn(), 9000, { false }, ear = ear) { }!!)
        assertTrue("${said.first()}", said.first() <= 75)
        assertEquals((said.first()..said.last()).toList(), said)
    }

    /** The player is done before the loudspeaker is: with 200 ms of sound still on its way, the microphone hears the end of the last word. */
    @Test
    fun theLastSyllableOfTheOthersIsNoAnswer() = runBlocking {
        fun heard(tail: Int, vararg spoken: IntRange) = Counting().let { mic -> runBlocking { Listener(Told(*spoken)) { mic }.listen(turn(), 9000, { false }, tail = { tail }) { } }?.let(::frames) }
        assertEquals("taken for the beginning of an answer", 0, heard(0, 0..6, 12..60)!!.first())
        val said = heard(200, 0..6, 12..60)!!
        assertTrue("from ${said.first()}", said.first() in 7..12)
        assertEquals("nothing is missing", (said.first()..said.last()).toList(), said)
        assertTrue("nobody answered", heard(200, 0..6) == null)
        assertTrue("a phone that tells of a whole minute is not believed", heard(60_000, 20..60)!!.first() < 20)
    }

    @Test
    fun theMicrophoneIsFreeAfterACancelledCall() = runBlocking {
        val mic = Counting { Thread.sleep(1) }
        val ear = Listener(Told()) { mic }.ear()
        val job = CoroutineScope(Dispatchers.Default).launch { ear.watch { } }
        while (mic.opened == 0) Thread.sleep(1)
        job.cancelAndJoin()
        ear.close()
        assertEquals(1, mic.closed)
    }

    @Test
    fun halfASecondOfVoiceIsSomebodyWhoWantsToSpeak() {
        fun after(vararg p: Pair<Int, Float>) = SpeakingUp().let { u -> p.flatMap { (n, v) -> List(n) { v } }.indexOfFirst { u.feed(it) } }
        assertTrue(after(20 to 0.02f, 30 to 0.95f) in 30..34)
        assertEquals("a cough", -1, after(20 to 0.02f, 7 to 0.95f, 40 to 0.02f))
        assertEquals("a television next door", -1, after(100 to 0.5f))
        assertTrue("a word with a stop inside", after(5 to 0.95f, 1 to 0.1f, 10 to 0.95f) > 0)
        assertFalse(SpeakingUp().feed(1f))
    }
}
