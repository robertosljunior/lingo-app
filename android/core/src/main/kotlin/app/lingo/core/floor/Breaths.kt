package app.lingo.core.floor

import app.lingo.core.voice.Chunk
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Finds where a voice really breathes inside a line, while the sound of it is still being made. A line of four [pieces] should have three
 * breaths: when the sound has more or fewer, words and sound do not agree, and nobody can say what comes after which.
 *
 * Fed by one thread and asked by another. All places are milliseconds of the line as it is played.
 */
class Breaths(private val pieces: Int, private val least: Int = LEAST) {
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
        // A voice makes a little pause before a hard sound as well: the longest ones are those of the marks, if they stand out.
        whole && found.size > pieces - 1 -> found.sortedByDescending { it.lasts }.let { s -> if (s[pieces - 2].lasts >= s[pieces - 1].lasts * STANDS_OUT) s.take(pieces - 1).sortedBy { it.from }[after - 1] else null }
        else -> null
    }

    companion object {
        /** Shorter than this it is the closing of a "p" or a "t", in milliseconds. */
        const val LEAST = 140
        private const val QUIET = 0.09f
        private const val FLOOR = 0.004f

        /** How fast it forgets how loud somebody was, for each 10 ms. */
        private const val FORGETS = 0.9985f
        private const val STANDS_OUT = 1.35f
    }
}
