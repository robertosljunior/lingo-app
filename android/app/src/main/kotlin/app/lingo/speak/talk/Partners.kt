package app.lingo.speak.talk

import app.lingo.core.content.Decency
import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.SceneTalk
import app.lingo.core.scenario.Turn
import app.lingo.core.scenario.WordNote
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Following
import app.lingo.core.talk.GroupLines
import app.lingo.core.talk.GroupTalk
import app.lingo.core.talk.GuidedTalk
import app.lingo.core.talk.Meaning
import app.lingo.core.talk.SentenceSplitter
import kotlin.random.Random
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/** Whatever writes the lines of a free talk, piece by piece: the language model, or a test. */
internal interface Writer {
    fun say(text: String): Flow<String>

    /** The memory of the model is nearly used up: there is room for one more answer, which has to be the goodbye. */
    val full: Boolean get() = false
    fun close()
}

/** How many answers of the learner a free talk has before somebody says goodbye, and how many for those who asked for long days. */
internal const val LONG_CALL = 13
internal const val VERY_LONG_CALL = 24

/** Whoever answers the learner: the language model, or the guided scene when there is none. */
internal interface Partner {
    fun open(): List<Cue>

    /** The first words of this call; for one that goes on, see [GoingOn]. */
    fun begin(): Flow<Cue> = open().asFlow()

    /**
     * Brings the scene to where it was when the line was cut, without a sound: what had been answered is answered once more. Returns what
     * the others were about to say to the last of it; null when they had said it already.
     */
    fun caughtUp(before: List<Turn>): Flow<Cue>? {
        open()
        var last: Flow<Cue>? = null
        before.filter { it.byLearner }.forEachIndexed { i, t -> last = answer(t.text, i + 1) }
        return last?.takeIf { before.last().byLearner }
    }

    /** Sentences, as soon as each one is complete. [slow] and [note] belong to them as soon as this returns: the voice needs to know before the first one. */
    fun answer(heard: String, turn: Int): Flow<Cue>
    /** What happens when the learner says nothing for the [times]th time in a row; null puts the call on hold. */
    fun silence(times: Int): Flow<Cue>?
    val finished: Boolean

    /** The learner asked to hear it again: it is said slowly, and without the street behind it. */
    val slow: Boolean get() = false
    val note: WordNote? get() = null
    fun close() {}
}

/** @param luck decides what is left to chance: with the same one, a call that goes on is the same talk */
internal class GuidedPartner(private val scenario: Scenario, name: String, scene: SceneTalk?, meaning: Meaning, luck: Random = Random.Default) : Partner {
    private val talk = GuidedTalk(scenario, name, luck, scene, meaning)
    override var note: WordNote? = null
    override var finished = false
    override var slow = false

    override fun open() = listOf(Cue(scenario.person, scenario.opener))
    override fun silence(times: Int): Flow<Cue>? = when (times) {
        1 -> emptyFlow()
        2 -> flowOf(Cue(scenario.person, "Take your time. I'm still here."))
        else -> null
    }

    override fun answer(heard: String, turn: Int): Flow<Cue> {
        val r = talk.answer(heard)
        finished = r.ends
        slow = r.slow
        note = r.note
        return flow {
            // Nobody answers in zero seconds.
            delay(350L + Random.nextLong(450))
            SentenceSplitter().let { s -> (s.add(r.text + " ") + listOfNotNull(s.rest())).forEach { emit(Cue(scenario.person, it)) } }
        }
    }
}

/** Several people from a written scene. */
internal class GroupPartner(private val talk: GroupTalk) : Partner {
    override var finished = false
    override var slow = false
    override var note: WordNote? = null

    override fun open() = talk.open()
    override fun silence(times: Int): Flow<Cue>? = if (times > 2) null else play(talk.silence(times))
    override fun answer(heard: String, turn: Int): Flow<Cue> = play(talk.answer(heard))

    private fun play(a: GroupTalk.Answer): Flow<Cue> {
        finished = a.ends
        slow = a.slow
        note = a.note
        return flow {
            // In a group somebody always answers quickly.
            delay(180L + Random.nextLong(320))
            a.cues.forEach { emit(it) }
        }
    }
}

/**
 * Several people played by the language model. The written scene is the skeleton: it says what
 * happens next, and the model plays it in its own words around what the learner has just said. When
 * the scene is over they improvise a little more, and the app decides when to say goodbye.
 */
internal class GroupMindPartner(private val call: Writer, private val scenario: Scenario, private val learner: Learner, private val opening: List<Cue>, private val scene: GroupTalk, private val freeTurns: Int) : Partner {
    override var finished = false
    override var slow = false
    private var free = 0

    override fun open() = opening

    // The model was told what had been said. The written scene only has to know how far it had come.
    override fun caughtUp(before: List<Turn>): Flow<Cue>? {
        val open = before.lastOrNull()?.takeIf { it.byLearner }
        repeat(before.count { it.byLearner } - if (open != null) 1 else 0) { if (scene.moment().isEmpty()) free++ }
        return open?.let { answer(it.text, before.count { t -> t.byLearner }) }
    }

    override fun silence(times: Int): Flow<Cue>? = when (times) {
        1 -> scene.silence(1).cues.asFlow()
        2 -> scene.moment().asFlow()
        else -> null
    }

    override fun answer(heard: String, turn: Int): Flow<Cue> {
        slow = scene.lost(heard)
        return reply(heard, slow)
    }

    private fun reply(heard: String, slow: Boolean): Flow<Cue> = flow {
        if (Prompts.areYouReal.containsMatchIn(heard)) return@flow emit(Cue(scenario.cast.random(), Prompts.CHARACTER))
        val full = call.full
        // What was written needs no model, and there is no room left to say it in other words.
        if (slow && full) return@flow scene.answer(heard).cues.forEach { emit(it) }
        val next = if (slow || full || scene.leaving(heard)) emptyList() else scene.moment()
        if (next.isEmpty() && !slow) free++
        val ends = !slow && (full || free > freeTurns || scene.leaving(heard))
        next.filter { it.sound != null }.forEach { emit(it) }
        val written = next.filter { it.who != null && it.text.isNotEmpty() }
        val note = if (slow) Prompts.again(learner) else if (ends) Prompts.farewell(learner) else Prompts.moment(learner, written.map { it.who!!.name to it.text })
        var last: Cue? = null
        var asked = false
        play(Prompts.heard(learner, heard, note), heard) {
            asked = '?' in it.text || asked && last?.who == it.who
            last = it
            emit(it)
        }
        // Nothing usable came: the scene goes on as it was written.
        if (last == null) (if (ends || written.isEmpty()) scene.answer(heard).cues else next.filter { it.sound == null }).forEach { emit(it) } else if (!ends && !asked) emit(scene.invite(last!!.who))
        finished = ends
    }

    private suspend fun play(message: String, heard: String, onCue: suspend (Cue) -> Unit) {
        val lines = GroupLines(scenario.cast, learner.name, heard)
        val raw = StringBuilder()
        var shown = 0
        var said = 0
        val careful = learner.isChild || scenario.cast.any { it.child }
        suspend fun say(c: Cue) {
            if (said >= MOST_LINES || !Decency.fits(c.text, careful) || learner.isChild && Decency.pries(c.text)) return
            said++
            onCue(c)
        }
        call.say(message).collect { piece ->
            raw.append(piece)
            // The end mark may arrive cut in two, so nothing after an open bracket is read yet.
            val safe = raw.lastIndexOf("[").let { if (it < 0 || raw.indexOf("]", it) >= 0) raw.length else it }
            if (safe > shown && !lines.overstepped) {
                lines.add(raw.substring(shown, safe)).forEach { say(it) }
                shown = safe
            }
        }
        if (!lines.overstepped) (lines.add(raw.substring(shown.coerceAtMost(raw.length))) + lines.rest()).forEach { say(it) }
    }

    override fun close() = call.close()

    private companion object {
        const val MOST_LINES = 8
    }
}

internal class MindPartner(private val call: Writer, private val scenario: Scenario, private val learner: Learner, private val longCall: Int = LONG_CALL) : Partner {
    override var finished = false
    override var slow = false

    /** What was said last, sentence by sentence. */
    private var last: List<String> = SentenceSplitter().let { s -> s.add(scenario.opener + " ") + listOfNotNull(s.rest()) }

    override fun open() = listOf(Cue(scenario.person, scenario.opener))
    override fun caughtUp(before: List<Turn>): Flow<Cue>? {
        before.lastOrNull { !it.byLearner }?.let { t -> last = SentenceSplitter().let { s -> s.add(t.text + " ") + listOfNotNull(s.rest()) } }
        return before.lastOrNull()?.takeIf { it.byLearner }?.let { answer(it.text, before.count { t -> t.byLearner }) }
    }

    override fun silence(times: Int): Flow<Cue>? = when (times) {
        1 -> emptyFlow()
        2 -> flowOf(Cue(scenario.person, "Take your time. I'm still here."))
        else -> null
    }

    override fun answer(heard: String, turn: Int): Flow<Cue> {
        val again = Following.wantsAgain(heard, scenario.situation.leads)
        val lost = !again && Following.isLost(heard)
        slow = again || lost
        // The very same words, and at once: a model would find others, and that is no second chance to understand these.
        if (again || lost && call.full) return last.map { Cue(scenario.person, it) }.asFlow()
        return reply(heard, turn, lost)
    }

    private fun reply(heard: String, turn: Int, lost: Boolean): Flow<Cue> = flow {
        if (Prompts.areYouReal.containsMatchIn(heard)) return@flow emit(Cue(scenario.person, Prompts.CHARACTER))
        val s = SentenceSplitter()
        val raw = StringBuilder()
        var shown = 0
        val said = ArrayList<String>()
        val full = call.full
        suspend fun say(sentence: String) {
            val clean = Prompts.clean(sentence).first
            if (clean.isBlank() || !Decency.fits(clean, learner.isChild || scenario.person.child) || learner.isChild && Decency.pries(clean)) return
            said += clean
            // At once: whoever interrupts may ask to hear it again.
            last = said
            emit(Cue(scenario.person, clean))
        }
        call.say(if (lost) "$heard ${Prompts.easier(learner)}" else if (full || turn >= longCall) "$heard ${Prompts.wrapUp(learner)}" else heard).collect { piece ->
            raw.append(piece)
            // Marks like [END] may arrive cut in two, so nothing after a bracket is spoken yet.
            val safe = raw.indexOf("[").let { if (it < 0) raw.length else it }
            if (safe > shown) {
                s.add(raw.substring(shown, safe)).forEach { say(it) }
                shown = safe
            }
        }
        s.rest()?.let { say(it) }
        // Nothing usable came. Whoever did not understand hears the last words again; the others get a new subject.
        if (said.isEmpty()) {
            if (!lost) last = listOf("Let's talk about something else.", "What do you like doing at the weekend?")
            last.forEach { emit(Cue(scenario.person, it)) }
        }
        // Small models sometimes hang up after one answer: only a real goodbye counts.
        finished = !lost && Prompts.clean(raw.toString()).second && turn >= Prompts.MIN_TURNS || full || turn >= longCall + 1
    }

    override fun close() = call.close()
}
