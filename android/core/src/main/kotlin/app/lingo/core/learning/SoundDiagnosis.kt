package app.lingo.core.learning

import app.lingo.core.speech.Breaths
import app.lingo.core.speech.IntonationResult.Ending
import app.lingo.core.speech.FluencyResult.Pace
import app.lingo.core.speech.Phone
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.WordResult

/** One thing that went wrong in a word, tied to the habit behind it. */
data class SoundIssue(val skill: Skill, val word: String, val sound: SoundResult, /** Portuguese, ready to show. */ val message: String)

/** Turns raw sound verdicts into causes a Brazilian learner recognises. */
object SoundDiagnosis {

    /** What to tell about a word, by the ruler the learner chose. What is remembered uses [WordResult.onNormalRuler]. */
    fun issues(word: WordResult): List<SoundIssue> = word.sounds.indices.mapNotNull { issue(word, it) }

    /** What to tell about sound [i] of a word, null when it was fine. */
    fun issue(word: WordResult, i: Int): SoundIssue? = skillFor(word, i)?.let { SoundIssue(it, word.word, word.sounds[i], message(word, i, it)) }

    /** The word as if nobody had listened to these of its sounds. A low mark with nothing to say about it would be a riddle: then the word is shown, and was not judged. */
    internal fun quiet(word: WordResult, about: Collection<Int>): WordResult {
        if (about.isEmpty()) return word
        val left = word.copy(sounds = word.sounds.mapIndexed { i, s -> if (i in about) s.copy(verdict = SoundVerdict.GOOD, certain = false, heardAs = null, extraVowel = null, normal = null) else s })
        return if (issues(left).isEmpty()) left.copy(score = null) else left
    }

    /** Null when this sound was fine. */
    fun skillFor(word: WordResult, i: Int): Skill? {
        val s = word.sounds[i]
        if (s.extraVowel != null) return Skills["snd.extra_vowel"]
        if (s.verdict == SoundVerdict.GOOD) return null
        val last = i == word.sounds.lastIndex
        val next = word.sounds.getOrNull(i + 1)?.phone
        val id = when {
            isEdEnding(word, i) -> "ed"
            // An M, an N, an NG or an L that is gone from the end has its own advice, see [Skills.forPhone].
            s.verdict == SoundVerdict.MISSING && last && !s.phone.isVowel && s.phone !in ownEnding -> "final_cons"
            i == 0 && s.phone == Phone.S && s.heardAs == Phone.Z && (next == Phone.M || next == Phone.N || next == Phone.L) -> "snow"
            s.phone == Phone.T && s.heardAs == Phone.CH -> "ti"
            s.phone == Phone.D && s.heardAs == Phone.JH -> "di"
            (s.phone == Phone.T || s.phone == Phone.D) && last -> "final_cons"
            (s.phone == Phone.T) && next != Phone.IY && next != Phone.IH && s.heardAs != Phone.CH -> "final_cons"
            (s.phone == Phone.D) && next != Phone.IY && next != Phone.IH && s.heardAs != Phone.JH -> "final_cons"
            else -> null
        }
        return id?.let { Skills["snd.$it"] } ?: Skills.forPhone.getValue(s.phone)
    }

    /**
     * The difficulty that sound [i] belongs to by what it is and where it stands, whatever became of it. What only shows once it went wrong, such as
     * the vowel of "eschool" or the Z of "znow", has a name of its own then, see [skillFor].
     */
    fun difficulty(word: WordResult, i: Int): Skill =
        skillFor(word.copy(sounds = word.sounds.mapIndexed { k, s -> if (k == i) s.copy(verdict = SoundVerdict.WRONG, heardAs = null, extraVowel = null) else s }), i)!!

    private val ownEnding = setOf(Phone.M, Phone.N, Phone.NG, Phone.L)

    private fun isEdEnding(word: WordResult, i: Int): Boolean {
        val s = word.sounds[i].phone
        return Skill.isPast(word.word) && i >= word.sounds.size - 2 && (s == Phone.T || s == Phone.D)
    }

    fun message(word: WordResult, i: Int, skill: Skill): String {
        val s = word.sounds[i]
        val sound = "/${s.symbol}/"
        return when {
            s.extraVowel == SoundResult.ExtraVowel.BEFORE -> "Entrou um “i” antes de “${word.word}”. Comece direto no $sound."
            s.extraVowel == SoundResult.ExtraVowel.AFTER -> "Entrou uma vogal depois de “${word.word}”. Pare no $sound."
            s.verdict == SoundVerdict.MISSING -> "O $sound de “${word.word}” sumiu."
            s.heardAs != null -> "O $sound de “${word.word}” soou como /${s.heardAs.ipa}/, de “${s.heardAs.example}”."
            s.verdict == SoundVerdict.ACCENTED -> "O $sound de “${word.word}” pode ficar mais claro."
            else -> "O $sound de “${word.word}” não ficou claro."
        }
    }

    /** What one sentence tells about a habit of rhythm or melody. Hearing nothing wrong is not the same as hearing it right. */
    enum class Reading { RIGHT, OFF, UNKNOWN }

    /**
     * Reads rhythm and melody in a sentence. Each habit has its own condition to be read at all: a curve of
     * the voice for the melody, enough words for the pauses. A habit that is not in the answer could not be read.
     *
     * @param written the learner was reading a sentence of ours. In free talk the question mark comes from the
     *   recogniser, and only the words can tell a question; how a real talk ends is up to who is talking.
     */
    fun melody(a: SpeechAssessment.Assessed, written: Boolean = true): Map<String, Reading> {
        val n = a.words.size
        val out = LinkedHashMap<String, Reading>()
        fun read(id: String, off: Boolean, right: Boolean) {
            out["mel.$id"] = if (off) Reading.OFF else if (right) Reading.RIGHT else Reading.UNKNOWN
        }
        if (n >= 4) {
            read("slow", off = a.fluency.pace == Pace.VERY_SLOW, right = a.fluency.pace >= Pace.NATURAL)
            read("fast", off = a.fluency.pace == Pace.VERY_FAST, right = a.fluency.pace <= Pace.NATURAL)
        }
        // Between two ideas anybody may stop; what counts are the pauses that break one.
        if (n >= 6) Breaths.pauses(a).let { p -> read("pauses", off = p.broken.size >= 2 || p.broken.any { it.ms >= 900 }, right = p.broken.isEmpty() && p.doubtful == 0) }
        if (a.words.any { it.stressCorrect != null }) read("stress", off = a.words.any { it.stressCorrect == false }, right = true)
        val i = a.intonation ?: return out
        if (n >= 6) read("expressive", off = i.rangeSemitones < LIVELY, right = i.rangeSemitones >= LIVELY)
        val t = a.text.trim()
        if (n >= 4 && yesNo.containsMatchIn(t) && (t.endsWith("?") || !written)) read("question", off = written && i.ending == Ending.FALLING, right = i.ending == Ending.RISING)
        if (n >= 5 && written && t.endsWith(".")) read("statement", off = i.ending == Ending.RISING, right = i.ending == Ending.FALLING)
        return out
    }

    /** Below this span, in semitones, a voice sounds flat. The advanced ruler asks for more on the screen, never here. */
    private const val LIVELY = 4.5

    private val yesNo = Regex("^(do|does|did|is|are|was|were|am|can|could|will|would|should|have|has|had|may|might|shall)\\b", RegexOption.IGNORE_CASE)
}
