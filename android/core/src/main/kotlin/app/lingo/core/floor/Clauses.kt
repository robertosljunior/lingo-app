package app.lingo.core.floor

import app.lingo.core.speech.SpokenText

/** A piece of a line between two marks, as a voice makes them: with a little silence behind it. */
class Clause(val text: String, /** The mark that ends it. */ val mark: Char, /** The first words of what comes next; empty at the end of the line. */ val next: List<String>)

/** Where a line breathes, and what may not be covered there. */
object Clauses {
    private val marks = Regex("(?<=[.!?;:,…])\\s+|\\s+[—–-]\\s+")
    private val number = Regex("\\d|^(one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|\\w+teen|twenty|thirty|forty|fifty|sixty|seventy|eighty|ninety|hundred|thousand|million|half|double|twice|once|first|second|third|fourth|fifth)$|^\\w+ty-\\w+$")
    private val date = setOf("monday", "tuesday", "wednesday", "thursday", "friday", "saturday", "sunday", "january", "february", "march", "april", "may", "june", "july", "august", "september", "october", "november", "december", "today", "tomorrow", "tonight", "noon", "midnight")
    private val no = Regex("^(no|not|never|nothing|nobody|none|neither|nor|without|cannot|\\w+n't)$")

    fun of(line: String): List<Clause> {
        val parts = line.trim().split(marks).filter { p -> p.any { it.isLetterOrDigit() } }
        return parts.mapIndexed { i, p -> Clause(p, p.last().let { if (it.isLetterOrDigit()) '—' else it }, if (i < parts.lastIndex) SpokenText.words(parts[i + 1]).take(REACH) else emptyList()) }
    }

    /** A no, a number, a day, the name of somebody or a word that is being learned: whoever talks over it changes what is understood. */
    fun danger(next: List<String>, names: Set<String> = emptySet(), learning: Set<String> = emptySet()): Boolean = next.any { w ->
        val low = w.lowercase().replace('’', '\'')
        no.matches(low) || number.containsMatchIn(low) || low in date || low.removeSuffix("'s") in names || low in learning
    }

    /** How much there is to say in each piece, for [Breaths]. */
    fun letters(line: String): List<Int> = of(line).map { c -> c.text.count { it.isLetterOrDigit() } }

    /** [value] as it is written in the hole at [at]: a sentence begins with a capital, whatever was decided. */
    fun fitting(text: String, at: Int, value: String): String = if (text.substring(0, at).trimEnd().let { it.isEmpty() || it.last() in ".!?" }) value.replaceFirstChar { it.uppercase() } else value

    /** About how long a line takes to be said, in milliseconds. Good enough to plan with; the sound itself decides later. */
    fun lasts(line: String, pace: Float = 1f): Long = ((SpokenText.words(line).size * WORD + (of(line).size - 1).coerceAtLeast(0) * BREATH) / pace).toLong()

    /** So many words can lie under a sound of half a second. */
    private const val REACH = 3
    private const val WORD = 330
    private const val BREATH = 260
}
