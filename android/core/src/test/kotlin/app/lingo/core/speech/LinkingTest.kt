package app.lingo.core.speech

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** The phone measures the boundary between two words as the laboratory does (tools/lab/links.py golden). */
class LinkingTest {
    @Serializable
    private class Case(val name: String, val phones: List<String>, val words: List<Int>, val lengths: List<Int>, val tones: List<Int>, val silence: Int, val spans: List<List<Int>>, val row: List<Double>)

    @Serializable
    private class Golden(val names: List<String>, val cases: List<Case>)

    private val golden = Json.decodeFromString<Golden>(String(javaClass.getResourceAsStream("/speech/links.json")!!.readBytes()))

    private fun sound(c: Case): FloatArray {
        val x = ArrayList<Double>()
        repeat(3200) { x += 0.0 }
        c.lengths.zip(c.tones).forEachIndexed { i, (ms, f) ->
            if (i == 3) repeat(c.silence * 16) { x += 0.0 }
            for (n in 0 until ms * 16) x += if (f == 0) 0.0 else (1..19).sumOf { k -> sin(2 * PI * f * k * (n / 16000.0)) / k } * 0.1
        }
        repeat(3200) { x += 0.0 }
        var z = 7L + c.phones.size
        return FloatArray(x.size) {
            z = (z * 1103515245 + 12345) % (1L shl 31)
            (x[it] + (z / (1L shl 30).toDouble() - 1) * 4e-4).toFloat()
        }
    }

    private fun rows(c: Case) = sound(c).let { pcm -> Linking.measure(pcm, PitchTracker.track(pcm), c.phones.map(Phone::valueOf), c.words.toIntArray(), c.spans.map { FrameSpan(it[0], it[1]) }) }

    @Test
    fun theNumbersAreThoseOfTheLaboratory() {
        assertEquals(golden.names, Linking.NAMES)
        for (c in golden.cases) {
            val got = rows(c)
            assertEquals("the first word has nobody before it", null, got[0])
            for ((k, n) in golden.names.withIndex()) assertEquals("${c.name}: $n", c.row[k], got[1]!![k], 0.002)
        }
    }

    /** Silence between the words must weigh; the closed lips of a P or the K of "pick" must not look the same. */
    @Test
    fun aPauseIsLongerThanAClosedConsonant() {
        val (joined, apart, closed) = golden.cases.map { rows(it)[1]!! }
        val quiet = Linking.NAMES.indexOf("quiet")
        assertTrue("${apart[quiet]}", joined[quiet] < 0.1 && apart[quiet] > 1.0)
        assertTrue("a closed K is ${closed[quiet]}", closed[quiet] in 0.2..0.8 && closed[quiet] < apart[quiet])
    }
}
