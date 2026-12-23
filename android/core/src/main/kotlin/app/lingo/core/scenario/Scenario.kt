package app.lingo.core.scenario

import app.lingo.core.people.People
import app.lingo.core.people.Person
import kotlinx.serialization.Serializable
import kotlin.random.Random

enum class Domain(val id: String, val title: String) {
    TRAVEL("travel", "Viagem"), FOOD("food", "Comida"), WORK("work", "Trabalho"), HEALTH("health", "Saúde"), SHOPPING("shopping", "Compras"),
    HOME("home", "Casa"), SCHOOL("school", "Escola"), FRIENDS("friends", "Amigos"), TECH("tech", "Tecnologia"), SERVICES("services", "Serviços"),
    CULTURE("culture", "Cultura"), SPORTS("sports", "Esporte"), NATURE("nature", "Natureza"), ADVENTURE("adventure", "Aventura"), STORIES("stories", "Histórias"),
    CUSTOM("custom", "Do seu jeito");

    companion object {
        fun of(id: String) = entries.first { it.id == id }
    }
}

enum class Audience { KID, ADULT, ALL }

/** A place, two roles and something to achieve. */
@Serializable
data class Situation(
    val id: String,
    val domain: Domain,
    val title: String,
    val place: String,
    /** Who the learner is, e.g. "a guest who has just arrived". */
    val learnerRole: String,
    /** Who the other person is, e.g. "the receptionist". */
    val partnerRole: String,
    val level: Int,
    val audience: Audience,
    val mission: String,
    val goals: List<String>,
    val words: List<String>,
    /** Lines that keep the talk going even without a language model. */
    val lines: List<String>,
)

/** Something unexpected that makes the same situation feel new. */
data class Twist(val id: String, val partnerKnows: String, val hint: String, val minLevel: Int = 1, val adultOnly: Boolean = false)

/** One call ready to happen: situation, person, twist and what to practise along the way. */
@Serializable
data class Scenario(
    val situation: Situation,
    val personId: String,
    val twistId: String? = null,
    /** Skills the generator wants to bring up naturally (see core.learning.Skill). */
    val focusSkillIds: List<String> = emptyList(),
    /** Empty in a group: its first moments come from the scene. */
    val opener: String,
    /** Everybody else on the call, when it is a group. */
    val others: List<String> = emptyList(),
    /** Null in calls saved by older versions. */
    val place: Place? = null,
) {
    val person: Person get() = People[personId]
    val cast: List<Person> get() = listOf(person) + others.map(People::get)
    val isGroup: Boolean get() = others.isNotEmpty()
    val soundsLike: Place get() = place ?: Place.of(situation.place, situation.domain)
}

/** Reads assets/scenarios.txt. */
class ScenarioBook(val situations: List<Situation>) {
    private val byId = situations.associateBy { it.id }

    operator fun get(id: String): Situation? = byId[id]

    companion object {
        fun parse(text: String): ScenarioBook {
            val out = ArrayList<Situation>()
            var head: List<String>? = null
            val fields = HashMap<String, String>()
            val lines = ArrayList<String>()
            fun flush() {
                val h = head ?: return
                fun list(key: String, by: String) = fields.getValue(key).split(by).map { it.trim() }.filter { it.isNotEmpty() }
                out += Situation(
                    id = h[0] + "-" + h[1].lowercase().map { if (it.isLetterOrDigit()) it else '-' }.joinToString("").replace(Regex("-+"), "-").trim('-'),
                    domain = Domain.of(h[0]), title = h[1], place = h[2], learnerRole = h[3], partnerRole = h[4], level = h[5].toInt(),
                    audience = Audience.valueOf(h[6].uppercase()), mission = fields.getValue("mission"), goals = list("goals", "|"), words = list("words", ","),
                    lines = lines.toList(),
                )
                fields.clear()
                lines.clear()
            }
            for (raw in text.lineSequence()) {
                val l = raw.trim()
                when {
                    l.startsWith("## ") -> {
                        flush()
                        head = l.drop(3).split('|').map { it.trim() }.also { require(it.size == 7) { "bad scenario header: $l" } }
                    }
                    l.isEmpty() || l.startsWith("#") -> Unit
                    l.startsWith("- ") -> lines += l.drop(2)
                    else -> fields[l.substringBefore(':')] = l.substringAfter(':').trim()
                }
            }
            flush()
            return ScenarioBook(out)
        }
    }
}

/** What the generator needs to know about who is playing. */
data class PlayerContext(
    val level: Double,
    val isChild: Boolean,
    val favouriteDomains: Set<Domain> = emptySet(),
    /** Newest first. */
    val recentSituations: List<String> = emptyList(),
    val recentPeople: List<String> = emptyList(),
    val weakSkills: List<String> = emptyList(),
)

/**
 * Builds calls that do not run out: 78 situations x people x twists x practice focus, always at
 * the learner's level and never repeating what was just played. With the language model the same
 * scene also unfolds differently every time.
 */
class ScenarioFactory(private val book: ScenarioBook, private val random: Random = Random.Default, private val people: List<Person> = People.cast) {

    fun allowed(player: PlayerContext): List<Situation> = book.situations.filter { it.audience.fits(player.isChild) }

    fun next(player: PlayerContext, domain: Domain? = null, person: Person? = null): Scenario {
        val pool = allowed(player).filter { domain == null || it.domain == domain }.ifEmpty { allowed(player) }
        val played = player.recentSituations.take(minOf(12, pool.size / 2)).toSet()
        val s = pick(pool.filter { it.id !in played }.ifEmpty { pool }) { fitness(it, player) }
        return cast(s, player, person)
    }

    /** A handful of different suggestions for the home and talk screens. */
    fun suggestions(player: PlayerContext, count: Int): List<Scenario> {
        val left = allowed(player).toMutableList()
        val people = HashSet<String>()
        val domains = HashMap<Domain, Int>()
        return List(minOf(count, left.size)) {
            val s = pick(left) { fitness(it, player) / (1 + 4 * (domains[it.domain] ?: 0)) }
            left -= s
            domains.merge(s.domain, 1, Int::plus)
            cast(s, player.copy(recentPeople = people.toList() + player.recentPeople), null).also { people += it.personId }
        }
    }

    fun cast(s: Situation, player: PlayerContext, person: Person?): Scenario {
        // A child can be a friend or a dragon, but not a dentist; and only children get calls from children.
        val able = people.filter { !it.child || player.isChild && (s.audience == Audience.KID || friendly.containsMatchIn(s.partnerRole)) }
        val p = person ?: pick(able) { q ->
            val recent = player.recentPeople.indexOf(q.id)
            val interest = q.interests.count { i -> i.split(' ').any { w -> w.length > 3 && w in (s.place + " " + s.partnerRole + " " + s.words.joinToString(" ")) } }
            (1.0 + interest) * (if (q.child) 1.8 else 1.0) * if (recent < 0) 1.0 else 0.08 + 0.12 * recent.coerceAtMost(5)
        }
        val twist = twists.filter { player.level >= it.minLevel && !(it.adultOnly && player.isChild) }.takeIf { it.isNotEmpty() && random.nextDouble() < 0.7 }?.random(random)
        return Scenario(s, p.id, twist?.id, player.weakSkills.take(2), opener(s, p))
    }

    private fun opener(s: Situation, p: Person): String {
        val first = s.lines.first()
        // Only people who know you open with their own hello; an angry customer does not.
        if (greetingStart.containsMatchIn(first) || !friendly.containsMatchIn(s.partnerRole)) return first
        val hello = p.greetings.filter { !it.trimEnd().endsWith("?") }.randomOrNull(random) ?: return first
        return "$hello $first"
    }

    private fun fitness(s: Situation, player: PlayerContext): Double {
        val gap = s.level - player.level
        val level = when {
            gap > 1.6 -> 0.02
            gap > 0.8 -> 0.35
            gap < -2.4 -> 0.15
            gap < -1.4 -> 0.5
            else -> 1.0
        }
        val recent = player.recentSituations.indexOf(s.id)
        val fresh = if (recent < 0) 1.0 else if (recent < 12) 0.01 else 0.3
        val liked = if (s.domain in player.favouriteDomains) 1.8 else 1.0
        val kid = if (player.isChild && s.audience == Audience.KID) 1.7 else 1.0
        return level * fresh * liked * kid
    }

    private fun <T> pick(items: List<T>, weight: (T) -> Double): T = weighted(items, random, weight)

    companion object {
        private val friendly = Regex("friend|neighbour|cousin|uncle|aunt|brother|sister|grand|classmate|teammate|flatmate", RegexOption.IGNORE_CASE)
        private val greetingStart = Regex("^(good (morning|afternoon|evening)|hello|hi|hey|hiya|welcome|ahoy|morning|we're live|come in|oh\\b|ah\\b|yay|wow)", RegexOption.IGNORE_CASE)

        val twists = listOf(
            Twist("hurry", "You are in a hurry because something important starts in ten minutes.", "A outra pessoa está com pressa."),
            Twist("noise", "It is noisy around you, so now and then you didn't catch a word and ask them to say it again.", "Está barulhento: talvez você precise repetir."),
            Twist("curious", "You are very curious about Brazil and keep comparing things with it.", "A pessoa quer saber tudo sobre o Brasil."),
            Twist("surprise", "Halfway through, tell them a small, funny piece of unexpected news that changes the plan.", "Vem uma surpresa no meio da conversa."),
            Twist("mixup", "At first you confuse them with another person with a similar name, and you laugh about it.", "Vão confundir você com outra pessoa."),
            Twist("great-day", "You have just received wonderful news and you can't hide your happiness.", "A pessoa está em um dia ótimo. Descubra por quê."),
            Twist("tired", "You had a long day and are a little tired, but you cheer up as you talk.", "A pessoa está cansada. Anime a conversa."),
            Twist("undecided", "You can never decide, so ask them to choose for you and to explain why.", "A pessoa é indecisa: ajude a escolher.", 2),
            Twist("skeptical", "You are not easily convinced and politely ask for good reasons.", "Vai ser preciso convencer.", 3),
            Twist("limited", "What they ask for first is not available today; offer something else.", "A primeira opção não vai estar disponível.", 2),
            Twist("rule", "There is a strange rule here that you must explain and they must accept.", "Existe uma regra esquisita neste lugar.", 3),
            Twist("old-friend", "You feel you have met before and try to discover where.", "Vocês talvez já se conheçam.", 2),
            Twist("price", "The price has gone up since yesterday and you have to explain it.", "O preço mudou desde ontem.", 3, adultOnly = true),
            Twist("boss", "Your boss is watching you, so you try to be extra correct.", "O chefe da pessoa está olhando.", 3, adultOnly = true),
        )

        fun twist(id: String?): Twist? = twists.firstOrNull { it.id == id }
    }
}
