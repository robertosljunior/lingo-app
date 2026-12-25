package app.lingo.core.learning

import java.time.Instant
import java.time.ZoneId

/**
 * One week of a learner, told from what was really said: what used to go wrong and comes out well now, and what went wrong on
 * more than one day. A handful of words proves nothing, so with little to go by both lists are empty.
 */
class WeekReview(val better: List<Better>, val again: List<Again>) {
    /** @param before and @param now how often it went well, 0..1 */
    class Better(val skill: Skill, val before: Double, val now: Double, /** Something said right this week. */ val example: String?, /** The last time it went wrong before that. */ val was: String? = null)

    class Again(val skill: Skill, val slips: Int, val days: Int, val said: String?, val better: String?, val sentence: String?)

    companion object {
        private const val ENOUGH = 6

        /** @param zone where the learner lives: one evening is one day there, also when midnight in London lies in the middle of it */
        fun of(evidence: List<Evidence>, now: Long, zone: ZoneId = ZoneId.systemDefault()): WeekReview {
            // The same seven days that the columns above it show: whole days, today with them, however long they were.
            val today = Streak.today(now, zone)
            fun ago(e: Evidence) = today - Streak.today(e.atMillis, zone)
            val spoken = evidence.filter { it.setting != Setting.LISTENING && it.weight >= 0.3 && Skills[it.skillId] != null }.groupBy { it.skillId }
            val better = ArrayList<Pair<Double, Better>>()
            val again = ArrayList<Pair<Double, Again>>()
            for ((id, all) in spoken) {
                val skill = Skills[id]!!
                val week = all.filter { ago(it) in 0..6 }
                val past = all.filter { ago(it) in 7..34 }
                fun share(e: List<Evidence>) = e.sumOf { it.weight * it.outcome } / e.sumOf { it.weight }
                fun days(e: List<Evidence>) = e.map { Instant.ofEpochMilli(it.atMillis).atZone(zone).toLocalDate() }.distinct().size
                if (week.size >= ENOUGH && past.size >= ENOUGH && days(week) >= 2) {
                    val (a, b) = share(past) to share(week)
                    if (a < 0.75 && b >= a + 0.15) better += (b - a) * skill.impact to Better(
                        skill, a, b, week.filter { it.outcome >= 0.8 }.maxByOrNull { it.atMillis }?.let { it.sentence ?: it.said },
                        // For grammar the words that were said are the mistake; for a sound it is the sentence with the word in it.
                        past.filter { it.outcome < 0.5 && it.said != null }.maxByOrNull { it.atMillis }?.let { e -> if (skill.area == SkillArea.GRAMMAR) e.said else e.sentence ?: e.said },
                    )
                }
                val slips = week.filter { it.outcome < 0.5 }
                if (slips.size >= 3 && days(slips) >= 2) {
                    val e = slips.sortedByDescending { it.atMillis }.let { s -> s.firstOrNull { it.better != null || it.sentence != null } ?: s.first() }
                    again += slips.sumOf { it.weight } * skill.impact to Again(skill, slips.size, days(slips), e.said, e.better, e.sentence)
                }
            }
            val won = better.sortedByDescending { it.first }.map { it.second }.take(2)
            // The same thing cannot have been won and lost: then it is on its way, and that is the good news.
            return WeekReview(won, again.sortedByDescending { it.first }.map { it.second }.filter { a -> won.none { it.skill === a.skill } }.take(2))
        }
    }
}
