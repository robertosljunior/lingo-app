package app.lingo.core.talk

import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Phone
import app.lingo.core.speech.Pronunciation
import app.lingo.core.speech.SpokenText
import kotlin.math.ln

/**
 * What the lips can know about each sound of English from the numbers that [LipSync] reads in a recording: where they usually lie, how far
 * they spread, and how long the sound lasts. Learned by tools/lab/voice_lips.py from the voices of the app, and kept in lips.tsv.
 */
class SoundShapes private constructor(private val rows: Map<Phone?, Shape>) {
    /** @param looks how many looks long the sound is, on average; one is a fiftieth of a second */
    class Shape(private val middle: FloatArray, private val spread: FloatArray, val looks: Float) {
        private val fixed = spread.fold(0f) { a, v -> a + ln(v) }

        /** How well the numbers of one look fit, as a logarithm. */
        fun fit(x: FloatArray): Float {
            var s = fixed
            for (k in middle.indices) (x[k] - middle[k]).let { s += it * it / spread[k] }
            return -0.5f * s
        }
    }

    /** @param p null for a pause */
    operator fun get(p: Phone?): Shape = rows.getValue(p)

    companion object {
        /** A line for each sound: its name, how long it lasts, the middle of every number, and how far each of them spreads. */
        fun parse(text: String): SoundShapes = SoundShapes(text.lines().filter { it.isNotBlank() && !it.startsWith("#") }.associate { l ->
            val v = l.split('\t')
            val n = (v.size - 2) / 2
            Phone.entries.firstOrNull { it.name == v[0] } to Shape(FloatArray(n) { v[2 + it].toFloat() }, FloatArray(n) { v[2 + n + it].toFloat() }, v[1].toFloat())
        })
    }
}

/** What a line says, for whoever has to find it in the sound of it. @param sounds empty when nobody can read the text: then the sound alone counts */
class Spoken(private val shapes: SoundShapes?, val sounds: List<Phone?>) {
    fun follower(): Follower? = if (shapes == null || sounds.isEmpty()) null else Follower(shapes, sounds)

    companion object {
        val UNKNOWN = Spoken(null, emptyList())
    }
}

/**
 * Follows the sounds of a text through its recording, look by look. By the sound alone nobody can tell an "m" from an "n": the lips closed
 * in half of all "n" and in a third of all "ee". But the app knows what its people say, so only the moment has to be found. The best way
 * through the sounds, in their order, is kept for each of them, and every new look may show the last ones in another light.
 *
 * @param sounds of the line; null between two words, where somebody may pause or not, and at both ends
 */
class Follower(shapes: SoundShapes, val sounds: List<Phone?>) {
    private val kinds = sounds.distinct()
    private val shape = kinds.map { shapes[it] }

    /** The steps of the way: a pause is one, and every sound two, so that none is over before it has begun. Which of the [sounds] each step is in. */
    private val place = sounds.indices.flatMap { if (sounds[it] == null) listOf(it) else listOf(it, it) }.toIntArray()
    private val steps = place.size
    private val kind = IntArray(steps) { kinds.indexOf(sounds[place[it]]) }
    private val pause = BooleanArray(steps) { sounds[place[it]] == null }
    private val stay = DoubleArray(steps) { ln(1 - 1 / looks(it)) }
    private val go = DoubleArray(steps) { ln(1 / looks(it)) }
    private var best = DoubleArray(steps) { NEVER }
    private var next = DoubleArray(steps)

    /** How many looks the best way to each step has spent in it, and how many are still usual. A pause is as long as it is. */
    private var been = IntArray(steps) { 1 }
    private var soon = IntArray(steps)
    private val longest = DoubleArray(steps) { if (pause[it]) Double.MAX_VALUE else LONG * looks(it) }
    private val fits = FloatArray(kinds.size)

    /** For every look and every step: how it was reached, by staying, from the one before, or over a pause that nobody made. */
    private val ways = ArrayList<ByteArray>()

    private fun looks(j: Int): Double = maxOf(1.3, shape[kind[j]].looks / if (pause[j]) 1.0 else 2.0)

    /** The next look at the sound, by its numbers. */
    fun look(x: FloatArray) {
        for (k in kinds.indices) fits[k] = shape[k].fit(x)
        val way = ByteArray(steps)
        if (ways.isEmpty()) {
            next.fill(NEVER)
            next[0] = fits[kind[0]].toDouble()
            // Some voices begin without a pause.
            if (steps > 1) next[1] = fits[kind[1]] - SKIP
        } else for (j in 0 until steps) {
            var most = best[j] + stay[j] - if (been[j] >= longest[j]) TIRED else 0.0
            if (j > 0) (best[j - 1] + go[j - 1]).let { if (it > most) { most = it; way[j] = 1 } }
            if (j > 1 && pause[j - 1]) (best[j - 2] + go[j - 2] - SKIP).let { if (it > most) { most = it; way[j] = 2 } }
            next[j] = most + fits[kind[j]]
            soon[j] = if (way[j] == 0.toByte()) been[j] + 1 else 1
        }
        if (ways.isNotEmpty()) been = soon.also { soon = been }
        ways += way
        best = next.also { next = best }
    }

    /** The place among the [sounds] of each of the last [many] looks, as it seems now. @param over nothing else comes: the last sound was said */
    fun last(many: Int, over: Boolean = false): IntArray {
        var j = if (over) (steps - 1).let { if (it > 0 && best[it - 1] > best[it]) it - 1 else it } else best.indices.maxBy { best[it] }
        val out = IntArray(minOf(many, ways.size))
        for (t in ways.lastIndex downTo ways.size - out.size) {
            out[t - ways.size + out.size] = place[j]
            j -= ways[t][j]
        }
        return out
    }

    companion object {
        private const val NEVER = -1e9
        private const val SKIP = 1.0

        /**
         * A sound that has lasted for two and a half times what it lasts on average is hardly the same sound any more, and every further
         * look makes that dearer. Without this a murmured "shouldn't worry" passed for one long "m" in six voices. Chosen among eight by the sentences that
         * the table was learned from, and by slow speech (P0-07).
         */
        private const val LONG = 2.5
        private const val TIRED = 5.0

        /**
         * The sounds of [text] as the voices say it, with a place for a pause around every word. Empty when one of the words is not known:
         * then the lips go by the sound alone.
         *
         * @param other words that no dictionary has, such as names and "didja"
         */
        fun sounds(text: String, lexicon: Lexicon, other: (String) -> Pronunciation? = { null }): List<Phone?> {
            val out = arrayListOf<Phone?>(null)
            for (w in SpokenText.words(text).map(ConnectedSpeech::plain)) {
                val said = lexicon.find(w)?.pronunciations?.first() ?: other(w) ?: return emptyList()
                said.sounds.forEach { out += it.phone }
                out += null
            }
            return if (out.size > 1) out else emptyList()
        }
    }
}
