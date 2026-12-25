package app.lingo.speak.talk

import app.lingo.core.floor.Act
import app.lingo.core.floor.Agreement
import app.lingo.core.floor.Can
import app.lingo.core.floor.Director
import app.lingo.core.floor.Floor
import app.lingo.core.floor.Ledger
import app.lingo.core.floor.Mode
import app.lingo.core.floor.Repartee
import app.lingo.core.floor.Stopped
import app.lingo.core.floor.Tone
import app.lingo.core.learning.Listening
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
import app.lingo.core.talk.Aside
import app.lingo.core.talk.Caption
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Following
import app.lingo.core.talk.Gist
import app.lingo.core.talk.GoalTracker
import app.lingo.core.talk.GroupTalk
import app.lingo.core.talk.GuidedTalk
import app.lingo.core.talk.Mood
import app.lingo.core.talk.Starters
import app.lingo.core.speech.Heard
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.TurnDetector
import app.lingo.core.voice.Direction
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Intent
import app.lingo.core.voice.Line
import app.lingo.core.voice.Moment
import app.lingo.core.voice.Purpose
import app.lingo.speak.Kit
import app.lingo.speak.audio.Hearing
import app.lingo.speak.audio.Listener
import app.lingo.speak.audio.Quiet
import app.lingo.speak.data.CaptionMode
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Settings
import app.lingo.speak.diagnostics.BlackBox
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import kotlin.random.Random
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class CallPhase { RINGING, SPEAKING, LISTENING, WRITING, THINKING, PAUSED, WRAPPING_UP, DONE, FAILED }

data class CallView(
    val phase: CallPhase = CallPhase.RINGING,
    /** What is being said, growing sentence by sentence; in a group, everything of this turn, see [app.lingo.core.talk.CaptionLines]. */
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
    /** Something about the sound that the learner can do something about, shown for one turn. */
    val notice: String? = null,
    /** Whether the language model answers or the written scene, and why. */
    val manner: Manner? = null,
    /** How the others treat each other, when somebody sees to it; null in the plain talk. */
    val lively: Mode? = null,
)

enum class Manner(val title: String) { FREE("conversa livre"), GUIDED("conversa guiada"), NO_ROOM("guiada: pouca memória agora"), FAILED("guiada: a livre não abriu"), RESTING("guiada: a livre está em repouso") }

/**
 * One video call, with one person or several, from the first ring to the report. The learner's sounds
 * are judged in the background while the others speak, so the talk never stops to give marks.
 */
class CallSession(
    private val kit: Kit, private val who: Profile, val scenario: Scenario, noise: Noise, private val scope: CoroutineScope,
    /** The call that goes on after the line was cut, see [GoingOn]; 0 for a new one. */
    private val before: Long = 0,
) {
    private val engines = kit.engines
    private val study = kit.study
    private val dao = kit.dao
    private val quiet = kit.quiet
    private val ambience = kit.ambience
    private val people: List<Person> = scenario.cast
    val stage = Stage(people, { cue, natural, pace, onChunk -> engines.say(line(cue.who!!, cue.text, natural, pace, cue.intent.takeIf { Settings.Lively.ACTING in lively } ?: Intent.PLAIN, pauses = cue.murmur?.clip != null), onChunk) }, kit.sounds, ambience, kit.murmurs).also { it.murmured = ::murmur }

    /** What somebody says on this call. The captions show [text], whatever melts on the way. */
    private fun line(p: Person, text: String, natural: Boolean = false, pace: Float = who.voiceSpeed, intent: Intent = Intent.PLAIN, pauses: Boolean = false) =
        Line(p.id, text, if (natural) engines.knowledge.connected.of(text).voiced ?: text else text, pace, intent, purpose = if (scenario.isGroup) Purpose.GROUP else Purpose.CALL, owner = who.id, pauses = pauses)

    /** Something short that was made before it is needed, and is said the way everything else is. */
    private fun ready(text: String) = engines.desk.ready(line(people.first(), text, everyday))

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

    /** The microphone has given nothing but zeros since it was opened. */
    @Volatile private var mute = false

    /** The others talk to each other as well, for whoever turned that on: see [DirectedPartner]. */
    private var lively = emptySet<Settings.Lively>()

    /** How often they did what on a lively call, and in which mode: numbers for the technical record. */
    private val did = java.util.TreeMap<Act, Int>()
    private var directed: Mode? = null

    /** What was proposed and decided in this scene. */
    private var decided: Ledger? = null

    /** What they had decided here the last time, when it was asked for in this call. */
    private var past: Agreement? = null

    /** When the learner said their last word, until somebody answers; and how long each answer took, as the learner feels it. */
    private var silentSince = 0L
    private var lastVoice = 0L
    private val waits = Collections.synchronizedList(ArrayList<Long>())

    /** The words are looked for while the learner is still silent. */
    private val ahead = Ahead(kit.scope) { engines.hear(it) }

    /** How often the learner stopped an answer that had hardly begun: they had not finished, and were cut. */
    private var cuts = 0
    @Volatile private var spokeAt = 0L

    /** A sentence with a number that may have been another one, until the learner says which. */
    private class Open(val doubt: Alike.Doubt, val sound: FloatArray, val sure: Double, /** How often it was asked. */ val times: Int = 1)
    private var number: Open? = null

    /** An answer is on its way and nobody has heard any of it: a second tap on "I'm done" may not throw it away. */
    @Volatile private var awaited = false

    /** Faces and pace follow how a line is meant: only for who turned it on, see Settings.expressive. */
    private var expressive = false

    /** It is the turn of the others, from the last word of the learner to the last of theirs. */
    @Volatile private var theirs = false

    /** How many answers were spoken, and whether the words of the others could be read in any part of the call. */
    private var spokenAnswers = 0
    @Volatile private var couldRead: Boolean? = null

    /** What was said to the learner and waited for an answer, how much of it they asked to hear again, and how often that was enough. */
    private var lines = 0
    private var again = 0
    private var solved = 0
    private var wasSlow = false

    /** The learner may interrupt by speaking: whether they want to, who listens for it, and what was heard until the others stopped. */
    @Volatile private var upright = false

    /** The answer that was cut by a voice, until it is known whose voice it was. */
    @Volatile private var overheard = false
    private var cutShort: List<Cue> = emptyList()
    private var watching: Job? = null
    private var ear: Listener.Ear? = null

    /** How often in a row somebody had to ask for English. */
    private var strange = 0

    /** From B1 on people talk as people do; asked to say it again they say every word. */
    @Volatile private var everyday = false

    /** More time was asked for in this very silence. */
    @Volatile private var granted = false

    /** The first words of a call that goes on; null for a new one. */
    private var back: Flow<Cue>? = null

    /** What a written scene leaves to chance is the same as long as it is the same call. */
    private var luck: Random = Random.Default

    /** How often in a row the phone was out of memory when it was the learner's turn. */
    private var starved = 0

    /** What the learner is answering. */
    private var question = scenario.opener

    /** The last sentence was not understood well, and the learner was asked to say it again. */
    private var doubted = false

    /** Somebody has said already that they were not sure of having heard it right. */
    private var checked = false

    /** The language model takes part in this call. */
    @Volatile private var minded = false
    private var learner = Learner(who.name, who.isChild, who.level)
    private var main: Job? = null
    private var ticket: Quiet.Ticket? = null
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
        ticket = quiet.ask(::pause)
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
                    deaf()
                    stage.hush()
                    stage.clock.summary().forEach(BlackBox::note)
                    partner?.close()
                    kit.calling.compareAndSet(view.value.sessionId, 0L)
                    // Another call may have begun while this one was ending: the place, the sound and the models are its own now.
                    if (engines.release(this@CallSession)) ambience.stop()
                    ticket?.let(quiet::leave)
                }
            }
        }
    }

    /** "I'm done": ends the learner's turn without waiting for silence, or interrupts the other person. */
    fun tap() {
        BlackBox.note("toque durante ${view.value.phase}")
        if (awaited && !hangUp && !away) return
        tapped = true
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
        if (on && !theirs) tapped = true
    }

    /** The words of the others are on the screen or not, as the learner likes it in this call. Before the first of them nothing could be read. */
    fun captions(shown: Boolean) {
        couldRead = shown || couldRead == true && turns.isNotEmpty()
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
        ticket = quiet.ask(::pause)
        // No microphone is open while they still think: the screen may not say "your turn".
        view.update { it.copy(phase = if (theirs) CallPhase.THINKING else CallPhase.LISTENING) }
    }

    /** Nobody listens while others talk any more, and the microphone is free. */
    private suspend fun deaf() {
        watching?.cancelAndJoin()
        watching = null
        ear?.close()
        ear = null
    }

    /** With headphones the others hear at once when the learner has something to say. */
    private fun watch() {
        if (!upright || watching != null || cut || !quiet.headphones()) return
        ear?.close()
        val e = kit.listener.ear().also { ear = it }
        watching = scope.launch {
            try {
                e.watch {
                    BlackBox.note("começou a falar por cima")
                    overheard = true
                    tap()
                }
            } catch (x: CancellationException) {
                throw x
            } catch (x: Exception) {
                // The call goes on as it does without headphones.
                BlackBox.note("escutar enquanto falam", x)
                upright = false
            }
        }
    }

    private suspend fun hold() {
        partner?.directed?.stop(Stopped.What.PAUSE)
        deaf()
        silentSince = 0
        view.update { it.copy(phase = CallPhase.PAUSED) }
        ambience.stop()
        while (view.value.phase == CallPhase.PAUSED && !hangUp) delay(120)
        away = false
        if (!hangUp) ambience.start(scenario.soundsLike, noise)
    }

    /** The ring is not decoration: it covers the time the models need to wake up. */
    private suspend fun ring() = coroutineScope {
        // What was said before the line was cut comes first of all: a call with something in it is never thrown away.
        val said = if (before > 0) dao.turns(before) else emptyList()
        said.forEach { turns += Turn(it.byLearner, it.text) }
        position = (said.lastOrNull()?.position ?: -1) + 1
        val session = if (said.isEmpty()) study.startCall(who, scenario) else before
        luck = Random(dao.session(session)?.startedAt ?: session)
        view.update { it.copy(sessionId = session, turns = turns.count { t -> t.byLearner }) }
        kit.calling.value = session
        val facts = study.known(who, people)
        learner = learner.copy(memories = facts, practise = scenario.focusSkillIds.mapNotNull { Skills[it]?.english })
        everyday = who.level >= EVERYDAY_FROM && kit.settings.melted(who.id).first()
        upright = kit.settings.speakingUp(who.id).first()
        expressive = kit.settings.expressive(who.id).first()
        // The other choices belong to the first one: without it none of them is there.
        lively = if (scenario.isGroup) kit.settings.lively(who.id).first().takeIf { Settings.Lively.LIVELY in it }.orEmpty() else emptySet()
        stage.lively = lively.isNotEmpty()
        val began = System.currentTimeMillis()
        // What is left of a lesson: the talk comes first, and that voice again only if there is room next to it.
        engines.qwen.free()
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
        val awake = CompletableDeferred<Unit>()
        val ready = listOf(
            launch {
                // A voice that takes as much memory as the language model asks for its room when that one is in its place.
                if (minded && engines.desk.wished(who.id, Engine.QWEN)) awake.await()
                engines.desk.prepare(people.map { line(it, "") }, who.name)
            },
            launch { engines.warmEars() },
            launch(Dispatchers.Default) { engines.knowledge.lexicon },
        )
        ambience.prepare(Stage.SCENE_SOUNDS)
        withContext(Dispatchers.Default) {
            scene = engines.knowledge.situations.talk(scenario.situation.id)
            goals = GoalTracker(scenario.situation.goals, engines.knowledge.waysToReachGoals(scenario.situation), engines.knowledge.intention)
            // Read here, and not on the screen's own thread when the first partner asks for it.
            engines.knowledge.meaning
            said.forEach { if (it.byLearner) goals.hear(it.text) }
        }
        if (said.isNotEmpty()) view.update { it.copy(goals = goals.achieved) }
        partner = if (scenario.isGroup) withContext(Dispatchers.Default) { group() } else {
            (if (minded) awaken { MindPartner(it.call(Prompts.persona(scenario, learner) + GoingOn.soFar(turns, people, who.name), scenario.opener), scenario, learner, if (who.minutesPerDay >= 20) VERY_LONG_CALL else LONG_CALL) } else null) ?: GuidedPartner(scenario, who.name, scene, engines.knowledge.meaning, luck)
        }
        awake.complete(Unit)
        ready.joinAll()
        // The large voice gives way first: somebody else can speak for these people, and nobody can think for them.
        if (engines.qwen.awake && engines.gasping()) engines.desk.without(Engine.QWEN)
        val gasped = minded && engines.gasping()
        if (gasped) {
            partner?.close()
            engines.mind.free()
            minded = false
            partner = if (scenario.isGroup) withContext(Dispatchers.Default) { group() } else GuidedPartner(scenario, who.name, scene, engines.knowledge.meaning, luck)
        }
        if (said.isNotEmpty()) back = GoingOn.words(partner!!, turns.toList(), people, who.name)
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
        val directs = Settings.Lively.LIVELY in lively
        val ideas = Ledger().also { decided = it }
        // The language model plays an own beginning each time; what is written may go on from the last time.
        past = if (directs && !minded && Settings.Lively.REMEMBER in lively) study.agreement(who, people, scene.situation.id) else null
        // It is something to try out: whatever may be wrong with it, the call itself goes on as it always did.
        fun directed(p: Partner, talk: GroupTalk): Partner = if (!directs) p else runCatching { DirectedPartner(p, director(scene, ideas), scenario, talk::alone) }.getOrElse { e ->
            BlackBox.note("sem a conversa viva, sigo o que está escrito", e)
            talk.alone()
            view.update { it.copy(lively = null) }
            directed = null
            p
        }
        fun written(): Partner = GroupTalk(scene, people, who.name, luck, engines.knowledge.meaning, ideas, directs).let { directed(GroupPartner(it, past), it) }
        if (!minded) return written()
        return awaken { mind ->
            // Of an own scene only the beginning is written: the rest is for the language model to play.
            val talk = GroupTalk(if (written == null) scene.onlyOpening() else scene, people, who.name, luck, engines.knowledge.meaning, ideas, directs)
            val opening = talk.open()
            val lines = opening.filter { it.who != null && (it.text.isNotEmpty()) }.joinToString("\n") { "${it.who!!.name}: ${if (it.laugh) "[laughs] " else ""}${it.text}" }
            directed(GroupMindPartner(mind.call(Prompts.group(scenario, learner, listening = directs) + GoingOn.soFar(turns, people, who.name), lines, longest = 190), scenario, learner, opening, talk, freeTurns = if (written == null) 9 else 3, ideas = ideas.takeIf { directs }), talk)
        } ?: written()
    }

    private fun director(scene: GroupScene, ideas: Ledger): Director {
        val can = Can(sounds = Settings.Lively.SIGNS in lively, overlap = Settings.Lively.OVERLAP in lively)
        val floor = Floor(people.map { it.id }, scene.mode, who.isChild, agreed = Settings.Lively.PRESSURE in lively, can = can, ideas = ideas)
        view.update { it.copy(lively = floor.mode) }
        directed = floor.mode
        return Director(people, who.name, floor, Repartee(people, who.name, scene.matters, if (can.sounds) kit.murmurs.of(people) else emptyList(), Random(luck.nextInt())), can = can, learning = scenario.situation.words, pace = who.voiceSpeed)
    }

    /** Back to the plain talk, in the middle of a call: nothing that was planned is said any more, and the call goes on. */
    fun plain() {
        partner?.directed?.leave()
        lively = emptySet()
        stage.lively = false
        view.update { it.copy(lively = null, notice = PLAIN) }
        BlackBox.note("a conversa volta ao modo normal")
    }

    private suspend fun talk() {
        val p = partner!!
        if (away) hold() else ambience.start(scenario.soundsLike, noise)
        stage.greeting = true
        speak(back ?: p.open().asFlow(), slow = false, moment = Moment(opening = true))
        stage.greeting = false
        // Prepared while the learner gives the first answer, when nobody else needs the voice.
        if (minded) scope.launch(Dispatchers.Default) { (fillers + aloud).forEach { f -> runCatching { engines.say(line(people.first(), f, everyday)) { !hangUp } } } }
        var silences = 0
        while (!hangUp && !p.finished) {
            if (away) hold()
            // Better a goodbye and a report than an app that closes in the middle of a sentence. Once may be chance.
            starved = if ((minded || engines.qwen.awake) && engines.starving()) starved + 1 else 0
            if (starved >= 2 && engines.qwen.awake) {
                engines.desk.without(Engine.QWEN)
                starved = 0
            }
            if (starved >= 2 && turns.any { it.byLearner }) {
                view.update { it.copy(problem = NO_MEMORY) }
                speak(flowOf(Cue(people.first(), "Oh, I'm so sorry, I have to go now! It was lovely talking to you, ${who.name}. Bye!")), slow = false, moment = Moment(closing = true))
                break
            }
            if (writing) {
                deaf()
                read()?.let { text ->
                    silences = 0
                    writing = false
                    val open = number
                    number = null
                    // "Thirty." in writing settles it as well, and the sentence it belongs to was said aloud.
                    val settled = open?.doubt?.settled(text)
                    if (settled != null) reply(settled, open.sound, p, 1.0) else reply(text, null, p)
                }
                continue
            }
            val pcm = hear()
            if (hangUp) break
            if (away || writing) continue
            // Whoever has just asked for more time gets it, before anybody helps.
            val more = granted.also { granted = false }
            if (pcm == null && more && !tapped) continue
            if (pcm == null) {
                // Silence is not a mistake: first a hint, then an invitation, then the call waits.
                if (++silences == 1) askForHints()
                // Not even a rustle, twice in a row: that is the microphone, and nobody presses the learner because of it.
                p.directed?.mute = mute
                if (mute && silences == 2) view.update { it.copy(notice = SILENT_MIC) }
                val help = p.silence(silences)
                if (help != null) {
                    // One person only says "take your time"; in a group the others go on, and ask something new.
                    speak(help, slow = false, asks = scenario.isGroup, moment = Moment(lost = true))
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
        val early = ear
        ear = null
        tapped = false
        stage.mood(Mood.LISTENING)
        heardNow.value = Hearing(0f, false, 0)
        mute = true
        view.update { it.copy(phase = CallPhase.LISTENING) }
        ambience.hush(true)
        return try {
            val turn = TurnDetector(who.level, who.isChild, maxOf(kit.settings.patience(who.id).first(), if (cuts >= 2) 1.4 else 1.0))
            kit.listener.listen(turn, if (view.value.hints.isEmpty()) 9000 else 14000, { tapped || hangUp }, { p ->
                val words = ahead.begin(p.answer)
                kit.scope.launch { engines.wait(p.pcm, { words?.await()?.getOrNull()?.text }) { turn.opinion(p.number, it) } }
            }, early, { stage.clock.tail }) { h ->
                heardNow.value = h
                if (h.level > 0f) mute = false
            }.also { if (it != null) lastVoice = System.currentTimeMillis() - turn.quietMs }
        } finally {
            early?.close()
            ambience.hush(false)
        }
    }

    private suspend fun think(pcm: FloatArray, p: Partner) {
        awaited = true
        theirs = true
        stage.nod()
        stage.mood(Mood.THINKING)
        view.update { it.copy(phase = CallPhase.THINKING, hints = emptyList(), portuguese = false, captions = emptyList()) }
        val said = coroutineScope {
            val words = async { ahead.of(pcm) }
            // People make a little sound while they think; here it also hides the time of the model.
            if (minded && Random.nextFloat() < 0.6f) fillers.random().let { f ->
                if (ready(f)) stage.perform(flowOf(Cue(people.first(), f)), who.voiceSpeed, { cut }, natural = everyday) { }
            }
            words.await()
        }
        val text = said.text
        val whose = overheard
        overheard = false
        view.update { it.copy(notice = null) }
        if (whose && Following.isEcho(text, cutShort.map { it.text })) {
            // A car or a loudspeaker on the shelf: the microphone hears the others, and they would interrupt themselves for ever.
            BlackBox.note("o que cortou a fala foi a própria voz: não é fone de ouvido")
            upright = false
            view.update { it.copy(notice = LOUDSPEAKER) }
            return speak(cutShort.asFlow(), slow = false)
        }
        // Nobody on the call speaks Portuguese, but nobody pretends not to have noticed either. Twice is enough: then it may be the ears.
        if (said.portuguese && strange < 2) {
            strange++
            BlackBox.note("ouvi português")
            speak(flowOf(Cue(people.first(), (if (who.isChild) inEnglishPlease.take(2) else inEnglishPlease).random())), slow = false, asks = false, moment = Moment(lost = true))
            view.update { it.copy(portuguese = true) }
            return askForHints()
        }
        strange = 0
        // Going on as if a badly heard sentence had been understood is what makes a talk feel deaf. Once is enough: twice would be a wall.
        if (text.isNotBlank() && !doubted && said.certainty < Heard.CLEAR) {
            doubted = true
            checked = true
            BlackBox.note("não entendi bem: certeza ${(said.certainty * 100).toInt()}%")
            view.update { it.copy(heard = text) }
            return speak(flowOf(Cue(people.first(), unsure.random())), slow = false, asks = false)
        }
        doubted = false
        // "Thirteen or thirty?" The answer puts the sentence right, and only then does the talk go on with it.
        number?.let { o ->
            number = null
            o.doubt.settled(text)?.let { return reply(it, o.sound, p, 1.0) }
            // The doubt itself was not heard: it is asked once more, slowly.
            if (o.times < 2 && (Following.wantsAgain(text, leads = true) || Following.isLost(text))) {
                number = Open(o.doubt, o.sound, o.sure, o.times + 1)
                return speak(flowOf(Cue(people.first(), o.doubt.question)), slow = true, asks = false)
            }
            // "Sorry?" or "for the party" settle nothing, and the sentence was said all the same: the talk goes on with it.
            if (SpokenText.words(text).size <= 4) return reply(o.doubt.sentence, o.sound, p, o.sure)
        }
        Alike.doubt(text, said.sure)?.let { d ->
            number = Open(d, pcm, said.certainty.toDouble())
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
        if (pcm != null) spokenAnswers++
        val before = goals.achieved.count { it }
        withContext(Dispatchers.Default) { goals.hear(text) }
        val reached = goals.achieved.count { it } > before
        view.update { it.copy(heard = text, turns = it.turns + 1, goals = goals.achieved) }
        val at = position++
        study.addTurn(view.value.sessionId, at, true, text, pcm, sure = sure)
        judge(at, text, pcm)
        // Whoever has said it a second time is not asked for a third one by somebody else.
        p.directed?.certainty = if (checked) 1.0 else sure ?: 1.0
        checked = false
        val answer = p.answer(text, turns.count { it.byLearner })
        // "Can we go back to normal?" is said, and the screen knows it as well.
        p.directed?.mode?.let { m -> view.update { if (it.lively == null) it else it.copy(lively = m) } }
        if (p.slow) again++ else if (wasSlow) solved++
        wasSlow = p.slow
        // "That's a good question" is for whoever asked one.
        val asked = text.trimEnd().endsWith("?") || Gist.of(text).asks == true
        speak(if (minded) answer.notInSilence(4500) { (if (asked) aloud else aloud - GOOD_QUESTION).filter(::ready).randomOrNull()?.let { Cue(people.first(), it) } } else answer, p.slow, moment = Moment(closing = p.finished, lost = p.slow, explaining = p.note != null, reached = reached))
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
     * @param moment what has just happened: how the lines are meant follows from it, for who turned that on
     */
    private suspend fun speak(written: Flow<Cue>, slow: Boolean, asks: Boolean = true, moment: Moment = Moment()) {
        var spoken = 0
        // Sounds and laughs keep their place; only what is said is meant in some way.
        val shown = expressive || Settings.Lively.ACTING in lively
        val cues = written.map { c ->
            if (c.who == null || c.text.isEmpty() || c.text in aloud) c
            // Whoever has something in mind in a lively talk knows better than the place of a line how it is meant, and good news is good news.
            else c.copy(intent = if (!shown) Intent.PLAIN else if (c.intent != Intent.PLAIN) c.intent else if (c.tone == Tone.GLAD || c.act == Act.CHEER) Intent.GLAD else Direction.of(moment, c.text, spoken++))
        }
        // Whoever asked to hear it again hears it without the street behind it.
        if (slow) ambience.hush(true)
        val said = ArrayList<Caption>()
        awaited = true
        theirs = true
        // The microphone of an answer that nobody listened to, because the call had to end.
        ear?.close()
        ear = null
        perform(cues, slow, said)
        awaited = false
        theirs = false
        ear?.handOver()
        watching?.join()
        watching = null
        // It could not listen: the answer gets a microphone of its own.
        if (!upright) deaf()
        if (slow) ambience.hush(false)
        if (said.isNotEmpty()) {
            val text = if (scenario.isGroup) said.joinToString("\n") { "${it.who}: ${it.text}" } else said.joinToString(" ") { it.text }
            if (asks) {
                question = text
                // The same words said slowly are not another thing to understand.
                if (!slow) lines++
            }
            turns += Turn(false, text)
            study.addTurn(view.value.sessionId, position++, false, text)
        }
    }

    /** "Mm-hmm", by the name of whoever makes it, for as long as it takes to read. It is no part of what is said, and nobody keeps it. */
    private val beside = ConcurrentHashMap<String, Caption>()

    private fun murmur(who: Person, words: String?) {
        val old = if (words == null) beside.remove(who.name) else beside.put(who.name, Caption(who.name, words, aside = true))
        view.update { v -> v.copy(captions = v.captions.filter { it !== old } + listOfNotNull(beside[who.name])) }
    }

    /** Plays the lines as they are written, and adds to [said] what was heard of them. */
    private suspend fun perform(cues: Flow<Cue>, slow: Boolean, said: ArrayList<Caption>) = coroutineScope {
        val script = Script(this, cues)
        // Between "let me think" and the answer nobody speaks: somebody thinks, and the screen says so.
        val pauses = launch {
            stage.speaking.collectLatest { who ->
                if (who.isNotEmpty()) return@collectLatest
                delay(A_BREATH)
                view.update { if (it.phase == CallPhase.SPEAKING) it.copy(phase = CallPhase.THINKING) else it }
            }
        }
        var at = -1
        while (true) {
            if (away) hold()
            if (hangUp) break
            tapped = false
            stage.perform(script.from(at.coerceAtLeast(0)), if (slow) who.voiceSpeed * 0.82f else who.voiceSpeed, { cut }, natural = everyday && !slow) { c ->
                val name = c.who!!.name
                c.act?.let { a -> synchronized(did) { did.merge(a, 1, Int::plus) } }
                partner?.directed?.begins(c)
                val answers = c.text !in aloud
                if (answers) awaited = false
                if (silentSince > 0) {
                    spokeAt = System.currentTimeMillis()
                    waits += spokeAt - silentSince
                }
                silentSince = 0
                synchronized(said) {
                    val i = script.indexOf(c)
                    view.update { it.copy(phase = CallPhase.SPEAKING) }
                    if (i > at) {
                        at = i
                        // One person's sentences grow into one text; another voice starts a new line.
                        val aside = scenario.isGroup && Aside.of(c.text, c.join)
                        if (said.lastOrNull()?.who == name) said[said.lastIndex] = said.last().let { Caption(name, it.text + " " + c.text, it.aside && aside) } else said += Caption(name, c.text, aside)
                    }
                    view.update { it.copy(captions = if (scenario.isGroup) said + beside.values else said.takeLast(1), note = partner?.note) }
                }
                if (answers) watch()
            }
            if (!away) break
        }
        pauses.cancel()
        if (tapped) partner?.directed?.cut()
        if (overheard) cutShort = script.lines
        script.close()
    }

    /** How the others were heard, for the report; null when the learner only wrote, maybe with the sound turned off. */
    private suspend fun listened(): Listening? {
        if (spokenAnswers == 0 || lines == 0) return null
        val mode = kit.settings.captions(who.id).first() ?: if (who.captions) CaptionMode.LIVE else CaptionMode.OFF
        // The button on the call counts more than the options.
        val captions = if (couldRead == false || couldRead == null && mode == CaptionMode.OFF) Listening.Captions.OFF else if (mode == CaptionMode.AFTER) Listening.Captions.AFTER else Listening.Captions.LIVE
        return Listening(captions, noise, who.voiceSpeed, lines, again, solved)
    }

    /** The learner asked for it: from now on everybody waits longer, today and in the calls to come. */
    fun moreTime() {
        granted = true
        kit.scope.launch { kit.settings.setMoreTime(who.id, true) }
        view.update { it.copy(patient = true) }
    }

    /** Two ways to go on, for a learner who is stuck. */
    fun askForHints() {
        if (view.value.thinkingOfHints || view.value.hints.isNotEmpty()) return
        view.update { it.copy(hints = Starters.forQuestion(question, scenario.situation.leads)) }
    }

    private suspend fun finish() {
        deaf()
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
        if (Settings.Lively.REMEMBER in lively) decided?.let { l ->
            // What was taken back in this call does not come up again the next time either.
            Agreement.of(scenario.situation.id, scenario.situation.title, l)?.let { study.agree(who, people, it) } ?: past?.let { study.disagree(who, people, it.scene) }
        }
        // What is still being judged here is judged by the desk, from the file.
        judging.forEach { it.cancel() }
        val id = view.value.sessionId
        val mind = minded
        val roomy = engines.roomy(mind)
        if (mind && spoke >= 3) engines.guard.worked()
        BlackBox.note("ligação terminada com $spoke falas, ${BlackBox.memory()}")
        directed?.let { BlackBox.note("conversa viva: $it, ${stage.signs}; ${synchronized(did) { did.entries.joinToString { (a, n) -> "$a $n" } }}") }
        waits.sorted().takeIf { it.isNotEmpty() }?.let { w -> BlackBox.note("espera pela resposta: metade em até ${w[w.size / 2]} ms, 95% em até ${w[(w.size * 95 / 100).coerceAtMost(w.lastIndex)]} ms, ${w.size} respostas") }
        if (!roomy) {
            // This phone cannot hold everybody at once: who spoke and who listened leaves before the judges come in.
            engines.desk.free()
            engines.freeEars()
        }
        kit.desk.take(who, id, goals.achieved, ended = view.value.problem, listening = listened()) {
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
        const val GOOD_QUESTION = "That's a good question."
        val aloud = listOf("Let me think.", "Give me a second.", GOOD_QUESTION)

        /** Between two people who talk there may be this much silence, in milliseconds, without anybody thinking. */
        const val A_BREATH = 700L
        val inEnglishPlease = listOf(
            "Oh, that sounded like Portuguese! Can you try it in English? Take your time.", "I don't speak Portuguese yet! Say it in English, any way you can. I'll help you.", "Sorry, I only speak English. Can you say that in English?",
        )
        val unsure = listOf("Sorry, I didn't get all of that. Can you say it again?", "Hmm, I'm not sure I heard you right. One more time?", "Sorry, could you say that again for me?")
        const val RING_MS = 2600L
        const val EVERYDAY_FROM = 2.5
        private const val PLAIN = "Modo normal: agora eles seguem a conversa de sempre."
        private const val SILENT_MIC = "O microfone não está entregando som nenhum. Outro app pode estar usando, ou a conexão do fone caiu."
        const val LOUDSPEAKER = "O som parece vir de uma caixa, e não de um fone. Nesta ligação, interrompa com um toque."
        const val NO_MEMORY = "O celular ficou sem memória livre, e a conversa terminou antes que o Android fechasse o app. Fechar outros apps antes de ligar costuma resolver."
    }
}
