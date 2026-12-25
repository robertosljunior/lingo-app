package app.lingo.core.floor

import app.lingo.core.scenario.Denial
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Gist

/**
 * A language model says the lines of a scene in its own words, and leaves things out. What a written line does to an idea counts only
 * if it can still be heard in there: nobody has proposed what was not said, and nobody has asked it.
 */
class Retold(written: List<Cue>) {
    private val claims = written.flatMap { c -> c.claims.map { it to c.text } }.toMutableList()
    private val questions = written.mapNotNull { it.question }.toMutableList()

    /** [c], as the model wrote it, with what it still says and asks of the written lines. */
    fun of(c: Cue): Cue {
        if (c.who == null || c.text.isEmpty() || claims.isEmpty() && questions.isEmpty()) return c
        val clauses = Denial.clauses(c.text)
        val kept = claims.filter { (claim, line) -> says(claim, line, clauses) }
        claims.removeAll(kept)
        val q = if ('?' in c.text) questions.firstOrNull { asks(c.text, it.text) } else null
        q?.let(questions::remove)
        return if (kept.isEmpty() && q == null) c else c.copy(claims = kept.map { it.first }, question = q, asks = if (q == null) c.asks else LEARNER)
    }

    private fun says(claim: Claim, line: String, clauses: List<String>): Boolean {
        val (needs, share) = when (claim) {
            // "We could take a cabin by the lake" is how somebody proposes to go away for four days there: then it is the line that has to be heard again.
            is Proposes -> stems(claim.what).let { what -> if (stems(line).let { l -> what.count { it in l } } >= what.size * MOST) what to MOST else stems(line) to HALF }
            is Settles -> stems(claim.value) to 1.0
            is Decides, is Closes -> stems(line) to HALF
        }
        if (needs.isEmpty()) return false
        val about = clauses.filter { x -> stems(x).any { it in needs } }
        if (about.flatMap(::stems).toSet().count { it in needs } < needs.size * share) return false
        // "Let's not start with one store" is the same words and another plan.
        val no = about.any(Denial::of)
        return when (claim) {
            is Proposes -> no != claim.yes
            is Decides -> no != claim.yes
            else -> !no
        }
    }

    /**
     * The learner may answer in other words as well, so it is enough that both want to know the same kind of thing: a day, a place. "A fridge? Really?" and "do you
     * like salt?" want a yes or a no as well, and are another question all the same.
     */
    private fun asks(text: String, written: String): Boolean = Gist.sentences(text).filter { it.endsWith("?") }.any { s -> same(s, written) || SpokenText.words(s).size > 2 && stems(s).any { it in stems(written) } || Gist.of(s).let { g -> g.asks == true && g.precise && g.asksLike(Gist.of(written)) } }

    /** "Should I say yes?" has no word that stands for a thing, and is the same question all the same. */
    private fun same(asked: String, written: String): Boolean {
        fun words(t: String) = SpokenText.words(t.replace("{name}", "")).map { it.lowercase() }.toSet()
        val a = words(asked)
        return Gist.sentences(written).filter { it.endsWith("?") }.any { w -> words(w).let { b -> a.count { it in b } >= maxOf(a.size - 1, b.size, 2) * MOST } }
    }

    private fun stems(text: String): Set<String> = Gist.content(SpokenText.words(text.replace("{name}", "")).joinToString(" ") { it.lowercase() }).map(Gist::stem).toSet()

    private companion object {
        const val MOST = 0.6
        const val HALF = 0.5
    }
}
