package app.lingo.core.speech

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

/** The one-pass ratios must equal scoring every edited sentence from scratch. */
class CtcScorerTest {
    private fun random(frames: Int, seed: Int): PhonePosteriors {
        val r = Random(seed)
        val ph = FloatArray(frames * Phone.COUNT)
        val bl = FloatArray(frames)
        for (f in 0 until frames) {
            val x = DoubleArray(Phone.COUNT + 1) { exp(r.nextDouble() * 6) }
            val z = x.sum()
            for (k in 0 until Phone.COUNT) ph[f * Phone.COUNT + k] = ln(x[k] / z).toFloat()
            bl[f] = ln(x.last() / z).toFloat()
        }
        return PhonePosteriors(ph, bl, 20.0)
    }

    private val sequences = listOf(intArrayOf(3, 8, 8, 20, 1), intArrayOf(5), intArrayOf(16, 16), intArrayOf(30, 15, 36, 18, 29, 7))

    @Test
    fun ratiosEqualRescoringTheEditedSentence() {
        for ((n, seq) in sequences.withIndex()) {
            val post = random(18, n)
            val r = CtcScorer.score(post, seq)!!
            val can = CtcScorer.logLikelihood(post, seq)!!
            assertEquals(can, r.canonicalLogLik, 1e-9)
            for (i in seq.indices) {
                for (q in 0 until Phone.COUNT) {
                    val e = seq.copyOf().also { it[i] = q }
                    assertEquals("sub $i $q", CtcScorer.logLikelihood(post, e)!! - can, r.sub(i, q), 1e-7)
                }
                if (seq.size > 1) {
                    val e = seq.filterIndexed { k, _ -> k != i }.toIntArray()
                    assertEquals("del $i", CtcScorer.logLikelihood(post, e)!! - can, r.deletion[i], 1e-7)
                }
            }
            for (i in 0..seq.size) for ((k, v) in Phone.INSERTABLE.withIndex()) {
                val e = seq.take(i).toIntArray() + v.ordinal + seq.drop(i).toIntArray()
                assertEquals("ins $i $v", CtcScorer.logLikelihood(post, e)!! - can, r.ins(i, k), 1e-7)
            }
        }
    }

    @Test
    fun likelihoodSumsOverEveryPath() {
        // Three frames, two phones: the paths can be listed by hand.
        val post = random(3, 7)
        val (a, b) = 4 to 9
        fun p(f: Int, x: Int?) = exp(if (x == null) post.blank[f].toDouble() else post[f, x])
        val paths = listOf(listOf(a, a, b), listOf(a, b, b), listOf(null, a, b), listOf(a, null, b), listOf(a, b, null))
        val sum = paths.sumOf { path -> path.withIndex().fold(1.0) { acc, (f, x) -> acc * p(f, x) } }
        assertEquals(ln(sum), CtcScorer.logLikelihood(post, intArrayOf(a, b))!!, 1e-9)
    }

    @Test
    fun alignmentIsOrderedAndTooShortAudioIsRefused() {
        val post = random(40, 3)
        val seq = intArrayOf(1, 2, 3, 3, 4)
        val spans = CtcScorer.align(post, seq)!!
        assertEquals(seq.size, spans.size)
        spans.filter { !it.isEmpty }.zipWithNext { x, y -> assertTrue(x.end < y.start) }
        assertNull(CtcScorer.score(random(2, 1), seq))
        assertNull(CtcScorer.align(random(2, 1), seq))
    }
}
