package app.lingo.core.voice

import java.text.Normalizer

/**
 * Cuts text into the pieces that Qwen2 and Qwen3 were taught with: letters become bytes, and pairs of them grow together in the
 * order in which the pairs were learned. The piece that came of the n-th pair has the number 256 + n, so the list of pairs
 * (merges.txt) is all that is needed, and the vocabulary of another three megabytes is not.
 *
 * @param pairs "Ġ t" with its place in the list
 */
class QwenText(pairs: Sequence<IndexedValue<String>>) {
    /** Two pieces in one number, and the piece they grow into: an open table, because half a million objects would be too many for a phone. */
    private var keys = LongArray(1 shl 18) { FREE }
    private var grown = IntArray(1 shl 18)
    private var size = 0

    init {
        val numbers = HashMap<String, Int>(1 shl 18)
        for (b in 0..255) numbers[LETTERS[b].toString()] = NUMBERS[b]
        for ((n, pair) in pairs) {
            val cut = pair.indexOf(' ')
            require(cut > 0) { "pair $n is damaged" }
            val a = numbers[pair.substring(0, cut)]
            val b = numbers[pair.substring(cut + 1)]
            require(a != null && b != null) { "pair $n comes before its parts" }
            put(key(a, b), 256 + n)
            numbers[pair.removeRange(cut, cut + 1)] = 256 + n
        }
    }

    private fun key(a: Int, b: Int) = a.toLong() shl 32 or b.toLong()

    private fun slot(k: Long, among: LongArray): Int {
        var i = (k * -7046029254386353131L ushr 40).toInt() and among.size - 1
        while (among[i] != FREE && among[i] != k) i = i + 1 and among.size - 1
        return i
    }

    private fun put(k: Long, to: Int) {
        if (size * 10 > keys.size * 7) {
            val (oldKeys, oldGrown) = keys to grown
            keys = LongArray(oldKeys.size * 2) { FREE }
            grown = IntArray(oldKeys.size * 2)
            for (i in oldKeys.indices) if (oldKeys[i] != FREE) slot(oldKeys[i], keys).let { keys[it] = oldKeys[i]; grown[it] = oldGrown[i] }
        }
        val i = slot(k, keys)
        if (keys[i] == FREE) size++
        keys[i] = k
        grown[i] = to
    }

    /** What a piece and the next one grow into, or a number larger than any. */
    private fun together(a: Int, b: Int): Int = slot(key(a, b), keys).let { if (keys[it] == FREE) Int.MAX_VALUE else grown[it] }

    fun of(text: String): IntArray {
        val out = ArrayList<Int>()
        for (m in WORDS.findAll(Normalizer.normalize(text, Normalizer.Form.NFC))) {
            val bytes = m.value.toByteArray(Charsets.UTF_8)
            val p = IntArray(bytes.size) { NUMBERS[bytes[it].toInt() and 255] }
            var n = p.size
            while (n > 1) {
                // The pair that was learned first grows first, everywhere in the word.
                var best = Int.MAX_VALUE
                for (i in 0 until n - 1) best = minOf(best, together(p[i], p[i + 1]))
                if (best == Int.MAX_VALUE) break
                var to = 0
                var i = 0
                while (i < n) {
                    if (i < n - 1 && together(p[i], p[i + 1]) == best) {
                        p[to++] = best
                        i += 2
                    } else p[to++] = p[i++]
                }
                n = to
            }
            for (i in 0 until n) out += p[i]
        }
        return out.toIntArray()
    }

    companion object {
        private const val FREE = -1L

        /** The bytes in the order of the vocabulary: first the ones that can be printed, then the others. */
        private val ORDER = (0x21..0x7e).toList() + (0xa1..0xac) + (0xae..0xff)
        private val NUMBERS = IntArray(256).also { n -> (ORDER + (0..255).filter { it !in ORDER }).forEachIndexed { i, b -> n[b] = i } }

        /** How merges.txt writes each byte: as a letter that can be seen, "Ġ" for the space. */
        private val LETTERS = CharArray(256).also { l ->
            for (b in ORDER) l[b] = b.toChar()
            (0..255).filter { it !in ORDER }.forEachIndexed { i, b -> l[b] = (256 + i).toChar() }
        }

        /** Every kind of white space, spelled out: Java and Android do not mean the same by \s. */
        private const val S = "\\t-\\r\\x1c-\\x20\\x{85}\\p{Z}"

        /** Where words begin, as the model was taught: a word takes the space before it along, digits stand alone. */
        private val WORDS = Regex("(?i:'s|'t|'re|'ve|'m|'ll|'d)|[^\\r\\n\\p{L}\\p{N}]?\\p{L}+|\\p{N}| ?[^$S\\p{L}\\p{N}]+[\\r\\n]*|[$S]*[\\r\\n]+|[$S]+(?![^$S])|[$S]+")

        /** @param lines of merges.txt */
        fun parse(lines: Sequence<String>) = QwenText(lines.filter { it.isNotEmpty() && !it.startsWith("#version") }.withIndex())
    }
}
