package app.lingo.core.learning

import app.lingo.core.grammar.SpokenGrammar
import app.lingo.core.grammar.Verbs
import app.lingo.core.speech.Hesitation
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Phone
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText

/** Did the learner say what the exercise asked for? Judged on the transcript, separately from how it sounded. */
object SpokenAnswer {
    /**
     * @param hasKey the word the exercise asks for was understood, in its own place
     * @param keyAt where that word is among the spoken words of the target; null without a key
     * @param instead what was understood in the place of the key, when it was something else
     */
    data class Check(val matched: Double, val missing: List<String>, val extra: List<String>, val hasKey: Boolean, val keyAt: Int? = null, val instead: String? = null) {
        val ok: Boolean get() = hasKey && matched >= 0.75
    }

    /** One spoken word may be compared as two ("don't" is "do not"), so each piece remembers its word. */
    private class Piece(val text: String, val word: Int)

    private fun pieces(words: List<String>) = words.flatMapIndexed { i, w -> SpokenGrammar.canonical(w).map { Piece(it, i) } }

    /**
     * Whether somebody who reads [target] has come to its end. Null when that cannot be told: the last words may have been
     * misunderstood, or left out.
     */
    fun arrived(target: String, heard: String): Boolean? {
        val t = pieces(SpokenText.words(target)).map { it.text }
        val h = pieces(meant(SpokenText.words(heard), SpokenText.words(target))).map { it.text }
        return when {
            h.isEmpty() || t.isEmpty() -> null
            h.takeLast(2) == t.takeLast(2) && h.size >= t.size * 0.6 -> true
            compare(target, heard).matched < 0.6 && h.last() != t.last() -> false
            else -> null
        }
    }

    /**
     * What was said without the sounds of somebody who looks for a word, and without what was said twice in a row, "I want, I want to go", be it
     * the whole sentence: that makes no other sentence of it. What the sentence itself has twice stays.
     */
    private fun meant(heard: List<String>, said: List<String>): List<String> {
        val low = said.map { it.lowercase() }
        fun twice(w: List<String>) = (0..low.size - 2 * w.size).any { low.subList(it, it + w.size) == w && low.subList(it + w.size, it + 2 * w.size) == w }
        val out = heard.filterTo(ArrayList()) { !Hesitation.isOne(it) || it.lowercase() in low }
        for (n in out.size / 2 downTo 1) {
            var i = 0
            while (i + 2 * n <= out.size) {
                val w = out.subList(i, i + n).map { it.lowercase() }
                if (w == out.subList(i + n, i + 2 * n).map { it.lowercase() } && !twice(w)) repeat(n) { out.removeAt(i) } else i++
            }
        }
        return out
    }

    /** @param place how many spoken words come before the [key], for a sentence that says the same word twice */
    fun compare(target: String, heard: String, key: String? = null, place: Int? = null): Check {
        val said = SpokenText.words(target)
        val understood = meant(SpokenText.words(heard), said)
        val t = pieces(said)
        val h = pieces(understood)
        val n = t.size
        val m = h.size
        val d = Array(n + 1) { IntArray(m + 1) }
        for (i in 1..n) for (j in 1..m) d[i][j] = if (t[i - 1].text == h[j - 1].text) d[i - 1][j - 1] + 1 else maxOf(d[i - 1][j], d[i][j - 1])
        val missing = ArrayList<String>()
        val extra = ArrayList<String>()
        val pair = IntArray(n) { -1 }
        var i = n
        var j = m
        while (i > 0 || j > 0) when {
            i > 0 && j > 0 && t[i - 1].text == h[j - 1].text -> pair[--i] = --j
            j == 0 || i > 0 && d[i - 1][j] >= d[i][j - 1] -> missing += t[--i].text
            else -> extra += h[--j].text
        }
        val matched = if (n == 0) 0.0 else d[n][m] / maxOf(n, m).toDouble()
        val k = key?.let(SpokenText::words)?.map { it.lowercase() }.orEmpty()
        if (k.isEmpty()) return Check(matched, missing.reversed(), extra.reversed(), true)
        val low = said.map { it.lowercase() }
        val at = place?.takeIf { low.drop(it).take(k.size) == k } ?: (0..low.size - k.size).firstOrNull { low.subList(it, it + k.size) == k }
            // The key may be inside a contraction: there the whole word is asked for, or "I can swim" would pass for "I can't".
            ?: low.indices.firstOrNull { SpokenGrammar.canonical(low[it]).let { p -> p.size > 1 && p.containsAll(k) } }
            ?: return Check(matched, missing.reversed(), extra.reversed(), k.all { it in understood.map(String::lowercase) })
        val mine = t.indices.filter { t[it].word in at until at + k.size }
        val has = mine.all { pair[it] >= 0 }
        // What stands between the neighbours of the key is what was said in its place.
        val from = (mine.first() - 1 downTo 0).firstOrNull { pair[it] >= 0 }?.let { pair[it] + 1 } ?: 0
        val to = (mine.last() + 1 until n).firstOrNull { pair[it] >= 0 }?.let { pair[it] } ?: m
        val instead = if (has || from >= to) null else h.subList(from, to).map { it.word }.distinct().joinToString(" ") { understood[it] }
        return Check(matched, missing.reversed(), extra.reversed(), has, at, instead)
    }
}

/**
 * Whether the word that solves an exercise was really said. Recognisers like right sentences: they
 * write "works" for "work" now and then, and the other way round. So a small ending is only believed when
 * the words and the sounds agree; when they do not, the learner is asked.
 */
class KeyWord(private val lexicon: Lexicon) {
    enum class Verdict { SAID, MISSED, UNSURE }

    fun judge(key: String, c: SpokenAnswer.Check, speech: SpeechAssessment?): Verdict {
        // "It might rain" is as good as "it may rain".
        val twin = twins.any { t -> key.lowercase() in t && c.instead?.lowercase() in t }
        val simple = if (c.hasKey || twin) Verdict.SAID else Verdict.MISSED
        if (twin) return simple
        // A key of two words has more to hold on to than an ending.
        if (key.trim().contains(' ')) return simple
        val rival = c.instead ?: Verbs.base(key).takeIf { !it.equals(key, true) } ?: return simple
        val word = c.keyAt?.let { (speech as? SpeechAssessment.Assessed)?.words?.getOrNull(it) }?.onNormalRuler() ?: return simple
        if (word.score == null) return simple
        val other = lexicon.find(rival)?.pronunciations?.map { p -> p.sounds.map { it.phone } } ?: return simple
        val telling = other.map { only(word.sounds.map { s -> s.phone }, it) }.minBy { it.size }.map { word.sounds[it] }
        // "Their" and "there" sound the same: the ear has nothing to say, and the learner said it right.
        if (telling.isEmpty()) return if (other.any { it == word.sounds.map { s -> s.phone } }) Verdict.SAID else simple
        val heard = telling.all { it.verdict == SoundVerdict.GOOD }
        val gone = telling.any { it.certain && (it.verdict == SoundVerdict.MISSING || it.verdict == SoundVerdict.WRONG) }
        return when {
            c.hasKey && gone -> Verdict.UNSURE
            !c.hasKey && heard -> Verdict.UNSURE
            else -> simple
        }
    }

    private val twins = listOf(setOf("may", "might"))

    /** Positions of [a] that [b] does not explain. */
    private fun only(a: List<Phone>, b: List<Phone>): List<Int> {
        val d = Array(a.size + 1) { IntArray(b.size + 1) }
        for (i in 1..a.size) for (j in 1..b.size) d[i][j] = if (a[i - 1] == b[j - 1]) d[i - 1][j - 1] + 1 else maxOf(d[i - 1][j], d[i][j - 1])
        val out = ArrayList<Int>()
        var i = a.size
        var j = b.size
        while (i > 0) when {
            j > 0 && a[i - 1] == b[j - 1] -> { i--; j-- }
            j == 0 || d[i - 1][j] >= d[i][j - 1] -> out += --i
            else -> j--
        }
        return out.reversed()
    }
}
