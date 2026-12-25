package app.lingo.core.voice

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The phone reads and speaks as the laboratory does (tools/lab/phonon.py). */
class PhononTest {
    @Serializable
    private class Case(val text: String, val parts: List<String>, val ids: List<List<Int>>)

    @Serializable
    private class Golden(val voice: String, val line: String, val loudness: List<Double>, val calm: List<Double>, val cases: List<Case>)

    private val golden = Json.decodeFromString<Golden>(String(javaClass.getResourceAsStream("/voice/phonon.json")!!.readBytes()))
    private val text = PhononText(Pieces.parse(String(GZIPInputStream(javaClass.getResourceAsStream("/voice/phonon-tokenizer.json.gz")!!).readBytes())))

    @Test
    fun textsAreCutAsInTheLaboratory() {
        for (c in golden.cases) {
            assertEquals(c.text, c.parts, text.parts(c.text))
            assertEquals(c.text, c.ids, c.parts.map(text::pieces))
        }
    }

    @Test
    fun aLongTextIsCutWhereOneBreathes() {
        val parts = text.parts(golden.cases.last().text)
        assertTrue("$parts", parts.size > 1 && parts.all { it.last() in ".!?," })
        assertTrue("nothing to say is nothing said", text.parts(" ... ").isEmpty())
    }

    /** The real networks, where they are: 67 MB that are not in the repository. LINGO_PHONON is the folder that phonon.py fetches. */
    @Test
    fun itSpeaksAsInTheLaboratory() {
        val home = System.getenv("LINGO_PHONON")?.let(::File)
        assumeTrue("the networks are here", home?.isDirectory == true)
        phonon(home!!).use { p ->
            fun moments(delta: Float): List<Double> {
                val made = ArrayList<Float>()
                p.speak(golden.line, golden.voice, delta, warmth = 0f) { part -> part.forEach(made::add); true }
                return made.chunked(Phonon.FRAME).map { q -> sqrt(q.sumOf { it.toDouble() * it } / q.size) }
            }
            for ((delta, right) in listOf(0f to golden.loudness, 0.3f to golden.calm)) {
                val got = moments(delta)
                assertEquals("as long as in the laboratory", right.size, got.size)
                right.zip(got).forEachIndexed { i, (a, b) -> assertTrue("moment $i at $delta: $a and $b", abs(a - b) < 0.004) }
            }
            // Whoever interrupts is obeyed at once, and the next sentence begins clean.
            var parts = 0
            p.speak(golden.line, golden.voice) { ++parts < 3 }
            assertEquals(3, parts)
            assertEquals(golden.loudness.size, moments(0f).size)

            val r = Random(1)
            for (line in listOf("I'll take it! But it costs more than I wanted to pay. Can you do anything about the price?", "I think I know, but I'm not sure.")) {
                val began = System.nanoTime()
                var first = 0L
                var long = 0
                p.speak(line, golden.voice, chance = r) { q -> if (long == 0) first = System.nanoTime() - began; long += q.size; true }
                println("first sound after ${first / 1_000_000} ms, ${long / 24_000.0} s in ${(System.nanoTime() - began) / 1_000_000} ms")
            }
        }
    }

    private fun phonon(home: File): Phonon {
        val env = OrtEnvironment.getEnvironment()
        fun open(name: String) = OrtSession.SessionOptions().use { o -> o.setIntraOpNumThreads(2); env.createSession(File(home, "onnx/$name.onnx").path, o) }
        return Phonon(env, open("flow_lm_q4"), open("mimi_decoder"), text) { v ->
            val b = ByteBuffer.wrap(File(home, "voices/$v.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            FloatArray(b.remaining()).also(b::get)
        }
    }
}
