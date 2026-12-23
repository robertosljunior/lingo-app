package app.lingo.core.speech

/** How two neighbouring words touch when somebody speaks at normal speed. */
enum class LinkKind { VOWEL, GLIDE, SAME, BLEND, DROP, REDUCTION }

/** [after] is the index of the first of the two words. [hint] explains it in Portuguese. */
data class Link(val after: Int, val kind: LinkKind, val hint: String)

/**
 * A sentence as it is spoken rather than written.
 * [marked] shows where words stick together ("pick‿it‿up"); [everyday] is the relaxed form when
 * there is one ("I wanna go"), which is heard all the time but not written in a formal text.
 */
class SpokenForm(val words: List<String>, val links: List<Link>, val marked: String, val everyday: String?)

/**
 * Finds where English words run into each other. People do not say one word at a time, so lessons
 * show and train this, and the scorer accepts it (see [Pronouncer]).
 */
class ConnectedSpeech(private val lexicon: Lexicon) {

    fun of(text: String): SpokenForm {
        val at = word.findAll(text).toList()
        val words = at.map { it.value }
        val low = words.map { it.lowercase().replace('’', '\'') }
        val links = ArrayList<Link>()
        for (i in 0 until words.size - 1) {
            // Punctuation is a pause: nothing links across it.
            if (text.substring(at[i].range.last + 1, at[i + 1].range.first).any { it != ' ' }) continue
            link(i, low, low.getOrNull(i + 2))?.let { links += it }
        }
        val joined = links.map { it.after }.toSet()
        val marked = buildString {
            append(text, 0, at.firstOrNull()?.range?.first ?: text.length)
            at.forEachIndexed { i, m ->
                append(m.value)
                val end = if (i + 1 < at.size) at[i + 1].range.first else text.length
                append(if (i in joined) JOIN.toString() else text.substring(m.range.last + 1, end))
            }
        }
        return SpokenForm(words, links, marked, everyday(text))
    }

    private fun link(i: Int, w: List<String>, afterNext: String?): Link? {
        val a = w[i]
        val b = w[i + 1]
        reductions["$a $b"]?.let { short ->
            if (short != "gonna" || isAction(afterNext)) return Link(i, LinkKind.REDUCTION, "Na fala vira “$short”.")
        }
        val x = lexicon.find(a)?.pronunciations?.first()?.sounds ?: return null
        val y = lexicon.find(b)?.pronunciations?.first()?.sounds ?: return null
        val end = x.last().phone
        val start = y.first().phone
        return when {
            start == Phone.Y && end == Phone.D -> Link(i, LinkKind.BLEND, "O D com o Y soa como o J de “job”: “${a}ja”.")
            start == Phone.Y && end == Phone.T -> Link(i, LinkKind.BLEND, "O T com o Y soa como “tch”.")
            !end.isVowel && start.isVowel -> Link(i, LinkKind.VOWEL, "O fim de “$a” gruda em “$b”: fale como uma palavra só.")
            end == start && !end.isVowel -> Link(i, LinkKind.SAME, "O som é o mesmo: faça um só, um pouco mais longo.")
            (end == Phone.T || end == Phone.D) && x.size > 2 && !x[x.size - 2].phone.isVowel && x[x.size - 2].phone != Phone.R && !start.isVowel && start != Phone.HH && start != Phone.W && start != Phone.R ->
                Link(i, LinkKind.DROP, "O “${if (end == Phone.T) "t" else "d"}” de “$a” quase some.")
            end.isVowel && start.isVowel && end in roundEnds -> Link(i, LinkKind.GLIDE, "Entra um W leve entre as duas.")
            end.isVowel && start.isVowel && end in frontEnds -> Link(i, LinkKind.GLIDE, "Entra um “i” leve entre as duas.")
            else -> null
        }
    }

    /** "I want to go" -> "I wanna go"; null when nobody would say it differently. */
    private fun everyday(text: String): String? {
        var out = text
        for ((long, short) in reductions) {
            out = Regex("\\b${Regex.escape(long)}\\b(?=( \\w+)?)", RegexOption.IGNORE_CASE).replace(out) { m ->
                val next = text.substring(minOf(text.length, m.range.last + 1)).trim().substringBefore(' ').lowercase().trim { !it.isLetter() }
                when {
                    short == "gonna" && !isAction(next) -> m.value
                    m.value.first().isUpperCase() -> short.replaceFirstChar { it.uppercase() }
                    else -> short
                }
            }
        }
        return out.takeIf { it != text }
    }

    /** "going to eat" is a plan, "going to the beach" is a direction. */
    private fun isAction(w: String?): Boolean = w != null && w.isNotEmpty() && w !in notActions && !w.endsWith("'s")

    companion object {
        const val JOIN = '‿'
        private val word = Regex("[A-Za-z]+(?:['’][A-Za-z]+)*")
        private val roundEnds = setOf(Phone.UW, Phone.OW, Phone.AW)
        private val frontEnds = setOf(Phone.IY, Phone.EY, Phone.AY, Phone.OY)

        /** Relaxed forms worth recognising. All of them are standard in informal speech. */
        val reductions = linkedMapOf(
            "want to" to "wanna", "going to" to "gonna", "got to" to "gotta", "have to" to "hafta", "has to" to "hasta", "let me" to "lemme", "give me" to "gimme",
            "kind of" to "kinda", "out of" to "outta", "lot of" to "lotta", "don't know" to "dunno",
        )
        private val notActions = setOf(
            "the", "a", "an", "my", "your", "his", "her", "our", "their", "this", "that", "these", "those", "school", "work", "bed", "church", "town", "college", "hospital", "prison", "jail",
            "london", "paris", "boston", "chicago", "brazil", "europe", "america", "australia", "canada", "bed",
        )
    }
}
