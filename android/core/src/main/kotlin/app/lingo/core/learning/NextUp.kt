package app.lingo.core.learning

/**
 * Something that was left in the middle.
 *
 * @param id of the lesson, or of the call; @param left how many answers are still to come: without any there is nothing to go on with
 * @param share how much of it is done, 0..1
 */
data class Begun(val kind: Kind, val id: String, val title: String, val left: Int, val share: Float, val leftAt: Long) {
    enum class Kind { LESSON, CALL }
}

/**
 * What the first screen puts in front: one thing, always found in the same order. First what was left in the middle, then what is
 * due to be said again, and only then something new. What is not in front stays below it, in the same order.
 */
sealed interface NextUp {
    data class GoOn(val what: Begun) : NextUp
    data class Review(val due: Int) : NextUp
    data object New : NextUp

    companion object {
        /** After a week nobody remembers what it was about: it stays among the lessons, and is in nobody's way. */
        const val FRESH = 7 * 86_400_000L

        /** Everything that waits for one learner, the first thing first. There is always something new. */
        fun of(begun: List<Begun>, due: Int, now: Long): List<NextUp> = buildList {
            begun.filter { it.left > 0 && now - it.leftAt < FRESH }.sortedByDescending { it.leftAt }.forEach { add(GoOn(it)) }
            if (due > 0) add(Review(due))
            add(New)
        }

        /** How many answers a lesson still asks for from step [next] on. An idea to read and the call at the end ask for none. */
        fun answersLeft(m: LearningModule, next: Int): Int = m.steps.drop(next.coerceAtLeast(0)).count { it.kind != StepKind.LEARN && it.kind != StepKind.MINI_CALL }

        /** "falta uma resposta", "faltam duas respostas", "faltam 5 respostas". */
        fun missing(n: Int, one: String = "resposta", many: String = "respostas", feminine: Boolean = true): String = when (n) {
            1 -> "falta ${if (feminine) "uma" else "um"} $one"
            2 -> "faltam ${if (feminine) "duas" else "dois"} $many"
            else -> "faltam $n $many"
        }
    }
}
