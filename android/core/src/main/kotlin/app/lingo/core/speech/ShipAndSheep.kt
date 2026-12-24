package app.lingo.core.speech

import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.sqrt

/**
 * Portuguese has one "i" where English has two. One word says little about it: natives too have a "ship" now and then that
 * sounds like "sheep". But whoever keeps the two apart does so over all the words they say, and that can be told: of all pairs
 * made of one word like "sheep" and one like "ship", in how many does the first sound more like "sheep"? 1 is all of them,
 * 0.5 is chance.
 *
 * Only the second ear is asked: the first one knows the words and hears what should have been said. The limit was chosen with
 * natives (LibriSpeech) and then tried on other people with tools/lab/brazilians.py: of 17 Brazilians whom phoneticians had heard
 * mixing the two in a quarter of the words or more, 15 were below it; of 40 natives, one. "Bad" and "bed" were tried in the same
 * way, and there the number did not agree with the phoneticians, so the app says nothing about them.
 */
class ShipAndSheep private constructor(val ship: List<Said>, val sheep: List<Said>, isChild: Boolean) {
    /** One word with one of the two vowels. @param lean above 0 it sounded more like the one of "sheep" */
    class Said(val word: String, val lean: Double)

    enum class Verdict { ALIKE, APART, UNKNOWN }

    val words: Int get() = ship.size + sheep.size

    /** 0.5 (the same sound) to 1 (never mixed up). */
    val apart: Double = if (ship.isEmpty() || sheep.isEmpty()) 0.5 else sheep.sumOf { a -> ship.sumOf { b -> if (a.lean > b.lean) 1.0 else if (a.lean == b.lean) 0.5 else 0.0 } } / (sheep.size * ship.size)

    /** Something is only said when chance does not explain it: nine times in ten the truth lies on the same side of the limit. */
    val verdict: Verdict

    init {
        val limit = if (isChild) CHILD_LIMIT else LIMIT
        val least = if (isChild) CHILD_LEAST else LEAST
        val doubt = 1.28 * spread(apart, sheep.size, ship.size)
        verdict = when {
            minOf(ship.size, sheep.size) < least -> Verdict.UNKNOWN
            apart + doubt < limit -> Verdict.ALIKE
            apart - doubt > limit -> Verdict.APART
            else -> Verdict.UNKNOWN
        }
    }

    companion object {
        internal const val LIMIT = 0.88
        internal const val LEAST = 8

        /** No children who grew up with English could be asked, so with a child the app waits for more and says less. */
        internal const val CHILD_LIMIT = 0.8
        internal const val CHILD_LEAST = 12

        /** What somebody does today counts, not what they did a hundred words ago. */
        private const val LAST = 40
        private const val FLOOR = 0.005

        /** "Here" and "thing": before these two, natives let the vowels meet as well. */
        private val meeting = setOf(Phone.R, Phone.NG)

        /** @param newest the sentences of the last calls, the newest first */
        fun of(newest: List<SpeechAssessment.Assessed>, isChild: Boolean = false): ShipAndSheep {
            fun said(p: Phone) = newest.asSequence().flatMap { it.words }.flatMap { w -> w.sounds.asSequence().filter { it.phone == p }.mapNotNull { s -> s.lean?.let { Said(w.word, it.toDouble()) } } }.take(LAST).toList()
            return ShipAndSheep(said(Phone.IH), said(Phone.IY), isChild)
        }

        /**
         * What the second ear heard at sound [k] of a word, above 0 when it was more like "sheep", or null where the sound says
         * nothing about the two: other sounds, little words and weak syllables, which everybody blurs.
         */
        internal fun lean(word: String, sounds: List<Sound>, k: Int, opinion: FloatArray): Double? {
            val s = sounds[k]
            if (s.phone != Phone.IY && s.phone != Phone.IH) return null
            if (s.stress <= 0 || Habits.isLittle(word) || sounds.getOrNull(k + 1)?.phone in meeting) return null
            fun sure(p: Phone) = ln(exp(opinion[p.ordinal].toDouble()) + FLOOR)
            return sure(Phone.IY) - sure(Phone.IH)
        }

        /** Standard error of the share of pairs (Hanley and McNeil, 1982). */
        private fun spread(a: Double, n: Int, m: Int): Double {
            if (n == 0 || m == 0) return 1.0
            val one = a / (2 - a)
            val two = 2 * a * a / (1 + a)
            return sqrt(maxOf(1e-6, (a * (1 - a) + (n - 1) * (one - a * a) + (m - 1) * (two - a * a)) / (n * m)))
        }
    }
}
