package app.lingo.core.speech

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Something Portuguese does to an English sound, and from which likelihood ratio it can be heard.
 * The limits come from tools/lab/habits.py: native speakers almost never cross them.
 */
@Serializable
data class Habit(
    /** Null means any consonant that Portuguese does not allow at the end of a word. */
    val sound: Phone?,
    /** What it becomes; null when the sound is left out or a vowel is added. */
    val becomes: Phone?,
    val where: Where,
    /** Above this it is worth trying again (at most 2% of native and 5% of clear synthetic speech). */
    val limit: Double,
    /** Above this the app may say what it heard. */
    val sure: Double,
    /** Share of deliberate slips found with [limit]. */
    val found: Double,
) {
    enum class Where { ANY, FIRST, LAST, FRONT, STRESS }
}

class Slip(val habit: Habit, val certain: Boolean)

/**
 * A small network that hears one sound at a time without knowing the word, so it cannot guess what
 * was meant. Takes [WINDOW] samples around each sound, gives log probabilities in [Phone] order.
 * Trained by tools/lab/second_ear.py.
 */
fun interface SecondEar {
    fun listen(windows: Array<FloatArray>): Array<FloatArray>

    companion object {
        const val WINDOW = 4320

        /** Cuts the audio exactly as in the laboratory: same loudness, silence beyond the ends. */
        fun windows(pcm: FloatArray, spans: List<FrameSpan>): Array<FloatArray> {
            var e = 0.0
            for (v in pcm) e += v * v
            val k = (0.06 / (kotlin.math.sqrt(e / pcm.size) + 1e-6)).toFloat()
            return Array(spans.size) { i ->
                val s = spans[i]
                val from = (if (s.isEmpty) 0 else ((s.start + s.end + 1) / 2.0 * 320).toInt()) - WINDOW / 2
                FloatArray(WINDOW) { j -> pcm.getOrElse(from + j) { 0f } * k }
            }
        }
    }
}

/** Looks for typical slips of Brazilian speakers, which teachers of other learners often let pass. */
class Habits(private val all: List<Habit>, val vowelBefore: Limits, val vowelAfter: Limits, private val earWeight: Double = 0.0) {
    @Serializable
    class Limits(val limit: Double, val sure: Double)

    @Serializable
    private class File(val habits: List<Habit>, val vowelBefore: Limits, val vowelAfter: Limits, val earWeight: Double = 0.0)

    /** True when the limits were measured with both ears, so the second one has to be there. */
    val needsEar: Boolean get() = earWeight > 0

    /**
     * The clearest slip at position [i] of the sentence, which is position [k] of its word. [ear] is
     * the opinion of the second ear about this sound, if it was asked.
     */
    fun at(i: Int, k: Int, word: List<Sound>, r: CtcRatios, ear: FloatArray? = null): Slip? {
        val s = word[k]
        var best: Slip? = null
        var top = 0.0
        for (h in all) {
            if (h.sound != s.phone || !applies(h.where, k, word)) continue
            if (h.becomes == null && word.size < 3 && h.where == Habit.Where.LAST) continue
            val v = when {
                h.becomes == null -> r.deletion[i]
                !needsEar -> r.sub(i, h.becomes.ordinal)
                ear != null -> r.sub(i, h.becomes.ordinal) + earWeight * (ear[h.becomes.ordinal] - ear[s.phone.ordinal])
                else -> continue // limits measured with two ears mean nothing for one
            }
            val over = v - h.limit
            if (over > 0 && (best == null || over > top)) {
                top = over
                best = Slip(h, v > h.sure)
            }
        }
        return best
    }

    private fun applies(w: Habit.Where, k: Int, word: List<Sound>) = when (w) {
        Habit.Where.ANY -> true
        Habit.Where.FIRST -> k == 0
        Habit.Where.LAST -> k == word.lastIndex
        Habit.Where.FRONT -> k < word.lastIndex && (word[k + 1].phone == Phone.IY || word[k + 1].phone == Phone.IH)
        Habit.Where.STRESS -> word[k].stress > 0
    }

    companion object {
        fun parse(text: String): Habits = Json { ignoreUnknownKeys = true }.decodeFromString<File>(text).let { Habits(it.habits, it.vowelBefore, it.vowelAfter, it.earWeight) }
    }
}
