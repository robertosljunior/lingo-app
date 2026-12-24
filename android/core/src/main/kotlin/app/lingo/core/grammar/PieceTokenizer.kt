package app.lingo.core.grammar

/**
 * SentencePiece unigram tokenizer of the T5 sentence corrector: splits text into the known pieces
 * with the highest total log probability. Checked token by token against the original library.
 */
class PieceTokenizer private constructor(private val pieces: Array<String>, private val scores: FloatArray, private val ids: HashMap<String, Int>, private val longest: Int, private val unknown: Int) {
    private val unknownScore = scores.min() - 10f

    fun encode(text: String): IntArray {
        val clean = text.trim().replace(Regex("\\s+"), " ")
        if (clean.isEmpty()) return IntArray(0)
        val s = SPACE + clean.replace(' ', SPACE)
        val n = s.length
        val best = DoubleArray(n + 1) { Double.NEGATIVE_INFINITY }
        val from = IntArray(n + 1)
        val id = IntArray(n + 1)
        best[0] = 0.0
        for (i in 0 until n) {
            if (best[i] == Double.NEGATIVE_INFINITY || i > 0 && s[i].isLowSurrogate()) continue
            val step = if (s[i].isHighSurrogate() && i + 1 < n) 2 else 1
            var single = false
            for (l in 1..minOf(longest, n - i)) {
                val k = ids[s.substring(i, i + l)] ?: continue
                if (l == step) single = true
                val v = best[i] + scores[k]
                if (v > best[i + l]) {
                    best[i + l] = v
                    from[i + l] = i
                    id[i + l] = k
                }
            }
            if (!single && best[i] + unknownScore > best[i + step]) {
                best[i + step] = best[i] + unknownScore
                from[i + step] = i
                id[i + step] = unknown
            }
        }
        val out = ArrayList<Int>()
        var p = n
        while (p > 0) {
            // Neighbouring unknown characters count as one unknown piece.
            if (!(id[p] == unknown && out.lastOrNull() == unknown)) out += id[p]
            p = from[p]
        }
        out.reverse()
        return out.toIntArray()
    }

    fun decode(tokens: IntArray): String = tokens.filter { it in 3 until pieces.size }.joinToString("") { pieces[it] }.replace(SPACE, ' ').trim()

    companion object {
        private const val SPACE = '▁'
        const val PAD = 0
        const val END = 1
        const val PREFIX = "gec: "

        /** Reads "piece, log probability, kind" lines; the line number is the token id. */
        fun load(tsv: String): PieceTokenizer {
            val lines = tsv.split('\n').filter { it.isNotEmpty() }
            val pieces = Array(lines.size) { "" }
            val scores = FloatArray(lines.size)
            val ids = HashMap<String, Int>(lines.size * 2)
            var longest = 1
            var unknown = 2
            lines.forEachIndexed { i, l ->
                val c = l.split('\t')
                pieces[i] = c[0]
                scores[i] = c[1].toFloat()
                when (c[2]) {
                    "n" -> {
                        ids[c[0]] = i
                        longest = maxOf(longest, c[0].length)
                    }
                    "u" -> unknown = i
                }
            }
            return PieceTokenizer(pieces, scores, ids, longest, unknown)
        }
    }
}
