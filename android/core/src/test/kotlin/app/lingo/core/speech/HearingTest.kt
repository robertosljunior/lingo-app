package app.lingo.core.speech

import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

class HearingTest {
    @Serializable
    private class Picture(val clip: String, val frames: Int, val every: Int, val rows: List<List<Double>>)

    private fun bytes(name: String) = javaClass.getResourceAsStream("/speech/$name")!!.readBytes()

    /** The numbers come from tools/lab/eval_ears.py, which follows the code the network was trained with. */
    @Test
    fun theSoundLooksAsItDidInTraining() {
        val p = Json.decodeFromString<Picture>(String(bytes("picture.json")))
        val b = ByteBuffer.wrap(bytes("${p.clip}.wav")).order(ByteOrder.LITTLE_ENDIAN)
        val drawn = SoundPicture().draw(FloatArray((b.capacity() - 44) / 2) { b.getShort(44 + it * 2) / 32768f })
        assertEquals(p.frames, drawn.frames)
        p.rows.forEachIndexed { i, row -> row.forEachIndexed { band, v -> assertEquals("moment ${i * p.every}, band $band", v, drawn.values[band * p.frames + i * p.every].toDouble(), 2e-3) } }
    }

    @Test
    fun silenceIsNotACrash() {
        assertEquals(0, SoundPicture().draw(FloatArray(0)).frames)
        assertEquals(0, SoundPicture().draw(FloatArray(100)).frames)
        assertEquals(true, SoundPicture().draw(FloatArray(16_000)).values.all { it.isFinite() })
    }

    /** A small network made by hand: at each moment it wants to say one thing, and to jump. */
    private fun say(vararg script: Triple<Int, Int, Int>, moments: Int): String {
        val pieces = listOf("▁I", "▁like", "▁tea", "s", "nothing")
        val plan = script.associate { (at, piece, jump) -> at to (piece to jump) }
        val seen = ArrayList<Int>()
        val heard = Transducer(pieces).read<List<Int>>(moments, { p, before -> before.orEmpty() + p }) { at, memory ->
            seen += at
            // The same thing is never said twice: the memory shows that it was.
            val (piece, jump) = plan[at]?.takeIf { it.first !in memory.drop(1) } ?: (4 to 1)
            FloatArray(pieces.size + 5) { if (it == piece || it == pieces.size + jump) 1f else 0f }
        }
        assertEquals("never back in time", seen.sorted(), seen)
        return heard.text
    }

    @Test
    fun wordsArePutTogether() {
        assertEquals("I like teas", say(Triple(0, 0, 2), Triple(2, 1, 4), Triple(6, 2, 0), Triple(6, 2, 0), Triple(7, 3, 1), moments = 12))
        assertEquals("", say(moments = 5))
        assertEquals("a jump over the end is the end", "I", say(Triple(3, 0, 4), moments = 4))
    }

    @Test
    fun eachWordSaysHowSureItIs() {
        val pieces = listOf("▁tea", "s", "▁now", "nothing")
        val plan = listOf(floatArrayOf(9f, 0f, 0f, 0f), floatArrayOf(0f, 1f, 0f, 1f), floatArrayOf(0f, 0f, 9f, 0f))
        val h = Transducer(pieces).read<Int>(3, { p, _ -> p }) { at, _ -> plan[at] + floatArrayOf(0f, 1f) }
        assertEquals("teas now", h.text)
        assertEquals("one for each word", 2, h.sure.size)
        assertEquals("the least sure piece counts", true, h.sure[0] < 0.4f && h.sure[1] > 0.99f)
        assertEquals(0f, Heard("", emptyList()).certainty)
    }

    @Test
    fun tomorrowIsOneWord() {
        val pieces = listOf("▁To", "▁to", "▁m", "orrow", "▁day", "nothing")
        fun say(vararg script: Int) = Transducer(pieces).read<Int>(script.size, { p, _ -> p }) { at, _ -> FloatArray(pieces.size + 2) { if (it == script[at] || it == pieces.size + 1) 1f else 0f } }.text
        assertEquals("Tomorrow", say(0, 2, 3))
        assertEquals("day to day", say(4, 1, 4))
    }

    @Test
    fun aStubbornNetworkCannotStopTheCall() {
        val pieces = listOf("▁ha", "nothing")
        val always = Transducer(pieces).read<Int>(3, { p, _ -> p }) { _, _ -> floatArrayOf(1f, 0f, 1f, 0f) }.text
        assertEquals(30, always.split(" ").size)
        assertEquals("", Transducer(pieces).read<Int>(3, { p, _ -> p }) { _, _ -> floatArrayOf(0f, 1f, 1f, 0f) }.text)
    }

    @Test
    fun piecesAreReadFromTheFile() {
        assertEquals(listOf("<unk>", "▁t", "'", "<blk>"), Transducer.pieces("<unk> 0\n▁t 1\n' 2\n<blk> 3\n"))
    }
}
