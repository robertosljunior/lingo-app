package app.lingo.core.learning

import app.lingo.core.speech.Habits
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.WordResult

/**
 * What is said in passing when people talk (P1-05). "We" loses its W, "have" its V and "I'll" its L as soon as nobody reads them from a page: natives who
 * talked in the AMI meetings would have been told of one word in fifteen, natives who read of one in 140 (tools/lab/thinking.py). So in free talk a little
 * word is held against somebody only where the judge is sure. About the rest of it nobody was asked, and it is no difficulty, nothing to review and no low
 * mark. Where a sentence is read aloud every word counts as before.
 */
object InPassing {
    /** The judgement of free talk without what everybody blurs. The very same one when there was nothing of the kind. */
    fun eased(a: SpeechAssessment): SpeechAssessment {
        if (a !is SpeechAssessment.Assessed) return a
        val words = a.words.map { w -> if (Habits.isLittle(w.word)) SoundDiagnosis.quiet(w, w.sounds.indices.filter { unsure(w, it) }) else w }
            .map { w -> if (w.readAs?.certain == false) w.copy(readAs = null) else w }
        return if (words.indices.all { words[it] === a.words[it] }) a else a.copy(words = words)
    }

    /** Something would be said about this sound, by the ruler of the screen or by the normal one, and the judge is not sure of it. An "and-uh" counts among it: nobody can tell a vowel from a thought there. */
    private fun unsure(w: WordResult, i: Int): Boolean = listOf(w, w.onNormalRuler()).any { r -> SoundDiagnosis.skillFor(r, i) != null && !r.sounds[i].certain }
}
