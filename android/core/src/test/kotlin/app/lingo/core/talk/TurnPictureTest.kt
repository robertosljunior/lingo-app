package app.lingo.core.talk

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnPictureTest {
    @Serializable
    private class Golden(val every: Int, val rows: List<List<Double>>)

    @Serializable
    private class Clip(val clip: String)

    private fun bytes(name: String) = javaClass.getResourceAsStream("/speech/$name")!!.readBytes()
    private val json = Json { ignoreUnknownKeys = true }

    /** The numbers come from tools/lab/turns.py, whose picture is the one of WhisperFeatureExtractor to the sixth digit. */
    @Test
    fun theSoundLooksAsItDidInTraining() {
        val g = json.decodeFromString<Golden>(String(bytes("turn.json")))
        val b = ByteBuffer.wrap(bytes(json.decodeFromString<Clip>(String(bytes("picture.json"))).clip + ".wav")).order(ByteOrder.LITTLE_ENDIAN)
        val drawn = TurnPicture().draw(FloatArray((b.capacity() - 44) / 2) { b.getShort(44 + it * 2) / 32768f })
        assertEquals(TurnPicture.BANDS * TurnPicture.FRAMES, drawn.size)
        g.rows.forEachIndexed { i, row -> row.forEachIndexed { band, v -> assertEquals("moment ${i * g.every}, band $band", v, drawn[band * TurnPicture.FRAMES + i * g.every].toDouble(), 2e-3) } }
    }

    @Test
    fun shortLongAndSilentSoundsAreFine() {
        val p = TurnPicture()
        for (n in listOf(0, 1, 5_000, 16_000 * 8, 16_000 * 20)) assertTrue("$n", p.draw(FloatArray(n) { if (it % 100 < 50) .1f else -.1f }).all { it.isFinite() })
        assertTrue(p.draw(FloatArray(16_000)).all { it.isFinite() })
    }

    @Test
    fun onlyTheEndCounts() {
        val end = FloatArray(16_000 * 8) { (it % 173) / 173f - .5f }
        val p = TurnPicture()
        assertTrue(p.draw(end).contentEquals(p.draw(FloatArray(40_000) { .3f } + end)))
    }
}
