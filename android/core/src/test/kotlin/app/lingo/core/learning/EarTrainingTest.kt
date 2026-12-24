package app.lingo.core.learning

import app.lingo.core.learning.Listening.Captions
import app.lingo.core.scenario.Noise
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 82. Listening gets closer to life one thing at a time. */
class EarTrainingTest {
    private fun call(lines: Int, again: Int, captions: Captions = Captions.LIVE, noise: Noise = Noise.SOFT, speed: Float = 1f) = Listening(captions, noise, speed, lines, again, again)
    private fun EarTraining.Step.apply(l: Listening) = l.copy(captions = captions ?: l.captions, noise = noise ?: l.noise, speed = speed ?: l.speed, again = 0)

    @Test
    fun fromTheEasiestCallToTheHardestOneThingChangesAtATime() {
        var l = call(8, 0, Captions.LIVE, Noise.OFF, 0.8f)
        val seen = ArrayList<Listening>()
        while (true) {
            val s = EarTraining.next(listOf(l, l)) ?: break
            assertTrue(s.harder)
            assertEquals("one thing at a time", 1, listOfNotNull(s.captions, s.noise, s.speed).size)
            seen += l
            l = s.apply(l)
            assertFalse("never the same twice", seen.any { it.like(l) })
        }
        assertEquals(Captions.OFF to Noise.HARD, l.captions to l.noise)
        assertEquals(1f, l.speed)
        assertEquals(6, seen.size)
    }

    @Test
    fun aHardCallGoesBackByWhatWasChangedLast() {
        var l = call(8, 3, Captions.OFF, Noise.HARD, 1f)
        val back = ArrayList<String>()
        while (true) {
            val s = EarTraining.next(listOf(l)) ?: break
            assertFalse(s.harder)
            back += s.captions?.name ?: s.noise?.name ?: "${s.speed}"
            l = s.apply(l).copy(again = 3)
        }
        assertEquals(listOf("REAL", "AFTER", "SOFT", "LIVE", "0.85"), back)
    }

    @Test
    fun aShortCallOrASingleOneSaysNothing() {
        assertNull(EarTraining.next(emptyList()))
        assertNull("one good call may be luck", EarTraining.next(listOf(call(9, 0))))
        assertNull("too little was said", EarTraining.next(listOf(call(5, 0), call(5, 0))))
        assertNull("two questions in three lines", EarTraining.next(listOf(call(3, 2))))
        assertNull("the other call was in another place", EarTraining.next(listOf(call(9, 0), call(9, 0, noise = Noise.REAL))))
        assertNull("some help was needed: things are right as they are", EarTraining.next(listOf(call(8, 1), call(8, 1))))
        assertNotNull(EarTraining.next(listOf(call(9, 0), call(9, 0))))
    }
}
