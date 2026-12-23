package app.lingo.core.learning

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

    fun issues(word: WordResult): List<SoundIssue> = word.sounds.mapIndexedNotNull { i, s ->
        val skill = skillFor(word, i) ?: return@mapIndexedNotNull null
        SoundIssue(skill, word.word, s, message(word, i, skill))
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
            s.verdict == SoundVerdict.MISSING && last && !s.phone.isVowel -> "final_cons"
            s.phone == Phone.T && s.heardAs == Phone.CH -> "ti"
            s.phone == Phone.D && s.heardAs == Phone.JH -> "di"
            (s.phone == Phone.T || s.phone == Phone.D) && last -> "final_cons"
            (s.phone == Phone.T) && next != Phone.IY && next != Phone.IH && s.heardAs != Phone.CH -> "final_cons"
            (s.phone == Phone.D) && next != Phone.IY && next != Phone.IH && s.heardAs != Phone.JH -> "final_cons"
            else -> null
        }
        return id?.let { Skills["snd.$it"] } ?: Skills.forPhone.getValue(s.phone)
    }

    private fun isEdEnding(word: WordResult, i: Int): Boolean {
        val s = word.sounds[i].phone
        return word.word.endsWith("ed") && word.word.length > 4 && i >= word.sounds.size - 2 && (s == Phone.T || s == Phone.D)
    }

    fun message(word: WordResult, i: Int, skill: Skill): String {
        val s = word.sounds[i]
        val sound = "/${s.symbol}/"
        return when {
            s.extraVowel == SoundResult.ExtraVowel.BEFORE -> "Entrou um “i” antes de “${word.word}”. Comece direto no $sound."
            s.extraVowel == SoundResult.ExtraVowel.AFTER -> "Entrou uma vogal depois de “${word.word}”. Pare no $sound."
            s.verdict == SoundVerdict.MISSING -> "O $sound de “${word.word}” sumiu."
            s.heardAs != null -> "O $sound de “${word.word}” soou como /${s.heardAs.ipa}/, de “${s.heardAs.example}”."
            s.verdict == SoundVerdict.ACCENTED -> "O $sound de “${word.word}” ainda tem sotaque forte."
            else -> "O $sound de “${word.word}” não ficou claro."
        }
    }

    /** Rhythm and melody habits worth working on, judged on the whole sentence. */
    fun melody(a: SpeechAssessment.Assessed): List<Skill> {
        val out = ArrayList<Skill>()
        fun add(id: String) = Skills["mel.$id"]?.let { out += it }
        when (a.fluency.pace) {
            Pace.VERY_SLOW -> add("slow")
            Pace.VERY_FAST -> add("fast")
            else -> Unit
        }
        if (a.fluency.pauses >= 2 || a.fluency.longestPauseMs >= 900) add("pauses")
        if (a.words.any { it.stressCorrect == false }) add("stress")
        val i = a.intonation ?: return out
        val t = a.text.trim()
        if (t.endsWith("?") && yesNo.containsMatchIn(t) && i.ending == Ending.FALLING) add("question")
        if (t.endsWith(".") && i.ending == Ending.RISING && a.words.size >= 5) add("statement")
        if (!i.expressive && a.words.size >= 6) add("expressive")
        return out
    }

    private val yesNo = Regex("^(do|does|did|is|are|was|were|am|can|could|will|would|should|have|has|had|may|might|shall)\\b", RegexOption.IGNORE_CASE)
}
