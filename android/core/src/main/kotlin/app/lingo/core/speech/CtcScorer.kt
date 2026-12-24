package app.lingo.core.speech

import kotlin.math.exp
import kotlin.math.ln1p
import kotlin.math.max

/**
 * Frame-level phone log-probabilities for one utterance, already folded to [Phone] order.
 * [phones] is row-major T x P; [blank] has one value per frame.
 */
class PhonePosteriors(val phones: FloatArray, val blank: FloatArray, val frameMs: Double) {
    val frames: Int get() = blank.size

    init {
        require(phones.size == blank.size * Phone.COUNT) { "expected ${blank.size} x ${Phone.COUNT}" }
    }

    operator fun get(frame: Int, phone: Int): Double = phones[frame * Phone.COUNT + phone].toDouble()

    companion object {
        /**
         * Folds raw model output (T x V log-probs) into phone order. Word separators and unused
         * tokens join the blank, then every frame is renormalised.
         */
        fun fold(raw: FloatArray, vocab: Int, layout: TokenLayout, frameMs: Double): PhonePosteriors {
            val t = raw.size / vocab
            val p = Phone.COUNT
            val ph = FloatArray(t * p)
            val bl = FloatArray(t)
            for (f in 0 until t) {
                val o = f * vocab
                var b = NEG
                for (id in layout.blanks) b = lae(b, raw[o + id].toDouble())
                var z = b
                for (k in 0 until p) z = lae(z, raw[o + layout.phoneToken[k]].toDouble())
                bl[f] = max(b - z, FLOOR).toFloat()
                for (k in 0 until p) ph[f * p + k] = max(raw[o + layout.phoneToken[k]] - z, FLOOR).toFloat()
            }
            return PhonePosteriors(ph, bl, frameMs)
        }
    }
}

/** Which token of the acoustic model stands for each [Phone], and which ones mean "nothing". */
class TokenLayout(val phoneToken: IntArray, val blanks: IntArray) {
    init {
        require(phoneToken.size == Phone.COUNT)
    }
}

/**
 * How well the audio supports the expected phones compared with the alternatives. Values are
 * log-likelihood ratios against the canonical sequence, summed over every CTC alignment:
 * negative means "the expected sound explains the audio better".
 */
class CtcRatios(
    val length: Int,
    val canonicalLogLik: Double,
    /** L x P: position i replaced by phone q. */
    private val substitution: DoubleArray,
    /** Position i left out. */
    val deletion: DoubleArray,
    /** (L + 1) x [Phone.INSERTABLE]: a vowel added before position i. */
    private val insertion: DoubleArray,
) {
    fun sub(i: Int, q: Int): Double = substitution[i * Phone.COUNT + q]
    fun ins(i: Int, k: Int): Double = insertion[i * Phone.INSERTABLE.size + k]
}

/** Inclusive frame span of one phone on the best path; (-1, -1) if it got no frame. */
data class FrameSpan(val start: Int, val end: Int) {
    val isEmpty: Boolean get() = start < 0
}

private const val NEG = -1e9
private const val FLOOR = -40.0

private fun lae(a: Double, b: Double): Double {
    val hi = if (a > b) a else b
    val lo = if (a > b) b else a
    if (hi <= NEG) return NEG
    val d = lo - hi
    return if (d < -40.0) hi else hi + ln1p(exp(d))
}

/** Port of tools/lab/ctc_gop.py; both are locked together by golden fixtures. */
object CtcScorer {

    /** Total log-likelihood of [seq], or null when there are fewer frames than phones. */
    fun logLikelihood(post: PhonePosteriors, seq: IntArray): Double? {
        val t = post.frames
        val l = seq.size
        if (l == 0 || t < l) return null
        var aB = DoubleArray(l + 1) { NEG }
        var aP = DoubleArray(l) { NEG }
        aB[0] = post.blank[0].toDouble()
        aP[0] = post[0, seq[0]]
        for (f in 1 until t) {
            val nB = DoubleArray(l + 1)
            val nP = DoubleArray(l)
            val b = post.blank[f].toDouble()
            for (i in 0..l) nB[i] = b + if (i > 0) lae(aB[i], aP[i - 1]) else aB[i]
            for (i in 0 until l) {
                var v = lae(aP[i], aB[i])
                if (i > 0 && seq[i] != seq[i - 1]) v = lae(v, aP[i - 1])
                nP[i] = post[f, seq[i]] + v
            }
            aB = nB
            aP = nP
        }
        return lae(aB[l], aP[l - 1])
    }

    fun score(post: PhonePosteriors, seq: IntArray): CtcRatios? {
        val t = post.frames
        val l = seq.size
        val p = Phone.COUNT
        if (l == 0 || t < l) return null
        val l1 = l + 1
        val aB = DoubleArray(t * l1) { NEG }
        val aP = DoubleArray(t * l) { NEG }
        aB[0] = post.blank[0].toDouble()
        aP[0] = post[0, seq[0]]
        for (f in 1 until t) {
            val b = post.blank[f].toDouble()
            val pb = (f - 1) * l1
            val pp = (f - 1) * l
            for (i in 0..l) aB[f * l1 + i] = b + if (i > 0) lae(aB[pb + i], aP[pp + i - 1]) else aB[pb + i]
            for (i in 0 until l) {
                var v = lae(aP[pp + i], aB[pb + i])
                if (i > 0 && seq[i] != seq[i - 1]) v = lae(v, aP[pp + i - 1])
                aP[f * l + i] = post[f, seq[i]] + v
            }
        }
        val bB = DoubleArray(t * l1) { NEG }
        val bP = DoubleArray(t * l) { NEG }
        bB[(t - 1) * l1 + l] = post.blank[t - 1].toDouble()
        bP[(t - 1) * l + l - 1] = post[t - 1, seq[l - 1]]
        for (f in t - 2 downTo 0) {
            val b = post.blank[f].toDouble()
            val nb = (f + 1) * l1
            val np = (f + 1) * l
            for (i in 0..l) bB[f * l1 + i] = b + if (i < l) lae(bB[nb + i], bP[np + i]) else bB[nb + i]
            for (i in 0 until l) {
                var v = lae(bP[np + i], bB[nb + i + 1])
                if (i + 1 < l && seq[i + 1] != seq[i]) v = lae(v, bP[np + i + 1])
                bP[f * l + i] = post[f, seq[i]] + v
            }
        }
        val can = lae(aB[(t - 1) * l1 + l], aP[(t - 1) * l + l - 1])

        // One pass per "slot": a run of phone q entered after `left` phones and left before phone `right`.
        fun runThrough(q: Int, left: Int, right: Int): Double {
            var run = NEG
            var total = NEG
            for (f in 0 until t) {
                val entry = if (f == 0) {
                    if (left == 0) 0.0 else NEG
                } else {
                    val e = aB[(f - 1) * l1 + left]
                    if (left > 0 && seq[left - 1] != q) lae(e, aP[(f - 1) * l + left - 1]) else e
                }
                run = post[f, q] + lae(run, entry)
                val exit = if (f == t - 1) {
                    if (right == l) 0.0 else NEG
                } else {
                    val e = bB[(f + 1) * l1 + right]
                    if (right < l && seq[right] != q) lae(e, bP[(f + 1) * l + right]) else e
                }
                if (exit > NEG && run > NEG) total = lae(total, run + exit)
            }
            return total
        }

        val sub = DoubleArray(l * p)
        for (i in 0 until l) for (q in 0 until p) sub[i * p + q] = runThrough(q, i, i + 1) - can

        val del = DoubleArray(l)
        for (i in 0 until l) {
            var v: Double
            if (i == l - 1) {
                v = aB[(t - 1) * l1 + i]
                if (i > 0) v = lae(v, aP[(t - 1) * l + i - 1])
            } else {
                v = if (i == 0) bP[1] else NEG
                for (f in 1 until t) {
                    var e = aB[(f - 1) * l1 + i]
                    if (i > 0 && seq[i - 1] != seq[i + 1]) e = lae(e, aP[(f - 1) * l + i - 1])
                    v = lae(v, e + bP[f * l + i + 1])
                }
            }
            del[i] = v - can
        }

        val vowels = Phone.INSERTABLE
        val ins = DoubleArray(l1 * vowels.size)
        for (i in 0..l) for (k in vowels.indices) ins[i * vowels.size + k] = runThrough(vowels[k].ordinal, i, i) - can
        return CtcRatios(l, can, sub, del, ins)
    }

    /** Best single path, used only for timing (replay, pauses, durations), never for judging a sound. */
    fun align(post: PhonePosteriors, seq: IntArray): List<FrameSpan>? {
        val t = post.frames
        val l = seq.size
        if (l == 0 || t < l) return null
        val n = 2 * l + 1
        fun emit(f: Int, s: Int) = if (s and 1 == 0) post.blank[f].toDouble() else post[f, seq[s shr 1]]
        var d = DoubleArray(n) { NEG }
        d[0] = emit(0, 0)
        d[1] = emit(0, 1)
        val back = ByteArray(t * n)
        for (f in 1 until t) {
            val nd = DoubleArray(n)
            for (s in 0 until n) {
                var best = d[s]
                var k = 0
                if (s >= 1 && d[s - 1] > best) {
                    best = d[s - 1]
                    k = 1
                }
                if (s >= 3 && s and 1 == 1 && seq[s shr 1] != seq[(s shr 1) - 1] && d[s - 2] > best) {
                    best = d[s - 2]
                    k = 2
                }
                nd[s] = best + emit(f, s)
                back[f * n + s] = k.toByte()
            }
            d = nd
        }
        var s = if (d[n - 1] >= d[n - 2]) n - 1 else n - 2
        val start = IntArray(l) { -1 }
        val end = IntArray(l) { -1 }
        for (f in t - 1 downTo 0) {
            if (s and 1 == 1) {
                val i = s shr 1
                start[i] = f
                if (end[i] < 0) end[i] = f
            }
            if (f > 0) s -= back[f * n + s]
        }
        return List(l) { FrameSpan(start[it], end[it]) }
    }
}
