package app.lingo.core.speech

/**
 * What people do when they are asked to say it slowly: they do not only draw out every vowel, they pause between two ideas, "I stayed
 * at home | because it was raining". A voice knows of a pause only by a mark in its text, so it is given a comma there. The words stay
 * the same, and the screen never shows it.
 */
object Phrasing {
    /** A shorter sentence is said in one go, also slowly. */
    private const val LONG = 8

    /** These belong to what comes after them: "when you move | or when you eat", and not "when you move or | when you eat". */
    private val leading = setOf("and", "or", "but", "so")

    /** The words of [text] after which somebody may breathe although nothing is written there. */
    fun places(text: String): List<Int> {
        val at = ConnectedSpeech.word.findAll(text).toList()
        fun after(i: Int) = text.substring(at[i].range.last + 1, if (i < at.lastIndex) at[i + 1].range.first else text.length)
        val places = ArrayList<Int>()
        var first = 0
        for (end in at.indices) {
            // Every sentence by itself: the last words of one and the first of the next are no idea together.
            if (end < at.lastIndex && after(end).none { it in ".!?;:" }) continue
            val words = at.subList(first, end + 1).map { ConnectedSpeech.plain(it.value) }
            if (words.size >= LONG) for (i in Breaths.of(words)) (if (words[i] in leading) i - 1 else i).let { if (it >= 1 && after(first + it).isBlank()) places += first + it }
            first = end + 1
        }
        return places.distinct()
    }

    /** [text] with a comma at each of its [places]; the very same text when there is none. */
    fun paused(text: String): String {
        val places = places(text).ifEmpty { return text }
        val at = ConnectedSpeech.word.findAll(text).toList()
        return buildString {
            var from = 0
            for (i in places) {
                append(text, from, at[i].range.last + 1).append(',')
                from = at[i].range.last + 1
            }
            append(text, from, text.length)
        }
    }
}
