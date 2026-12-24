package app.lingo.core.speech

/**
 * Where somebody may take a breath without breaking what they say: between two ideas. "I stayed at home | because it was
 * raining" is good English with a pause, "I stayed at | home" is not. Commas and full stops say so themselves; this finds the
 * places that are not written.
 */
object Breaths {
    /** These begin a new idea wherever they stand. */
    private val always = "because if when while although unless until whether but".split(' ').toSet()

    /** These only when somebody does something after them: "and I called her", but not "bread and butter"; "so he left", not "so good". */
    private val sometimes = "and or so then that who which where before after since than".split(' ').toSet()
    private val somebody = "i you he she it we they there i'm you're he's she's it's we're they're i'll you'll he'll she'll we'll they'll i've you've we've they've i'd you'd he'd she'd we'd they'd".split(' ').toSet()

    /** Fewer words than this on one side are no idea of their own. */
    private const val LEAST = 3

    /** Indexes of the words after which a pause is natural although nothing is written there. */
    fun of(words: List<String>): Set<Int> {
        val w = words.map(ConnectedSpeech::plain)
        return (LEAST - 1 until w.size - LEAST).filter { i -> w[i + 1] in always || w[i + 1] in sometimes && w.getOrNull(i + 2) in somebody }.toSet()
    }

    /** A pause in the middle of an idea: the words on both sides of it. */
    class Broken(val first: String, val second: String, val ms: Int)

    /** The pauses of a sentence that were made inside an idea, and how many were made between two. */
    class Pauses(val broken: List<Broken>, val natural: Int)

    fun pauses(a: SpeechAssessment.Assessed): Pauses {
        val at = ConnectedSpeech.word.findAll(a.text).toList()
        val free = of(at.map { it.value })
        val broken = ArrayList<Broken>()
        var natural = 0
        for ((i, w) in a.words.withIndex()) {
            if (i == 0 || w.pauseBeforeMs == 0) continue
            val k = at.indexOfFirst { it.range.first == w.at }
            // What is not a plain word on paper ("7:30") cannot be placed, and is not blamed.
            val between = if (k < 1) null else a.text.substring(at[k - 1].range.last + 1, at[k].range.first)
            if (between == null || between.isNotBlank() || k - 1 in free) natural++ else broken += Broken(at[k - 1].value, at[k].value, w.pauseBeforeMs)
        }
        return Pauses(broken, natural)
    }
}
