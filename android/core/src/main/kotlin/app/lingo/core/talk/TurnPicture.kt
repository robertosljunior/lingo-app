package app.lingo.core.talk

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * What the network looks at that knows whether somebody has finished: the pitches of the last eight seconds, drawn as for
 * Whisper, whose first half it was made from. tools/lab/turns.py draws the same picture and compares it with the original.
 */
class TurnPicture {
    private val fft = SmallFft(LENGTH)
    private val window = FloatArray(LENGTH) { (0.5 - 0.5 * cos(2 * PI * it / LENGTH)).toFloat() }

    private class Band(val from: Int, val weights: FloatArray)
    private val filters: List<Band> = run {
        val edge = DoubleArray(BANDS + 2) { hertz((15 + ln(8.0) / ratio) * it / (BANDS + 1)) }
        List(BANDS) { b ->
            val w = FloatArray(LENGTH / 2 + 1) { k ->
                val f = k * RATE.toDouble() / LENGTH
                (max(0.0, min((f - edge[b]) / (edge[b + 1] - edge[b]), (edge[b + 2] - f) / (edge[b + 2] - edge[b + 1]))) * 2 / (edge[b + 2] - edge[b])).toFloat()
            }
            val from = w.indexOfFirst { it > 0 }
            if (from < 0) Band(0, FloatArray(0)) else Band(from, w.copyOfRange(from, w.indexOfLast { it > 0 } + 1))
        }
    }

    /**
     * @param pcm mono 16 kHz; only the end counts, and silence is put before what is shorter
     * @return [BANDS] rows of [FRAMES] values
     */
    fun draw(pcm: FloatArray): FloatArray {
        val x = FloatArray(SAMPLES)
        val n = min(SAMPLES, pcm.size)
        pcm.copyInto(x, SAMPLES - n, pcm.size - n, pcm.size)
        var mean = 0.0
        for (v in x) mean += v
        mean /= SAMPLES
        var spread = 0.0
        for (v in x) spread += (v - mean) * (v - mean)
        val k = 1 / sqrt(spread / SAMPLES + 1e-7)
        for (i in x.indices) x[i] = ((x[i] - mean) * k).toFloat()

        // Beyond the ends the sound is mirrored.
        fun sample(i: Int) = x[if (i < 0) -i else if (i >= SAMPLES) 2 * SAMPLES - 2 - i else i]
        val out = FloatArray(BANDS * FRAMES)
        val re = FloatArray(LENGTH)
        val im = FloatArray(LENGTH)
        val outRe = FloatArray(LENGTH)
        val outIm = FloatArray(LENGTH)
        val power = FloatArray(LENGTH / 2 + 1)
        fun row(t: Int) {
            for (b in 0 until BANDS) {
                val f = filters[b]
                var e = 0f
                for (i in f.weights.indices) e += f.weights[i] * power[f.from + i]
                out[b * FRAMES + t] = log10(max(1e-10f, e))
            }
        }
        // Two moments go through each transform, one as the real part and one as the imaginary part.
        for (t in 0 until FRAMES step 2) {
            val first = t * HOP - LENGTH / 2
            for (i in 0 until LENGTH) {
                re[i] = sample(first + i) * window[i]
                im[i] = sample(first + HOP + i) * window[i]
            }
            fft.run(re, im, outRe, outIm)
            for (second in 0..1) {
                for (i in power.indices) {
                    val j = (LENGTH - i) % LENGTH
                    val a = if (second == 0) outRe[i] + outRe[j] else outIm[i] + outIm[j]
                    val b = if (second == 0) outIm[i] - outIm[j] else outRe[j] - outRe[i]
                    power[i] = (a * a + b * b) / 4
                }
                row(t + second)
            }
        }
        val floor = out.max() - 8
        for (i in out.indices) out[i] = (max(out[i], floor) + 4) / 4
        return out
    }

    companion object {
        const val BANDS = 80
        const val FRAMES = 800
        private const val RATE = 16_000
        private const val LENGTH = 400
        private const val HOP = 160
        private const val SAMPLES = FRAMES * HOP

        /** The scale of pitch of Slaney: even steps up to 1 kHz, even ratios above it. */
        private val ratio = ln(6.4) / 27
        private fun hertz(m: Double) = if (m >= 15) 1000 * exp(ratio * (m - 15)) else m * 200 / 3
    }
}

/** A Fourier transform for lengths that are made of small factors, such as 400. */
internal class SmallFft(private val length: Int) {
    private val cosT = FloatArray(length) { cos(2 * PI * it / length).toFloat() }
    private val sinT = FloatArray(length) { -sin(2 * PI * it / length).toFloat() }
    private val factors: List<Int> = buildList {
        var left = length
        for (p in listOf(5, 4, 3, 2)) while (left % p == 0) {
            add(p)
            left /= p
        }
        require(left == 1) { "$length has a large factor" }
    }
    private val partRe = FloatArray(5)
    private val partIm = FloatArray(5)

    fun run(re: FloatArray, im: FloatArray, outRe: FloatArray, outIm: FloatArray) = part(length, 1, 0, 0, 0, re, im, outRe, outIm)

    private fun part(n: Int, stride: Int, from: Int, to: Int, level: Int, re: FloatArray, im: FloatArray, outRe: FloatArray, outIm: FloatArray) {
        if (n == 1) {
            outRe[to] = re[from]
            outIm[to] = im[from]
            return
        }
        val p = factors[level]
        val m = n / p
        for (k in 0 until p) part(m, stride * p, from + k * stride, to + k * m, level + 1, re, im, outRe, outIm)
        for (j in 0 until m) {
            for (k in 0 until p) {
                partRe[k] = outRe[to + k * m + j]
                partIm[k] = outIm[to + k * m + j]
            }
            for (q in 0 until p) {
                var a = partRe[0]
                var b = partIm[0]
                val turn = (j + q * m) * stride
                for (k in 1 until p) {
                    val w = k * turn % length
                    a += partRe[k] * cosT[w] - partIm[k] * sinT[w]
                    b += partRe[k] * sinT[w] + partIm[k] * cosT[w]
                }
                outRe[to + q * m + j] = a
                outIm[to + q * m + j] = b
            }
        }
    }
}
