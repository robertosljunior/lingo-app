package app.lingo.core.speech

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sin

/** Pitch (Hz, 0 where there is no voice) and loudness (dB) every 10 ms. */
class PitchTrack(val f0: FloatArray, val db: FloatArray) {
    val size: Int get() = f0.size
    val voicedShare: Double get() = if (f0.isEmpty()) 0.0 else f0.count { it > 0 } / f0.size.toDouble()

    /** Median of the voiced frames, the speaker's neutral pitch; 0 when nothing is voiced. */
    val median: Double by lazy {
        val v = f0.filter { it > 0 }.sorted()
        if (v.isEmpty()) 0.0 else if (v.size % 2 == 1) v[v.size / 2].toDouble() else (v[v.size / 2 - 1] + v[v.size / 2]) / 2.0
    }

    /** Semitones around the speaker's own median, NaN where unvoiced: comparable between a child and an adult. */
    fun semitones(): FloatArray {
        val m = median
        return FloatArray(size) { if (f0[it] > 0 && m > 0) (12 * ln(f0[it] / m) / ln(2.0)).toFloat() else Float.NaN }
    }

    companion object {
        const val HOP_MS = 10.0
    }
}

/** Port of tools/lab/prosody.py; both are locked together by golden fixtures. */
object PitchTracker {
    private const val SR = 8000
    private const val HOP = 80
    private const val WIN = 320
    private const val TAU_MIN = 15 // 8000 / 520
    private const val TAU_MAX = 124 // 8000 / 65 + 1
    private const val CANDS = 4
    private const val UNVOICED = 0.34
    private const val JUMP = 1.2
    private const val SWITCH = 0.10
    private const val MAX_OCTAVES = 0.95
    private const val SILENCE_DB = 38.0

    private val lowpass: DoubleArray = run {
        val h = DoubleArray(15) {
            val n = it - 7
            val x = n / 2.0
            val sinc = if (n == 0) 1.0 else sin(PI * x) / (PI * x)
            sinc * 0.5 * (0.54 + 0.46 * cos(PI * n / 7.5))
        }
        val s = h.sum()
        DoubleArray(15) { h[it] / s }
    }

    private fun halve(x: FloatArray): DoubleArray {
        val out = DoubleArray((x.size + 1) / 2)
        for (k in out.indices) {
            val c = 2 * k
            var s = 0.0
            for (j in 0 until 15) {
                val i = c + 7 - j
                if (i in x.indices) s += lowpass[j] * x[i]
            }
            out[k] = s
        }
        return out
    }

    /** @param pcm mono audio at 16 kHz, -1..1 */
    fun track(pcm: FloatArray): PitchTrack {
        val x = halve(pcm)
        val need = WIN + TAU_MAX
        val n = max(0, if (x.size < need) 0 else 1 + (x.size - need) / HOP)
        if (n == 0) return PitchTrack(FloatArray(0), FloatArray(0))
        val db = DoubleArray(n)
        val candF = Array(n) { DoubleArray(CANDS) }
        val candC = Array(n) { DoubleArray(CANDS) { 9.0 } }
        val d = DoubleArray(TAU_MAX + 1)
        val cm = DoubleArray(TAU_MAX + 1)
        for (i in 0 until n) {
            val o = i * HOP
            var e = 0.0
            for (j in 0 until WIN) e += x[o + j] * x[o + j]
            db[i] = 10 * log10(e / WIN + 1e-10)
            var cum = 0.0
            cm[0] = 1.0
            for (t in 1..TAU_MAX) {
                var s = 0.0
                for (j in 0 until WIN) {
                    val v = x[o + j] - x[o + j + t]
                    s += v * v
                }
                d[t] = s
                cum += s
                cm[t] = if (cum > 1e-12) s * t / cum else 1.0
            }
            val found = ArrayList<DoubleArray>(8)
            for (t in TAU_MIN until TAU_MAX) {
                if (cm[t] < 0.6 && cm[t] <= cm[t - 1] && cm[t] < cm[t + 1]) {
                    val den = cm[t - 1] - 2 * cm[t] + cm[t + 1]
                    val off = if (den > 1e-12) 0.5 * (cm[t - 1] - cm[t + 1]) / den else 0.0
                    found += doubleArrayOf(cm[t] - 0.25 * (cm[t - 1] - cm[t + 1]) * off + 0.0006 * t, SR / (t + off))
                }
            }
            found.sortWith(compareBy({ it[0] }, { it[1] }))
            for (k in 0 until minOf(CANDS, found.size)) {
                candC[i][k] = found[k][0]
                candF[i][k] = found[k][1]
            }
        }
        val loud = db.max()
        val big = 1e9
        var cost = DoubleArray(CANDS + 1)
        val back = Array(n) { IntArray(CANDS + 1) }
        for (i in 0 until n) {
            val quiet = db[i] < loud - SILENCE_DB
            val loc = DoubleArray(CANDS + 1) {
                if (it < CANDS) (if (candF[i][it] > 0) candC[i][it] + (if (quiet) 5.0 else 0.0) else big) else if (quiet) 0.0 else UNVOICED
            }
            if (i == 0) {
                cost = loc
                continue
            }
            val next = DoubleArray(CANDS + 1) { big }
            for (s in 0..CANDS) {
                if (loc[s] >= big) continue
                var best = 1e18
                var bk = 0
                for (p in 0..CANDS) {
                    if (cost[p] >= 1e8) continue
                    val tr = when {
                        s < CANDS && p < CANDS -> JUMP * abs(ln(candF[i][s] / candF[i - 1][p]) / ln(2.0))
                        s == p -> 0.0
                        else -> SWITCH
                    }
                    if (cost[p] + tr < best) {
                        best = cost[p] + tr
                        bk = p
                    }
                }
                next[s] = best + loc[s]
                back[i][s] = bk
            }
            cost = next
        }
        val f0 = FloatArray(n)
        var s = 0
        for (k in 1..CANDS) if (cost[k] < cost[s]) s = k
        for (i in n - 1 downTo 0) {
            f0[i] = if (s < CANDS) candF[i][s].toFloat() else 0f
            s = back[i][s]
        }
        val track = PitchTrack(f0, FloatArray(n) { db[it].toFloat() })
        val m = track.median
        if (m <= 0) return track
        val clean = FloatArray(n) { if (f0[it] > 0 && abs(ln(f0[it] / m) / ln(2.0)) > MAX_OCTAVES) 0f else f0[it] }
        return PitchTrack(clean, track.db)
    }
}
