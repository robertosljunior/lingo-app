package app.lingo.core.floor

import app.lingo.core.voice.Chunk
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Finds where a voice really breathes inside a line, while the sound of it is still being made. A line of four pieces should have three
 * breaths. When the sound has more or fewer, the length of the words says which one is meant: measured with the new voices, that is
 * right to less than half a second in nine lines out of ten, and pauses of two marks are further apart than that. If it is not clear,
 * nobody guesses.
 *
 * Fed by one thread and asked by another. All places are milliseconds of the line as it is played.
 *
 * @param letters how much there is to say in each piece of the line
 */
class Breaths(private val letters: List<Int>, private val least: Int = LEAST) {
    private val pieces = letters.size
    class Breath(val from: Int, val to: Int) {
        val lasts: Int get() = to - from
    }

    private val found = ArrayList<Breath>()
    private var at = 0.0
    private var loud = 0f
    private var spoke = false
    private var quietFrom = -1.0

    @Synchronized
    fun add(c: Chunk) {
        val hop = max(1, c.rate / 100)
        val step = 1000.0 * hop / c.rate / c.stretch
        var i = 0
        while (i + hop <= c.pcm.size) {
            var e = 0f
            for (k in i until i + hop) e += c.pcm[k] * c.pcm[k]
            val v = sqrt(e / hop)
            loud = max(v, loud * FORGETS)
            if (v < max(FLOOR, loud * QUIET)) {
                if (quietFrom < 0) quietFrom = at
            } else {
                // Before the first word there is no breath, and one that is over lies between two words.
                if (spoke && quietFrom >= 0 && at - quietFrom >= least) found += Breath(quietFrom.toInt(), at.toInt())
                quietFrom = -1.0
                spoke = true
            }
            at += step
            i += hop
        }
    }

    /**
     * The breath behind the [after]th piece of the line.
     * @param whole all of the sound is there; until then a breath may still be the one of a mark that comes later
     * @return null when it is not known yet, or never will be
     */
    @Synchronized
    fun behind(after: Int, whole: Boolean): Breath? = when {
        after !in 1 until pieces -> null
        found.size == pieces - 1 -> found[after - 1]
        whole && found.isNotEmpty() -> nearest(after)
        else -> null
    }

    /** The breath that comes when about as much was spoken as is written before the mark; null when it might be the one of another mark. */
    private fun nearest(after: Int): Breath? {
        var quiet = 0
        // Only speaking counts: how long somebody rests at a mark has nothing to do with the length of the words.
        val spoken = found.map { b -> b.from - quiet.also { quiet += b.lasts } }
        val all = (if (quietFrom >= 0) quietFrom else at) - quiet
        fun place(k: Int) = all * letters.take(k).sum() / letters.sum()
        val i = spoken.indices.minByOrNull { abs(spoken[it] - place(after)) } ?: return null
        val off = abs(spoken[i] - place(after))
        val clear = spoken.indices.all { it == i || abs(spoken[it] - place(after)) > off + CLEARLY } && (1 until pieces).all { it == after || abs(spoken[i] - place(it)) > off }
        return found[i].takeIf { off <= NEAR && clear }
    }

    companion object {
        /** Shorter than this it is the closing of a "p" or a "t", in milliseconds. */
        const val LEAST = 140
        private const val QUIET = 0.09f
        private const val FLOOR = 0.004f

        /** How fast it forgets how loud somebody was, for each 10 ms. */
        private const val FORGETS = 0.9985f

        /** So far from where the letters say, in milliseconds. */
        private const val NEAR = 450.0

        /** And so much nearer than any other breath. */
        private const val CLEARLY = 120.0
    }
}
