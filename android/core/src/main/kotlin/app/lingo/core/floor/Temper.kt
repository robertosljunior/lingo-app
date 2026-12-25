package app.lingo.core.floor

import app.lingo.core.people.Person

/**
 * How somebody is in a talk, 0 to 1. It decides what they reach for first, never what is true: the same plan is good news for one
 * and a list of questions for another, and both speak of the same plan.
 */
data class Temper(
    /** Speaks up before being asked, and sometimes before the other has finished. */
    val eager: Float = 0.5f,
    /** Sees what could go wrong. */
    val doubting: Float = 0.3f,
    /** Laughs easily. */
    val merry: Float = 0.5f,
    /** Wants the details; whoever does not, sums up. */
    val detail: Float = 0.5f,
    /** Shows that they are listening. */
    val warm: Float = 0.5f,
) {
    companion object {
        /** From what is written about them: see the job, the style and the persona of each one in People. */
        private val all = mapOf(
            "grace" to Temper(eager = 0.3f, doubting = 0.2f, merry = 0.6f, detail = 0.4f, warm = 0.9f), "marcus" to Temper(eager = 0.8f, doubting = 0.1f, merry = 0.7f, detail = 0.3f, warm = 0.7f),
            "olivia" to Temper(eager = 0.4f, doubting = 0.6f, merry = 0.5f, detail = 0.9f, warm = 0.5f), "tom" to Temper(eager = 0.6f, doubting = 0.4f, merry = 0.8f, detail = 0.2f, warm = 0.5f),
            "aoife" to Temper(eager = 0.8f, doubting = 0.2f, merry = 0.8f, detail = 0.5f, warm = 0.9f), "isla" to Temper(eager = 0.2f, doubting = 0.5f, merry = 0.4f, detail = 0.6f, warm = 0.5f),
            "priya" to Temper(eager = 0.4f, doubting = 0.6f, merry = 0.3f, detail = 0.9f, warm = 0.6f), "arjun" to Temper(eager = 0.4f, doubting = 0.5f, merry = 0.5f, detail = 0.9f, warm = 0.7f),
            "lindiwe" to Temper(eager = 0.4f, doubting = 0.4f, merry = 0.5f, detail = 0.6f, warm = 0.8f), "mei" to Temper(eager = 0.9f, doubting = 0.3f, merry = 0.8f, detail = 0.4f, warm = 0.4f),
            "sofia" to Temper(eager = 0.8f, doubting = 0.1f, merry = 0.7f, detail = 0.2f, warm = 0.8f), "leila" to Temper(eager = 0.2f, doubting = 0.6f, merry = 0.4f, detail = 0.7f, warm = 0.5f),
            "elena" to Temper(eager = 0.6f, doubting = 0.6f, merry = 0.6f, detail = 0.3f, warm = 0.9f), "amina" to Temper(eager = 0.7f, doubting = 0.3f, merry = 0.8f, detail = 0.7f, warm = 0.6f),
            "dorothy" to Temper(eager = 0.4f, doubting = 0.7f, merry = 0.7f, detail = 0.4f, warm = 0.7f),
            "zoe" to Temper(eager = 0.9f, doubting = 0.3f, merry = 0.8f, detail = 0.7f, warm = 0.5f), "noah" to Temper(eager = 0.4f, doubting = 0.5f, merry = 0.7f, detail = 0.6f, warm = 0.4f),
            "lily" to Temper(eager = 0.4f, doubting = 0.5f, merry = 0.5f, detail = 1f, warm = 0.6f), "rohan" to Temper(eager = 0.8f, doubting = 0.2f, merry = 0.9f, detail = 0.4f, warm = 0.4f),
            "camila" to Temper(eager = 0.9f, doubting = 0.1f, merry = 0.9f, detail = 0.2f, warm = 0.8f),
        )

        fun of(id: String): Temper = all[id] ?: Temper()

        /** The same in words, for a language model: who doubts, who speaks up, who wants to know exactly. Only what sets them apart. */
        fun told(people: List<Person>): String {
            fun one(what: (Temper) -> Float, least: Float, says: String): String? = people.maxByOrNull { what(of(it.id)) }?.takeIf { what(of(it.id)) >= least }?.let { "${it.name} $says" }
            return listOfNotNull(one({ it.doubting }, 0.4f, "is the one who has a doubt, and says which."), one({ it.eager }, 0.6f, "speaks up first."), one({ it.detail }, 0.7f, "wants to know exactly.")).joinToString(" ")
        }
    }
}
