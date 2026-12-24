package app.lingo.core.speech

/** How two neighbouring words touch when somebody speaks at normal speed. */
enum class LinkKind(val title: String) {
    VOWEL("Consoante e vogal"), GLIDE("Vogal e vogal"), SAME("Sons iguais"), BLEND("Sons que se misturam"), DROP("Som que some"), REDUCTION("Forma do dia a dia")
}

/**
 * Something the text makes possible between two words. It is an opportunity, never proof: whether it
 * happened is for the ear to say.
 *
 * @param after index of the first of the two words
 * @param hint explains it in Portuguese
 * @param sounds how the two words look when written the way they sound, such as "didja"
 */
data class Link(val after: Int, val kind: LinkKind, val hint: String, val sounds: String? = null)

/**
 * A sentence as it is spoken rather than written.
 * [marked] shows where words stick together ("pick‿it‿up"); [everyday] is the relaxed form when
 * there is one ("I wanna go"), which is heard all the time but not written in a formal text; [sounding]
 * also writes what melts together ("Didja see it?").
 */
class SpokenForm(val words: List<String>, /** Where each word is in the text. */ val at: List<IntRange>, val links: List<Link>, val marked: String, val everyday: String?, val sounding: String?)

/**
 * Finds where English words run into each other. People do not say one word at a time, so lessons
 * show and train this, and the scorer accepts it (see [Pronouncer]).
 */
class ConnectedSpeech(private val lexicon: Lexicon) {

    fun of(text: String): SpokenForm {
        val at = word.findAll(text).toList()
        val words = at.map { it.value }
        val low = words.map(::plain)
        val links = ArrayList<Link>()
        for (i in 0 until words.size - 1) {
            // Punctuation is a pause: nothing links across it.
            if (text.substring(at[i].range.last + 1, at[i + 1].range.first).any { it != ' ' }) continue
            link(i, low)?.let { links += it }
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
        val ranges = at.map { it.range }
        val short = links.filter { it.kind == LinkKind.REDUCTION && it.sounds != null }
        return SpokenForm(words, ranges, links, marked, rewrite(text, ranges, short), rewrite(text, ranges, links.filter { it.sounds != null }))
    }

    private fun link(i: Int, w: List<String>): Link? {
        val a = w[i]
        val b = w[i + 1]
        Reduction.at(w, i)?.let { return Link(i, LinkKind.REDUCTION, "Na fala vira “${it.short}”.", it.short) }
        val x = lexicon.find(a)?.pronunciations?.first()?.sounds ?: return null
        val y = lexicon.find(b)?.pronunciations?.first()?.sounds ?: return null
        val end = x.last().phone
        val start = y.first().phone
        return when {
            start == Phone.Y && end in blends -> blend(i, a, b, end)
            !end.isVowel && start.isVowel -> Link(i, LinkKind.VOWEL, "O fim de “$a” gruda em “$b”: fale como uma palavra só.")
            end == start && !end.isVowel -> Link(i, LinkKind.SAME, "O som é o mesmo: faça um só, um pouco mais longo.")
            (end == Phone.T || end == Phone.D) && x.size > 2 && !x[x.size - 2].phone.isVowel && x[x.size - 2].phone != Phone.R && !start.isVowel && start != Phone.HH && start != Phone.W && start != Phone.R ->
                Link(i, LinkKind.DROP, "O “${if (end == Phone.T) "t" else "d"}” de “$a” quase some.")
            end.isVowel && start.isVowel && end in roundEnds -> Link(i, LinkKind.GLIDE, "Entra um W leve entre as duas.")
            end.isVowel && start.isVowel && end in frontEnds -> Link(i, LinkKind.GLIDE, "Entra um “i” leve entre as duas.")
            else -> null
        }
    }

    private fun blend(i: Int, a: String, b: String, end: Phone): Link {
        val tail = when (b) {
            "you" -> "a"
            "your", "you're" -> "er"
            "yourself" -> "erself"
            else -> null
        }
        val stem = a.replace("'", "")
        val sounds = tail?.let {
            when (end) {
                Phone.D -> stem + "j" + it
                // "Don't you" loses its T on paper, "meet you" keeps it.
                Phone.T -> (if (stem.endsWith("nt")) stem.dropLast(1) else stem) + "ch" + it
                Phone.S -> stem.removeSuffix("s").removeSuffix("s") + "shy" + it
                else -> null
            }
        }
        val like = when (end) {
            Phone.D -> "O D com o Y soa como o J de “job”"
            Phone.T -> "O T com o Y soa como “tch”"
            Phone.S -> "O S com o Y soa como “sh”"
            else -> "O Z com o Y soa como o J de “jeito”"
        }
        return Link(i, LinkKind.BLEND, like + (sounds?.let { ": “$it”." } ?: "."), sounds)
    }

    /** The text with some pairs of words written the way they sound; null when nothing changes. */
    private fun rewrite(text: String, at: List<IntRange>, links: List<Link>): String? {
        if (links.isEmpty()) return null
        val out = StringBuilder()
        var from = 0
        for (l in links) {
            val pair = at[l.after].first..at[l.after + 1].last
            // Three words in a row cannot melt twice: "want to" is taken before "to" meets the next one.
            if (pair.first < from) continue
            val short = l.sounds!!
            out.append(text, from, pair.first).append(if (text[pair.first].isUpperCase()) short.replaceFirstChar { it.uppercase() } else short)
            from = pair.last + 1
        }
        return out.append(text, from, text.length).toString()
    }

    companion object {
        const val JOIN = '‿'
        val word = Regex("[A-Za-z]+(?:['’][A-Za-z]+)*")
        private val roundEnds = setOf(Phone.UW, Phone.OW, Phone.AW)
        private val frontEnds = setOf(Phone.IY, Phone.EY, Phone.AY, Phone.OY)
        private val blends = setOf(Phone.T, Phone.D, Phone.S, Phone.Z)

        internal fun plain(w: String) = w.lowercase().replace('’', '\'')
    }
}
