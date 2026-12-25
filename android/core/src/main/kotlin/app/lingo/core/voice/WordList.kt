package app.lingo.core.voice

import app.lingo.core.speech.Homographs
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Phone
import app.lingo.core.speech.Pronunciation

/**
 * The voices that read a list of words say every word in one way, wherever it stands. People do not: "where do you live?" and
 * "live music", "use it" and "no use", "Who is it for?" and "for you". Such words get names of their own in the list, and the
 * text is written with those names before the voice reads it. The screen never shows them.
 */
class WordList(private val homographs: Homographs, /** An "r" at the end is not heard in England. */ private val british: Boolean) {
    /** What has to stand in the list besides ordinary words. The same every time: a voice reads its list only once. */
    val names: Map<String, Pronunciation> by lazy {
        buildMap {
            for (w in homographs.all) if (w.all(Char::isLetter)) homographs.readings(w).forEachIndexed { k, r -> put(name(w, k), if (british) r.said.inEngland() else r.said) }
            for ((w, said) in strong) put(name(w, STRONG), Lexicon.pronunciation(if (british && w in round) said.replace("AH1", "AA1") else said).let { if (british) it.inEngland() else it })
        }
    }

    /** The words of the learner's own name that are said as at home and not as the list has them; they stand in it under [ownName]. */
    @Volatile var own: Set<String> = emptySet()

    /** [text] with a name in place of each word whose sound depends on its sentence; everything else stays letter by letter. */
    fun write(text: String): String {
        val found = word.findAll(text).toList()
        val words = found.map { it.value }
        // Something is written between a word and the next one: a comma, an end, a bracket.
        fun pause(i: Int) = i == found.lastIndex || text.substring(found[i].range.last + 1, found[i + 1].range.first).any { it != ' ' }
        val out = StringBuilder()
        var at = 0
        for ((i, m) in found.withIndex()) {
            val w = m.value.lowercase()
            val named = when {
                w in own || w.removeSuffix("'s") in own -> ownName(w)
                !w.all(Char::isLetter) -> null
                w in homographs.all -> (homographs.inSentence(words, i, ::pause) ?: homographs.inExample(words, i))?.let { r -> name(w, homographs.readings(w).indexOf(r)) }
                // Little words are blurred in the middle of a sentence, and whole when it ends with them: "What are you waiting for?"
                w in strong && pause(i) && i > 0 && !pause(i - 1) -> name(w, STRONG)
                else -> null
            }?.takeIf { it in names || it.endsWith(OWN) } ?: continue
            out.append(text, at, m.range.first).append(named)
            at = m.range.last + 1
        }
        return out.append(text, at, text.length).toString()
    }

    companion object {
        private const val STRONG = 25
        private const val OWN = "xqy"

        /** Under which name the list has [word], a part of somebody's name, or "joao's". */
        fun ownName(word: String) = word.filter(Char::isLetter) + OWN
        private val word = Regex("[\\p{L}\\p{M}]+(?:['’][\\p{L}\\p{M}]+)*")

        /** Only letters, and nothing that anybody would write. */
        internal fun name(word: String, k: Int) = "${word}xq${'a' + k}"

        /** Whether [word] is one of those names, for who counts or shows words. */
        fun isName(word: String) = Regex("[a-z]+xq[a-z]").matches(word.lowercase())

        /** Little words with the round o of England. */
        private val round = setOf("of", "from", "was")

        /** How little words sound at the end of a sentence. */
        private val strong = mapOf(
            "for" to "F AO1 R", "of" to "AH1 V", "to" to "T UW1", "at" to "AE1 T", "from" to "F R AH1 M", "can" to "K AE1 N", "do" to "D UW1", "does" to "D AH1 Z", "was" to "W AH1 Z", "were" to "W ER1",
            "have" to "HH AE1 V", "has" to "HH AE1 Z", "had" to "HH AE1 D", "are" to "AA1 R", "am" to "AE1 M", "is" to "IH1 Z", "could" to "K UH1 D", "would" to "W UH1 D", "should" to "SH UH1 D", "will" to "W IH1 L",
            "did" to "D IH1 D", "must" to "M AH1 S T", "there" to "DH EH1 R",
        )
    }
}

/**
 * The dictionary is American. In England "contest" has a round o, and an r is only heard before a vowel: "tear" ends like "here",
 * and "separate" keeps its r. Good for the words with two readings; "father" would need another vowel.
 */
internal fun Pronunciation.inEngland() = Pronunciation(
    sounds.flatMapIndexed { i, s ->
        fun vowel(k: Int) = sounds.getOrNull(k)?.phone?.isVowel == true
        val fades = sounds.getOrNull(i + 1)?.phone == Phone.R && !vowel(i + 2)
        when {
            s.phone == Phone.R && vowel(i - 1) && !vowel(i + 1) -> emptyList()
            s.phone == Phone.ER && vowel(i + 1) -> listOf(s, Lexicon.sound("R"))
            s.phone == Phone.AA && s.symbol != "ɔː" && !fades -> listOf(s.copy(symbol = "ɒ"))
            fades && (s.phone == Phone.IH || s.phone == Phone.IY) -> listOf(s.copy(symbol = "iə"))
            fades && (s.phone == Phone.EH || s.phone == Phone.EY) -> listOf(s.copy(symbol = "eə"))
            else -> listOf(s)
        }
    },
)

/**
 * How a voice that says one sentence at a time breathes. Its library cuts long silences short; here every sentence is said by
 * itself, freed of the silence around it, and followed by as much quiet as a person leaves.
 */
object Breath {
    /** Between two sentences, in seconds, at the pace of a conversation. */
    const val BETWEEN = 0.35f

    private val sentence = Regex("[^.!?;:]*[.!?;:]?")
    private val title = Regex("""\b(?:Mr|Mrs|Ms|Dr|St|vs|e\.g|i\.e)\.$""", RegexOption.IGNORE_CASE)
    private val hour = Regex("""\b[ap]\.m\.$""", RegexOption.IGNORE_CASE)
    private val number = Regex("""\bNo\.$""")

    /** Cut after . ! ? ; : where something was said. "8:15", "3.5", "p.m." and "Mr. Smith" stay whole. */
    fun sentences(text: String): List<String> {
        val out = ArrayList<String>()
        for (part in sentence.findAll(text).map { it.value }.filter { it.isNotEmpty() }) {
            val last = out.lastOrNull()
            // What has no letters, a second question mark, belongs to what came before it.
            if (last != null && (part.none(Char::isLetterOrDigit) || goesOn(last, part))) out[out.lastIndex] = last + part else out += part
        }
        return out.map(String::trim).filter { it.any(Char::isLetterOrDigit) }
    }

    /** Whether the mark at the end of [last] ends nothing. */
    private fun goesOn(last: String, part: String): Boolean {
        val next = part.trimStart().first()
        return when {
            last.last() !in ".:" -> false
            // No space after it: a number, or the middle of "p.m.".
            part.first().isDigit() -> last.dropLast(1).lastOrNull()?.isDigit() == true
            last.last() == '.' && part.first().isLetter() -> true
            title.containsMatchIn(last) -> true
            // "At 8 p.m. on Monday", but "It was 8 p.m. We left."
            hour.containsMatchIn(last) -> !next.isUpperCase()
            // "No. 5", but "No. I'm fine."
            number.containsMatchIn(last) -> next.isDigit()
            else -> false
        }
    }

    /** [x] without the silence at its ends, begun and ended softly over thirty milliseconds. */
    fun trim(x: FloatArray, rate: Int): FloatArray {
        val hop = rate / 100
        val n = x.size / hop
        if (n < 10) return x
        val e = FloatArray(n) { k -> var s = 0f; for (i in k * hop until (k + 1) * hop) s += x[i] * x[i]; 10 * kotlin.math.log10(s / hop + 1e-10f) }
        val sorted = e.sortedArray()
        // Some voices bring the noise of their room.
        val limit = maxOf(sorted[(n - 1) * 9 / 10] - 30, sorted[(n - 1) * 3 / 100] + 5)
        val from = e.indexOfFirst { it > limit }
        val to = e.indexOfLast { it > limit }
        if (from < 0) return x
        val y = x.copyOfRange(maxOf(0, from - 3) * hop, minOf(x.size, (to + 5) * hop))
        val edge = minOf(3 * hop, y.size / 2)
        for (i in 0 until edge) {
            y[i] *= i / edge.toFloat()
            y[y.size - 1 - i] *= i / edge.toFloat()
        }
        return y
    }
}
