package app.lingo.core.learning

import app.lingo.core.people.Accent
import app.lingo.core.people.People
import app.lingo.core.scenario.Scenario
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** What the learner did on one day. */
@Serializable
data class DayActivity(val epochDay: Long, val xp: Int = 0, val speakingSeconds: Int = 0, val calls: Int = 0, val lessons: Int = 0)

/** Totals behind ranks and badges. */
data class PlayerStats(
    val xp: Int, val streak: Int, val bestStreak: Int, val speakingSeconds: Int, val calls: Int, val lessons: Int, val accentsMet: Set<Accent>, val peopleMet: Set<String>,
    val skillsMastered: Int, val perfectSentences: Int, val advancedSentences: Int,
    /** Calls with two or more people. */
    val groups: Int = 0,
)

/** Ranks reward time spent speaking, not being right: mistakes are how the app learns what to teach. */
enum class Rank(val title: String, val fromXp: Int) {
    TOURIST("Turista", 0), BACKPACKER("Mochileiro", 300), TRAVELLER("Viajante", 900), EXPLORER("Explorador", 2000), NEIGHBOUR("Vizinho", 4000),
    LOCAL("Da casa", 7000), STORYTELLER("Contador de histórias", 11000), AMBASSADOR("Embaixador", 17000), CITIZEN("Cidadão do mundo", 26000);

    companion object {
        fun of(xp: Int): Rank = entries.last { xp >= it.fromXp }
        fun next(xp: Int): Rank? = entries.firstOrNull { it.fromXp > xp }

        /** Progress to the next rank, 0..1. */
        fun progress(xp: Int): Float {
            val a = of(xp)
            val b = next(xp) ?: return 1f
            return (xp - a.fromXp) / (b.fromXp - a.fromXp).toFloat()
        }
    }
}

object Xp {
    fun forCall(speakingSeconds: Int, turns: Int, goalsDone: Int, advanced: Boolean): Int {
        val base = 20 + minOf(speakingSeconds, 600) / 4 + minOf(turns, 30) * 2 + goalsDone * 15
        return if (advanced) base * 5 / 4 else base
    }

    fun forLesson(steps: Int, averageScore: Int): Int = 10 + steps * 4 + averageScore / 5
    fun forReview(items: Int): Int = items * 3
}

class Badge(val id: String, val title: String, val hint: String, private val test: (PlayerStats) -> Boolean) {
    fun earned(s: PlayerStats) = test(s)
}

object Badges {
    val all = listOf(
        Badge("first-call", "Alô, mundo", "Faça sua primeira ligação") { it.calls >= 1 },
        Badge("calls-10", "Linha ocupada", "Faça 10 ligações") { it.calls >= 10 },
        Badge("calls-50", "Central telefônica", "Faça 50 ligações") { it.calls >= 50 },
        Badge("streak-3", "Pegou o ritmo", "Pratique 3 dias seguidos") { it.bestStreak >= 3 },
        Badge("streak-7", "Semana cheia", "Pratique 7 dias seguidos") { it.bestStreak >= 7 },
        Badge("streak-30", "Mês inteiro", "Pratique 30 dias seguidos") { it.bestStreak >= 30 },
        Badge("talk-10m", "Soltou a língua", "Fale 10 minutos no total") { it.speakingSeconds >= 600 },
        Badge("talk-1h", "Uma hora de voz", "Fale 1 hora no total") { it.speakingSeconds >= 3600 },
        Badge("talk-5h", "Papo sem fim", "Fale 5 horas no total") { it.speakingSeconds >= 18000 },
        Badge("accents", "Bom ouvido", "Converse com todos os sotaques") { s -> People.cast.map { it.accent }.all { it in s.accentsMet } },
        Badge("people", "Agenda completa", "Converse com todo mundo") { s -> People.cast.all { it.id in s.peopleMet } },
        Badge("people-10", "Dez amigos", "Converse com 10 pessoas") { it.peopleMet.size >= 10 },
        Badge("group-1", "Roda de conversa", "Entre numa ligação em grupo") { it.groups >= 1 },
        Badge("group-10", "Alma da festa", "Faça 10 ligações em grupo") { it.groups >= 10 },
        Badge("skill-1", "Um a menos", "Domine 1 habilidade") { it.skillsMastered >= 1 },
        Badge("skill-10", "Colecionador", "Domine 10 habilidades") { it.skillsMastered >= 10 },
        Badge("perfect-20", "Na mosca", "20 frases acima de 90") { it.perfectSentences >= 20 },
        Badge("advanced-50", "Régua dura", "50 frases no modo avançado") { it.advancedSentences >= 50 },
    )
}

object Streak {
    fun today(now: Long, zone: ZoneId): Long = Instant.ofEpochMilli(now).atZone(zone).toLocalDate().toEpochDay()

    /** Days in a row up to today; a streak survives until the end of the day after the last practice. */
    fun current(days: Collection<Long>, today: Long): Int {
        val s = days.toSet()
        var d = if (today in s) today else today - 1
        var n = 0
        while (d in s) {
            n++
            d--
        }
        return n
    }

    fun best(days: Collection<Long>): Int {
        var best = 0
        var run = 0
        var last = Long.MIN_VALUE
        for (d in days.toSortedSet()) {
            run = if (d == last + 1) run + 1 else 1
            best = maxOf(best, run)
            last = d
        }
        return best
    }

    fun week(today: Long): List<LocalDate> = LocalDate.ofEpochDay(today).let { t -> (6 downTo 0).map { t.minusDays(it.toLong()) } }
}

/** Today's suggestions. The learner can always ignore them and just call somebody. */
sealed interface PlanItem {
    val minutes: Int

    data class Call(val scenario: Scenario) : PlanItem {
        override val minutes = 6
    }

    data class Lesson(val skill: Skill, val moduleId: String?, val slips: Int) : PlanItem {
        override val minutes = 5
    }

    data class Review(val due: Int) : PlanItem {
        override val minutes = ((due + 2) / 3).coerceIn(1, 5)
    }
}

object DayPlanner {
    /**
     * Something to say today, something that went wrong lately and what is about to be forgotten,
     * within the time the learner chose.
     *
     * @param unheard something that is worth a lesson although the app cannot hear it go wrong: it comes last, and only where there is room
     */
    fun plan(minutesGoal: Int, call: Scenario, needs: List<LearnerModel.Need>, openModules: Map<String, String>, due: Int, firstTime: Boolean, unheard: Skill? = null): List<PlanItem> {
        val out = ArrayList<PlanItem>()
        if (due >= 3) out += PlanItem.Review(minOf(due, 12))
        out += PlanItem.Call(call)
        if (firstTime) return out
        var left = minutesGoal - out.sumOf { it.minutes }
        for (n in needs) {
            if (left <= 0 && out.any { it is PlanItem.Lesson }) break
            if (out.count { it is PlanItem.Lesson } >= 3) break
            out += PlanItem.Lesson(n.skill, openModules[n.skill.id], n.state.slips)
            left -= 5
        }
        if (unheard != null && (left > 0 || out.none { it is PlanItem.Lesson }) && out.none { it is PlanItem.Lesson && it.skill.id == unheard.id } && out.count { it is PlanItem.Lesson } < 3) out += PlanItem.Lesson(unheard, openModules[unheard.id], 0)
        return out
    }
}
