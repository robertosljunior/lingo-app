package app.lingo.core.floor

import app.lingo.core.voice.Chunk
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BreathsTest {
    private val rate = 24_000

    /** Speech, silence, speech…, in milliseconds; and a voice is never quite silent. */
    private fun line(vararg ms: Int): FloatArray = ms.flatMapIndexed { i, n -> List(rate / 1000 * n) { k -> (if (i % 2 == 0) 0.2 * sin(2 * PI * 180 * k / rate) * (0.7 + 0.3 * sin(2 * PI * 4 * k / rate)) else 0.0008 * sin(k * 1.7)).toFloat() } }.toFloatArray()

    private fun Breaths.hears(pcm: FloatArray, stretch: Float = 1f, piece: Int = 1920) = apply { pcm.asList().chunked(piece).forEach { add(Chunk(it.toFloatArray(), rate, stretch)) } }

    @Test
    fun breathsAreFoundWhereTheyAre() {
        val b = Breaths(listOf(9, 7, 8)).hears(line(900, 300, 700, 240, 800))
        val first = b.behind(1, whole = true)!!
        val second = b.behind(2, whole = true)!!
        assertTrue("${first.from} ${first.to}", abs(first.from - 900) < 60 && abs(first.to - 1200) < 60)
        assertTrue("${second.from} ${second.to}", abs(second.from - 1900) < 60 && abs(second.to - 2140) < 60)
        assertNull("there is nothing behind the last piece", b.behind(3, whole = true))
    }

    @Test
    fun aShortClosingIsNoBreath() {
        val b = Breaths(listOf(11, 6)).hears(line(500, 90, 500, 280, 600))
        assertTrue(abs(b.behind(1, whole = true)!!.from - 1090) < 60)
    }

    /** A voice runs over a comma, or stops where there is none. How much there was to say tells which pause is which. */
    @Test
    fun theLengthOfTheWordsTellsWhichPauseItIs() {
        val over = Breaths(listOf(9, 7, 8)).hears(line(900, 300, 1500))
        assertTrue("the pause of the first mark", abs(over.behind(1, whole = true)!!.from - 900) < 60)
        assertNull("there was none at the second", over.behind(2, whole = true))
        val more = listOf(line(600, 200, 600, 210, 600), line(600, 160, 600, 330, 600))
        assertTrue("the first of two", abs(Breaths(listOf(6, 12)).hears(more[0]).behind(1, whole = true)!!.from - 600) < 60)
        assertTrue("the second of two", abs(Breaths(listOf(12, 6)).hears(more[1]).behind(1, whole = true)!!.from - 1360) < 60)
        assertNull("in the middle of both nobody guesses", Breaths(listOf(9, 9)).hears(more[0]).behind(1, whole = true))
        assertNull("far from any of them", Breaths(listOf(2, 30)).hears(line(1500, 300, 1700, 300, 100)).behind(1, whole = true))
    }

    @Test
    fun beforeAllOfItIsThereNobodyGuesses() {
        val b = Breaths(listOf(9, 7, 8)).hears(line(900, 300, 700))
        assertNull(b.behind(1, whole = false))
        b.hears(line(0, 240, 800))
        assertEquals("both are known now", true, b.behind(1, whole = false) != null && b.behind(2, whole = false) != null)
    }

    @Test
    fun whatThePlayerDrawsOutIsLongerForTheEar() {
        val b = Breaths(listOf(9, 7)).hears(line(900, 300, 700), stretch = 0.8f)
        assertTrue("${b.behind(1, true)!!.from}", abs(b.behind(1, true)!!.from - 1125) < 80)
    }

    @Test
    fun silenceBeforeTheFirstWordIsNone() {
        assertTrue(abs(Breaths(listOf(8, 7)).hears(line(0, 400, 800, 260, 700)).behind(1, true)!!.from - 1200) < 60)
    }

    @Test
    fun linesBreatheWhereTheyAreWritten() {
        val c = Clauses.of("We only need one person, really. In the morning it's easy, and in the evening it's quiet.")
        assertEquals(listOf("We only need one person,", "really.", "In the morning it's easy,", "and in the evening it's quiet."), c.map { it.text })
        assertEquals(listOf("in", "the", "morning"), c[1].next.map { it.lowercase() })
        assertTrue(c.last().next.isEmpty())
        assertEquals(1, Clauses.of("Hello there").size)
        assertTrue(Clauses.lasts("We only need one person.") in 1400L..2200L)
    }
}
