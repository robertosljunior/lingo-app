package app.lingo.core.speech

import app.lingo.core.grammar.Verbs

/**
 * Two words that melt into one in everyday speech: "want to" becomes "wanna". The whole app uses this
 * one list: what is shown, what is accepted as well said, and what the voices say. "I'm going to call"
 * may be "gonna"; "I'm going to Lisbon" never is, so each pair knows where it happens. When nobody can
 * tell, the written form stays: not teaching a reduction is better than teaching a wrong one.
 */
class Reduction private constructor(
    val long: String, val short: String,
    /** What each of the two words turns into. */
    val first: List<Pronunciation>, val second: List<Pronunciation>,
    private val fits: (before: String?, after: String?, then: String?) -> Boolean,
) {
    companion object {
        /** @param words the sentence, in lower case with straight apostrophes; [i] is the first of the two words */
        fun at(words: List<String>, i: Int): Reduction? {
            val b = words.getOrNull(i + 1) ?: return null
            val r = all["${words[i]} $b"] ?: return null
            return r.takeIf { it.fits(words.getOrNull(i - 1), words.getOrNull(i + 2), words.getOrNull(i + 3)) }
        }

        private fun p(vararg s: String) = s.map(Lexicon::pronunciation)

        /** Places that are also verbs: only what follows tells "I'm going to work" from "I'm going to work on it". */
        private val placeOrVerb = setOf("work", "dance", "practice", "rest", "lunch", "bed", "shop", "park", "camp", "study", "sleep", "church", "school", "town", "market")
        private val afterVerb = setOf("on", "with", "hard", "harder", "for", "as", "out", "it", "this", "that", "together", "there", "here", "more", "less", "all", "late", "well", "better", "again", "a", "an", "the", "my", "your", "you", "me", "tonight")

        /** A plan needs a verb: "to eat", not "to the beach" and not "to Lisbon". */
        private fun action(w: String?, then: String?): Boolean = w != null && when {
            w in placeOrVerb -> then in afterVerb
            else -> Verbs.isKnown(w) && Verbs.base(w) == w
        }

        private val list = listOf(
            Reduction("going to", "gonna", p("G AH0 N", "G AO1 N", "G OW1 N"), p("AH0", "T AH0")) { _, w, then -> action(w, then) },
            // "If you want to" may end the sentence, and is still "wanna".
            Reduction("want to", "wanna", p("W AA1 N", "W AH1 N"), p("AH0", "T AH0")) { _, w, then -> w == null || action(w, then) },
            Reduction("got to", "gotta", p("G AA1 D", "G AA1 T"), p("AH0")) { _, w, then -> action(w, then) && !(w == "do" && then == "with") },
            Reduction("have to", "hafta", p("HH AE1 F"), p("T AH0", "AH0")) { _, w, then -> w == null || action(w, then) },
            Reduction("has to", "hasta", p("HH AE1 S"), p("T AH0", "AH0")) { _, w, then -> w == null || action(w, then) },
            Reduction("let me", "lemme", p("L EH1"), p("M IY0")) { _, w, _ -> w != null },
            Reduction("give me", "gimme", p("G IH1"), p("M IY0")) { _, w, _ -> w != null },
            // "Kind of tired", but "a kind of bird" and "what kind of music" keep their shape on paper.
            Reduction("kind of", "kinda", p("K AY1 N", "K AY1 N D"), p("AH0")) { b, w, _ -> w != null && w !in setOf("you", "him", "her", "them", "us", "me") && b !in setOf("a", "the", "what", "this", "that", "some", "any", "every", "one", "another", "which", "each", "no") },
            Reduction("out of", "outta", p("AW1 D", "AW1 T"), p("AH0")) { _, w, _ -> w != null },
            Reduction("lot of", "lotta", p("L AA1 D", "L AA1 T"), p("AH0")) { b, w, _ -> w != null && b == "a" },
            Reduction("don't know", "dunno", p("D AH0", "D OW1 N"), p("N OW1")) { b, _, _ -> b == "i" },
        )
        private val all = list.associateBy { it.long }

        val shorts: Map<String, String> = list.associate { it.short to it.long }

        /** How "gonna" and "kinda" sound when they are written like that: the two halves together. The dictionary has one way for each, and for some not the usual one. */
        val spoken: Map<String, List<Pronunciation>> by lazy { list.associate { r -> r.short to r.first.flatMap { a -> r.second.map { b -> Pronunciation(a.sounds + b.sounds) } } } }
    }
}
