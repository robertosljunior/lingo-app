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

    /** "Even if", "as if" and "what if" are one word in all but writing. */
    private val bound = setOf("even", "as", "what", "only")

    /** Fewer words than this on one side are no idea of their own. */
    private const val LEAST = 3

    /** Indexes of the words after which a pause is natural although nothing is written there. */
    fun of(words: List<String>): Set<Int> {
        val w = words.map(ConnectedSpeech::plain)
        return (LEAST - 1 until w.size - LEAST).filter { i -> w[i + 1] in always && w[i] !in bound || w[i + 1] in sometimes && w.getOrNull(i + 2) in somebody }.toSet()
    }

    // What the app shows as a place to breathe is one thing, and what it holds against somebody who stopped is another: there it has to be sure.

    /** Never what is done, always who does it: "if you want | I can help". */
    private val whoDoes = "i he she we they i'm he's she's we're they're i'll he'll she'll we'll they'll i've we've they've i'd he'd she'd we'd they'd".split(' ').toSet()

    /** After these somebody belongs to the same idea: "because | I", "can | we", "what | he". */
    private val leadsTo = always + sometimes + ("is are was were am be been can could will would shall should must may might do does did have has had what why how whose whom as nor").split(' ')

    /** Words that hold on to the next one: whoever stops behind them has stopped in the middle. Only those that never end an idea by themselves. */
    private val leaning = ("a an the my your our their of at for with from into to very i he she we they i'm you're he's she's it's we're they're i'll you'll he'll she'll we'll they'll i've you've we've they've " +
        "is are was were am can could will would shall should must may might").split(' ').toSet()

    /** And these to the one before: "call | me", "turn it | off". */
    private val led = "me him them us".split(' ').toSet()
    private val particles = "up off out down away back on in".split(' ').toSet()
    private val prepositions = "in on by about over under near behind".split(' ').toSet()
    private val pointing = "a an the my your his her our their this that these those".split(' ').toSet()
    private val politeness = "please today tomorrow yesterday tonight now then again too though".split(' ').toSet()

    /** Whether a new idea may begin with word [i] as far as the sense goes, however short what stands before it. */
    private fun begins(w: List<String>, i: Int): Boolean {
        val before = w[i - 1]
        val next = w.getOrNull(i + 1)
        return when (w[i]) {
            in always -> before !in bound
            "and", "or", "then" -> next != null
            // "I know | that he left" and "the problem is | that he left", but "of that" and "do that".
            in sometimes -> next in somebody && (before !in leaning || w[i] == "that" && (before == "is" || before == "was"))
            in whoDoes -> before !in leadsTo && before !in leaning
            in politeness -> i == w.lastIndex && before != "right"
            else -> false
        }
    }

    /** Whether words [i] - 1 and [i] hold together so closely that no sense puts a pause between them. */
    private fun glued(w: List<String>, i: Int): Boolean = w[i - 1] in leaning || w[i - 1] in prepositions && w[i] in pointing || w[i] in led || w[i] == "it" && w.getOrNull(i + 1).let { it == null || it in particles || it in sometimes || it in always || it in politeness } ||
        w[i] in particles && (i == w.lastIndex || w[i - 1] in setOf("it", "me", "him", "her", "them", "us"))

    /** What a silence between two words is. */
    enum class Stop {
        /** Between two ideas, or where a comma is: good English. */
        IDEA,

        /** Somebody looked for a word. It happens to everybody, and says nothing about how they join words, nor about how fast they talk. */
        SEARCH,

        /** One of many: the sentence came out piece by piece. */
        PIECES,
    }

    /** @param sense the pause breaks no idea, as far as anybody can tell; null when nobody can */
    private class Place(val sense: Boolean?)

    /**
     * What each silence of a sentence is, by the number of the word after it.
     *
     * @param at where each spoken word begins in [text]; those of "7:30" begin at the same place
     * @param silent the words with a silence before them
     */
    fun stops(text: String, at: List<Int>, silent: Collection<Int>): Map<Int, Stop> {
        val places = places(text, at, silent)
        val inside = places.count { it.value.sense != true }
        val borders = at.size - 1
        // Half of the borders, or a third when there are many of them: that is a way of talking, and not a word that did not come.
        val pieces = inside >= 2 && inside * 2 >= borders || inside >= 4 && inside * 3 >= borders
        return places.mapValues { (_, p) -> if (p.sense == true) Stop.IDEA else if (pieces) Stop.PIECES else Stop.SEARCH }
    }

    fun stops(a: SpeechAssessment.Assessed): Map<Int, Stop> = stops(a.text, a.words.map { it.at }, a.words.indices.filter { it > 0 && a.words[it].pauseBeforeMs > 0 })

    private fun places(text: String, at: List<Int>, silent: Collection<Int>): Map<Int, Place> {
        val found = ConnectedSpeech.word.findAll(text).toList()
        val w = found.map { ConnectedSpeech.plain(it.value) }
        val free = of(w)
        return silent.filter { it > 0 }.associateWith { i ->
            val k = found.indexOfFirst { it.range.first == at[i] }
            Place(
                when {
                    // What is not a plain word on paper ("7:30") cannot be placed, and is not blamed. Whoever says "um" first has not begun yet.
                    k < 1 || text.substring(found[k - 1].range.last + 1, found[k].range.first).isNotBlank() || k == 1 && Hesitation.isOne(w[0]) -> true
                    // "In the, um, kitchen": the "um" says what the silence is.
                    Hesitation.isOne(w[k]) || Hesitation.isOne(w[k - 1]) -> null
                    k - 1 in free || begins(w, k) -> true
                    glued(w, k) -> false
                    else -> null
                },
            )
        }
    }

    /** A pause in the middle of an idea: the words on both sides of it. */
    class Broken(val first: String, val second: String, val ms: Int)

    /**
     * The pauses of a sentence that were made inside an idea, and how many broke none.
     *
     * @param doubtful how many of those that broke none are only not known to: "I went to the market | with my sister"
     */
    class Pauses(val broken: List<Broken>, val natural: Int, val doubtful: Int = 0)

    fun pauses(a: SpeechAssessment.Assessed): Pauses {
        val at = ConnectedSpeech.word.findAll(a.text).toList()
        val places = places(a.text, a.words.map { it.at }, a.words.indices.filter { it > 0 && a.words[it].pauseBeforeMs > 0 })
        val broken = places.filter { it.value.sense == false }.map { (i, _) -> at.indexOfFirst { it.range.first == a.words[i].at }.let { k -> Broken(at[k - 1].value, at[k].value, a.words[i].pauseBeforeMs) } }
        return Pauses(broken, places.size - broken.size, places.count { it.value.sense == null })
    }
}

/**
 * The sounds of somebody who looks for a word: "um", "uh", "hmm". Every language has them, and nobody says them wrong: they are not judged, not
 * counted as words, and join nothing to anything.
 */
object Hesitation {
    private val sound = Regex("u+h*m+|u+h+|e+r+m*|h+m+|m+h*m+|a+h+|e+h+|h+u+h+|o+h+")

    fun isOne(word: String): Boolean = sound.matches(word.lowercase())
}
