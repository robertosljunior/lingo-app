package app.lingo.core.speech

import app.lingo.core.TestData
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** The six synthetic clips of tools/lab/make_fixtures.py with what the phonetic network wrote about them: no person was recorded, and nothing large has to run. */
object Clips {
    /** Name of the clip, and the sentence it is judged against. */
    val expected = linkedMapOf(
        "think_good" to "I think there are three things on the table.", "think_bad" to "I think there are three things on the table.",
        "school_good" to "The school is next to a big park.", "school_bad" to "The school is next to a big park.",
        "question" to "Are you coming home tonight?", "other_text" to "My brother bought a yellow bicycle yesterday.",
    )

    private fun bytes(name: String) = ByteBuffer.wrap(javaClass.getResourceAsStream("/speech/$name")!!.readBytes()).order(ByteOrder.LITTLE_ENDIAN)

    fun pcm(name: String): FloatArray = bytes("$name.wav").let { b -> FloatArray((b.capacity() - 44) / 2) { b.getShort(44 + it * 2) / 32768f } }

    fun posteriors(name: String): PhonePosteriors = bytes("$name.logp").asShortBuffer().let { b -> PhonePosteriors.fold(FloatArray(b.remaining()) { half(b.get(it).toInt() and 0xffff) }, 42, TestData.layout, 20.0) }

    internal fun half(h: Int): Float {
        val e = h shr 10 and 0x1f
        val m = h and 0x3ff
        return (if (h and 0x8000 != 0) -1f else 1f) * if (e == 0) m / 1024f * 6.1035156E-5f else (1 + m / 1024f) * Math.scalb(1f, e - 15)
    }

    fun judge(): PronunciationAssessor = PronunciationAssessor(TestData.lexicon, Calibration.parse(TestData.asset("calibration.json").readText()), Habits.parse(TestData.asset("habits.json").readText()), "test", homographs = TestData.homographs)
}
