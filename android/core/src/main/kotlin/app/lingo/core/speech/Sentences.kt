package app.lingo.core.speech

/** Where one sentence ends and the next begins, in what somebody says. */
object Sentences {
    private val sentence = Regex("[^.!?;:]*[.!?;:]?")
    private val title = Regex("""\b(?:Mr|Mrs|Ms|Dr|St|vs|e\.g|i\.e)\.$""", RegexOption.IGNORE_CASE)
    private val hour = Regex("""\b[ap]\.m\.$""", RegexOption.IGNORE_CASE)
    private val number = Regex("""\bNo\.$""")

    /** Cut after . ! ? ; : where something was said. "8:15", "3.5", "p.m." and "Mr. Smith" stay whole. */
    fun of(text: String): List<String> {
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
}
