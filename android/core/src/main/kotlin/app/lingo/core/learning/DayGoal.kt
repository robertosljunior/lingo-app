package app.lingo.core.learning

/**
 * What a learner has set out to do each day. They choose minutes with the app; what can be counted is their own voice, and in a talk
 * between two people and in a lesson that is a bit less than half of the time.
 */
object DayGoal {
    private const val OWN_VOICE = 0.4

    fun speakingMs(minutesPerDay: Int): Long = (minutesPerDay * 60_000 * OWN_VOICE).toLong()

    /** Whole minutes of one's own voice, at least one. */
    fun speakingMinutes(minutesPerDay: Int): Int = (speakingMs(minutesPerDay) / 60_000).toInt().coerceAtLeast(1)

    /** On how many of the seven days up to [today] the goal was reached. @param spoken milliseconds for each day of the calendar */
    fun reached(spoken: Map<Long, Long>, minutesPerDay: Int, today: Long): Int = (today - 6..today).count { (spoken[it] ?: 0) >= speakingMs(minutesPerDay) }
}

/** A sentence that came back in a review. @param afterDays since it was said the last time; 0 when it had never come back before */
@kotlinx.serialization.Serializable
data class CameBack(val text: String, val score: Int, val afterDays: Int = 0) {
    /** Remembered, and not read from the screen: see [Memory.recallFrom], where a sentence that was read never comes this far. */
    val remembered: Boolean get() = Memory.recallFrom(score) >= Recall.GOOD

    companion object {
        /** What is worth telling at the end of a week: what was still there after the longest time. */
        fun best(all: List<CameBack>, count: Int = 2): List<CameBack> = all.filter { it.remembered }.sortedByDescending { it.afterDays }.distinctBy { it.text }.take(count)
    }
}

/** What comes back next: on which day, how many, and the first of them. */
data class Coming(val epochDay: Long, val count: Int, val first: String) {
    companion object {
        /** @param due day of the calendar and text of everything that is not due yet, the soonest first */
        fun of(due: List<Pair<Long, String>>): Coming? = due.minByOrNull { it.first }?.let { (day, text) -> Coming(day, due.count { it.first == day }, text) }
    }
}
