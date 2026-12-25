package app.lingo.core.speech

import kotlin.math.abs
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Two recordings that are to be compared have to be about as loud: the quieter one always seems the worse. A learner who
 * speaks softly into a phone is brought up to the voices, without letting a cough or a click decide how loud that is.
 */
object EvenVolume {
    /** About as loud as the voices of the app while they speak. */
    const val LOUD = 0.07f

    /** Never more than this: whispers in a room full of noise would become a room full of noise. */
    private const val MOST = 8f

    /** Over this the sound is bent towards 1, and never cut. */
    private const val SOFT = 0.8f

    /** How loud it is while somebody speaks: the moments near the loudest ones, and not the silence between them. */
    fun loudness(pcm: FloatArray, rate: Int): Float {
        val hop = rate / 50
        if (pcm.size < hop) return 0f
        val e = FloatArray(pcm.size / hop) { i ->
            var s = 0f
            for (k in i * hop until (i + 1) * hop) s += pcm[k] * pcm[k]
            s / hop
        }
        val top = e.sorted()[(e.size * 0.95f).toInt().coerceAtMost(e.lastIndex)]
        val said = e.filter { it >= top * 0.03f }
        return sqrt(said.sum() / said.size)
    }

    fun of(pcm: FloatArray, rate: Int): FloatArray {
        val now = loudness(pcm, rate)
        if (now < 1e-4f) return pcm
        val gain = min(MOST, LOUD / now)
        if (abs(gain - 1) < 0.1f) return pcm
        return FloatArray(pcm.size) { i ->
            val v = pcm[i] * gain
            val a = abs(v)
            if (a <= SOFT) v else (SOFT + (1 - SOFT) * (1 - 1 / (1 + (a - SOFT) / (1 - SOFT)))) * if (v < 0) -1 else 1
        }
    }
}
