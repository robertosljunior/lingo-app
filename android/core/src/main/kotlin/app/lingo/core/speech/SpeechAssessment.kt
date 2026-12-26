package app.lingo.core.speech

import kotlinx.serialization.Serializable
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * NORMAL marks what an expert would call wrong. ADVANCED also marks what an expert would call a
 * heavy accent, and expects the words, rhythm and melody of a fluent speaker.
 */
enum class Strictness { NORMAL, ADVANCED }

/** Why an utterance has no score. The app must say so instead of inventing one. */
enum class NotAssessedReason { TOO_SHORT, SILENT, TOO_QUIET, CLIPPED, NOISY, DIFFERENT_TEXT, NO_KNOWN_WORDS, MODEL_MISSING }

enum class SoundVerdict { GOOD, ACCENTED, WRONG, MISSING }

/** Judgement of one expected sound. */
@Serializable
data class SoundResult(
    val phone: Phone,
    val symbol: String,
    val stress: Int,
    /** 0..100, how close to what experts call correct. */
    val score: Int,
    val verdict: SoundVerdict,
    /** True when the evidence is strong enough to state what went wrong, not just to suggest another try. */
    val certain: Boolean = false,
    /** The sound that explains the audio better than the expected one, when that is clear. */
    val heardAs: Phone? = null,
    /** A vowel was added before or after this sound ("eschool", "bigui"). */
    val extraVowel: ExtraVowel? = null,
    val startMs: Int,
    val endMs: Int,
    /** What the normal ruler says, when the advanced one says something harder. */
    val normal: SoundVerdict? = null,
    /** For the vowels of "ship" and "sheep": above 0 it sounded more like the second. It says something only together with others, see [ShipAndSheep]. */
    val lean: Float? = null,
    /** Which vowel [extraVowel] was: "part-ee" is "party", and "part-uh" is nothing. */
    val vowel: Phone? = null,
) {
    @Serializable
    enum class ExtraVowel { BEFORE, AFTER }
}

@Serializable
data class WordResult(
    val written: String,
    val word: String,
    /** Null when the dictionary does not know the word: it is shown but never judged. */
    val score: Int?,
    val sounds: List<SoundResult>,
    val ipa: String,
    val startMs: Int,
    val endMs: Int,
    /** For words of two or more syllables: did the right one stand out? Null when unclear. */
    val stressCorrect: Boolean? = null,
    /** Syllable that sounded strongest, 0-based, when it was not the expected one. */
    val stressedSyllable: Int? = null,
    val pauseBeforeMs: Int = 0,
    /** Where [written] starts in the sentence; "7:30" gives two words with the same place. */
    val at: Int = 0,
    /** How it met the word before it, by the sound; null for the first word and in results of older versions. */
    val touch: Touch? = null,
    /** Which accepted way of saying it was heard, when it was not the one of the dictionary: linked, reduced, weak... */
    val form: Variant.Origin? = null,
    /** It was read letter by letter, "walk" with its L, see [Misreadings]. */
    val readAs: ReadAsWritten? = null,
    /** Its letters mislead, the app would have heard that, and whoever said it was not misled. */
    val readWell: Boolean = false,
) {
    /**
     * The same word on the normal ruler. What the app remembers about a learner always comes from it:
     * choosing the harder one changes what is shown, not what was learned.
     */
    fun onNormalRuler(): WordResult = if (sounds.none { it.normal != null }) this else copy(sounds = sounds.map { s -> s.normal?.let { s.copy(verdict = it, normal = null) } ?: s })
}

/** Timing of speech, measured rather than guessed. */
@Serializable
data class FluencyResult(
    val syllablesPerSecond: Double,
    val wordsPerMinute: Int,
    val pauses: Int,
    val longestPauseMs: Int,
    val pauseShare: Double,
    val pace: Pace,
) {
    @Serializable
    enum class Pace { VERY_SLOW, SLOW, NATURAL, FAST, VERY_FAST }
}

@Serializable
data class IntonationResult(
    /** 10th to 90th percentile span of the voice, in semitones: monotone voices stay under ~4. */
    val rangeSemitones: Double,
    /** Movement at the very end: positive rises (like a yes/no question), negative falls. */
    val finalSemitones: Double,
    val ending: Ending,
    val expressive: Boolean,
    /** Agreement with a reference voice saying the same sentence, 0..100; null without a reference. */
    val matchesReference: Int? = null,
) {
    @Serializable
    enum class Ending { RISING, FALLING, LEVEL }
}

@Serializable
data class SentenceScores(val overall: Int, val pronunciation: Int, val fluency: Int, val rhythmAndMelody: Int) {
    /** Undoes the advanced ruler, for results saved before both numbers were kept. */
    internal fun undone(): SentenceScores {
        fun f(v: Int) = ((v / 100.0).pow(1 / PronunciationAssessor.HARDER) * 100).roundToInt()
        return SentenceScores(f(overall), f(pronunciation), f(fluency), f(rhythmAndMelody))
    }
}

/** Everything measured in one utterance. Dimensions stay separate: a good transcript never implies good sounds. */
@Serializable
sealed interface SpeechAssessment {
    @Serializable
    data class NotAssessed(val reason: NotAssessedReason) : SpeechAssessment

    @Serializable
    data class Assessed(
        val text: String,
        val strictness: Strictness,
        val words: List<WordResult>,
        val scores: SentenceScores,
        val fluency: FluencyResult,
        val intonation: IntonationResult?,
        /** Share of the words that could be judged. */
        val coverage: Double,
        val modelVersion: String,
        /** The marks on the normal ruler, when [scores] are on the advanced one. */
        val normal: SentenceScores? = null,
    ) : SpeechAssessment {
        /** Marks that can be compared with any other day, whatever ruler was chosen. */
        fun onNormalRuler(): SentenceScores = normal ?: if (strictness == Strictness.ADVANCED) scores.undone() else scores
    }
}
