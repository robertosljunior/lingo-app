package app.lingo.core.learning

import app.lingo.core.grammar.SpokenGrammar
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.SpeechAssessment

/**
 * What would help most with a sentence that was just said: one thing, and the few words it is about. What the app only suspects is not
 * told as a mistake, and about a sentence that came out well there is nothing to say.
 *
 * @param say what happened, and [todo] what to do about it; both in Portuguese
 * @param piece the words to listen to by themselves, as they stand in the sentence; null when that would be nearly all of it
 * @param words where [piece] is in the assessment, to hear what the learner said there; null when it cannot be told
 * @param word the one it is about, in the assessment
 */
class OneHint(val say: String, val todo: String?, val piece: String?, val words: IntRange?, val word: Int?) {
    companion object {
        /** Below this a word did not come out well, even when nobody can say why; the same limit as for the words that a lesson isolates. */
        private const val UNCLEAR = 66

        /**
         * @param text the sentence as it is written; @param missing words of it that were not heard at all
         * @param linking the exercise is about joining words, so that comes before single sounds
         */
        fun of(text: String, a: SpeechAssessment.Assessed, missing: List<String>, links: LinksHeard?, linking: Boolean = false): OneHint? {
            val gone = missing.toSet()
            val lost = ConnectedSpeech.word.findAll(text).map { it.value }.filter { w -> SpokenGrammar.canonical(w).any { it in gone } }.distinct().toList()
            if (lost.isNotEmpty()) return about(text, a, lost.first(), "Não ouvi ${quoted(lost.take(3))}.", "Diga a frase inteira, sem pular nada.")
            val apart = links?.apart?.firstOrNull()?.let { l ->
                val piece = Chunks.pair(text, l.first, l.second)
                OneHint("“${l.first}” e “${l.second}” saíram separadas.", l.link.hint, piece, piece?.let { place(it, a, l.word) }, l.word)
            }
            if (linking && apart != null) return apart
            val worst = a.words.withIndex().filter { it.value.score != null }.sortedBy { it.value.score }
            for ((i, w) in worst) SoundDiagnosis.issues(w).firstOrNull { it.sound.certain }?.let { return about(text, a, w.written, it.message, it.skill.howTo, i) }
            if (apart != null) return apart
            // Something is not right, and nobody can say what: that is no reason to blame a sound.
            return worst.firstOrNull()?.takeIf { it.value.score!! < UNCLEAR }?.let { (i, w) -> about(text, a, w.written, "“${w.written}” ainda não ficou claro para mim.", "Ouça este pedaço e diga de novo, com calma.", i) }
        }

        /** “at”, “eight” e “please” */
        private fun quoted(words: List<String>): String = words.map { "“$it”" }.let { q -> if (q.size < 2) q.joinToString() else q.dropLast(1).joinToString(", ") + " e " + q.last() }

        private fun about(text: String, a: SpeechAssessment.Assessed, target: String, say: String, todo: String, word: Int? = null): OneHint {
            val i = word ?: a.words.indexOfFirst { it.written.equals(target, true) }.takeIf { it >= 0 }
            val piece = Chunks.around(text, target).takeIf { it.contains(' ') && it.length < text.length - 4 }
            return OneHint(say, todo, piece, piece?.let { place(it, a, i) }, i)
        }

        /** The words of [piece] among those that were judged, around number [near]. */
        private fun place(piece: String, a: SpeechAssessment.Assessed, near: Int?): IntRange? {
            val p = ConnectedSpeech.word.findAll(piece).map { it.value.lowercase() }.toList()
            val all = a.words.map { it.written.lowercase() }
            val found = (0..all.size - p.size).filter { all.subList(it, it + p.size) == p }
            return (found.firstOrNull { near == null || near in it until it + p.size } ?: return null).let { it until it + p.size }
        }
    }
}
