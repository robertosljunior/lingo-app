package app.lingo.core.talk

import app.lingo.core.speech.SpokenText

/**
 * What a sentence is about, from its words alone: enough to tell a question about the price from one
 * about the weather, and never sure of more than that. "What does it cost?" and "How much is it?" have
 * no word in common, so the commonest ways to ask the same thing count as one word.
 */
class Gist private constructor(
    val about: Set<String>,
    /** Null for a request, which can be said both ways: "Could I have…?", "I'd like…". */
    val asks: Boolean?,
    val denies: Boolean,
    /** What would answer it: a moment, a place, a person, a reason…; null for yes or no, and for what is not a question. */
    private val wants: Want?,
    /** Only the mark at the end says that it asks: "Two nights?", "Breakfast included?". */
    val onlyMarked: Boolean = false,
) {
    private enum class Want { MOMENT, PLACE, PERSON, REASON, TIME, PRICE, AGE, DISTANCE, NUMBER, THING }

    /** How much of what [example] is about is here, 0..1; 0 when one asks and the other tells, or one denies what the other says. */
    fun like(example: Gist): Double {
        if (example.about.isEmpty() || about.isEmpty()) return 0.0
        if (asks != null && example.asks != null && asks != example.asks) return 0.0
        // "Don't you have a pool?" asks what "do you have a pool?" does.
        if (denies != example.denies && asks != true) return 0.0
        val shared = about.count { it in example.about }
        val same = wants == example.wants
        // "When was it made?" must never be answered with who made it.
        val clash = !same && (wants != null && example.wants != null || (wants ?: example.wants) !in setOf(Want.MOMENT, Want.PLACE, Want.THING))
        // "How long have you worked here?" and "how long will it take?" ask alike about different things.
        val onlyTheWay = shared == 1 && about.size + example.about.size > 2 && about.first { it in example.about } in measures
        // One word of many in common is a coincidence; the only word there is, is not.
        val much = when {
            shared == 0 -> 0.0
            onlyTheWay -> 0.4
            shared > 1 -> shared / minOf(example.about.size, about.size).toDouble()
            // "What do they eat?" and "will it eat us?" share their only word: the way of asking decides between them.
            example.about.size == 1 -> if (about.size == 1) (if (same) 1.0 else 0.8) else if (about.size == 2) 0.6 else 0.4
            else -> if (about.size == 1 && same) 0.5 else 0.4
        }
        return if (clash) minOf(much, 0.4) else much
    }

    /** The word that the question hangs on, to say it back: "When? Hmm, I'd have to check that." */
    val echo: String? get() = when (wants) {
        Want.MOMENT -> "When"
        Want.PLACE -> "Where"
        Want.PERSON -> "Who"
        Want.REASON -> "Why"
        Want.TIME -> "How long"
        Want.PRICE -> "How much"
        Want.AGE -> "How old"
        Want.DISTANCE -> "How far"
        Want.NUMBER -> "How many"
        Want.THING, null -> null
    }

    /** Wants something that only one kind of answer gives: a moment, a place, a price. */
    val precise: Boolean get() = wants != null && wants != Want.THING

    /** Both want a moment, or both a place, or both a yes or a no. */
    fun asksLike(other: Gist): Boolean = wants == other.wants

    companion object {
        private val measures = setOf("#long", "#age", "#far")

        /** Each sentence on its own: "Yes, for two nights. Is breakfast included?" does two things. */
        fun sentences(text: String): List<String> = text.split(ends).map { it.trim() }.filter { it.isNotEmpty() }

        /**
         * "I'd like a coffee and a piece of cake, please" asks for two things. Each is given back with the beginning they share, so
         * that one breath may do two things of a list; a part with a beginning of its own stays as it is.
         */
        fun parts(sentence: String): List<String> {
            val m = wish.find(sentence) ?: return listOf(sentence)
            val things = sentence.substring(m.range.last + 1).split(joint).map { it.trim() }.filter { it.isNotEmpty() && !polite.matches(it) }
            if (things.size < 2) return listOf(sentence)
            return things.mapIndexed { i, x -> if (i > 0 && clause.containsMatchIn(x)) x else m.value + " " + x }
        }

        /** Somebody tells something with a verb of its own: "I had a coffee this morning", "thank you for your help". "A coffee, please" and "I'll take the soup" are wishes. */
        fun tells(sentence: String): Boolean = SpokenText.words(sentence).joinToString(" ") { it.lowercase() }.let { telling.containsMatchIn(it) && !it.endsWith("please") } && !wish.containsMatchIn(sentence)

        fun of(text: String): Gist {
            var s = " " + SpokenText.words(text).joinToString(" ") { it.lowercase() } + " "
            val ordered = question.containsMatchIn(s.trim())
            val asks = if (knowing.containsMatchIn(s) || open.containsMatchIn(s.trim())) true else if (request.containsMatchIn(s)) null else text.trim().endsWith("?") || ordered
            val denies = denial.containsMatchIn(s)
            for ((pattern, idea) in same) s = pattern.replace(s, " $idea ")
            val wants = if (asks == false) null else wanted.firstOrNull { it.first.containsMatchIn(s) }?.second
            return Gist(s.trim().split(whitespace).filter { it.length > 1 && it !in empty }.map(::stem).toSet(), asks, denies, wants, onlyMarked = asks == true && !ordered && !knowing.containsMatchIn(s))
        }

        /** The words of it that say what it is about. */
        fun content(plain: String): List<String> = plain.split(' ').filter { it.length > 1 && it !in empty }

        fun stem(w: String): String = if (w.length <= 3 || w.startsWith("#")) w else w.removeSuffix("'s").removeSuffix("ing").removeSuffix("ed").removeSuffix("es").removeSuffix("s").removeSuffix("e").let { if (it.length < 3) w else it }

        private val wish = Regex("^.*?\\b((can|could|may) (i|we) (please )?(have|get|order)|(i|we)( would|'d) (also |really )?like( to have| to order)?|(i|we)('ll| will) (have|take)|(i|we) (want|need)|give (me|us)|do you have)\\b", RegexOption.IGNORE_CASE)
        private val telling = Regex("^((yes|no|well|oh|and|but|so|sorry|okay|hello|hi) )*(i|i'm|i've|we|we're|we've|you|you're|he|he's|she|she's|it|it's|they|they're|my|his|her|our|their|this|that|that's|there|there's|thank|thanks)\\b")
        private val joint = Regex("\\s*,\\s*(?:and\\s+)?|\\s+and\\s+", RegexOption.IGNORE_CASE)
        private val polite = Regex("(please|thanks|thank you|sir|madam)[.!?]*", RegexOption.IGNORE_CASE)
        private val clause = Regex("^(i|you|we|they|he|she|it|that's|this|there|then|can|could|may|is|are|do|does|did|will|would|how|what|where|when|who|why|if|to)\\b", RegexOption.IGNORE_CASE)
        private val ends = Regex("(?<=[.!?])\\s+")
        private val whitespace = Regex("\\s+")
        private const val HELPERS = "is|are|was|were|do|does|did|can|could|will|would|should|have|has|isn't|aren't|wasn't|don't|doesn't|didn't|can't|won't"
        private const val PEOPLE = "i|me|we|us|you|they|he|she|it|my|your|the|people"

        /**
         * A question by the order of its words, for when the recogniser did not write the mark. "When I was a child",
         * "what scares me is…" and "do one small thing every day" begin like questions and tell something.
         */
        private val question = Regex(
            "^((so|and|but|okay|sorry|hello|hi|excuse me|please) )*(" +
                "(how|what) about\\b|why not\\b|what happen(ed|s)\\b|who (?!($PEOPLE)\\b)\\w+|" +
                "(what|where|when|how|which|why|who)('s|'re)\\b|" +
                "(what|where|when|how|which|why|who) ((?!($PEOPLE|$HELPERS)\\b)[\\w']+ ){0,3}($HELPERS)\\b|" +
                "(do|does|did) ($PEOPLE|his|her|their|this|that|these|those|any|anybody|anyone|somebody)\\b|" +
                "(is|are|was|were|would|will|should|can|could) \\w+|(have|has|isn't|aren't|don't|doesn't|didn't|can't|won't) ($PEOPLE)\\b)",
        )
        /** "Where can I buy an umbrella?" wants to know, and "of course" is no answer to it. */
        private val open = Regex("^((so|and|but|okay|sorry|hello|hi|excuse me|please) )*(where|when|why|who|which|what|how)( \\w+){0,3} (can|could|may) (i|we|you)\\b")
        private val knowing = Regex("\\b(tell me|(want|like|need) to know|(can|could|may) i (know|ask))\\b")
        private val request = Regex("\\b((can|could|may) (i|we|you|somebody|someone|anybody)|(i'd|i would|we'd) like|i (want|need)|give me)\\b")
        private val denial = Regex("\\b(not|no|never|nothing|without|\\w+n't)\\b")
        private val same = listOf(
            "all together|altogether|in total|in all" to "",
            "how much time|how long|how many (?:minutes|hours|days)" to "#long",
            "how much (?:is|are|does|do|will|would|for)|(?:the )?(?:price|prices|cost|costs|expensive|cheap)|how much" to "#price",
            "how old" to "#age", "how far" to "#far",
            "bathroom|toilet|restroom" to "#toilet", "wi-?fi|wi fi|internet|password" to "#internet",
            "luggage|baggage|suitcase|suitcases|bags|bag" to "#bag", "money back|refund" to "#refund", "holiday|holidays|vacation" to "#holiday",
            "reservation|reserved|booking|booked|book a" to "#booking", "photo|photos|picture|pictures" to "#photo",
        ).map { Regex("(?<= )(?:${it.first})(?= )") to it.second }

        /** Read after [same] has put its marks, the most telling first. */
        private val wanted = listOf(
            "#long" to Want.TIME, "#price" to Want.PRICE, "#age" to Want.AGE, "#far" to Want.DISTANCE, "how many" to Want.NUMBER,
            "when|what time|(?:what|which) day" to Want.MOMENT, "where" to Want.PLACE, "who|who's|whose" to Want.PERSON, "why" to Want.REASON, "what|what's|which|how" to Want.THING,
        ).map { Regex("(?<= )(?:${it.first})(?= )") to it.second }

        /** Words that say nothing about the subject. */
        private val empty = ("the a an and or but so to of in on at for with from by as is are was were be been am do does did have has had can could will would should shall may might must " +
            "i you he she it we they me him her us them my your his our their this that these those there here what where when why how who which not no yes very really just please thank thanks okay " +
            "i'm you're he's she's it's we're they're i've i'd i'll don't doesn't didn't can't won't isn't aren't wasn't let's that's there's what's want need like know think tell say get go going gonna take come make made put let now some any much many " +
            "lot too also well oh hello hi hey sorry excuse if then than about something someone somebody ask explain describe give").split(' ').toSet()
    }
}
