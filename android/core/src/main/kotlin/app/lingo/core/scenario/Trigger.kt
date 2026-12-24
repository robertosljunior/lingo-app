package app.lingo.core.scenario

import app.lingo.core.speech.SpokenText

/** What a sentence says no to, piece by piece: "It's not too big, it's perfect" denies its first half only. */
object Denial {
    private val cut = Regex("[.!?;:,]+\\s*|\\s+but\\s+", RegexOption.IGNORE_CASE)
    private val no = Regex("(?<![\\w'])(?:no|not|never|nothing|nobody|none|neither|nor|without|cannot|\\w+n't)(?![\\w'])")

    /** "No, the green one" says no to the question, not to the green one; "no cake for me" does say no to the cake. */
    private val answer = Regex("^(?:oh |well |um |ah |yes |yeah )*no (?=(?:the|a|an|i|i'm|i'll|i'd|i've|it|it's|this|that|that's|we|we're|you|he|he's|she|she's|they|my|just|only|thank|thanks|sorry)(?![\\w']))")

    /** The pieces of what was said, in plain words. */
    fun clauses(heard: String): List<String> = heard.split(cut).map { c -> SpokenText.words(c).joinToString(" ") { it.lowercase() } }.filter { it.isNotEmpty() }

    fun of(clause: String): Boolean = no.containsMatchIn(clause.replaceFirst(answer, ""))

    internal fun isNo(word: String): Boolean = no.containsMatchIn(word.lowercase())
}

/** People change their mind while they talk: "Two, please. Actually, just one." What counts is what came last. */
object Repair {
    /** Only where a new piece begins: "the blue one is actually nice" takes nothing back. */
    private val turn = Regex(
        "(?:^|[.,;:!?] *)(?:oh,? |no,? |well,? )*(?:actually|wait|(?:sorry,? )?i meant?|or rather|make (?:that|it)|on second thoughts?|i(?:'ve| have)? changed my mind)\\b[ ,.:!]*(?:no\\b[ ,]*(?=\\w))?", RegexOption.IGNORE_CASE,
    )

    /** [heard] without what was taken back. */
    fun last(heard: String): String = turn.findAll(heard).lastOrNull()?.let { heard.substring(it.range.last + 1) }?.takeIf { SpokenText.words(it).isNotEmpty() } ?: heard
}

/**
 * The words that wake a written line. What is denied wakes nothing: "I can't swim" is not about swimming, and "it's
 * still not working" is not "it works". Only a list that is about saying no ("no|not|never") hears a no.
 */
class Trigger(words: List<String>) {
    private val pattern = Regex("(?<![\\w'])(?:${words.joinToString("|") { Regex.escape(it.lowercase()) }})(?![\\w'])")
    private val hearsNo = words.any(Denial::isNo)

    fun fits(heard: String): Boolean = Denial.clauses(Repair.last(heard)).any { c -> pattern.containsMatchIn(c) && (hearsNo || !Denial.of(c)) }
}
