package app.lingo.core.learning

import app.lingo.core.speech.ConnectedSpeech

/**
 * A sentence that disappears little by little: first some of the words that carry the meaning, then all but the first one.
 * Whoever can still say it no longer reads it, and what is not read can be used in a talk.
 */
object Veil {
    /** Nothing but the beginning is left to read. */
    const val MOST = 2

    /** Every hidden word leaves its place and its length. */
    fun of(text: String, veil: Int): String {
        if (veil <= 0) return text
        val words = ConnectedSpeech.word.findAll(text).toList()
        val heavy = words.indices.filter { it > 0 && words[it].value.lowercase().replace('’', '\'') !in Chunks.leaning }
        // Never two neighbours of the few that are left: what stays between them reminds of both.
        val hidden = (if (veil == 1) heavy.filterIndexed { i, _ -> i % 2 == heavy.lastIndex % 2 } else words.indices.drop(1)).toSet()
        val out = StringBuilder()
        var at = 0
        words.forEachIndexed { i, m ->
            out.append(text, at, m.range.first).append(if (i in hidden) GAP.toString().repeat(maxOf(3, m.value.length)) else m.value)
            at = m.range.last + 1
        }
        return out.append(text, at, text.length).toString()
    }

    const val GAP = '_'
}
