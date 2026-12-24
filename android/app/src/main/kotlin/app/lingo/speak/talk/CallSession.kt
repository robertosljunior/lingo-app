package app.lingo.speak.talk

import app.lingo.core.content.Decency
import app.lingo.core.learning.Skills
import app.lingo.core.people.Person
import app.lingo.core.scenario.GroupScene
import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.SceneTalk
import app.lingo.core.scenario.Turn
import app.lingo.core.scenario.WordNote
import app.lingo.core.scenario.names
import app.lingo.core.talk.Alike
import app.lingo.core.talk.Cue
import app.lingo.core.talk.GoalTracker
import app.lingo.core.talk.GroupLines
import app.lingo.core.talk.GroupTalk
import app.lingo.core.talk.GuidedTalk
import app.lingo.core.talk.Mood
import app.lingo.core.talk.SentenceSplitter
import app.lingo.core.talk.Starters
import app.lingo.core.speech.Heard
import app.lingo.core.talk.TurnDetector
import app.lingo.speak.Kit
import app.lingo.speak.audio.Hearing
import app.lingo.speak.data.Profile
import app.lingo.speak.diagnostics.BlackBox
import java.util.Collections
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class CallPhase { RINGING, SPEAKING, LISTENING, WRITING, THINKING, PAUSED, WRAPPING_UP, DONE, FAILED }

data class CallView(
    val phase: CallPhase = CallPhase.RINGING,
    /** What is being said, growing sentence by sentence; in a group, the last two who spoke. */
    val captions: List<Caption> = emptyList(),
    /** The learner's last words, as understood. */
    val heard: String = "",
    val goals: List<Boolean> = emptyList(),
    val hints: List<String> = emptyList(),
    /** The word that was just explained. */
    val note: WordNote? = null,
    /** The learner has just tried it in Portuguese. */
    val portuguese: Boolean = false,
    /** Somebody asked for more time to think, and has it. */
    val patient: Boolean = false,
    val thinkingOfHints: Boolean = false,
    val turns: Int = 0,
    val sessionId: Long = 0,
    val problem: String? = null,
    /** Whether the language model answers or the written scene, and why. */
    val manner: Manner? = null,
)

enum class Manner(val title: String) { FREE("conversa livre"), GUIDED("conversa guiada"), NO_ROOM("guiada: pouca memória agora"), FAILED("guiada: a livre não abriu"), RESTING("guiada: a livre está em repouso") }

data class Caption(val who: String, val text: String)

/** Whoever answers the learner: the language model, or the guided scene when there is none. */
private interface Partner {
    fun open(): List<Cue>
    /** Sentences, as soon as each one is complete. */
    fun answer(heard: String, turn: Int): Flow<Cue>
    /** What happens when the learner says nothing for the [times]th time in a row; null puts the call on hold. */
    fun silence(times: Int): Flow<Cue>?
    val finished: Boolean
    val slow: Boolean get() = false
    val note: WordNote? get() = null
    fun close() {}
}

private class GuidedPartner(private val scenario: Scenario, name: String, scene: SceneTalk?) : Partner {
    private val talk = GuidedTalk(scenario, name, talk = scene)
    override var note: WordNote? = null
    override var finished = false
    override var slow = false

    override fun open() = listOf(Cue(scenario.person, scenario.opener))
    override fun silence(times: Int): Flow<Cue>? = when (times) {
        1 -> emptyFlow()
        2 -> flowOf(Cue(scenario.person, "Take your time. I'm still here."))
        else -> null
    }

    override fun answer(heard: String, turn: Int): Flow<Cue> = flow {
        // Nobody answers in zero seconds.
        delay(350L + Random.nextLong(450))
        val r = talk.answer(heard)
        finished = r.ends
        slow = r.slow
        note = r.note
        SentenceSplitter().let { s -> (s.add(r.text + " ") + listOfNotNull(s.rest())).forEach { emit(Cue(scenario.person, it)) } }
    }
}

/** Several people from a written scene. */
private class GroupPartner(private val talk: GroupTalk) : Partner {
    override var finished = false
    override var slow = false
    override var note: WordNote? = null

    override fun open() = talk.open()
    override fun silence(times: Int): Flow<Cue>? = if (times > 2) null else play { talk.silence(times) }
    override fun answer(heard: String, turn: Int): Flow<Cue> = play { talk.answer(heard) }

    private fun play(next: () -> GroupTalk.Answer): Flow<Cue> = flow {
        // In a group somebody always answers quickly.
        delay(180L + Random.nextLong(320))
        val a = next()
        finished = a.ends
        slow = a.slow
        note = a.note
        a.cues.forEach { emit(it) }
    }
}

/**
 * Several people played by the language model. The written scene is the skeleton: it says what
 * happens next, and the model plays it in its own words around what the learner has just said. When
 * the scene is over they improvise a little more, and the app decides when to say goodbye.
 */
private class GroupMindPartner(private val call: Mind.Call, private val scenario: Scenario, private val learner: Learner, private val opening: List<Cue>, private val scene: GroupTalk, private val freeTurns: Int) : Partner {
    override var finished = false
    override var slow = false
    private var free = 0

    override fun open() = opening
    override fun silence(times: Int): Flow<Cue>? = when (times) {
        1 -> scene.silence(1).cues.asFlow()
        2 -> scene.moment().asFlow()
        else -> null
    }

    override fun answer(heard: String, turn: Int): Flow<Cue> = flow {
        if (Prompts.areYouReal.containsMatchIn(heard)) return@flow emit(Cue(scenario.cast.random(), Prompts.CHARACTER))
        slow = scene.lost(heard)
        val next = if (slow || scene.leaving(heard)) emptyList() else scene.moment()
        if (next.isEmpty() && !slow) free++
        val ends = !slow && (free > freeTurns || scene.leaving(heard))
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
            if (said >= MOST_LINES || !Decency.fits(c.text, careful)) return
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

private class MindPartner(private val call: Mind.Call, private val scenario: Scenario, private val learner: Learner) : Partner {
    override var finished = false

    override fun open() = listOf(Cue(scenario.person, scenario.opener))
    override fun silence(times: Int): Flow<Cue>? = when (times) {
        1 -> emptyFlow()
        2 -> flowOf(Cue(scenario.person, "Take your time. I'm still here."))
        else -> null
    }

    override fun answer(heard: String, turn: Int): Flow<Cue> = flow {
        if (Prompts.areYouReal.containsMatchIn(heard)) return@flow emit(Cue(scenario.person, Prompts.CHARACTER))
        val s = SentenceSplitter()
        val raw = StringBuilder()
        var shown = 0
        var said = 0
        suspend fun say(sentence: String) {
            val clean = Prompts.clean(sentence).first
            if (clean.isBlank() || !Decency.fits(clean, learner.isChild || scenario.person.child)) return
            said++
            emit(Cue(scenario.person, clean))
        }
        call.say(if (turn >= LONG_CALL) "$heard ${Prompts.wrapUp(learner)}" else heard).collect { piece ->
            raw.append(piece)
            // Marks like [END] may arrive cut in two, so nothing after a bracket is spoken yet.
            val safe = raw.indexOf("[").let { if (it < 0) raw.length else it }
            if (safe > shown) {
                s.add(raw.substring(shown, safe)).forEach { say(it) }
                shown = safe
            }
        }
        s.rest()?.let { say(it) }
        if (said == 0) emit(Cue(scenario.person, "Let's talk about something else. What do you like doing at the weekend?"))
        // Small models sometimes hang up after one answer: only a real goodbye counts.
        finished = Prompts.clean(raw.toString()).second && turn >= Prompts.MIN_TURNS || turn >= LONG_CALL + 1
    }

    override fun close() = call.close()

    private companion object {
        const val LONG_CALL = 13
    }
}

/**
 * One video call, with one person or several, from the first ring to the report. The learner's sounds
 * are judged in the background while the others speak, so the talk never stops to give marks.
 */
class CallSession(private val kit: Kit, private val who: Profile, val scenario: Scenario, noise: Noise, private val scope: CoroutineScope) {
    private val engines = kit.engines
    private val study = kit.study
    private val dao = kit.dao
    private val quiet = kit.quiet
    private val ambience = kit.ambience
    private val people: List<Person> = scenario.cast
    val stage = Stage(people, engines, kit.sounds, ambience)

    @Volatile private var noise = noise
    private val view = MutableStateFlow(CallView(goals = scenario.situation.goals.map { false }))
    val state: StateFlow<CallView> = view.asStateFlow()
    private val heardNow = MutableStateFlow(Hearing(0f, false, 0))

    /** The microphone changes thirty times a second, so it is kept apart: only its little meter has to follow. */
    val hearing: StateFlow<Hearing> = heardNow.asStateFlow()

    /** What the scene brings besides its lines; null when the learner invented it. Read in the background, with the models. */
    private var goals = GoalTracker(scenario.situation.goals)
    private var scene: SceneTalk? = null
    private val turns = ArrayList<Turn>()
    private val judging = ArrayList<Job>()
    private var partner: Partner? = null

    /** When the learner said their last word, until somebody answers; and how long each answer took, as the learner feels it. */
    private var silentSince = 0L
    private var lastVoice = 0L
    private val waits = Collections.synchronizedList(ArrayList<Long>())

    /** The words are looked for while the learner is still silent. */
    private val ahead = Ahead(kit.scope) { engines.hear(it) }

    /** How often the learner stopped an answer that had hardly begun: they had not finished, and were cut. */
    private var cuts = 0
    @Volatile private var spokeAt = 0L

    /** A number that may have been another one, and the sound of the sentence it was in, until the learner says which. */
    private var number: Pair<Alike.Doubt, FloatArray>? = null

    /** How often in a row somebody had to ask for English. */
    private var strange = 0

    /** From B1 on people talk as people do; asked to say it again they say every word. */
    @Volatile private var everyday = false

    /** How often in a row the phone was out of memory when it was the learner's turn. */
    private var starved = 0

    /** What the learner is answering. */
    private var question = scenario.opener

    /** The last sentence was not understood well, and the learner was asked to say it again. */
    private var doubted = false

    /** The language model takes part in this call. */
    @Volatile private var minded = false
    private var learner = Learner(who.name, who.isChild, who.level)
    private var main: Job? = null
    private var position = 0

    @Volatile private var tapped = false
    @Volatile private var hangUp = false
    @Volatile private var away = false
    @Volatile private var writing = false
    @Volatile private var written: String? = null
    private val cut: Boolean get() = tapped || hangUp || away

    /** How loud the place behind the voices is, from now on. */
    fun setNoise(n: Noise) {
        val was = noise
        noise = n
        if (view.value.phase !in listOf(CallPhase.RINGING, CallPhase.PAUSED, CallPhase.DONE, CallPhase.WRAPPING_UP)) if (was == Noise.OFF) ambience.start(scenario.soundsLike, n) else ambience.set(n)
    }

    fun start() {
        if (main != null) return
        engines.engage(this)
        engines.mind.current?.stopAsking()
        quiet.ask(::pause)
        BlackBox.note("ligação: ${scenario.situation.id} com ${people.joinToString("+") { it.id }}, ${scenario.soundsLike.id}, ${BlackBox.memory()}")
        scope.launch { state.map { it.phase }.distinctUntilChanged().collect { BlackBox.note("ligação: $it${if (it == CallPhase.THINKING) ", ${BlackBox.memory()}" else ""}") } }
        main = scope.launch {
            try {
                ring()
                talk()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                BlackBox.note("a ligação falhou", e)
                view.update { it.copy(phase = CallPhase.FAILED, problem = "A ligação caiu. O que você já falou está salvo.") }
            } finally {
                withContext(NonCancellable) {
                    stage.hush()
                    partner?.close()
                    kit.calling.compareAndSet(view.value.sessionId, 0L)
                    // Another call may have begun while this one was ending: the place, the sound and the models are its own now.
                    if (engines.release(this@CallSession)) {
                        ambience.stop()
                        quiet.leave()
                    }
                }
            }
        }
    }

    /** "I'm done": ends the learner's turn without waiting for silence, or interrupts the other person. */
    fun tap() {
        tapped = true
        BlackBox.note("toque durante ${view.value.phase}")
        if (view.value.phase == CallPhase.SPEAKING) {
            stage.hush()
            if (!hangUp && !away && System.currentTimeMillis() - spokeAt < 1800 && ++cuts == 2) BlackBox.note("esta pessoa precisa de mais tempo: espero mais")
        }
    }

    fun end() {
        hangUp = true
        tap()
    }

    /** For places where nobody can speak aloud: the talk goes on, but there are no sounds to judge. */
    fun write(on: Boolean) {
        writing = on
        if (on) tapped = true
    }

    fun send(text: String) {
        if (text.isNotBlank()) written = text.trim()
    }

    /** Another app came to the front, maybe a real phone call: the talk waits for the learner. */
    fun pause() {
        if (view.value.phase !in setOf(CallPhase.RINGING, CallPhase.SPEAKING, CallPhase.LISTENING, CallPhase.WRITING, CallPhase.THINKING)) return
        away = true
        tap()
    }

    fun resume() {
        if (view.value.phase != CallPhase.PAUSED) return
        quiet.ask(::pause)
        view.update { it.copy(phase = CallPhase.LISTENING) }
    }

    private suspend fun hold() {
        silentSince = 0
        view.update { it.copy(phase = CallPhase.PAUSED) }
        ambience.stop()
        while (view.value.phase == CallPhase.PAUSED && !hangUp) delay(120)
        away = false
        if (!hangUp) ambience.start(scenario.soundsLike, noise)
    }

    /** The ring is not decoration: it covers the time the models need to wake up. */
    private suspend fun ring() = coroutineScope {
        val session = study.startCall(who, scenario)
        view.update { it.copy(sessionId = session) }
        kit.calling.value = session
        val facts = study.known(who, people)
        learner = learner.copy(memories = facts, practise = scenario.focusSkillIds.mapNotNull { Skills[it]?.english })
        everyday = who.level >= EVERYDAY_FROM && kit.settings.melted(who.id).first()
        val began = System.currentTimeMillis()
        minded = engines.hasMind && engines.roomForMind()
        val roomy = minded
        // Awake and without room for the others: it goes back before the voices and the ears come in.
        if (!minded && engines.mind.loaded) engines.mind.free()
        if (minded) view.update { it.copy(manner = Manner.FREE) }
        if (!engines.roomy(minded)) {
            // The marks of the last call may still be coming: they go on when this one is over.
            engines.phones.free()
            engines.grammar.free()
        }
        val ready = listOf(
            launch {
                engines.voices.use { v ->
                    v.learn(who.name)
                    v.prepare(people)
                }
            },
            launch { engines.ears.warm() },
            launch(Dispatchers.Default) { engines.knowledge.lexicon },
        )
        ambience.prepare(Stage.SCENE_SOUNDS)
        withContext(Dispatchers.Default) {
            scene = engines.knowledge.situations.talk(scenario.situation.id)
            goals = GoalTracker(scenario.situation.goals, engines.knowledge.waysToReachGoals(scenario.situation.id), engines.knowledge.intention)
        }
        partner = if (scenario.isGroup) withContext(Dispatchers.Default) { group() } else {
            (if (minded) awaken { MindPartner(it.call(Prompts.persona(scenario, learner), scenario.opener), scenario, learner) } else null) ?: GuidedPartner(scenario, who.name, scene)
        }
        ready.joinAll()
        val gasped = minded && engines.gasping()
        if (gasped) {
            partner?.close()
            engines.mind.free()
            minded = false
            partner = if (scenario.isGroup) withContext(Dispatchers.Default) { group() } else GuidedPartner(scenario, who.name, scene)
        }
        view.update { it.copy(manner = if (minded) Manner.FREE else if (gasped || engines.hasMind && !roomy) Manner.NO_ROOM else if (roomy) Manner.FAILED else if (engines.mindResting) Manner.RESTING else Manner.GUIDED) }
        delay((RING_MS - (System.currentTimeMillis() - began)).coerceAtLeast(0))
    }

    /** Kept from the moment it exists: whoever hangs up while it is being made must still be able to close it. */
    private suspend fun awaken(make: (Mind) -> Partner): Partner? = try {
        engines.mind.use { m -> make(m).also { partner = it } }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Throwable) {
        BlackBox.note("sem modelo de linguagem, sigo o que está escrito", e)
        minded = false
        null
    }

    /** The written scene plays the first moment; from then on the language model improvises, if there is one. */
    private suspend fun group(): Partner {
        val written = engines.knowledge.groups[scenario.situation.id]
        val scene = written ?: GroupScene.improvised(scenario)
        if (!minded) return GroupPartner(GroupTalk(scene, people, who.name))
        return awaken { mind ->
            // Of an own scene only the beginning is written: the rest is for the language model to play.
            val talk = GroupTalk(if (written == null) scene.onlyOpening() else scene, people, who.name)
            val opening = talk.open()
            val lines = opening.filter { it.who != null && (it.text.isNotEmpty()) }.joinToString("\n") { "${it.who!!.name}: ${if (it.laugh) "[laughs] " else ""}${it.text}" }
            GroupMindPartner(mind.call(Prompts.group(scenario, learner), lines, longest = 190), scenario, learner, opening, talk, freeTurns = if (written == null) 9 else 3)
        } ?: GroupPartner(GroupTalk(scene, people, who.name))
    }

    private suspend fun talk() {
        val p = partner!!
        if (away) hold() else ambience.start(scenario.soundsLike, noise)
        stage.greeting = true
        speak(p.open().asFlow(), slow = false)
        stage.greeting = false
        // Prepared while the learner gives the first answer, when nobody else needs the voice.
        if (minded) scope.launch(Dispatchers.Default) { (fillers + aloud).forEach { f -> runCatching { engines.voices.use { it.speak(people.first(), f) { _, _ -> !hangUp } } } } }
        var silences = 0
        while (!hangUp && !p.finished) {
            if (away) hold()
            // Better a goodbye and a report than an app that closes in the middle of a sentence. Once may be chance.
            starved = if (minded && engines.starving()) starved + 1 else 0
            if (starved >= 2 && turns.any { it.byLearner }) {
                view.update { it.copy(problem = NO_MEMORY) }
                speak(flowOf(Cue(people.first(), "Oh, I'm so sorry, I have to go now! It was lovely talking to you, ${who.name}. Bye!")), slow = false)
                break
            }
            if (writing) {
                read()?.let { text ->
                    silences = 0
                    writing = false
                    reply(text, null, p)
                }
                continue
            }
            val pcm = hear()
            if (hangUp) break
            if (away || writing) continue
            if (pcm == null) {
                // Silence is not a mistake: first a hint, then an invitation, then the call waits.
                if (++silences == 1) askForHints()
                val help = p.silence(silences)
                if (help != null) {
                    // One person only says "take your time"; in a group the others go on, and ask something new.
                    speak(help, slow = false, asks = scenario.isGroup)
                } else {
                    hold()
                    silences = 0
                }
                continue
            }
            silences = 0
            silentSince = lastVoice
            think(pcm, p)
        }
        finish()
    }

    /** What the learner writes, or null when they want to speak again. */
    private suspend fun read(): String? {
        written = null
        stage.mood(Mood.LISTENING)
        view.update { it.copy(phase = CallPhase.WRITING) }
        while (writing && !hangUp && !away) written?.let { return it } ?: delay(80)
        return null
    }

    private suspend fun hear(): FloatArray? {
        tapped = false
        stage.mood(Mood.LISTENING)
        heardNow.value = Hearing(0f, false, 0)
        view.update { it.copy(phase = CallPhase.LISTENING) }
        ambience.hush(true)
        return try {
            val turn = TurnDetector(who.level, who.isChild, maxOf(kit.settings.patience(who.id).first(), if (cuts >= 2) 1.4 else 1.0))
            kit.listener.listen(turn, if (view.value.hints.isEmpty()) 9000 else 14000, { tapped || hangUp }, { p ->
                val words = ahead.begin(p.answer)
                kit.scope.launch { engines.wait(p.pcm, { words?.await()?.getOrNull()?.text }) { turn.opinion(p.number, it) } }
            }) { heardNow.value = it }
                .also { if (it != null) lastVoice = System.currentTimeMillis() - turn.quietMs }
        } finally {
            ambience.hush(false)
        }
    }

    private suspend fun think(pcm: FloatArray, p: Partner) {
        stage.nod()
        stage.mood(Mood.THINKING)
        view.update { it.copy(phase = CallPhase.THINKING, hints = emptyList(), portuguese = false, captions = emptyList()) }
        val said = coroutineScope {
            val words = async { ahead.of(pcm) }
            // People make a little sound while they think; here it also hides the time of the model.
            if (minded && Random.nextFloat() < 0.6f) fillers.random().let { f ->
                if (engines.voices.use { it.ready(people.first(), f) } != null) stage.perform(flowOf(Cue(people.first(), f)), who.voiceSpeed, { cut }) { }
            }
            words.await()
        }
        val text = said.text
        // Nobody on the call speaks Portuguese, but nobody pretends not to have noticed either. Twice is enough: then it may be the ears.
        if (said.portuguese && strange < 2) {
            strange++
            BlackBox.note("ouvi português")
            speak(flowOf(Cue(people.first(), (if (who.isChild) inEnglishPlease.take(2) else inEnglishPlease).random())), slow = false, asks = false)
            view.update { it.copy(portuguese = true) }
            return askForHints()
        }
        strange = 0
        // Going on as if a badly heard sentence had been understood is what makes a talk feel deaf. Once is enough: twice would be a wall.
        if (text.isNotBlank() && !doubted && said.certainty < Heard.CLEAR) {
            doubted = true
            BlackBox.note("não entendi bem: certeza ${(said.certainty * 100).toInt()}%")
            view.update { it.copy(heard = text) }
            return speak(flowOf(Cue(people.first(), unsure.random())), slow = false, asks = false)
        }
        doubted = false
        // "Thirteen or thirty?" The answer puts the sentence right, and only then does the talk go on with it.
        number?.let { (doubt, sound) ->
            number = null
            doubt.settled(text)?.let { return reply(it, sound, p, 1.0) }
        } ?: Alike.doubt(text, said.sure)?.let { d ->
            number = d to pcm
            view.update { it.copy(heard = text) }
            return speak(flowOf(Cue(people.first(), d.question)), slow = false, asks = false)
        }
        if (text.isBlank()) return speak(flowOf(Cue(people.random(), "Sorry, I didn't catch that. Could you say it again?")), slow = false, asks = false)
        reply(text, pcm, p, said.certainty.toDouble())
    }

    private suspend fun reply(text: String, pcm: FloatArray?, p: Partner, sure: Double? = null) {
        stage.mood(Mood.THINKING)
        view.update { it.copy(phase = CallPhase.THINKING, hints = emptyList(), portuguese = false, captions = emptyList(), note = null) }
        turns += Turn(true, text)
        withContext(Dispatchers.Default) { goals.hear(text) }
        view.update { it.copy(heard = text, turns = it.turns + 1, goals = goals.achieved) }
        val at = position++
        study.addTurn(view.value.sessionId, at, true, text, pcm, sure = sure)
        judge(at, text, pcm)
        val answer = p.answer(text, turns.count { it.byLearner })
        speak(if (minded) answer.notInSilence(4500) { aloud.filter { a -> engines.voices.use { it.ready(people.first(), a) } != null }.randomOrNull()?.let { Cue(people.first(), it) } } else answer, p.slow)
    }

    private fun judge(at: Int, text: String, pcm: FloatArray?) {
        val session = view.value.sessionId
        suspend fun work() {
            val grammar = runCatching { engines.check(text) }.onFailure { BlackBox.note("gramática", it) }.getOrNull()
            val speech = pcm?.let { runCatching { engines.judge(text, it, who) }.onFailure { e -> BlackBox.note("avaliação da fala", e) }.getOrNull() }
            study.saveJudgement(session, at, speech, grammar)
        }
        // A phone without room for everybody judges after the call, from the files: see [Desk].
        if (!engines.roomy(minded)) return
        judging += scope.launch(Dispatchers.Default) {
            // The answer comes first: the sounds are looked at while the other person is already speaking.
            withTimeoutOrNull(20_000) { view.first { it.phase != CallPhase.THINKING } }
            work()
        }
    }

    /**
     * Says [cues]. Another app may come to the front at any moment, also while the answer is being made: then it waits,
     * and the sentence that was cut is said again from its beginning.
     *
     * @param asks false for "can you say that again?": the learner still answers what was asked before it
     */
    private suspend fun speak(cues: Flow<Cue>, slow: Boolean, asks: Boolean = true) {
        // Whoever asked to hear it again hears it without the street behind it.
        if (slow) ambience.hush(true)
        val said = ArrayList<Caption>()
        val made = Collections.synchronizedList(ArrayList<Cue>())
        var next = cues.onEach { made += it }
        var at = -1
        while (true) {
            if (away) hold()
            if (hangUp) break
            tapped = false
            stage.perform(next, if (slow) who.voiceSpeed * 0.82f else who.voiceSpeed, { cut }, natural = everyday && !slow) { c ->
                val name = c.who!!.name
                if (silentSince > 0) {
                    spokeAt = System.currentTimeMillis()
                    waits += spokeAt - silentSince
                }
                silentSince = 0
                synchronized(said) {
                    val i = synchronized(made) { made.indexOfFirst { it === c } }
                    view.update { it.copy(phase = CallPhase.SPEAKING) }
                    if (i > at) {
                        at = i
                        // One person's sentences grow into one text; another voice starts a new line.
                        if (said.lastOrNull()?.who == name) said[said.lastIndex] = Caption(name, said.last().text + " " + c.text) else said += Caption(name, c.text)
                    }
                    view.update { it.copy(captions = said.takeLast(if (scenario.isGroup) 2 else 1), note = partner?.note) }
                }
            }
            if (!away) break
            val left = synchronized(made) { made.drop(at.coerceAtLeast(0)) }
            // Nothing had come yet: it is asked for once more.
            next = if (left.isEmpty()) cues.onEach { made += it } else left.asFlow()
        }
        if (slow) ambience.hush(false)
        if (said.isNotEmpty()) {
            val text = if (scenario.isGroup) said.joinToString("\n") { "${it.who}: ${it.text}" } else said.joinToString(" ") { it.text }
            if (asks) question = text
            turns += Turn(false, text)
            study.addTurn(view.value.sessionId, position++, false, text)
        }
    }

    /** The learner asked for it: from the next sentence on everybody waits longer, today and in the calls to come. */
    fun moreTime() {
        kit.scope.launch { kit.settings.setMoreTime(who.id, true) }
        view.update { it.copy(patient = true) }
    }

    /** Two ways to go on, for a learner who is stuck. */
    fun askForHints() {
        if (view.value.thinkingOfHints || view.value.hints.isNotEmpty()) return
        view.update { it.copy(hints = Starters.forQuestion(question)) }
    }

    private suspend fun finish() {
        stage.hush()
        ambience.stop()
        view.update { it.copy(phase = CallPhase.WRAPPING_UP) }
        partner?.close()
        partner = null
        val spoke = turns.count { it.byLearner }
        if (spoke == 0) {
            dao.deleteSession(view.value.sessionId)
            view.update { it.copy(phase = CallPhase.DONE, sessionId = 0) }
            return
        }
        // What is still being judged here is judged by the desk, from the file.
        judging.forEach { it.cancel() }
        val id = view.value.sessionId
        val mind = minded
        val roomy = engines.roomy(mind)
        if (mind && spoke >= 3) engines.guard.worked()
        BlackBox.note("ligação terminada com $spoke falas, ${BlackBox.memory()}")
        waits.sorted().takeIf { it.isNotEmpty() }?.let { w -> BlackBox.note("espera pela resposta: metade em até ${w[w.size / 2]} ms, 95% em até ${w[(w.size * 95 / 100).coerceAtMost(w.lastIndex)]} ms, ${w.size} respostas") }
        if (!roomy) {
            // This phone cannot hold everybody at once: who spoke and who listened leaves before the judges come in.
            engines.voices.free()
            engines.ears.free()
        }
        kit.desk.take(who, id, goals.achieved, ended = view.value.problem) {
            if (mind && !roomy) {
                // The language model still has the conversation to read, and the report may want a voice.
                engines.phones.free()
                engines.grammar.free()
            }
            if (mind && spoke >= 2) review(id) else if (mind && !engines.roomy(true)) engines.mind.free()
        }
        view.update { it.copy(phase = CallPhase.DONE) }
    }

    /** Better ways to say things take the language model a while: the report opens without them, and they come in when they are ready. */
    private fun review(id: Long) {
        val question = Prompts.review(turns.toList(), learner, people.names("and"))
        kit.reviewing.value = id
        kit.scope.launch {
            try {
                engines.mind.use { m -> Prompts.decode(m.ask("You help a learner of English after a conversation. Reply with JSON only.", question, Prompts.REVIEW_SCHEMA), Prompts.CallReview.serializer()) }
                    ?.let { study.addReview(who, id, it) }
            } catch (e: Exception) {
                BlackBox.note("revisão da conversa", e)
            } finally {
                kit.reviewing.compareAndSet(id, 0L)
                // Unless another call has begun, which needs it.
                if (!engines.roomy(true) && !engines.busy) engines.mind.free()
            }
        }
    }

    fun close() {
        main?.cancel() ?: engines.release(this)
        stage.hush()
    }

    private companion object {
        val fillers = GuidedTalk.fillers

        /** What people say when their answer takes a while. */
        val aloud = listOf("Let me think.", "Give me a second.", "That's a good question.")
        val inEnglishPlease = listOf(
            "Oh, that sounded like Portuguese! Can you try it in English? Take your time.", "I don't speak Portuguese yet! Say it in English, any way you can. I'll help you.", "Sorry, I only speak English. Can you say that in English?",
        )
        val unsure = listOf("Sorry, I didn't get all of that. Can you say it again?", "Hmm, I'm not sure I heard you right. One more time?", "Sorry, could you say that again for me?")
        const val RING_MS = 2600L
        const val EVERYDAY_FROM = 2.5
        const val NO_MEMORY = "O celular ficou sem memória livre, e a conversa terminou antes que o Android fechasse o app. Fechar outros apps antes de ligar costuma resolver."
    }
}
