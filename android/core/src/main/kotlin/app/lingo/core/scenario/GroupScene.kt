package app.lingo.core.scenario

import app.lingo.core.people.People
import app.lingo.core.people.Person
import kotlin.random.Random

/** How a line meets the one before it. People on a group call do not wait for each other politely. */
enum class Join { /** After it. */ AFTER, /** Cuts into its last words. */ OVER, /** At the same time. */ WITH }

/** A line as written, before anybody plays it. [who] is A, B or C; * is everybody and ! is a sound. */
data class ScriptLine(val who: Char, val join: Join, val laugh: Boolean, val text: String) {
    companion object {
        private val form = Regex("^([ABC*])\\s*([:~=])\\s*(\\[laughs?])?\\s*(.*)$", RegexOption.IGNORE_CASE)

        fun parse(raw: String): ScriptLine {
            if (raw.startsWith("!")) return ScriptLine('!', Join.WITH, false, raw.drop(1).trim())
            val m = requireNotNull(form.matchEntire(raw.trim())) { "bad line: $raw" }
            val join = when (m.groupValues[2]) {
                "~" -> Join.OVER
                "=" -> Join.WITH
                else -> Join.AFTER
            }
            return ScriptLine(m.groupValues[1].first().uppercaseChar(), join, m.groupValues[3].isNotEmpty(), m.groupValues[4].trim())
        }
    }
}

/** Something said only when the learner used one of the [words], and did not deny it. */
class Echo(words: List<String>, val line: ScriptLine) {
    private val trigger = Trigger(words)
    fun fits(heard: String, waiting: Boolean = false): Boolean = trigger.fits(heard, waiting)
}

/** What happens between two moments in which the learner speaks. */
class Beat(val lines: List<ScriptLine>, val echoes: List<Echo>)

/** A call with several people, written so that it works whatever the learner says. */
class GroupScene(
    val situation: Situation, val place: Place, val casts: List<List<String>>, val choices: Map<String, List<String>>, val beats: List<Beat>,
    /** For each goal, ways a learner might reach it. */
    val goals: List<List<String>> = emptyList(),
    val words: List<WordNote> = emptyList(),
    /** What somebody there knows when asked; each answer says who gives it: "B: At seven." */
    val facts: List<Fact> = emptyList(),
) {
    /** For the language model, which plays the rest of an own scene by itself. */
    fun onlyOpening() = GroupScene(situation, place, casts, choices, beats.take(1), goals, words, facts)

    companion object {
        /** A scene from the learner's own words. Its people take turns with the few lines that fit any subject. */
        fun improvised(s: Scenario): GroupScene {
            val people = s.cast.size.coerceIn(1, 3)
            return GroupScene(s.situation, s.soundsLike, listOf(s.cast.map { it.id }), emptyMap(), s.situation.lines.mapIndexed { i, l -> Beat(listOf(ScriptLine('A' + i % minOf(people, 2), Join.AFTER, false, l)), emptyList()) })
        }
    }
}

/** Reads assets/groups.txt; the format is explained at its top. */
class GroupBook(val scenes: List<GroupScene>) {
    private val byId = scenes.associateBy { it.situation.id }
    operator fun get(id: String): GroupScene? = byId[id]

    companion object {
        /** Lets a session that was saved tell a group scene from the others. */
        const val PREFIX = "group-"

        fun parse(text: String): GroupBook {
            val out = ArrayList<GroupScene>()
            var head: List<String>? = null
            val fields = HashMap<String, String>()
            val choices = LinkedHashMap<String, List<String>>()
            val beats = ArrayList<Beat>()
            var lines = ArrayList<ScriptLine>()
            var echoes = ArrayList<Echo>()
            val goals = ArrayList<List<String>>()
            val notes = ArrayList<WordNote>()
            val facts = ArrayList<Fact>()
            fun parts(s: String) = s.split('|').map { it.trim() }
            fun endBeat() {
                if (lines.isNotEmpty()) beats += Beat(lines, echoes)
                lines = ArrayList()
                echoes = ArrayList()
            }
            fun flush() {
                val h = head ?: return
                endBeat()
                fun list(key: String, by: String) = fields.getValue(key).split(by).map { it.trim() }.filter { it.isNotEmpty() }
                val place = requireNotNull(Place.byId(h[2])) { "unknown place ${h[2]}" }
                val s = Situation(
                    id = PREFIX + h[1].lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-'),
                    domain = Domain.of(h[0]), title = h[1], place = place.english, learnerRole = h[3], partnerRole = "the other people on the call", level = h[4].toInt(), audience = Audience.valueOf(h[5].uppercase()),
                    mission = fields.getValue("mission"), goals = list("goals", "|"), words = list("words", ","), lines = emptyList(), leads = fields["leads"] == "yes",
                )
                out += GroupScene(s, place, h[6].split(',').map { c -> c.trim().split('+').map { it.trim() } }, choices.toMap(), beats.toList(), goals.toList(), notes.toList(), facts.toList())
                facts.clear()
                goals.clear()
                notes.clear()
                fields.clear()
                choices.clear()
                beats.clear()
            }
            for (raw in text.lineSequence()) {
                val l = raw.trim()
                when {
                    l.startsWith("## ") -> {
                        flush()
                        head = l.drop(3).split('|').map { it.trim() }.also { require(it.size == 7) { "bad group header: $l" } }
                    }
                    l.isEmpty() || l.startsWith("#") -> Unit
                    l == "--" -> endBeat()
                    l.length > 2 && l[0] in '1'..'3' && l[1] == ' ' -> goals += parts(l.drop(2))
                    Fact.fits(l) -> facts += Fact.parse(l)
                    l.startsWith("= ") -> notes += parts(l.drop(2)).let { WordNote(it[0], it[1], it[2]) }
                    l.startsWith("?") -> l.drop(1).split("=>").let { (words, line) -> echoes += Echo(words.split('|').map { it.trim() }.filter { it.isNotEmpty() }, ScriptLine.parse(line.trim())) }
                    l[0] in "ABC*!" && (l[0] == '!' || l.length > 1 && l[1] in ":~=") -> lines += ScriptLine.parse(l)
                    l.contains(" / ") && !l.startsWith("goals") -> choices[l.substringBefore(':')] = l.substringAfter(':').split(" / ").map { it.trim() }
                    else -> fields[l.substringBefore(':')] = l.substringAfter(':').trim()
                }
            }
            flush()
            return GroupBook(out)
        }
    }
}

/** What the language model is told about a place. */
val Place.english: String
    get() = when (this) {
        Place.HOME -> "everybody is at home"
        Place.KITCHEN -> "a noisy family kitchen"
        Place.GAME -> "an online video game"
        Place.CAR -> "a car on a long trip"
        Place.STADIUM -> "a sofa in front of a big match on TV"
        Place.NIGHT -> "a quiet evening by the fire"
        Place.PARTY -> "a living room full of friends"
        Place.SCHOOL -> "a school"
        Place.AIRPORT -> "a busy airport"
        Place.OFFICE -> "an office"
        Place.MEETING -> "a meeting room"
        Place.STORE -> "a gift shop"
        else -> "a $id"
    }

/** Group calls that do not run out: scenes x casts x what changes inside each one. */
class GroupFactory(private val book: GroupBook, private val random: Random = Random.Default) {
    fun allowed(player: PlayerContext): List<GroupScene> = book.scenes.filter { it.situation.audience.fits(player.isChild) }

    fun suggestions(player: PlayerContext, count: Int): List<Scenario> {
        val left = allowed(player).toMutableList()
        val out = ArrayList<Scenario>()
        val seen = HashSet<String>()
        while (out.size < count && left.isNotEmpty()) {
            val s = weighted(left, random) { g ->
                val gap = g.situation.level - player.level
                val recent = player.recentSituations.indexOf(g.situation.id)
                (if (gap > 1.6) 0.05 else if (gap > 0.8) 0.4 else if (gap < -2.4) 0.4 else 1.0) * (if (recent < 0) 1.0 else if (recent < 10) 0.03 else 0.4) * (if (g.situation.domain in player.favouriteDomains) 1.6 else 1.0) *
                    (if (player.isChild && g.situation.audience == Audience.KID) 1.6 else 1.0)
            }
            left -= s
            val c = cast(s, player.copy(recentPeople = seen.toList() + player.recentPeople))
            seen += c.cast.map { it.id }
            out += c
        }
        return out
    }

    /** [size] people who know each other, around [person] when somebody was chosen. Children come with their families or among themselves. */
    fun company(size: Int, player: PlayerContext, person: Person? = null): List<Person> {
        val first = person ?: People.cast.filter { !it.child || player.isChild }.random(random)
        val out = arrayListOf(first)
        while (out.size < size) {
            val friends = out.flatMap { People.friendsOf(it.id) }.filter { it !in out }
            out += (friends.ifEmpty { People.cast.filter { it !in out && !it.child } }).random(random)
        }
        // The one who calls is a grown-up when the learner is one.
        return if (player.isChild) out else out.sortedBy { it.child }
    }

    /** Chooses who plays, preferring people not met lately, or [with] somebody in particular. */
    fun cast(s: GroupScene, player: PlayerContext, with: String? = null): Scenario {
        val wanted = s.casts.filter { with in it }.ifEmpty { s.casts }
        val people = weighted(wanted, random) { c -> 1.0 / (1 + c.count { it in player.recentPeople.take(4) }) }
        return Scenario(s.situation, people.first(), null, player.weakSkills.take(2), opener = "", others = people.drop(1), place = s.place)
    }
}

fun Audience.fits(child: Boolean): Boolean = this == Audience.ALL || (this == Audience.KID) == child

internal fun <T> weighted(items: List<T>, random: Random, weight: (T) -> Double): T {
    val w = items.map { weight(it).coerceAtLeast(1e-6) }
    var r = random.nextDouble() * w.sum()
    for (i in items.indices) {
        r -= w[i]
        if (r <= 0) return items[i]
    }
    return items.last()
}

/** "Mei e Noah", "Olivia, Aoife e Tom". */
fun List<Person>.names(and: String = "e"): String = map { it.name }.let { n -> if (n.size < 2) n.joinToString() else n.dropLast(1).joinToString(", ") + " $and " + n.last() }

/** "Zoe é filha do Marcus", when two of them are tied. */
fun List<Person>.tie(): String? = indices.flatMap { i -> (i + 1 until size).map { this[i] to this[it] } }.firstNotNullOfOrNull { (a, b) -> People.bond(a.id, b.id) }?.text
