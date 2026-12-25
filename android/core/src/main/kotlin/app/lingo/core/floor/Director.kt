package app.lingo.core.floor

import app.lingo.core.people.Person
import app.lingo.core.scenario.Join
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Cue
import app.lingo.core.voice.Intent
import kotlin.random.Random

/**
 * What somebody may do in a pause of a line that another person says: after its [after]th piece, and only if the sound has a pause
 * there. Without a [clip] it is a nod.
 */
data class Murmur(val after: Int, val who: Person, val clip: String? = null, val lasts: Int = 0, val strength: Float = 0.3f)

/**
 * Stands between whoever writes the lines of a group (a scene, the language model) and the stage, and makes a talk of them: somebody
 * murmurs "mm-hmm" while another explains, comes in too early, is asked to wait and gets the floor back; ideas are taken up, doubted
 * and remembered. It asks the [Floor] for everything, and the times in here are those of the plan: what really fits is seen by the
 * stage, which has the sound. Switched off it is not there at all, and every scene plays as it was written.
 */
class Director(
    private val people: List<Person>, private val learner: String, val floor: Floor, private val repartee: Repartee, private val random: Random = Random.Default, private val can: Can = Can(),
    /** Words that nobody may talk over: those of the lesson. */
    learning: List<String> = emptyList(),
    private val pace: Float = 1f,
) {
    private val learning = learning.flatMap(SpokenText::words).map { it.lowercase() }.toSet()
    private val names = (people.map { it.name.lowercase() } + learner.lowercase()).toSet()
    private var now = 0L

    /** A line that waits for the next one, because somebody might come in before it is over. */
    private var held: Cue? = null
    private var last: Cue? = null
    private var turns = 0
    private var clashedAt = -CLASHES_APART
    private var clashes = 0
    private var first = true

    /** The learner was asked something in this turn already, and somebody has only added a word to it. */
    private var hasAsked = false

    /** What was asked last, when it settles something. */
    var question: Question? = null
        private set

    /** The words with which it was asked, for whoever has to ask it again. */
    private var asked = ""

    /** The others are going to speak. */
    fun begin() {
        held = null
        last = null
        first = true
        hasAsked = false
        turns++
    }

    /** One more line of them. @return what can be played now, in order */
    fun add(c: Cue): List<Cue> {
        if (c.who == null) return listOf(c)
        val before = held
        held = null
        if (before == null) return if (mayWait(c)) emptyList<Cue>().also { held = c } else play(c)
        if (clashes(before, c)) return clash(before, c)
        return play(before) + if (mayWait(c)) emptyList<Cue>().also { held = c } else play(c)
    }

    /** Nothing more was written for this turn. If nobody has asked the learner anything, the others may still have something to say. */
    fun end(): List<Cue> {
        val out = ArrayList(held?.let(::play).orEmpty())
        held = null
        // One takes the idea up, another has a doubt, and then it is the learner's turn: never more than that.
        repeat(MOST_ADDED) {
            val l = last ?: return out
            if (hasAsked || asks(l)) return out
            val moves = floor.on(Ended(now), repartee.wishes(floor, l.who!!.id))
            val said = moves.filter { it.act != Act.WAIT }.map(::cue)
            if (said.isEmpty()) return out
            said.forEach { out += play(it) }
        }
        return out
    }

    /** The line that was waiting for another one, and nothing of anybody's own: for the last words of a call. */
    fun rest(): List<Cue> = held?.let(::play).orEmpty().also { held = null }

    /** @return what the others do because of it, before the scene goes on; and whether it goes on */
    class Heard(val cues: List<Cue>, val goesOn: Boolean, val skips: Boolean = false)

    fun heard(r: Reply): Heard {
        floor.on(LearnerTakes(now))
        val moves = floor.on(LearnerAnswered(now, r), repartee.signs(LEARNER))
        val waits = moves.any { it.act in WAITING }
        val said = moves.filter { it.act != Act.WAIT && !(it.act == Act.AGAIN) }.map(::cue).filter { it.text.isNotEmpty() || it.act?.sign == true }
        begin()
        val skips = r.wants == Reply.Wants.SKIP
        return Heard(said.flatMap(::play), goesOn = !waits, skips = skips)
    }

    /** The learner is silent. @return null when it is not time for anything */
    fun quiet(lasts: Long, because: Quiet.Because, patience: Long): List<Cue>? = floor.on(Quiet(now, lasts, because, patience)).filter { it.act != Act.WAIT }.map(::cue).ifEmpty { null }

    /** Pause, another way for the sound, or an option: nothing of what was planned holds any more. */
    fun stop(why: Stopped.What) {
        floor.on(Stopped(now, why))
        held = null
    }

    private fun asks(c: Cue): Boolean = c.asks == LEARNER || '?' in c.text && c.text.contains(learner, ignoreCase = true)

    /** Only a line with something behind it can be cut, and nobody waits for the first word because of it. */
    private fun mayWait(c: Cue): Boolean = !first && can.overlap && clashes < CLASHES && turns - clashedAt >= CLASHES_APART && c.join == Join.AFTER && !c.laugh && Clauses.of(c.text).size >= 2 && c.asks == null && c.act == null && c.react == null

    private fun clashes(a: Cue, b: Cue): Boolean {
        val other = b.who ?: return false
        // What somebody makes of an idea is only decided when it is their turn: until then nobody knows its first words.
        if (other == a.who || b.laugh || b.join != Join.AFTER || b.act != null || b.react != null) return false
        val rest = Clauses.of(a.text).drop(1).joinToString(" ") { it.text }
        // Whoever is spoken to does not cut, and an agreement needs no permission.
        if (SpokenText.words(rest).size < 4 || rest.contains(other.name) || agreeing.containsMatchIn(b.text) || SpokenText.words(b.text).size < 5) return false
        return repartee.eager(other.id)
    }

    /**
     * [b] begins too early, with the first words of what they really want to say; [a] asks for a moment, finishes, and gives them the
     * floor. Nobody says anything that was not in the scene.
     */
    private fun clash(a: Cue, b: Cue): List<Cue> {
        val parts = Clauses.of(a.text)
        val who = a.who!!
        val other = b.who!!
        val out = ArrayList<Cue>()
        out += play(a.copy(text = a.text.substring(0, a.text.indexOf(parts[1].text)).trim()), murmurs = false)
        val moves = floor.on(WantsIn(now, Wish(other.id, Act.ASK, who.id, b.text, written = true)))
        val hold = moves.firstOrNull { it.act == Act.HOLD } ?: return out + play(a.copy(text = a.text.substring(a.text.indexOf(parts[1].text)))) + play(b)
        clashedAt = turns
        clashes++
        out += Cue(other, b.text.substring(0, SpokenText.tokens(b.text).take(CUT_AFTER).last().end) + "—", Join.OVER, act = Act.YIELD)
        out += Cue(who, repartee.words(hold, floor.mode), Join.OVER, act = Act.HOLD, intent = hold.wish.intent)
        out += play(a.copy(text = a.text.substring(a.text.indexOf(parts[1].text))), murmurs = false)
        for (m in floor.on(Ended(now))) if (m.act == Act.HAND_OVER) out += Cue(who, repartee.words(m, floor.mode), act = Act.HAND_OVER) else if (m.act.says) out += play(b)
        return out
    }

    /** A place in the scene where somebody takes an idea up: they say what suits them and the state of things, or nothing. */
    private fun taken(c: Cue): Cue? {
        val who = c.who!!
        val m = floor.on(Ended(now), repartee.reactions(floor, c.react!!, who.id, c.text)).firstOrNull { it.who == who.id && it.act.says } ?: return null
        return c.copy(text = repartee.words(m, floor.mode), act = m.act, intent = m.wish.intent, strength = m.wish.strength, react = null)
    }

    private fun play(written: Cue, murmurs: Boolean = true): List<Cue> {
        val c = if (written.react == null) written else taken(written) ?: return emptyList()
        val who = c.who ?: return listOf(c)
        first = false
        val before = if (written.react == null) last else null
        // Whoever finished has finished: the floor is asked for the next one, and what is written comes first.
        if (before != null && before.who != who && floor.holder != null) {
            val m = floor.on(Ended(now), listOf(Wish(who.id, c.act?.takeIf { it.says } ?: Act.ASK, text = c.text, written = true)))
            // Somebody was promised the floor: they come first, and the line after them.
            val owed = m.filter { it.act != Act.WAIT && it.wish.text != c.text }.map(::cue)
            if (owed.isNotEmpty() && c.act == null) return owed.flatMap { play(it) } + play(written, murmurs)
        }
        floor.on(Began(now, who.id, c.text, c.claims, if (asks(c)) LEARNER else c.asks, c.tone, says = c.act == null || c.act.says))
        val clauses = Clauses.of(c.text)
        var murmur: Murmur? = null
        var at = now
        clauses.forEachIndexed { i, clause ->
            at += Clauses.lasts(clause.text, pace)
            if (i < clauses.lastIndex) {
                if (murmur == null && murmurs && c.act == null) {
                    val m = floor.on(Gap(at, PAUSE, sure = true, danger = Clauses.danger(clause.next, names, learning)), repartee.signs(who.id)).first()
                    if (m.act == Act.LISTEN) murmur = people.firstOrNull { it.id == m.who }?.let { Murmur(i + 1, it, m.wish.clip, m.wish.lasts, m.wish.strength) }
                }
                at += PAUSE
            }
        }
        now = at
        floor.heard()
        last = c
        // Each question is a matter of its own, unless it is the same one put in other words.
        if (asks(c)) hasAsked = true
        if (asks(c) && c.act !in WAITING) {
            question = c.question
            asked = question(c.text)
            floor.on(Topic(now, c.question?.let { "${it.matter}.${it.about}" } ?: "turn $turns"))
        }
        return listOf(if (murmur == null) c else c.copy(murmur = murmur))
    }

    /** The question of a line, without what stands before it. */
    private fun question(text: String): String = text.split(Regex("(?<=[.!?])\\s+")).lastOrNull { it.endsWith("?") } ?: text

    /** A move becomes something that is said. */
    private fun cue(m: Move): Cue {
        val who = people.firstOrNull { it.id == m.who } ?: people.first()
        val text = repartee.words(m, floor.mode, asked)
        val q = if (m.act == Act.INVITE) m.wish.idea?.let { id -> repartee.questionOf(id, text) } else null
        return Cue(who, text, laugh = m.act == Act.LAUGH, intent = m.wish.intent, act = m.act, asks = if (m.act == Act.INVITE || m.act in WAITING || '?' in text && m.wish.to == LEARNER) LEARNER else null, question = q, strength = m.wish.strength, clip = m.wish.clip)
    }

    private companion object {
        /** A comma or a full stop inside a line, as the voices make it, in milliseconds. */
        const val PAUSE = 260

        /** So many disputes in a call, and so many turns between two of them. */
        const val CLASHES = 3
        const val CLASHES_APART = 3
        const val CUT_AFTER = 3
        const val MOST_ADDED = 3
        val WAITING = setOf(Act.GIVE_TIME, Act.AGAIN, Act.CHECK, Act.CLARIFY, Act.PRESS)
        val agreeing = Regex("^(yes|yeah|exactly|right|true|good|great|okay|sure|i agree|me too|ha|wow|oh)\\b", RegexOption.IGNORE_CASE)
    }
}
