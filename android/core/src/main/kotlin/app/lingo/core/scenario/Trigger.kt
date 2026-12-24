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
    private fun turn(also: String) = Regex(
        "(?:^|[.,;:!?] *)(?:oh,? |no,? |well,? )*(?:actually|$also(?:sorry,? )?i meant?|or rather|make (?:that|it)|on second thoughts?|i(?:'ve| have)? changed my mind)\\b[ ,.:!]*(?:no\\b[ ,]*(?=\\w))?", RegexOption.IGNORE_CASE,
    )

    /** "Wait a little" and "wait for me" are orders; "wait, no" and "wait, I want two" think again. */
    private val waiting = turn("wait(?= *[,.!;:]| +(?:no|actually|sorry|i)\\b)|")
    private val plain = turn("")
    private val first = Regex("^(?:(?:oh|well|okay|yes|please|hey|shh)[,!.]? )*wait\\b", RegexOption.IGNORE_CASE)

    /** "Wait, be careful": the word may be the whole answer. In "no, wait, the chicken" it never is. */
    fun beginsWithWait(heard: String): Boolean = first.containsMatchIn(heard.trim())

    /** [heard] without what was taken back. @param keepsWaiting "wait" takes nothing back */
    fun last(heard: String, keepsWaiting: Boolean = false): String =
        (if (keepsWaiting) plain else waiting).findAll(heard).lastOrNull()?.let { heard.substring(it.range.last + 1) }?.takeIf { SpokenText.words(it).isNotEmpty() } ?: heard
}

/**
 * The words that wake a written line. What is denied wakes nothing: "I can't swim" is not about swimming, and "it's
 * still not working" is not "it works". Only a list that is about saying no ("no|not|never") hears a no.
 */
class Trigger(words: List<String>) {
    private val pattern = Regex("(?<![\\w'])(?:${words.joinToString("|") { Regex.escape(it.lowercase()) }})(?![\\w'])")
    private val hearsNo = words.any(Denial::isNo)
    private val written = words.associateBy { it.lowercase() }

    /** @param waiting asked when nothing else fits: "wait" at the beginning is an answer then, and takes nothing back */
    fun fits(heard: String, waiting: Boolean = false): Boolean = (!waiting || Repair.beginsWithWait(heard)) && find(heard, waiting) != null

    /** The word that was said, as it stands in the list: "Friday", not "friday". */
    fun find(heard: String, waiting: Boolean = false): String? =
        Denial.clauses(Repair.last(heard, waiting)).firstNotNullOfOrNull { c -> pattern.find(c)?.takeIf { hearsNo || !Denial.of(c) } }?.let { written.getValue(it.value) }
}
