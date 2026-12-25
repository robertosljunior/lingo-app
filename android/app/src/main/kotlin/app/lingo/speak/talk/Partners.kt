package app.lingo.speak.talk

import app.lingo.core.content.Decency
import app.lingo.core.floor.Agreement
import app.lingo.core.floor.Director
import app.lingo.core.floor.Ledger
import app.lingo.core.floor.Mode
import app.lingo.core.floor.Proposes
import app.lingo.core.floor.Question
import app.lingo.core.floor.Quiet
import app.lingo.core.floor.Reply
import app.lingo.core.floor.Retold
import app.lingo.core.floor.Stopped
import app.lingo.core.floor.Understood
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
import kotlinx.coroutines.flow.emitAll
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

    /**
     * Brings the scene to where it was when the line was cut, without a sound: what had been answered is answered once more. Returns what
     * the others were about to say to the last of it; null when they had said it already. See [GoingOn].
     */
    fun caughtUp(before: List<Turn>): Flow<Cue>? {
        open()
        var last: Flow<Cue>? = null
        var turn = 0
        for (t in before) if (t.byLearner) last = answer(t.text, ++turn) else while (isNext(t.text)) step(null)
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

    /** What the answer to the last question settles, in a scene that remembers it. */
    val settles: Question? get() = null

    /** Whoever sees to it that the others talk to each other, when somebody does. */
    val directed: DirectedPartner? get() = null

    /** What sounds like "give me a moment" or "it's too much" is what the question of this scene was about. */
    fun awaits(heard: String): Boolean = false

    /** These words of the others are what comes next in the scene: nobody had answered, and they had gone on by themselves. */
    fun isNext(said: String): Boolean = false

    /** They are what was left of the moment before, because the learner had cut in: see [DirectedPartner.cut]. */
    fun isStill(said: String): Boolean = false

    /** The learner has only put something right there: "No, I said Saturday." */
    fun putRight(heard: String) = Unit

    /** Every word is written, and a whole turn is known before anybody says it: [step] is what they say. */
    val written: Boolean get() = false

    /** On by one turn, with an answer or without one, and without a sound. @return what the scene has for it */
    fun step(heard: String?): List<Cue> = emptyList()

    /** The learner would rather go on to the next thing. */
    fun goOn(): Flow<Cue> = answer("Let's go on.", 0)
    fun close() {}
}

/** In a group somebody always answers quickly, and nobody in zero seconds. */
private suspend fun aMoment() = delay(180L + Random.nextLong(320))

/**
 * A group with somebody who sees to it that they talk to each other: see [Director]. Whoever writes the lines stays the same, and
 * whoever has switched it off never comes by here.
 */
internal class DirectedPartner(private val inner: Partner, private val director: Director, private val scenario: Scenario, /** The scene keeps its ideas by itself from now on. */ private val alone: () -> Unit) : Partner {
    @Volatile private var off = false

    /** What is said now comes from here alone, and not from the scene; and whether it is said once more, for somebody who has asked for that. */
    private var own = false
    private var onceMore = false
    override val finished: Boolean get() = inner.finished
    override val slow: Boolean get() = if (own) onceMore else inner.slow
    override val note: WordNote? get() = inner.note.takeIf { !own }
    override val directed: DirectedPartner get() = this
    private val clear get() = director.question ?: inner.settles

    /** How they talk to each other now: whoever has asked for it is out of the pressure. */
    val mode: Mode get() = director.floor.mode

    /** The lines of this turn that have not begun yet, whether they are said for the second time, and whether somebody has cut them off. */
    private val toCome = ArrayList<Cue>()
    private var twice = false
    private var wasCut = false

    /** The last line that did begin, and those that wait until somebody who has asked for a moment is back. */
    private var begun: Cue? = null
    private var waiting = emptyList<Cue>()

    /** [c] begins to be heard. */
    fun begins(c: Cue) {
        synchronized(toCome) { toCome.indexOfFirst { it.who == c.who && it.text == c.text }.takeIf { it >= 0 }?.let { begun = toCome.removeAt(it) } }
    }

    /** The learner cut in: whatever has not begun by now is not heard any more. */
    fun cut() = synchronized(toCome) { wasCut = true }

    private fun plan(c: Cue): Cue = c.also { synchronized(toCome) { if (c.who != null && c.text.isNotEmpty()) toCome += c } }

    /** What was still to come when the learner cut in; nothing when nobody did. A new turn begins. */
    private fun left(): List<Cue> = synchronized(toCome) {
        waiting.ifEmpty { if (wasCut) toCome.toList() else emptyList() }.also {
            toCome.clear()
            wasCut = false
            waiting = emptyList()
        }
    }

    /** A whole turn. */
    private fun say(first: List<Cue>, then: List<Cue> = emptyList(), again: Boolean = false): Flow<Cue> {
        twice = again
        (first + then).forEach(::plan)
        return flow {
            first.forEach { emit(it) }
            if (then.isNotEmpty()) aMoment()
            then.forEach { emit(it) }
        }
    }

    override fun open(): List<Cue> = through(inner.open()).onEach(::plan)

    /** With the same luck everybody says and decides the same again, so what holds among them is known. A model only has to know where it was. */
    override fun caughtUp(before: List<Turn>): Flow<Cue>? {
        through(inner.open())
        val open = before.lastOrNull()?.takeIf { it.byLearner }
        for ((i, t) in before.withIndex()) if (!t.byLearner) {
            while (inner.isNext(t.text)) through(inner.step(null))
        } else if (t !== open && before.getOrNull(i + 1)?.let { inner.isStill(it.text) } == true) {
            inner.putRight(t.text)
        } else if (t !== open) {
            val first = director.heard(read(t.text))
            if (first.goesOn) through(inner.step(t.text.takeIf { !first.skips }), begun = true)
        }
        return open?.let { answer(it.text, before.count { t -> t.byLearner }) }
    }

    private fun through(lines: List<Cue>, begun: Boolean = false): List<Cue> {
        if (!begun) director.begin()
        return lines.flatMap(director::add) + if (inner.finished) director.rest() else director.end()
    }

    override fun silence(times: Int): Flow<Cue>? {
        own = false
        onceMore = false
        val left = left()
        if (off) return inner.silence(times)
        // Whoever cut in and then said nothing wants to hear how it goes on.
        if (asksIn(left) && inner.written && !twice) return say(emptyList(), left, again = true).also { own = true }
        // The first time somebody offers help, in the way of this scene; after that the scene knows what to do.
        val offered = director.quiet(times * PATIENCE, if (mute) Quiet.Because.PHONE else Quiet.Because.LEARNER, PATIENCE)
        if (offered != null && times == 1) return say(offered).also { own = true }
        // A kind word is no moment for a new question: the old one still stands.
        return inner.silence(times)?.let { directed(it, more = times > 1) }
    }

    /** It is the microphone that is silent, and not the learner. */
    @Volatile var mute = false

    /** What the learner said, and how sure the ear was: known before [answer] is asked for. */
    var certainty = 1.0

    override fun answer(heard: String, turn: Int): Flow<Cue> {
        own = false
        onceMore = false
        val left = left()
        if (off) return inner.answer(heard, turn)
        // "Can you hear us?" "Yes, I can hear you", while they were about to propose something: nobody has said yes to what nobody has heard.
        val unasked = asksIn(left)
        val reply = read(heard).let { r -> if (unasked) r.copy(claims = clear?.named(heard).orEmpty()) else r }
        if (unasked && inner.written && !twice && !reply.leaves && reply.claims.isEmpty() && reply.wants != Reply.Wants.SKIP) return rest(reply, left)
        // Whoever did not follow, says goodbye or wants to hear it again is answered as ever.
        if (reply.wants == Reply.Wants.AGAIN || reply.wants == Reply.Wants.HELP || inner.finished) {
            director.heard(reply)
            director.begin()
            return go(heard, turn)
        }
        val first = director.heard(reply)
        if (!first.goesOn) return say(first.cues).also { own = true }
        return go(heard.takeIf { !first.skips }, turn, first.cues)
    }

    /** They say now what the learner has cut off, and then it is answered. "Sorry?" is about the last line that began, and whoever asks for a moment hears the rest when they are back. */
    private fun rest(reply: Reply, left: List<Cue>): Flow<Cue> {
        own = true
        val first = when (reply.wants) {
            Reply.Wants.NOTHING -> emptyList()
            Reply.Wants.AGAIN, Reply.Wants.HELP -> listOfNotNull(begun?.let { Cue(it.who, "${if (reply.wants == Reply.Wants.AGAIN) "Of course" else "No problem"}. ${it.text}") }).also { onceMore = true }
            else -> director.heard(reply).cues
        }
        if (reply.wants != Reply.Wants.TIME) return say(first, left, again = true)
        return say(first).also { waiting = left }
    }

    /** On with the scene or the model, behind what the others had to say first. */
    private fun go(heard: String?, turn: Int, first: List<Cue> = emptyList()): Flow<Cue> {
        if (inner.written) return say(first, through(inner.step(heard), begun = true))
        val next = directed(if (heard == null) inner.goOn() else inner.answer(heard, turn), begun = true)
        return flow {
            first.forEach { emit(plan(it)) }
            emitAll(next)
        }
    }

    private fun asksIn(lines: List<Cue>) = lines.any { c -> c.question != null || c.claims.any { it is Proposes } }

    private fun read(heard: String): Reply =
        Understood.of(heard, certainty, clear, Following.isLost(heard), Following.wantsAgain(heard, scenario.situation.leads), scenario.cast, answers = inner.awaits(heard))

    private fun directed(lines: Flow<Cue>, begun: Boolean = false, more: Boolean = true): Flow<Cue> = flow {
        twice = false
        if (!begun) director.begin()
        lines.collect { c ->
            // The plain talk is back in the middle of a turn: a line that was waiting for this one is said first.
            if (off) director.waiting()?.let { emit(it) }
            if (off) emit(c) else director.add(c).forEach { emit(plan(it)) }
        }
        if (off) {
            director.waiting()?.let { emit(it) }
            return@flow
        }
        // Whoever says goodbye asks nothing more.
        (if (inner.finished || !more) director.rest() else director.end()).forEach { emit(plan(it)) }
    }

    /** Pause, another way for the sound, or the end: what was planned is worth nothing any more. */
    fun stop(why: Stopped.What) = director.stop(why)

    /** The learner wants the plain talk back, now. */
    fun leave() {
        if (off) return
        off = true
        director.stop(Stopped.What.COMFORT)
        director.stop(Stopped.What.SWITCHED_OFF)
        alone()
    }
    override fun close() = inner.close()

    private companion object {
        const val PATIENCE = 9000L
    }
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
internal class GroupPartner(private val talk: GroupTalk, /** What was decided here the last time. */ private val past: Agreement? = null) : Partner {
    override var finished = false
    override var slow = false
    override var note: WordNote? = null
    override val settles: Question? get() = talk.settles
    override val written get() = true

    override fun open() = past?.let(talk::again) ?: talk.open()
    override fun awaits(heard: String) = talk.awaits(heard)
    override fun isNext(said: String) = talk.isNext(said)
    override fun isStill(said: String) = talk.isStill(said)
    override fun putRight(heard: String) = talk.putRight(heard)
    override fun step(heard: String?): List<Cue> = said(if (heard == null) talk.goOn() else talk.answer(heard))
    override fun goOn(): Flow<Cue> = play(step(null))
    override fun silence(times: Int): Flow<Cue>? = if (times > 2) null else play(said(talk.silence(times)))
    override fun answer(heard: String, turn: Int): Flow<Cue> = play(step(heard))

    private fun said(a: GroupTalk.Answer): List<Cue> {
        finished = a.ends
        slow = a.slow
        note = a.note
        return a.cues
    }

    private fun play(cues: List<Cue>): Flow<Cue> = flow {
        aMoment()
        cues.forEach { emit(it) }
    }
}

/**
 * Several people played by the language model. The written scene is the skeleton: it says what
 * happens next, and the model plays it in its own words around what the learner has just said. When
 * the scene is over they improvise a little more, and the app decides when to say goodbye.
 */
internal class GroupMindPartner(
    private val call: Writer, private val scenario: Scenario, private val learner: Learner, private val opening: List<Cue>, private val scene: GroupTalk, private val freeTurns: Int,
    /** What was proposed and decided, when somebody keeps it: the model is told, each time it has changed. */
    private val ideas: Ledger? = null,
) : Partner {
    private var told = ""
    override var finished = false
    override var slow = false
    private var free = 0

    override fun open() = opening
    override fun awaits(heard: String) = scene.awaits(heard)
    override fun isNext(said: String) = scene.isNext(said)

    // The model was told what had been said. The written scene only has to know how far it had come, and what was decided on the way.
    override fun caughtUp(before: List<Turn>): Flow<Cue>? {
        val open = before.lastOrNull()?.takeIf { it.byLearner }
        for (t in before) when {
            !t.byLearner -> while (isNext(t.text)) step(null)
            t !== open -> step(t.text)
        }
        return open?.let { answer(it.text, before.count { t -> t.byLearner }) }
    }

    override fun step(heard: String?): List<Cue> {
        if (heard == null) return scene.moment()
        if (scene.lost(heard) || Prompts.areYouReal.containsMatchIn(heard)) return emptyList()
        scene.hears(heard)
        return next(heard)
    }

    /** What the scene has for them now; nothing for whoever says goodbye, or when it is over. */
    private fun next(heard: String): List<Cue> = (if (scene.leaving(heard)) emptyList() else scene.moment()).also { if (it.isEmpty()) free++ }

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
        if (!slow) scene.hears(heard)
        // What was written needs no model, and there is no room left to say it in other words.
        if (slow && full) return@flow scene.answer(heard).cues.forEach { emit(it) }
        val next = if (slow) emptyList() else if (full) emptyList<Cue>().also { free++ } else next(heard)
        val ends = !slow && (full || free > freeTurns || scene.leaving(heard))
        next.filter { it.sound != null }.forEach { emit(it) }
        val written = next.filter { it.who != null && it.text.isNotEmpty() }
        val note = if (slow) Prompts.again(learner) else if (ends) Prompts.farewell(learner) else Prompts.moment(learner, written.map { it.who!!.name to it.text })
        val standing = ideas?.let { Prompts.standing(learner, it, scenario.cast) }.orEmpty().takeIf { !slow && !ends && it != told }.orEmpty()
        if (standing.isNotEmpty()) told = standing
        // In its own words it may leave out what somebody was to propose: then it was not proposed.
        val retold = Retold(written)
        var last: Cue? = null
        var asked = false
        play(Prompts.heard(learner, heard, if (standing.isEmpty()) note else "$standing $note"), heard) {
            asked = '?' in it.text || asked && last?.who == it.who
            last = it
            emit(retold.of(it))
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
