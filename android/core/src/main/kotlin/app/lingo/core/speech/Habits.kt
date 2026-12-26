package app.lingo.core.speech

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Something Portuguese does to an English sound, and from which evidence on it counts as heard.
 * The limits come from tools/lab/habits.py: native speakers almost never cross them.
 */
@Serializable
data class Habit(
    val sound: Phone,
    /** What it becomes; null when the sound is left out. */
    val becomes: Phone?,
    val where: Where,
    /** For little words ("the", "is", "him"), which natives blur in fluent speech: their limits are their own. */
    val little: Boolean = false,
    /** Above this it is worth trying again. */
    val limit: Double,
    /** Above this the app may say what it heard. */
    val sure: Double,
    /** Share of deliberate slips found with [limit]. */
    val found: Double = 0.0,
    /** How much the second ear counts here, when [limit] and [sure] were measured with a balance of their own. */
    val ear: Habits.EarTrust? = null,
) {
    enum class Where {
        ANY, FIRST, LAST, FRONT, STRESS,

        /** Neither the first sound of the word nor the last: "mother", "months". */
        INNER,

        /** First of all, before M, N or L, where Portuguese lends its voice to the S: "znow". */
        HUMMING,
    }
}

class Slip(val habit: Habit, val certain: Boolean)

/** Lets the laboratory see the numbers behind every judgement. The app never passes one. */
interface Witness {
    /** Evidence that sound [i] of the sentence slipped as in [habit]: from the whole sentence, and what the second ear heard there. */
    fun slip(i: Int, habit: Habit, ratio: Double, ear: FloatArray?)

    /** Evidence of a support vowel before or after sound [i]. */
    fun vowel(i: Int, before: Boolean, ratio: Double)

    /** A vowel that nobody asked for at sound [i]: which one, how far from that sound it began, for how long it was held, and how far it was to the sound on its other side; in milliseconds. */
    fun lasts(i: Int, vowel: Phone, near: Int, held: Int, quiet: Int) = Unit

    /** How word [w] would do if it had been read letter by letter, see [Misreadings]: how much better that explains the recording, and what the second ear heard at the sound that gives it away. */
    fun read(w: Int, how: Misread, right: List<Phone>, gain: Double, ear: FloatArray) = Unit
}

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
            val k = (0.06 / (sqrt(e / pcm.size) + 1e-6)).toFloat()
            return Array(spans.size) { i ->
                val s = spans[i]
                val from = (if (s.isEmpty) 0 else ((s.start + s.end + 1) / 2.0 * 320).toInt()) - WINDOW / 2
                FloatArray(WINDOW) { j -> pcm.getOrElse(from + j) { 0f } * k }
            }
        }
    }
}

/** Looks for typical slips of Brazilian speakers, which teachers of other learners often let pass. */
class Habits(private val all: List<Habit>, val vowelBefore: Limits, val vowelAfter: Limits, private val ear: EarTrust? = null) {
    @Serializable
    class Limits(val limit: Double, val sure: Double)

    /** How much the second ear counts. Below [floor] a probability is a guess and says nothing. */
    @Serializable
    class EarTrust(val weight: Double, val floor: Double)

    @Serializable
    private class File(val habits: List<Habit>, val vowelBefore: Limits, val vowelAfter: Limits, val ear: EarTrust? = null)

    /** True when the limits were measured with both ears, so the second one has to be there. */
    val needsEar: Boolean get() = ear != null || all.any { it.ear != null }

    /**
     * The clearest slip at position [i] of the sentence, which is position [k] of its word.
     *
     * @param before the sound right before the word, when there was no pause
     * @param opinion what the second ear heard here, if it was asked
     * @param fine what it may become there, null when it may be gone: everybody says it so, see [Meeting]
     */
    fun at(i: Int, k: Int, word: List<Sound>, little: Boolean, before: Phone?, r: CtcRatios, opinion: FloatArray? = null, witness: Witness? = null, fine: Set<Phone?> = emptySet()): Slip? {
        val s = word[k]
        var best: Slip? = null
        var top = 0.0
        for (h in all) {
            if (h.sound != s.phone || h.little != little || !applies(h.where, k, word)) continue
            if (h.becomes == null && word.size < 3 && h.where == Habit.Where.LAST || h.becomes in fine) continue
            val ratio = if (h.becomes == null) r.deletion[i] else r.sub(i, h.becomes.ordinal)
            witness?.slip(i, h, ratio, opinion)
            if (k == 0 && (s.phone == Phone.DH && before in melting || h.where == Habit.Where.HUMMING && before in hissing)) continue
            val trust = (h.ear ?: ear).takeIf { h.becomes != null }
            val v = when {
                h.becomes == null || trust == null -> ratio
                opinion != null -> ratio + trust.weight * ln((exp(opinion[h.becomes.ordinal].toDouble()) + trust.floor) / (exp(opinion[s.phone.ordinal].toDouble()) + trust.floor))
                else -> continue // limits measured with two ears mean nothing for one
            }
            // A habit that listens more to the second ear has larger numbers: only shares of them can be compared.
            val over = (v - h.limit) / (1 + (trust?.weight ?: 0.0))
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
        Habit.Where.INNER -> k in 1 until word.lastIndex
        Habit.Where.FRONT -> k < word.lastIndex && (word[k + 1].phone == Phone.IY || word[k + 1].phone == Phone.IH)
        Habit.Where.STRESS -> word[k].stress > 0
        Habit.Where.HUMMING -> k == 0 && word.size > 1 && word[1].phone in humming
    }

    companion object {
        /** "in the", "is there": the tongue is already behind the teeth, and natives let the TH melt into it. */
        val melting = setOf(Phone.T, Phone.D, Phone.N, Phone.L, Phone.S, Phone.Z, Phone.TH, Phone.DH, Phone.SH, Phone.CH, Phone.JH)
        private val humming = setOf(Phone.M, Phone.N, Phone.L)

        /** "Fresh snow", "these small ones": the two hiss as one, and nobody can tell whose voice it is. */
        val hissing = setOf(Phone.S, Phone.Z, Phone.SH, Phone.CH, Phone.JH)

        fun parse(text: String): Habits = Json { ignoreUnknownKeys = true }.decodeFromString<File>(text).let { Habits(it.habits, it.vowelBefore, it.vowelAfter, it.ear) }

        private val littleWords = (
            "the a an and to of in on at for from with is are was were be been am do does did have has had can could will would should may might must " +
                "i you he she it we they me him her us them my your his its our their this that these those as or but if so not than then there what who " +
                "when where which how why all some any no up out by into about i'm you're he's she's it's we're they're i've you've we've they've i'll " +
                "you'll he'll she'll it'll we'll they'll i'd you'd he'd she'd we'd they'd that's there's what's don't doesn't didn't isn't aren't wasn't " +
                "weren't haven't hasn't hadn't can't couldn't won't wouldn't shouldn't"
            ).split(' ').toSet()

        /** Grammar words: short, unstressed and blurred by everybody. */
        fun isLittle(word: String): Boolean = word.lowercase().replace('’', '\'') in littleWords
    }
}
