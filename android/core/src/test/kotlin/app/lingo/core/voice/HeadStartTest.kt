package app.lingo.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HeadStartTest {
    private fun piece(seconds: Float, stretch: Float = 1f) = Chunk(FloatArray((seconds * 24_000).toInt()), 24_000, stretch)

    /** Plays a line whose pieces come one after the other, and counts how long the listener hears nothing in the middle of it. */
    private fun holes(ratio: Float, seconds: Float, told: Float = ratio, length: Float = seconds): Pair<Float, Float> {
        var now = 0f
        var begun = -1f
        var until = 0f
        var hole = 0f
        val h = HeadStart(told, length) { c ->
            if (begun < 0) begun = now else if (now > until) hole += now - until
            until = maxOf(until, now) + c.pcm.size / c.rate.toFloat()
            true
        }
        repeat((seconds / 0.16f).toInt()) {
            now += 0.16f * ratio
            assertTrue(h.take(piece(0.16f)))
        }
        h.rest()
        return hole to begun
    }

    @Test
    fun aSlowPhoneThinksLongerAndDoesNotStumble() {
        for (r in listOf(0.9f, 1.1f, 1.4f, 1.6f, 2f)) for (s in listOf(1.5f, 3f, 5f)) {
            val before = holes(r, s, told = 0f).first
            val (after, wait) = holes(r, s)
            assertTrue("$r, $s s: $before before, $after now", after <= before)
            if ((1 - 0.85f / r) * s < 2.5f) assertEquals("$r, $s s", 0f, after, 0.001f)
            assertTrue("$r, $s s: $wait s of waiting", wait <= (2.5f + 0.17f) * r)
        }
        assertTrue("without it there are holes", holes(1.6f, 3f, told = 0f).first > 1.5f)
    }

    @Test
    fun aQuickPhoneNeverWaits() {
        for (r in listOf(0.1f, 0.5f, 0.85f)) assertEquals(0.16f * r, holes(r, 3f).second, 0.001f)
    }

    /** Lines are longer or shorter than their letters say: nothing may be lost, and everything comes in its order. */
    @Test
    fun nothingIsLost() {
        val got = ArrayList<Int>()
        val h = HeadStart(1.5f, 60f) { got += it.pcm.size; true }
        for (i in 1..5) h.take(Chunk(FloatArray(i), 24_000))
        assertTrue("not enough yet", got.isEmpty())
        h.rest()
        assertEquals(listOf(1, 2, 3, 4, 5), got)
        h.rest()
        assertEquals("only once", 5, got.size)
    }

    @Test
    fun whoeverStopsListeningIsNotGivenMore() {
        var given = 0
        val h = HeadStart(1.5f, 2f) { given++; false }
        while (h.take(piece(0.3f))) assertTrue(given == 0)
        assertEquals(1, given)
        assertFalse(h.take(piece(0.3f)))
        h.rest()
        assertEquals(1, given)
    }

    @Test
    fun aLineLastsAboutAsLongAsItsLetters() {
        val line = "Hi! It's so good to see you. How was your week?"
        assertEquals(3.2f, HeadStart.seconds(line, 1f), 0.3f)
        assertEquals(4f, HeadStart.seconds(line, 0.8f), 0.4f)
    }
}
