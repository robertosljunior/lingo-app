package app.lingo.core.voice

/**
 * Keeps the first pieces of a line back on a phone that needs longer to make them than to play them. Without it the sound runs out
 * in the middle of a word, again and again; with it the person thinks a little longer, and then speaks without a stumble.
 *
 * @param ratio how long this voice lately took on this phone for each second of sound
 * @param seconds about how long the line is
 * @param give takes the pieces, and says no when nobody listens any more
 */
class HeadStart(ratio: Float, seconds: Float, private val give: (Chunk) -> Boolean) {
    /** Seconds of sound that have to be there before the first one is heard. */
    val needed: Float = if (ratio <= EASY) 0f else ((1 - EASY / ratio) * seconds).coerceAtMost(MOST)

    private val back = ArrayList<Chunk>()
    private var there = 0f
    private var going = needed == 0f
    private var refused = false

    fun take(c: Chunk): Boolean {
        if (refused) return false
        if (going) return give(c).also { refused = !it }
        back += c
        there += c.pcm.size / (c.rate * c.stretch)
        if (there >= needed) rest()
        return !refused
    }

    /** Everything that is still kept back, because it is enough now or because nothing else will come. */
    fun rest() {
        going = true
        for (c in back) if (!refused) refused = !give(c)
        back.clear()
    }

    companion object {
        /** Up to here the next piece is always there in time, also when the phone has something else to do for a moment. */
        private const val EASY = 0.85f

        /** Nobody waits longer than this many seconds of sound take: a stumble is better then. */
        private const val MOST = 2.5f

        /** About how long a text is when it is said at [pace]: people who talk to each other say some fifteen letters a second. */
        fun seconds(text: String, pace: Float): Float = text.length / (14.5f * pace)
    }
}
