package app.lingo.core.speech

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.ln1p
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Feature vectors for the calibration networks. Every number here must match
 * tools/lab/so762_features.py and tools/lab/calibrate.py; golden fixtures enforce it.
 */
internal object ScoringFeatures {
    private const val P = 37
    const val PHONE_INPUTS = 2 * P + 8 + 4 + 4
    private const val FRAME_S = 0.02

    private fun clip(v: Double) = min(20.0, max(-20.0, v))

    private fun lae(a: Double, b: Double): Double {
        val hi = max(a, b)
        return hi + ln1p(exp(min(a, b) - hi))
    }

    /** What the second ear adds to a row, see [withEar]. */
    const val EAR_INPUTS = P + 4

    /**
     * [rows] followed by the opinion of the second ear: how likely each sound is, the expected one again, by how much it
     * beats the best of the others, and the mean of that lead in the sentence and in the word, all divided by 6. A sound
     * without a span has no place in the recording: "no idea", and out of both means. The same numbers as ear_rows in
     * tools/lab/so762_features.py.
     */
    fun withEar(rows: Array<FloatArray>, opinions: Array<FloatArray>, spans: List<FrameSpan>, seq: IntArray, wordOf: IntArray, counted: BooleanArray? = null): Array<FloatArray> {
        val nothing = FloatArray(P) { -ln(P.toDouble()).toFloat() }
        val heard = Array(seq.size) { if (spans[it].isEmpty) nothing else opinions[it] }
        val lead = DoubleArray(seq.size) { i -> min(12.0, max(-12.0, heard[i][seq[i]].toDouble() - (0 until P).filter { it != seq[i] }.maxOf { heard[i][it] })) }
        fun mean(which: List<Int>) = which.filter { !spans[it].isEmpty }.map { lead[it] }.ifEmpty { listOf(0.0) }.average()
        val whole = mean(seq.indices.filter { counted?.get(it) != false })
        val byWord = wordOf.distinct().associateWith { w -> mean(seq.indices.filter { wordOf[it] == w }) }
        fun scaled(v: Double) = (v / 6).toFloat()
        return Array(seq.size) { i ->
            val x = rows[i].copyOf(rows[i].size + EAR_INPUTS)
            val o = rows[i].size
            for (q in 0 until P) x[o + q] = scaled(max(-12.0, heard[i][q].toDouble()))
            x[o + P] = x[o + seq[i]]
            x[o + P + 1] = scaled(lead[i])
            x[o + P + 2] = scaled(whole)
            x[o + P + 3] = scaled(byWord.getValue(wordOf[i]))
            x
        }
    }

    /** @param counted false for the sounds of a word that is not judged: how the sentence went is measured without them */
    fun phoneRows(r: CtcRatios, spans: List<FrameSpan>, post: PhonePosteriors, seq: IntArray, wordOf: IntArray, counted: BooleanArray? = null): Array<FloatArray> {
        val l = seq.size
        val o = 2 * P
        val insMax = DoubleArray(l + 1) { i -> clip(Phone.INSERTABLE.indices.maxOf { clip(r.ins(i, it)) }) }
        val rows = Array(l) { i ->
            val x = FloatArray(PHONE_INPUTS)
            val c = seq[i]
            x[c] = 1f
            var top = -20.0
            var total = 0.0 // log of the canonical ratio, exp(0)
            for (q in 0 until P) {
                val v = clip(r.sub(i, q))
                if (q == c) continue
                x[P + q] = (v / 10).toFloat()
                if (v > top) top = v
                total = lae(total, v)
            }
            val del = clip(r.deletion[i])
            total = lae(total, del)
            x[o] = (del / 10).toFloat()
            x[o + 1] = (top / 10).toFloat()
            x[o + 2] = (total / 10).toFloat()
            val s = spans[i]
            if (s.isEmpty) {
                x[o + 3] = -4f
                x[o + 4] = -4f
            } else {
                var sum = 0.0
                var best = -1e9
                for (f in s.start..s.end) {
                    val v = post[f, c]
                    sum += v
                    best = max(best, v)
                }
                val n = s.end - s.start + 1
                x[o + 3] = (sum / n / 10).toFloat()
                x[o + 4] = (best / 10).toFloat()
                x[o + 5] = (min(n, 25) / 10.0).toFloat()
            }
            x[o + 6] = (insMax[i] / 10).toFloat()
            x[o + 7] = (insMax[i + 1] / 10).toFloat()
            x
        }
        for (i in 0 until l) {
            val before = i > 0 && wordOf[i - 1] == wordOf[i]
            val after = i + 1 < l && wordOf[i + 1] == wordOf[i]
            rows[i][o + 8] = if (before) rows[i - 1][o + 1] else -2f
            rows[i][o + 9] = if (before) rows[i - 1][o] else -2f
            rows[i][o + 10] = if (after) rows[i + 1][o + 1] else -2f
            rows[i][o + 11] = if (after) rows[i + 1][o] else -2f
        }
        // How the whole sentence and the whole word went: one slip among clear sounds is not the
        // same as one more unclear sound.
        val whole = rows.filterIndexed { i, _ -> counted?.get(i) != false }
        val top = whole.map { it[o + 1].toDouble() }.average().toFloat()
        val doubt = whole.map { it[o + 2].toDouble() }.average().toFloat()
        for (w in wordOf.distinct()) {
            val idx = (0 until l).filter { wordOf[it] == w }
            val mean = idx.map { rows[it][o + 2].toDouble() }.average().toFloat()
            val worst = idx.maxOf { rows[it][o + 2] }
            for (i in idx) {
                rows[i][o + 12] = top
                rows[i][o + 13] = doubt
                rows[i][o + 14] = mean
                rows[i][o + 15] = worst
            }
        }
        return rows
    }

    /** [scores] are the 0..2 phone scores of one word, [doubt] its -log posteriors (row column 2P+2). */
    fun word(scores: List<Double>, doubt: List<Float>, sentenceMean: Double): FloatArray {
        val sorted = scores.sorted()
        return floatArrayOf(
            scores.average().toFloat(), sorted.first().toFloat(), sorted.take(max(1, sorted.size / 2)).average().toFloat(),
            (scores.size / 10.0).toFloat(), doubt.max(), doubt.average().toFloat(), sentenceMean.toFloat(),
        )
    }

    fun doubtOf(row: FloatArray): Float = row[2 * P + 2]

    class Timing(
        val spanS: Double, val speechS: Double, val vowels: Int, val pauses: List<Double>, val longestGapS: Double, val features: DoubleArray,
    )

    /** Nobody who does not stop leaves more frames than this between two words. */
    private const val USUAL_GAP = 3

    /**
     * [spans] as if nobody had stopped before the sounds in [at]: what comes after moves up, and between the two words stays what this voice leaves
     * between the others. With them the frames that were taken out.
     */
    fun closed(spans: List<FrameSpan>, wordOf: IntArray, at: List<Int>): Pair<List<FrameSpan>, List<Int>> {
        val others = (1 until spans.size).filter { wordOf[it] != wordOf[it - 1] && it !in at && !spans[it].isEmpty && !spans[it - 1].isEmpty }.map { spans[it].start - spans[it - 1].end - 1 }.sorted()
        val usual = (others.getOrNull(others.size / 2) ?: USUAL_GAP).coerceIn(0, USUAL_GAP)
        val out = ArrayList<Int>()
        var gone = 0
        var before = -1
        val moved = spans.mapIndexed { i, s ->
            if (s.isEmpty) return@mapIndexed s
            if (i in at && before >= 0 && s.start - before - 1 > usual) {
                val quiet = before + 1 + usual until s.start
                out += quiet
                gone += quiet.count()
            }
            before = s.end
            FrameSpan(s.start - gone, s.end - gone)
        }
        return moved to out
    }

    /** @param quiet frames of silence that were taken out of [spans]: the voice is not held against them either */
    fun timing(spans: List<FrameSpan>, seq: IntArray, wordOf: IntArray, frames: Int, pitch: PitchTrack, quiet: Int = 0): Timing {
        val valid = spans.filter { !it.isEmpty }
        val first = valid.minOfOrNull { it.start } ?: 0
        val last = valid.maxOfOrNull { it.end + 1 } ?: frames
        val span = max((last - first) * FRAME_S, 0.1)
        val gaps = ArrayList<Double>()
        for (i in 1 until spans.size) {
            if (wordOf[i] != wordOf[i - 1] && !spans[i].isEmpty && !spans[i - 1].isEmpty) {
                gaps += max(0.0, (spans[i].start - spans[i - 1].end - 1) * FRAME_S)
            }
        }
        if (gaps.isEmpty()) gaps += 0.0
        val pauses = gaps.filter { it >= 0.25 }
        val speech = max(span - pauses.sum(), 0.1)
        val nv = seq.count { Phone.entries[it].isVowel }
        val centers = valid.map { (it.start + it.end) / 2.0 * FRAME_S }
        val ioi = if (centers.size > 2) centers.zipWithNext { a, b -> b - a } else listOf(0.1)
        val words = wordOf.distinct().size

        val st = pitch.semitones().filter { !it.isNaN() }.map { it.toDouble() }
        var range = 0.0
        var std = 0.0
        var move = 0.0
        var slope = 0.0
        if (st.size >= 8) {
            range = percentile(st, 90.0) - percentile(st, 10.0)
            std = std(st)
            move = st.zipWithNext { a, b -> abs(b - a) }.average()
            val tail = st.takeLast(25)
            slope = slope(tail) * 10
        }
        val loud = pitch.db.map { it.toDouble() }
        val act = if (loud.isEmpty()) listOf(0.0) else loud.max().let { m -> loud.filter { it > m - 38 } }
        val f = doubleArrayOf(
            nv / span, nv / speech, seq.size / speech, pauses.size / max(words, 1).toDouble(), pauses.sum() / span,
            gaps.max(), gaps.average(), std(ioi) / max(ioi.average(), 1e-3), percentile(ioi, 90.0),
            range, std, move, slope, if (act.isEmpty()) 0.0 else std(act), if (quiet == 0) pitch.voicedShare else pitch.voicedShare * pitch.size / max(1, pitch.size - 2 * quiet), ln(span), words.toDouble(),
        )
        return Timing(span, speech, nv, pauses, gaps.max(), f)
    }

    fun sentence(phoneScores: List<Double>, wordScores: List<Double>, canonicalPerFrame: Double, timing: Timing): FloatArray {
        val head = doubleArrayOf(
            phoneScores.average(), percentile(phoneScores, 10.0),
            phoneScores.count { it < 0.75 } / phoneScores.size.toDouble(), phoneScores.count { it < 1.5 } / phoneScores.size.toDouble(),
            wordScores.average(), wordScores.min(), std(wordScores), canonicalPerFrame,
        )
        val all = head + timing.features
        return FloatArray(all.size) { all[it].toFloat() }
    }

    fun percentile(v: List<Double>, q: Double): Double {
        val s = v.sorted()
        val pos = q / 100 * (s.size - 1)
        val i = pos.toInt()
        return if (i + 1 < s.size) s[i] + (pos - i) * (s[i + 1] - s[i]) else s[i]
    }

    fun std(v: List<Double>): Double {
        val m = v.average()
        return sqrt(v.sumOf { (it - m) * (it - m) } / v.size)
    }

    private fun slope(y: List<Double>): Double {
        val n = y.size
        val mx = (n - 1) / 2.0
        val my = y.average()
        var a = 0.0
        var b = 0.0
        for (i in 0 until n) {
            a += (i - mx) * (y[i] - my)
            b += (i - mx) * (i - mx)
        }
        return if (b > 0) a / b else 0.0
    }
}
