package app.lingo.core.learning

import app.lingo.core.content.BankSentence
import app.lingo.core.content.SentenceBank
import app.lingo.core.speech.Habits
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Phone
import app.lingo.core.speech.SpeechAssessment
import kotlin.random.Random

/**
 * The same sound somewhere else (P1-08). What only comes out in the sentence it was trained with was not learned: once a sound that something was told
 * about did come out, it is asked for in another word of another whole sentence, one that this learner has not met.
 */
object Elsewhere {
    /** What there was to tell about [word] of an attempt: the sound the app is sure about, or else the first. Null when there was nothing. */
    fun told(a: SpeechAssessment.Assessed, word: Int): SoundIssue? = a.words[word].takeIf { it.score != null }?.let(SoundDiagnosis::issues).orEmpty().let { some -> some.firstOrNull { it.sound.certain } ?: some.firstOrNull() }

    /** The sound that was [told] about is there now, in that very word: another hint is no proof of that, only the sound itself is. */
    fun cameOut(told: SoundIssue, a: SpeechAssessment.Assessed): Boolean = a.words.filter { it.word.equals(told.word, true) }.let { some -> some.isNotEmpty() && some.none { w -> w.score == null || SoundDiagnosis.issues(w).any { it.skill == told.skill } } }

    /** Null when no new sentence is left: then nothing is offered, and certainly not a word by itself. */
    fun sentence(told: SoundIssue, bank: SentenceBank, lexicon: Lexicon, level: Double, kid: Boolean, seen: Set<Int>, random: Random = Random.Default): BankSentence? {
        // Thousands of sentences are asked, and most of their words are the same ones.
        val which = HashMap<String, List<Phone>>()
        fun places(w: String) = which.getOrPut(w) { lexicon.find(w)?.pronunciations?.first()?.sounds.orEmpty().let { sounds -> told.skill.places(w, sounds).map { sounds[it].phone } } }
        fun trains(s: BankSentence, exact: Boolean): Boolean {
            if (s.words !in 4..9 || s.id in seen || told.skill.phones.none(s::has)) return false
            val words = SentenceBank.WORD.findAll(s.english.lowercase()).map { it.value }.toList()
            return told.word.lowercase() !in words && words.any { w -> w.length >= 3 && !Habits.isLittle(w) && places(w).any { !exact || it == told.sound.phone } }
        }
        // The very sound first: "live" for "ship", and not "leave".
        return listOf(true, false).firstNotNullOfOrNull { exact -> bank.pick(1, level, kid, seen, random) { trains(it, exact) }.firstOrNull() }
    }
}
