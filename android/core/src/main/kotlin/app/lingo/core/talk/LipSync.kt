package app.lingo.core.talk

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Mouth position: [open] 0..1, [shape] -1 round .. 0 .. +1 wide, [press] 0..1 lips together. */
data class Mouth(val open: Float, val shape: Float, val press: Float) {
    companion object {
        val CLOSED = Mouth(0f, 0f, 0f)
    }
}

/**
 * Reads mouth positions from sound alone, so it works for any voice and needs no alignment.
 * How far the jaw drops follows loudness and the first resonance of the voice; rounding and
 * spreading follow the second one, which is low for "oo" and high for "ee".
 */
class LipSync(private val sampleRate: Int) {
    private val n = if (sampleRate > 20000) 1024 else 512
    val hopSamples = sampleRate / FPS
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }
    private val cosT = FloatArray(n / 2) { cos(2 * PI * it / n).toFloat() }
    private val sinT = FloatArray(n / 2) { sin(2 * PI * it / n).toFloat() }
    private var pending = FloatArray(0)
    private var peak = -30f
    private var open = 0f
    private var shape = 0f
    private var press = 0f

    /** Feeds audio in order; returns one mouth position per 20 ms, slightly ahead of the sound as in real speech. */
    fun feed(pcm: FloatArray): List<Mouth> {
        val x = pending + pcm
        val out = ArrayList<Mouth>(x.size / hopSamples + 1)
        var o = 0
        while (o + n <= x.size) {
            out += frame(x, o)
            o += hopSamples
        }
        pending = x.copyOfRange(o, x.size)
        return out
    }

    /** Closes the mouth at the end of a sentence. */
    fun finish(): List<Mouth> {
        val tail = feed(FloatArray(n + 8 * hopSamples))
        pending = FloatArray(0)
        open = 0f
        shape = 0f
        press = 0f
        return tail
    }

    private fun frame(x: FloatArray, o: Int): Mouth {
        val re = FloatArray(n)
        val im = FloatArray(n)
        var e = 0f
        for (i in 0 until n) {
            val v = x[o + i]
            e += v * v
            re[i] = v * window[i]
        }
        val db = 10 * log10(e / n + 1e-9f)
        peak = max(peak - 0.02f, db)
        val loud = ((db - peak + 32) / 28).coerceIn(0f, 1f)
        if (loud <= 0.02f) return ease(0f, 0f, 0f)
        fft(re, im)
        fun band(lo: Int, hi: Int): Float {
            var s = 0f
            for (k in lo * n / sampleRate..min(hi * n / sampleRate, n / 2 - 1)) s += re[k] * re[k] + im[k] * im[k]
            return s + 1e-9f
        }
        val hum = band(80, 420)
        val f1 = band(420, 1050)
        val back = band(650, 1250)
        val front = band(1700, 2900)
        val hiss = band(3800, 7600)
        val voiced = hum + f1 + front
        // "sss" and "sh": teeth nearly together, lips slightly spread.
        if (hiss > voiced * 0.9f) return ease(0.12f * loud + 0.05f, 0.35f, 0f)
        // Humming with nothing above it: m, or the closure of b.
        val nasal = hum / (f1 + front + hiss)
        if (nasal > 14f) return ease(0f, 0f, 1f)
        val height = (0.5f + 0.42f * log10(f1 / hum)).coerceIn(0.12f, 1f)
        // An open "ah" also has a low second resonance, but the lips stay neutral.
        val second = (0.62f * log10(front / back) + 0.4f).coerceIn(-1f, 1f)
        val spread = if (second < 0) second * (1.15f - height).coerceIn(0.1f, 1f) else second
        return ease((loud * (0.25f + 0.95f * height)).coerceIn(0f, 1f), spread * (0.45f + 0.55f * loud), 0f)
    }

    private fun ease(o: Float, s: Float, p: Float): Mouth {
        open += (o - open) * if (o > open) 0.62f else 0.45f
        shape += (s - shape) * 0.38f
        press += (p - press) * 0.6f
        return Mouth(open, shape, press)
    }

    private fun fft(re: FloatArray, im: FloatArray) {
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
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
        while (len <= n) {
            val step = n / len
            for (i in 0 until n step len) for (k in 0 until len / 2) {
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

    companion object {
        const val FPS = 50

        fun loudness(pcm: FloatArray): Float {
            if (pcm.isEmpty()) return 0f
            var s = 0f
            for (v in pcm) s += v * v
            return sqrt(s / pcm.size)
        }
    }
}
