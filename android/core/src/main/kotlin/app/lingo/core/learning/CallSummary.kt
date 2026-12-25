package app.lingo.core.learning

import app.lingo.core.grammar.GrammarResult
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.SentenceScores
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import kotlin.math.exp
import kotlin.math.roundToInt

/**
 * One thing the learner said or typed, with whatever could be measured about it.
 *
 * @param clear the ears were sure of the words. When they were not, two sounds in three that seem wrong belong to words nobody said (tools/lab/judge.py)
 */
class SpokenTurn(val text: String, val speech: SpeechAssessment?, val grammar: GrammarResult?, /** Said, not typed. */ val aloud: Boolean = speech != null, val clear: Boolean = true) {
    val words: Int get() = SpokenText.words(text).size
}

/**
 * The numbers of a whole call. Each one is null when there was too little to measure: an empty
 * space is honest, a made-up 70 is not.
 */
data class CallSummary(
    val overall: Int?, val pronunciation: Int?, val fluency: Int?, val melody: Int?, val grammar: Int?, val wordsPerMinute: Int?,
    /** Said aloud, and how many of those could be judged. */
    val spokenWords: Int, val judgedWords: Int,
    val typedWords: Int,
    /** Level suggested by this call alone, 1.0..5.9. It comes from what was said aloud, never from what was typed. */
    val level: Double?,
) {
    /** How many points a mark of this call may be off, see [Fairness]. */
    fun margin(child: Boolean): Int = Fairness.margin(judgedWords, child)

    companion object {
        fun of(turns: List<SpokenTurn>, lexicon: Lexicon): CallSummary {
            val aloud = turns.filter { it.aloud }
            // Marks for words that nobody said are marks for the ears of the app, and not for the learner.
            val judged = aloud.filter { it.clear }.mapNotNull { t -> (t.speech as? SpeechAssessment.Assessed)?.let { a -> a to a.words.count { it.score != null } } }
            val weight = judged.sumOf { it.second }
            fun mean(least: Int, of: (SpeechAssessment.Assessed) -> Int): Int? = if (weight < least) null else (judged.sumOf { (a, w) -> of(a) * w } / weight.toDouble()).roundToInt()
            val pronunciation = mean(Fairness.WORDS) { it.scores.pronunciation }
            val fluency = mean(Fairness.WORDS) { it.scores.fluency }
            val melody = mean(Fairness.WORDS) { it.scores.rhythmAndMelody }
            val wpm = mean(Fairness.PACE) { it.fluency.wordsPerMinute }

            // Written answers have grammar too. A sentence that was only partly read is neither right nor wrong.
            fun grammar(of: List<SpokenTurn>): Pair<Int, Int> = of.filter { it.grammar?.complete == true }.let { c -> c.sumOf { it.words } to c.sumOf { it.grammar!!.issues.size } }
            val (checked, slips) = grammar(turns)
            val grammar = if (checked < Fairness.WORDS) null else (100 * exp(-6.0 * slips / checked)).roundToInt()

            val parts = listOf(pronunciation to 0.45, grammar to 0.2, fluency to 0.2, melody to 0.15).filter { it.first != null }
            val overall = if (pronunciation == null) null else (parts.sumOf { it.first!! * it.second } / parts.sumOf { it.second }).roundToInt()

            val all = aloud.flatMap { SpokenText.words(it.text) }.map { it.lowercase() }
            val known = all.mapNotNull { lexicon.find(it) }
            val richness = if (known.isEmpty()) 0.0 else known.map { it.word }.distinct().count { w -> known.first { it.word == w }.zipf in 0.5..4.99 } / known.size.toDouble()
            val level = if (wpm == null || weight < Fairness.WORDS) null else {
                fun same(of: (SentenceScores) -> Int) = (judged.sumOf { (a, w) -> of(a.onNormalRuler()) * w } / weight.toDouble()).roundToInt()
                val (seen, wrong) = grammar(aloud)
                LevelEstimator.fromConversation(LevelEstimator.Sample(all.size, wpm, wrong, same { it.pronunciation }, same { it.fluency }, richness, all.size / aloud.size.toDouble(), seen))
            }
            return CallSummary(overall, pronunciation, fluency, melody, grammar, wpm, all.size, weight, turns.filter { !it.aloud }.sumOf { it.words }, level)
        }
    }
}

/**
 * How much speech a mark needs before it says something about the person and not about luck.
 *
 * Measured by tools/lab/margin.py on 125 learners the scorer had never met: the mark of a few
 * sentences against what five teachers gave the other sentences of the same person. Nine times in ten
 * the difference stays under [margin]. It was read speech; free talk may well be harder.
 */
object Fairness {
    /** Fewer judged words than this and there is no mark. Below it the margin grows fast; above it, hardly shrinks. */
    const val WORDS = 30

    /** The pace of a voice shows earlier than its quality. */
    const val PACE = 15

    private val adult = listOf(4 to 17, 8 to 15, 12 to 13, 20 to 12, 30 to 11, 50 to 10)
    private val child = listOf(4 to 16, 8 to 14, 12 to 12, 20 to 11, 30 to 10, 40 to 9)

    fun margin(words: Int, isChild: Boolean): Int = (if (isChild) child else adult).let { t -> t.lastOrNull { words >= it.first } ?: t.first() }.second
}
