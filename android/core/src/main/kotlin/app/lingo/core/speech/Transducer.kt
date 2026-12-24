package app.lingo.core.speech

/** What was understood, and how sure the network was of the least sure piece of each word, 0..1. */
class Heard(val text: String, val sure: List<Float>, /** It was said in Portuguese, so [text] is not what was meant. */ val portuguese: Boolean = false) {
    /** Of the whole sentence; 0 when nothing was understood. */
    val certainty: Float get() = if (sure.isEmpty()) 0f else sure.average().toFloat()

    companion object {
        /**
         * Under this the listener asks again. Of 500 sentences of learners, it catches 55% of those that lost half
         * of their words and doubts 4% of the others (tools/lab/sure.py).
         */
        const val CLEAR = 0.7f
    }
}

/**
 * Turns what the recogniser's network heard into words. For every moment, and knowing the words so
 * far, the network says which piece of a word comes next and how many moments to jump ahead (a token
 * and duration transducer). The best answer is taken each time, without looking back.
 */
class Transducer(/** What each number stands for; the last one means "nothing new". */ private val pieces: List<String>) {
    private val nothing = pieces.lastIndex

    /**
     * @param moments how many moments the network heard
     * @param remember the memory after one more piece; the first call has no memory yet
     * @param judge for a moment and a memory, a value for each piece and then for each jump: 0, 1, 2...
     */
    fun <M : Any> read(moments: Int, remember: (Int, M?) -> M, judge: (Int, M) -> FloatArray): Heard {
        val said = StringBuilder()
        val sure = ArrayList<Float>()
        var memory = remember(nothing, null)
        var at = 0
        var here = 0
        while (at < moments) {
            val v = judge(at, memory)
            val piece = best(v, 0, pieces.size)
            var jump = best(v, pieces.size, v.size) - pieces.size
            if (piece != nothing) {
                // Whether a full stop or a comma comes next says nothing about the words.
                if (pieces[piece].any(Char::isLetterOrDigit)) {
                    val p = probability(v, piece)
                    if (sure.isEmpty() || pieces[piece].startsWith('▁')) sure += p else sure[sure.lastIndex] = minOf(sure.last(), p)
                }
                said.append(pieces[piece])
                memory = remember(piece, memory)
            }
            here = if (jump == 0) here + 1 else 0
            // It must move on some day, even if it would rather not.
            if (jump == 0 && (piece == nothing || here >= MOST_AT_ONCE)) {
                jump = 1
                here = 0
            }
            at += jump
        }
        return Heard(apart.replace(said.toString().replace('▁', ' ').trim()) { it.value.replace(" ", "") }, sure)
    }

    /** The network gives values that only mean something next to each other. */
    private fun probability(v: FloatArray, piece: Int): Float {
        var sum = 0.0
        for (i in pieces.indices) sum += kotlin.math.exp((v[i] - v[piece]).toDouble())
        return (1 / sum).toFloat()
    }

    private fun best(v: FloatArray, from: Int, to: Int): Int {
        var b = from
        for (i in from + 1 until to) if (v[i] > v[b]) b = i
        return b
    }

    companion object {
        private const val MOST_AT_ONCE = 10

        /** It learned from old books too, where this was still two words. */
        private val apart = Regex("\\bto morrow\\b", RegexOption.IGNORE_CASE)

        /** Reads tokens.txt: a piece and its number on each line. */
        fun pieces(text: String): List<String> = text.lineSequence().filter { it.isNotBlank() }.map { it.substringBeforeLast(' ') }.toList()
    }
}
