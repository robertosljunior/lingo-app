package app.lingo.core.speech

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.math.ceil
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min

/** How two neighbouring words met in the sound. [UNSURE] is an answer too: it is never shown as right or wrong. */
@Serializable
enum class Touch { JOINED, APART, UNSURE }

/**
 * Hears whether two words were said in one breath ("pick‿it‿up") or in blocks. The transcript is the same both
 * times, so only the sound can tell: how long it is quiet between the last sound of a word and the first of the
 * next, how deep it falls and how long the voice stops, next to the pace of that speaker. A closed T or K is
 * quiet too, and is not a pause.
 *
 * Port of tools/lab/links.py, which sets the numbers with some speakers and judges them with others.
 */
class Linking private constructor(private val numbers: Numbers) {
    @Serializable
    private class Numbers(
        val version: Int, val names: List<String>, val weights: List<Double>, val bias: Double,
        /** Under the first the words were joined, over the second they were apart. */
        val joined: Double, val apart: Double,
    )

    /** For each word, how it met the one before it. Null for the first word and where a sound was not found. */
    fun touches(pcm: FloatArray, pitch: PitchTrack, sounds: List<Sound>, wordOf: IntArray, spans: List<FrameSpan>): List<Touch?> =
        measure(pcm, pitch, sounds.map { it.phone }, wordOf, spans).map { row ->
            if (row == null) return@map null
            val z = numbers.bias + row.indices.sumOf { row[it] * numbers.weights[it] }
            if (z > numbers.apart) Touch.APART else if (z < numbers.joined) Touch.JOINED else Touch.UNSURE
        }

    companion object {
        private const val HOP = 80
        private const val WIN = 160
        private val json = Json { ignoreUnknownKeys = true }
        private val stops = setOf(Phone.P, Phone.T, Phone.K, Phone.B, Phone.D, Phone.G, Phone.CH, Phone.JH)
        private val buzz = setOf(Phone.S, Phone.Z, Phone.F, Phone.V, Phone.TH, Phone.DH, Phone.SH, Phone.HH)
        private val voiced = setOf(Phone.M, Phone.N, Phone.NG, Phone.L, Phone.R, Phone.W, Phone.Y, Phone.V, Phone.Z, Phone.DH, Phone.B, Phone.D, Phone.G, Phone.JH)

        /** The order is a contract with links.py. */
        internal val NAMES = listOf(
            "quiet", "still", "dist", "gap", "dip", "mute", "pace", "a_stop", "b_stop", "a_buzz", "b_buzz", "a_vowel", "b_vowel", "voiced", "quiet_a", "quiet_b", "dist_a", "dist_b", "same",
        )

        fun parse(text: String): Linking = Linking(json.decodeFromString(Numbers.serializer(), text).also { require(it.names == NAMES && it.weights.size == NAMES.size) { "links.json was made by another version" } })

        /** Loudness in dB every 5 ms, without the rumble under the voice. */
        internal fun envelope(pcm: FloatArray): DoubleArray {
            val n = pcm.size
            val c = DoubleArray(n + 1)
            for (i in 0 until n) c[i + 1] = c[i] + pcm[i]
            val p = DoubleArray(n + 1)
            for (i in 0 until n) {
                val lo = max(0, i - 80)
                val hi = min(n, i + 81)
                val y = pcm[i] - (c[hi] - c[lo]) / (hi - lo)
                p[i + 1] = p[i] + y * y
            }
            return DoubleArray((max(1, n - WIN + 1) + HOP - 1) / HOP) { val s = it * HOP; 10 * log10((p[min(n, s + WIN)] - p[s]) / WIN + 1e-10) }
        }

        /** One row of [NAMES] for each word: its boundary with the word before it. */
        internal fun measure(pcm: FloatArray, pitch: PitchTrack, phones: List<Phone>, wordOf: IntArray, spans: List<FrameSpan>): List<DoubleArray?> {
            val e = envelope(pcm)
            val all = e.asList()
            val level = ScoringFeatures.percentile(all, 90.0)
            val floor = min(ScoringFeatures.percentile(all, 5.0), level - 20)
            val limit = floor + 0.35 * (level - floor)
            // The tracker looks at 40 ms from each step of 10 ms: the middle of that window is what it speaks about.
            fun sings(i: Int): Boolean = Math.rint((i * 5 + 5 - 20) / 10.0).toInt().let { it in 0 until pitch.size && pitch.f0[it] > 0 }
            val found = spans.filter { !it.isEmpty }
            if (found.isEmpty()) return List((wordOf.lastOrNull() ?: -1) + 1) { null }
            val pace = (found.last().end + 1 - found.first().start) * 20.0 / phones.size
            return List(wordOf.last() + 1) { w ->
                val b = wordOf.indexOf(w)
                val a = b - 1
                if (a < 0 || spans[a].isEmpty || spans[b].isEmpty) return@List null
                val ca = (spans[a].start + spans[a].end + 1) * 2.0
                val cb = (spans[b].start + spans[b].end + 1) * 2.0
                val lo = ca.toInt()
                val hi = max(lo + 1, ceil(cb).toInt())
                if (lo >= e.size) return@List null
                val end = min(hi, e.size - 1)
                var run = 0
                var quiet = 0
                var still = 0
                var low = Double.MAX_VALUE
                for (i in lo..end) {
                    low = min(low, e[i])
                    if (e[i] < limit) still++
                    run = if (e[i] < limit) run + 1 else 0
                    quiet = max(quiet, run)
                }
                run = 0
                var mute = 0
                for (i in lo..end) {
                    run = if (sings(i)) 0 else run + 1
                    mute = max(mute, run)
                }
                fun loud(at: Int) = (max(0, at - 6)..min(e.size - 1, at + 6)).maxOfOrNull { e[it] } ?: low
                val near = min(loud(lo), loud(hi))
                val from = phones[a]
                val to = phones[b]
                fun one(v: Boolean) = if (v) 1.0 else 0.0
                val q = quiet * 5 / 100.0
                val d = (cb - ca) * 5 / 100
                doubleArrayOf(
                    q, still * 5 / 100.0, d, (spans[b].start - spans[a].end - 1) * 20 / 100.0, (near - low) / 20, mute * 5 / 100.0, pace / 100,
                    one(from in stops), one(to in stops), one(from in buzz), one(to in buzz), one(from.isVowel), one(to.isVowel),
                    one((from.isVowel || from in voiced) && (to.isVowel || to in voiced)), q * one(from in stops), q * one(to in stops), d * one(from in stops), d * one(to in stops), one(from == to),
                )
            }
        }
    }
}
