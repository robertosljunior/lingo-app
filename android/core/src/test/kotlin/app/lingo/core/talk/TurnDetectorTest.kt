package app.lingo.core.talk

import app.lingo.core.learning.SpokenAnswer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnDetectorTest {
    private fun TurnDetector.hear(ms: Int, voice: Boolean, on: (TurnDetector) -> Unit = {}): Int {
        for (i in 1..ms / 32) if (feed(if (voice) .9f else .01f).also { on(this) } == TurnDetector.State.ENDED) return i * 32
        return ms
    }

    /** How long somebody of this level is waited for after two seconds of speech. */
    private fun wait(level: Double, child: Boolean = false, opinion: Double? = null, more: Double = 1.0): Int = TurnDetector(level, child, more).run {
        hear(2000, true)
        hear(6000, false) { if (it.asks && opinion != null) it.opinion(it.pause, opinion) }
    }

    @Test
    fun beginnersGetMoreTime() {
        assertTrue(wait(1.0) > wait(3.0) && wait(3.0) > wait(5.0))
        assertTrue(wait(3.0, child = true) > wait(3.0))
        assertTrue("whoever asked for time has it", wait(3.0, more = 1.6) >= wait(3.0) * 15 / 10)
    }

    @Test
    fun anOpinionMakesTheWaitShorterOrLonger() {
        val usual = wait(3.0)
        assertTrue(wait(3.0, opinion = 0.5) in 600..usual * 6 / 10)
        assertTrue(wait(3.0, opinion = 2.0) >= usual * 19 / 10)
        assertTrue("never at once", wait(5.0, opinion = 0.1) >= 600)
    }

    @Test
    fun itIsAskedOncePerSilenceAndAnOldOpinionIsForgotten() {
        val t = TurnDetector(3.0, false)
        var asked = 0
        val count = { d: TurnDetector -> if (d.asks) asked++ }
        t.hear(1500, true, count)
        t.hear(900, false, count)
        assertEquals(1, asked)
        val first = t.pause
        t.opinion(first, 0.5)
        t.hear(1000, true, count)
        t.opinion(first, 0.5)
        val waited = t.hear(6000, false, count)
        assertEquals(2, asked)
        assertTrue("$waited", waited > 1200)
    }

    @Test
    fun aLongTalkIsNotCutInTheMiddleOfAWord() {
        val t = TurnDetector(3.0, false)
        t.hear(26_000, true)
        assertEquals("nobody is cut while talking", TurnDetector.State.SPEAKING, t.state)
        assertTrue(t.hear(3000, false) <= 450)
        assertEquals("but not for ever", 30, TurnDetector(3.0, false).hear(60_000, true) / 1000)
    }

    @Test
    fun aCoughIsNotAnAnswer() {
        val t = TurnDetector(3.0, false)
        t.hear(64, true)
        assertEquals(TurnDetector.State.WAITING, t.state)
    }

    @Test
    fun whoeverReadsHasFinishedWithTheLastWords() {
        val s = "I have to work tomorrow, but I can come on Sunday."
        assertEquals(true, SpokenAnswer.arrived(s, "I have to work tomorrow but I can come on Sunday"))
        assertEquals("a word in the middle may be lost", true, SpokenAnswer.arrived(s, "I have work tomorrow but I can come on Sunday"))
        assertEquals(false, SpokenAnswer.arrived(s, "I have to work tomorrow"))
        assertEquals(false, SpokenAnswer.arrived(s, "I have"))
        assertNull("the last word was not understood", SpokenAnswer.arrived(s, "I have to work tomorrow but I can come on some day"))
        assertNull(SpokenAnswer.arrived(s, ""))
        assertFalse("only the end is not enough", SpokenAnswer.arrived(s, "on Sunday") == true)
        assertEquals(true, SpokenAnswer.arrived("I'm going to call you.", "I am gonna call you"))
    }
}
