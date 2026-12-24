package app.lingo.core.learning

import kotlinx.serialization.Serializable
import kotlin.math.exp
import kotlin.math.pow
import kotlin.math.roundToInt

enum class Recall { FORGOT, HARD, GOOD, EASY }

/** What came of trying to say something again. Only a mark says anything about remembering it. */
sealed interface Attempt {
    data object Skipped : Attempt

    /** Silence, noise, or a model that was not there: nobody knows whether it was remembered. */
    data object NotAssessed : Attempt
    data class Scored(val score: Int) : Attempt
}

/**
 * When to bring something back. FSRS-4.5 with its published default weights: every item has a
 * stability (days until the chance of remembering drops to 90%) and a difficulty.
 */
@Serializable
data class Memory(val stability: Double = 0.0, val difficulty: Double = 0.0, val lastMillis: Long = 0, val dueMillis: Long = 0, val reviews: Int = 0, val lapses: Int = 0) {

    /** Without a mark nothing moves: neither the day it comes back, nor how hard it seems, nor how often it was seen. */
    fun after(a: Attempt, now: Long): Memory = if (a is Attempt.Scored) review(recallFrom(a.score), now) else this

    fun recallChance(now: Long): Double = if (reviews == 0) 0.0 else (1 + FACTOR * days(now) / stability).pow(DECAY)

    fun review(r: Recall, now: Long): Memory {
        val g = r.ordinal + 1
        val s: Double
        val d: Double
        if (reviews == 0) {
            s = W[g - 1]
            d = initialDifficulty(g)
        } else {
            val p = recallChance(now)
            d = (W[7] * initialDifficulty(3) + (1 - W[7]) * (difficulty - W[6] * (g - 3))).coerceIn(1.0, 10.0)
            s = if (r == Recall.FORGOT) {
                (W[11] * difficulty.pow(-W[12]) * ((stability + 1).pow(W[13]) - 1) * exp(W[14] * (1 - p))).coerceAtMost(stability)
            } else {
                val bonus = if (r == Recall.HARD) W[15] else if (r == Recall.EASY) W[16] else 1.0
                stability * (1 + exp(W[8]) * (11 - difficulty) * stability.pow(-W[9]) * (exp(W[10] * (1 - p)) - 1) * bonus)
            }
        }
        val interval = s.roundToInt().coerceIn(if (r == Recall.FORGOT) 0 else 1, 365)
        val wait = if (interval == 0) TEN_MINUTES else interval * DAY
        return Memory(s.coerceIn(0.1, 3650.0), d, now, now + wait, reviews + 1, lapses + if (r == Recall.FORGOT) 1 else 0)
    }

    private fun days(now: Long) = ((now - lastMillis).coerceAtLeast(0)) / DAY.toDouble()

    companion object {
        const val DAY = 86_400_000L
        private const val TEN_MINUTES = 600_000L
        private const val DECAY = -0.5
        private const val FACTOR = 19.0 / 81
        private val W = doubleArrayOf(0.4872, 1.4003, 3.7145, 13.8206, 5.1618, 1.2298, 0.8975, 0.031, 1.6474, 0.1367, 1.0461, 2.1072, 0.0793, 0.3246, 1.587, 0.2272, 2.8755)

        private fun initialDifficulty(g: Int) = (W[4] - (g - 3) * W[5]).coerceIn(1.0, 10.0)

        /** From a spoken score: under 55 counts as forgotten. */
        fun recallFrom(score: Int): Recall = when {
            score < 55 -> Recall.FORGOT
            score < 72 -> Recall.HARD
            score < 92 -> Recall.GOOD
            else -> Recall.EASY
        }
    }
}
