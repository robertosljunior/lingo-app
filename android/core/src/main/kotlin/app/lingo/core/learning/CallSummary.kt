package app.lingo.core.learning

import app.lingo.core.grammar.GrammarResult
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import kotlin.math.exp
import kotlin.math.roundToInt

/** One thing the learner said, with whatever could be measured about it. */
class SpokenTurn(val text: String, val speech: SpeechAssessment?, val grammar: GrammarResult?)

/**
 * The numbers of a whole call. Each one is null when there was too little to measure: an empty
 * space is honest, a made-up 70 is not.
 */
data class CallSummary(
    val overall: Int?, val pronunciation: Int?, val fluency: Int?, val melody: Int?, val grammar: Int?, val wordsPerMinute: Int?, val words: Int,
    /** Level suggested by this call alone, 1.0..5.9. */
    val level: Double?,
) {
    companion object {
        fun of(turns: List<SpokenTurn>, lexicon: Lexicon): CallSummary {
            val judged = turns.mapNotNull { t -> (t.speech as? SpeechAssessment.Assessed)?.let { it to it.words.size.toDouble() } }
            val weight = judged.sumOf { it.second }
            fun mean(of: (SpeechAssessment.Assessed) -> Int): Int? = if (weight < 4) null else (judged.sumOf { (a, w) -> of(a) * w } / weight).roundToInt()
            val pronunciation = mean { it.scores.pronunciation }
            val fluency = mean { it.scores.fluency }
            val melody = mean { it.scores.rhythmAndMelody }
            val wpm = mean { it.fluency.wordsPerMinute }

            val checked = turns.filter { it.grammar != null }
            val checkedWords = checked.sumOf { SpokenText.words(it.text).size }
            val slips = checked.sumOf { it.grammar!!.issues.size }
            val grammar = if (checkedWords < 8) null else (100 * exp(-6.0 * slips / checkedWords)).roundToInt()

            val parts = listOf(pronunciation to 0.45, grammar to 0.2, fluency to 0.2, melody to 0.15).filter { it.first != null }
            val overall = if (pronunciation == null) null else (parts.sumOf { it.first!! * it.second } / parts.sumOf { it.second }).roundToInt()

            val all = turns.flatMap { SpokenText.words(it.text) }.map { it.lowercase() }
            val known = all.mapNotNull { lexicon.find(it) }
            val richness = if (known.isEmpty()) 0.0 else known.map { it.word }.distinct().count { w -> known.first { it.word == w }.zipf in 0.5..4.99 } / known.size.toDouble()
            val level = if (pronunciation == null || fluency == null || wpm == null) null else LevelEstimator.fromConversation(
                LevelEstimator.Sample(all.size, wpm, slips, pronunciation, fluency, richness, all.size / turns.size.coerceAtLeast(1).toDouble()),
            )
            return CallSummary(overall, pronunciation, fluency, melody, grammar, wpm, all.size, level)
        }
    }
}
