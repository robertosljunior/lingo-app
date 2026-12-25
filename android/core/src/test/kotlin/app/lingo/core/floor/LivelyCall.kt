package app.lingo.core.floor

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.GroupScene
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Following
import app.lingo.core.talk.GroupTalk
import kotlin.random.Random

/** A call with people who listen to each other, without a sound: what the DirectedPartner of the app does, line by line. */
internal class LivelyCall(
    val scene: GroupScene, cast: List<String> = scene.casts.first(), seed: Int = 1, val learner: String = "Caio", can: Can = Can(), sounds: Boolean = true, temper: Temper? = null, mode: Mode = scene.mode, child: Boolean = false,
    /** What was decided here the last time. */
    private val past: Agreement? = null,
) {
    val people = cast.map { People[it] }
    val ideas = Ledger()
    val talk = GroupTalk(scene, people, learner, Random(seed), TestData.meaning, ideas, directed = true)
    val floor = Floor(cast, mode, child, agreed = true, can = can, ideas = ideas)
    private val some = if (sounds) cast.flatMap { p -> listOf(Sound(p, Act.LISTEN, "$p-mm", 320), Sound(p, Act.LISTEN, "$p-yeah", 280), Sound(p, Act.LAUGH, "$p-ha", 400)) } else emptyList()
    val director = Director(people, learner, floor, Repartee(people, learner, scene.matters, some, Random(seed + 1)) { temper ?: Temper.of(it) }, Random(seed + 2), can, scene.situation.words)
    var over = false
        private set

    /** What the scene had for the last turn, before anybody added to it. */
    var written: List<Cue> = emptyList()
        private set

    fun open(): List<Cue> = through(past?.let(talk::again) ?: talk.open())
    fun reads(text: String, certainty: Double = 0.95): Reply =
        Understood.of(text, certainty, director.question ?: talk.settles, lost = Following.isLost(text), again = Following.wantsAgain(text, scene.situation.leads), people = people, answers = talk.awaits(text))

    /** What they say to it. */
    fun hears(text: String, certainty: Double = 0.95): List<Cue> {
        written = emptyList()
        val r = reads(text, certainty)
        if (r.wants == Reply.Wants.AGAIN || r.wants == Reply.Wants.HELP || over) {
            director.heard(r)
            return through(settled(talk.answer(text)))
        }
        val first = director.heard(r)
        if (!first.goesOn) return first.cues
        return first.cues + through(settled(if (first.skips) talk.goOn() else talk.answer(text)), begun = true)
    }

    /** The learner says nothing for the [times]th time in a row. */
    fun silent(times: Int): List<Cue> = director.quiet(times * PATIENCE, Quiet.Because.LEARNER, PATIENCE)?.takeIf { times == 1 } ?: through(settled(talk.silence(times)), more = times > 1)

    private fun settled(a: GroupTalk.Answer): List<Cue> {
        over = a.ends
        return a.cues
    }

    private fun through(lines: List<Cue>, begun: Boolean = false, more: Boolean = true): List<Cue> {
        written = lines
        if (!begun) director.begin()
        return lines.flatMap(director::add) + if (over || !more) director.rest() else director.end()
    }

    companion object {
        private const val PATIENCE = 9000L
        fun scene(title: String): GroupScene = TestData.groups.scenes.first { it.situation.title == title }
    }
}

internal fun List<Cue>.words() = filter { it.who != null && it.text.isNotEmpty() }.joinToString("\n") { "${it.who!!.name}: ${it.text}" }
