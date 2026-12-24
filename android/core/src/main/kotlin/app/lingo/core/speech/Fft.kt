package app.lingo.core.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Takes [size] samples apart into the pitches they are made of; [size] is a power of two. */
internal class Fft(private val size: Int) {
    private val cosT = FloatArray(size / 2) { cos(2 * PI * it / size).toFloat() }
    private val sinT = FloatArray(size / 2) { sin(2 * PI * it / size).toFloat() }

    init {
        require(size.countOneBits() == 1) { "$size is not a power of two" }
    }

    /** In place: the samples come in [re], with [im] at zero. */
    operator fun invoke(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until size) {
            var bit = size shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val t = re[i]
                re[i] = re[j]
                re[j] = t
            }
        }
        var len = 2
        while (len <= size) {
            val step = size / len
            for (i in 0 until size step len) for (k in 0 until len / 2) {
                val c = cosT[k * step]
                val s = -sinT[k * step]
                val a = i + k
                val b = a + len / 2
                val tr = re[b] * c - im[b] * s
                val ti = re[b] * s + im[b] * c
                re[b] = re[a] - tr
                im[b] = im[a] - ti
                re[a] += tr
                im[a] += ti
            }
            len = len shl 1
        }
    }
}
