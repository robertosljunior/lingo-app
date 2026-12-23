package app.lingo.core.speech

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * What the recogniser looks at: how much of each pitch there is in the sound, a hundred times a
 * second. It is drawn exactly as when the network was trained (AudioToMelSpectrogramPreprocessor of
 * NeMo, with the settings of parakeet-tdt-0.6b-v2); tools/lab/eval_ears.py compares it with others.
 */
class SoundPicture(private val bands: Int = 128) {
    /** [bands] rows, each with [frames] values. */
    class Drawn(val values: FloatArray, val frames: Int)

    private val fft = Fft(SIZE)
    private val window = FloatArray(LENGTH) { (0.5 - 0.5 * cos(2 * PI * it / (LENGTH - 1))).toFloat() }

    /** Triangles over the pitches, all with the same area, from 0 to 8 kHz. */
    private class Band(val from: Int, val weights: FloatArray)
    private val filters: List<Band> = run {
        val top = mel(RATE / 2.0)
        val edge = DoubleArray(bands + 2) { hertz(top * it / (bands + 1)) }
        List(bands) { b ->
            val (low, middle, high) = Triple(edge[b], edge[b + 1], edge[b + 2])
            val w = FloatArray(SIZE / 2 + 1) { k ->
                val f = k * RATE.toDouble() / SIZE
                (max(0.0, min((f - low) / (middle - low), (high - f) / (high - middle))) * 2 / (high - low)).toFloat()
            }
            val from = w.indexOfFirst { it > 0 }
            if (from < 0) Band(0, FloatArray(0)) else Band(from, w.copyOfRange(from, w.indexOfLast { it > 0 } + 1))
        }
    }

    /** @param pcm mono 16 kHz, -1..1 */
    fun draw(pcm: FloatArray): Drawn {
        val frames = pcm.size / HOP
        val out = FloatArray(bands * frames)
        val re = FloatArray(SIZE)
        val im = FloatArray(SIZE)
        // High pitches are weak in every voice: each sample loses most of the one before it.
        fun sample(i: Int) = if (i < 0 || i >= pcm.size) 0f else if (i == 0) pcm[0] else pcm[i] - 0.97f * pcm[i - 1]
        for (t in 0 until frames) {
            re.fill(0f)
            im.fill(0f)
            val first = t * HOP - LENGTH / 2
            for (i in 0 until LENGTH) re[SIDE + i] = sample(first + i) * window[i]
            fft(re, im)
            for (b in 0 until bands) {
                val f = filters[b]
                var e = 0f
                for (k in f.weights.indices) (f.from + k).let { e += f.weights[k] * (re[it] * re[it] + im[it] * im[it]) }
                out[b * frames + t] = ln(e + FLOOR)
            }
        }
        // Loud or soft, near or far, a deep voice or a thin one: every row is brought to the same scale.
        for (b in 0 until bands) {
            var mean = 0.0
            for (t in 0 until frames) mean += out[b * frames + t]
            mean /= max(1, frames)
            var spread = 0.0
            for (t in 0 until frames) (out[b * frames + t] - mean).let { spread += it * it }
            val k = 1 / (sqrt(spread / max(1, frames - 1)) + 1e-5)
            for (t in 0 until frames) out[b * frames + t] = ((out[b * frames + t] - mean) * k).toFloat()
        }
        return Drawn(out, frames)
    }

    private companion object {
        const val RATE = 16_000
        const val SIZE = 512
        const val LENGTH = 400
        const val SIDE = (SIZE - LENGTH) / 2
        const val HOP = 160
        const val FLOOR = 5.9604645e-8f

        /** The scale of pitch of Slaney: even steps up to 1 kHz, even ratios above it. */
        val ratio = ln(6.4) / 27
        fun mel(f: Double) = if (f >= 1000) 15 + ln(f / 1000) / ratio else f * 3 / 200
        fun hertz(m: Double) = if (m >= 15) 1000 * exp(ratio * (m - 15)) else m * 200 / 3
    }
}
