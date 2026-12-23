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

/** Looks for typical slips of Brazilian speakers, which teachers of other learners often let pass. */
class Habits(private val all: List<Habit>, val vowelBefore: Limits, val vowelAfter: Limits) {
    @Serializable
    class Limits(val limit: Double, val sure: Double)

    @Serializable
    private class File(val habits: List<Habit>, val vowelBefore: Limits, val vowelAfter: Limits)

    /** The clearest slip at position [i] of the sentence, which is position [k] of its word. */
    fun at(i: Int, k: Int, word: List<Sound>, r: CtcRatios): Slip? {
        val s = word[k]
        var best: Slip? = null
        var top = 0.0
        for (h in all) {
            if (h.sound != s.phone || !applies(h.where, k, word)) continue
            if (h.becomes == null && word.size < 3 && h.where == Habit.Where.LAST) continue
            val v = if (h.becomes == null) r.deletion[i] else r.sub(i, h.becomes.ordinal)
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
        fun parse(text: String): Habits = Json { ignoreUnknownKeys = true }.decodeFromString<File>(text).let { Habits(it.habits, it.vowelBefore, it.vowelAfter) }
    }
}
