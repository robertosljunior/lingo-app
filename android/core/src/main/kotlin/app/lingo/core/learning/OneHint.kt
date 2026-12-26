package app.lingo.core.learning

import app.lingo.core.grammar.SpokenGrammar
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpellingTraps
import app.lingo.core.speech.WordResult

/**
 * What would help most with a sentence that was just said: one thing, and the few words it is about. What the app only suspects is not
 * told as a mistake, and about a sentence that came out well there is nothing to say.
 *
 * Of several sounds that went wrong, the one that is told is the one the lesson is about; then the one that made another word of it ("three" that sounds like
 * "tree"); then a word that was read letter by letter, "walk" with its L; then the one that hurts understanding most, see [Skill.impact]; and only then the
 * one with the worst mark.
 *
 * @param say what happened, and [todo] what to do about it; both in Portuguese
 * @param piece the words to listen to by themselves, as they stand in the sentence; null when that would be nearly all of it
 * @param words where [piece] is in the assessment, to hear what the learner said there; null when it cannot be told
 * @param word the one it is about, in the assessment
 * @param sound what went wrong in it, when it is a sound: the same is asked for elsewhere once it came out, see [Elsewhere]
 */
class OneHint(val say: String, val todo: String?, val piece: String?, val words: IntRange?, val word: Int?, val sound: SoundIssue? = null) {
    companion object {
        /** Below this a word did not come out well, even when nobody can say why; the same limit as for the words that a lesson isolates. */
        private const val UNCLEAR = 66
        private const val NOT_LAST = 0.8
        private const val AGAIN = "Ouça este pedaço e diga de novo, com calma."

        /** "100" is written without the letters that mislead. */
        private fun letters(w: WordResult): String = if (w.written.any(Char::isDigit)) w.word else w.written

        /** "Work" for "worked" and "cat" for "cats": the same word, and what it lacks says when, or how many. */
        private fun ending(word: String, other: String): Boolean = word.lowercase().let { w -> w.startsWith(other.lowercase()) && w.removePrefix(other.lowercase()) in setOf("s", "es", "ed", "d", "'s") }

        /**
         * @param text the sentence as it is written; @param missing words of it that were not heard at all
         * @param linking the exercise is about joining words, so that comes before single sounds; @param about the skill the lesson is about
         * @param another the word that whoever listens hears instead, for a sound of a word that went wrong, see [app.lingo.core.speech.AnotherWord]
         */
        fun of(text: String, a: SpeechAssessment.Assessed, missing: List<String>, links: LinksHeard?, linking: Boolean = false, about: String? = null, another: (WordResult, Int) -> String? = { _, _ -> null }): OneHint? {
            val gone = missing.toSet()
            val lost = ConnectedSpeech.word.findAll(text).map { it.value }.filter { w -> SpokenGrammar.canonical(w).any { it in gone } }.distinct().toList()
            if (lost.isNotEmpty()) return about(text, a, lost.first(), "Não ouvi ${quoted(lost.take(3))}.", "Diga a frase inteira, sem pular nada.")
            val apart = links?.apart?.firstOrNull()?.let { l ->
                val piece = Chunks.pair(text, l.first, l.second)
                OneHint("“${l.first}” e “${l.second}” saíram separadas.", l.link.hint, piece, piece?.let { place(it, a, l.word) }, l.word)
            }
            if (linking && apart != null) return apart
            val worst = a.words.withIndex().filter { it.value.score != null }.sortedBy { it.value.score }
            val sound = worst.flatMap { (i, w) -> w.sounds.indices.mapNotNull { k -> told(w, i, k, another) } }
                .sortedWith(compareByDescending<Told> { it.issue.skill.id == about }.thenByDescending { it.other != null }.thenByDescending { it.hurts }).firstOrNull()
            a.words.withIndex().firstOrNull { it.value.score != null && it.value.readAs?.certain == true }
                ?.takeIf { about == Skills.letters.id || sound == null || sound.issue.skill.id != about && sound.other == null }
                ?.let { (i, w) -> return about(text, a, w.written, w.readAs!!.message(w.written), w.readAs.tip(letters(w)) ?: AGAIN, i) }
            sound?.let { t ->
                val (skill, written) = t.issue.skill to a.words[t.word].written
                // Nobody has to lose an accent. Whoever came to this lesson for that very sound knows already.
                val todo = if (t.other == null && skill.isAccent && skill.id != about) "É sotaque, e quem ouve entende. Se quiser mudar: ${skill.howTo.replaceFirstChar(Char::lowercase)}" else skill.howTo
                return about(text, a, written, t.other?.let { "“$written” soou como “$it”" + if (ending(a.words[t.word].word, it)) ": faltou o final." else ", que é outra palavra." } ?: t.issue.message, todo, t.word, t.issue)
            }
            if (apart != null) return apart
            // Something is not right, and nobody can say what: that is no reason to blame a sound.
            return worst.firstOrNull()?.takeIf { it.value.score!! < UNCLEAR }?.let { (i, w) -> about(text, a, w.written, "“${w.written}” ainda não ficou claro para mim.", SpellingTraps.of(w.word)?.takeIf { !w.readWell }?.let { "Pode ser a escrita. ${it.tip(letters(w))}" } ?: AGAIN, i) }
        }

        /** A sound that certainly went wrong. @param word which word of the sentence, @param other the one that was heard instead, @param hurts see [Skill.impact] */
        private class Told(val issue: SoundIssue, val word: Int, val other: String?, val hurts: Double)

        // Of "eschool" the S is good, and nobody has to be sure of it: the vowel before it is what was heard.
        private fun told(w: WordResult, word: Int, sound: Int, another: (WordResult, Int) -> String?): Told? = SoundDiagnosis.issue(w, sound)?.takeIf { it.sound.certain || it.sound.extraVowel != null }?.let {
            // The T of "today" is trained with the last consonants, and its loss is not one of theirs: at the end of a word nothing else tells "want" from "won".
            Told(it, word, another(w, sound), if (it.skill.id == "snd.final_cons" && sound != w.sounds.lastIndex) NOT_LAST else it.skill.impact)
        }

        /** “at”, “eight” e “please” */
        private fun quoted(words: List<String>): String = words.map { "“$it”" }.let { q -> if (q.size < 2) q.joinToString() else q.dropLast(1).joinToString(", ") + " e " + q.last() }

        private fun about(text: String, a: SpeechAssessment.Assessed, target: String, say: String, todo: String, word: Int? = null, sound: SoundIssue? = null): OneHint {
            val i = word ?: a.words.indexOfFirst { it.written.equals(target, true) }.takeIf { it >= 0 }
            val piece = Chunks.around(text, target).takeIf { it.contains(' ') && it.length < text.length - 4 }
            return OneHint(say, todo, piece, piece?.let { place(it, a, i) }, i, sound)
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
