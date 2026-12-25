package app.lingo.core.talk

import app.lingo.core.scenario.Join
import app.lingo.core.speech.SpokenText

/** What somebody said in this turn, as it is written on the screen. @param aside a few words beside what another one is telling, see [Aside] */
data class Caption(val who: String, val text: String, val aside: Boolean = false)

/** "Mm-hmm.", "No way!": words that show that somebody is there and takes the floor from nobody. */
object Aside {
    /** Whoever says no more than this at the same time as somebody else is not telling anything. */
    private const val FEW = 4

    private val sounds = ("mm hm hmm mhm uh huh yeah yes yep no nope right okay oh ooh ah aah aww wow nice sure exactly true really great cool good perfect lovely totally absolutely ha haha hey bravo please sorry thanks").split(' ').toSet()

    /** @param join how it meets the line before it. A question that cuts in wants an answer, unless it is a "me?" or a "why not?" */
    fun of(text: String, join: Join): Boolean {
        val words = SpokenText.words(text)
        return when {
            words.size <= 3 && words.all { it in sounds } -> true
            join == Join.AFTER -> false
            '?' in text -> words.size <= 2
            else -> words.size <= FEW
        }
    }
}

/**
 * Where the words of a call stand: one line for each person, always the same one, and one of them is the line of whoever has the
 * floor. An aside stands in the line of the one who said it. It takes the floor from nobody, and the text that it fell into goes on
 * growing where it was.
 */
class CaptionLines private constructor(/** One for each person, in the order they sit; null while they have said nothing in this turn. */ val lines: List<Caption?>, /** Who has the floor; null before anybody has spoken. */ val main: Int?) {
    val holder: Caption? get() = main?.let { lines[it] }

    companion object {
        /** @param said everything that was said in this turn, in its order; @param people the names, in the order they sit */
        fun of(said: List<Caption>, people: List<String>): CaptionLines {
            // Only asides so far: nobody is there from whom the floor could be taken.
            val last = said.indexOfLast { !it.aside }.let { if (it < 0) said.lastIndex else it }
            val who = said.getOrNull(last)?.who ?: return CaptionLines(people.map { null }, null)
            val text = ArrayDeque(listOf(said[last].text))
            for (c in said.subList(0, last).asReversed()) if (!c.aside) if (c.who == who) text.addFirst(c.text) else break
            return CaptionLines(people.map { p -> if (p == who) Caption(p, text.joinToString(" ")) else said.lastOrNull { it.who == p } }, people.indexOf(who).takeIf { it >= 0 })
        }
    }
}
