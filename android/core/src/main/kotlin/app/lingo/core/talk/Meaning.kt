package app.lingo.core.talk

import java.io.DataInputStream
import java.io.InputStream
import kotlin.math.sqrt

/**
 * What words mean, side by side: "near" lies next to "close", and "price" next to "expensive". A sentence is the sum of its
 * pieces, so this knows nothing of grammar. It is enough to tell which of ten things a question is about, and nothing more.
 *
 * The table is potion-base-8M (MinishLab, MIT), cut down to 2 MB by tools/lab/meanings.py.
 */
class Meaning private constructor(private val pieces: WordPieces, private val size: Int, private val scales: FloatArray, /** Two numbers in each byte. */ private val numbers: ByteArray) {

    /** Of length one; all zeros when no word of it is known. */
    fun of(text: String): FloatArray {
        val out = FloatArray(size)
        for (i in pieces.pieces(text)) {
            val scale = scales[i]
            if (scale == 0f) continue
            for (k in 0 until size / 2) {
                val two = numbers[i * (size / 2) + k].toInt() and 0xFF
                out[2 * k] += ((two shr 4) - 8) * scale
                out[2 * k + 1] += ((two and 15) - 8) * scale
            }
        }
        return ofLengthOne(out)
    }

    companion object {
        private const val MAGIC = 0x4C4D4E31

        fun load(input: InputStream): Meaning {
            val d = DataInputStream(input.buffered(1 shl 16))
            require(d.readInt() == MAGIC) { "not a table of meanings" }
            val n = d.readInt()
            val size = d.readInt()
            val names = ByteArray(d.readInt()).also(d::readFully).toString(Charsets.UTF_8).split('\n')
            require(names.size == n && size % 2 == 0) { "broken table of meanings" }
            return Meaning(WordPieces(names), size, FloatArray(n) { d.readFloat() }, ByteArray(n * size / 2).also(d::readFully))
        }

        fun ofLengthOne(v: FloatArray): FloatArray {
            val length = sqrt(v.fold(0.0) { s, x -> s + x * x }).toFloat()
            return if (length == 0f) v else FloatArray(v.size) { v[it] / length }
        }

        /** 1 for the same meaning, about 0 for things that have nothing to do with each other. */
        fun near(a: FloatArray, b: FloatArray): Float {
            var s = 0f
            for (i in a.indices) s += a[i] * b[i]
            return s
        }
    }
}
