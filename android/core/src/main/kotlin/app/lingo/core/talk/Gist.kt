package app.lingo.core.talk

import app.lingo.core.speech.SpokenText

/**
 * What a sentence is about, from its words alone: enough to tell a question about the price from one
 * about the weather, and never sure of more than that. "What does it cost?" and "How much is it?" have
 * no word in common, so the commonest ways to ask the same thing count as one word.
 */
class Gist private constructor(val about: Set<String>, /** Null for a request, which can be said both ways: "Could I have…?", "I'd like…". */ val asks: Boolean?, val denies: Boolean) {

    /** How much of what [example] is about is here, 0..1; 0 when one asks and the other tells, or one denies what the other says. */
    fun like(example: Gist): Double {
        if (example.about.isEmpty() || about.isEmpty() || denies != example.denies) return 0.0
        if (asks != null && example.asks != null && asks != example.asks) return 0.0
        val shared = about.count { it in example.about }
        // One word of many in common is a coincidence; the only word there is, is not.
        return when {
            shared == 0 -> 0.0
            shared > 1 -> shared / minOf(example.about.size, about.size).toDouble()
            example.about.size == 1 -> if (about.size == 1) 1.0 else if (about.size == 2) 0.6 else 0.4
            else -> if (about.size == 1) 0.5 else 0.4
        }
    }

    companion object {
        /** Each sentence on its own: "Yes, for two nights. Is breakfast included?" does two things. */
        fun sentences(text: String): List<String> = text.split(ends).map { it.trim() }.filter { it.isNotEmpty() }

        fun of(text: String): Gist {
            var s = " " + SpokenText.words(text).joinToString(" ") { it.lowercase() } + " "
            val asks = if (knowing.containsMatchIn(s)) true else if (request.containsMatchIn(s)) null else text.trim().endsWith("?") || question.containsMatchIn(s.trim())
            val denies = denial.containsMatchIn(s)
            for ((pattern, idea) in same) s = pattern.replace(s, " $idea ")
            return Gist(s.trim().split(whitespace).filter { it.length > 1 && it !in empty }.map(::stem).toSet(), asks, denies)
        }

        fun stem(w: String): String = if (w.length <= 3 || w.startsWith("#")) w else w.removeSuffix("'s").removeSuffix("ing").removeSuffix("ed").removeSuffix("es").removeSuffix("s").removeSuffix("e").let { if (it.length < 3) w else it }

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
        private val knowing = Regex("\\b(tell me|(want|like|need) to know|(can|could|may) i (know|ask))\\b")
        private val request = Regex("\\b((can|could|may) (i|we|you)|(i'd|i would|we'd) like|i (want|need)|give me)\\b")
        private val denial = Regex("\\b(not|no|never|nothing|without|\\w+n't)\\b")
        private val same = listOf(
            "how much time|how long|how many (?:minutes|hours|days)" to "#long",
            "how much (?:is|are|does|do|will|would|for)|(?:the )?(?:price|prices|cost|costs|expensive|cheap)|how much" to "#price",
            "how old" to "#age", "how far" to "#far",
            "bathroom|toilet|restroom" to "#toilet", "wi-?fi|wi fi|internet|password" to "#internet",
            "luggage|baggage|suitcase|suitcases|bags|bag" to "#bag", "money back|refund" to "#refund", "holiday|holidays|vacation" to "#holiday",
            "reservation|reserved|booking|booked|book a" to "#booking", "photo|photos|picture|pictures" to "#photo",
        ).map { Regex("(?<= )(?:${it.first})(?= )") to it.second }

        /** Words that say nothing about the subject. */
        private val empty = ("the a an and or but so to of in on at for with from by as is are was were be been am do does did have has had can could will would should shall may might must " +
            "i you he she it we they me him her us them my your his our their this that these those there here what where when why how who which not no yes very really just please thank thanks okay " +
            "i'm you're he's she's it's we're they're i've i'd i'll don't doesn't didn't can't won't isn't aren't wasn't let's that's there's what's want need like know think tell say get go some any much many " +
            "lot too also well oh hello hi hey sorry excuse if then than about something someone somebody ask explain describe give").split(' ').toSet()
    }
}
