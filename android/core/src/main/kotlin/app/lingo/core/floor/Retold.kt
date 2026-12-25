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
            is Proposes -> stems(claim.what) to MOST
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

    /** The learner may answer in other words as well, so it is enough that both want to know the same kind of thing. */
    private fun asks(text: String, written: String): Boolean = Gist.sentences(text).filter { it.endsWith("?") }.any { s -> stems(s).any { it in stems(written) } || Gist.of(s).let { g -> g.asks == true && g.asksLike(Gist.of(written)) } }

    private fun stems(text: String): Set<String> = Gist.content(SpokenText.words(text).joinToString(" ") { it.lowercase() }).map(Gist::stem).toSet()

    private companion object {
        const val MOST = 0.6
        const val HALF = 0.5
    }
}
