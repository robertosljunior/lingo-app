package app.lingo.speak.talk

import android.util.Log
import app.lingo.core.content.Decency
import app.lingo.core.people.Person
import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.Turn
import app.lingo.core.learning.Skills
import app.lingo.core.talk.Actor
import app.lingo.core.talk.GoalTracker
import app.lingo.core.talk.GuidedTalk
import app.lingo.core.talk.Mood
import app.lingo.core.talk.Mouth
import app.lingo.core.talk.SentenceSplitter
import app.lingo.core.talk.Starters
import app.lingo.core.talk.TurnDetector
import app.lingo.speak.audio.Hearing
import app.lingo.speak.audio.Listener
import app.lingo.speak.audio.Quiet
import app.lingo.speak.audio.Speaker
import app.lingo.speak.data.LingoDao
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Study
import app.lingo.speak.speech.Engines
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.random.Random

enum class CallPhase { RINGING, SPEAKING, LISTENING, WRITING, THINKING, PAUSED, WRAPPING_UP, DONE, FAILED }

data class CallView(
    val phase: CallPhase = CallPhase.RINGING,
    /** What the other person is saying, growing sentence by sentence. */
    val caption: String = "",
    /** The learner's last words, as understood. */
    val heard: String = "",
    val goals: List<Boolean> = emptyList(),
    val hints: List<String> = emptyList(),
    val thinkingOfHints: Boolean = false,
    val turns: Int = 0,
    val sessionId: Long = 0,
    val problem: String? = null,
)

/** Whoever answers the learner: the language model, or the guided scene when there is none. */
private interface Partner {
    /** Sentences, as soon as each one is complete. */
    fun answer(heard: String, turn: Int): Flow<String>
    val finished: Boolean
    val slow: Boolean get() = false
    fun stop() {}
    fun close() {}
}

private class GuidedPartner(scenario: Scenario, name: String) : Partner {
    private val talk = GuidedTalk(scenario, name)
    override var finished = false
    override var slow = false

    override fun answer(heard: String, turn: Int): Flow<String> = flow {
        // Nobody answers in zero seconds.
        delay(350L + Random.nextLong(450))
        val r = talk.answer(heard)
        finished = r.ends
        slow = r.slow
        SentenceSplitter().let { s -> (s.add(r.text + " ") + listOfNotNull(s.rest())).forEach { emit(it) } }
    }
}

private class MindPartner(private val call: Mind.Call, private val learner: Learner) : Partner {
    override var finished = false

    override fun answer(heard: String, turn: Int): Flow<String> = flow {
        val s = SentenceSplitter()
        val raw = StringBuilder()
        var shown = 0
        var said = 0
        suspend fun say(sentence: String) {
            val clean = Prompts.clean(sentence).first
            if (clean.isBlank() || !Decency.fits(clean, learner.isChild)) return
            said++
            emit(clean)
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
        if (said == 0) emit("Let's talk about something else. What do you like doing at the weekend?")
        // Small models sometimes hang up after one answer: only a real goodbye counts.
        finished = Prompts.clean(raw.toString()).second && turn >= Prompts.MIN_TURNS || turn >= LONG_CALL + 1
    }

    override fun stop() = call.stop()
    override fun close() = call.close()

    private companion object {
        const val LONG_CALL = 13
    }
}

/**
 * One video call from the first ring to the report. The learner's sounds are judged in the
 * background while the other person speaks, so the talk never stops to give marks.
 */
class CallSession(
    private val engines: Engines, private val study: Study, private val dao: LingoDao, private val listener: Listener, private val quiet: Quiet, private val who: Profile, val scenario: Scenario, private val scope: CoroutineScope,
) {
    val person: Person = scenario.person
    val actor = Actor(person.id.hashCode())
    private val speaker = Speaker()
    private val view = MutableStateFlow(CallView(goals = scenario.situation.goals.map { false }))
    val state: StateFlow<CallView> = view.asStateFlow()
    private val heardNow = MutableStateFlow(Hearing(0f, false, 0))

    /** The microphone changes thirty times a second, so it is kept apart: only its little meter has to follow. */
    val hearing: StateFlow<Hearing> = heardNow.asStateFlow()

    private val goals = GoalTracker(scenario.situation.goals)
    private val turns = ArrayList<Turn>()
    private val judging = ArrayList<Job>()
    private val later = ArrayList<suspend () -> Unit>()
    private var partner: Partner? = null
    private var learner = Learner(who.name, who.isChild, who.level)
    private var main: Job? = null
    private var position = 0

    @Volatile private var tapped = false
    @Volatile private var hangUp = false
    @Volatile private var away = false
    @Volatile private var writing = false
    @Volatile private var written: String? = null
    private val cut: Boolean get() = tapped || hangUp || away

    fun mouth(): Mouth = speaker.mouth()

    fun start() {
        if (main != null) return
        engines.busy = true
        quiet.ask(::pause)
        main = scope.launch {
            try {
                ring()
                talk()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e("Lingo", "call failed", e)
                view.update { it.copy(phase = CallPhase.FAILED, problem = "A ligação caiu. O que você já falou está salvo.") }
            } finally {
                withContext(NonCancellable) {
                    speaker.close()
                    partner?.close()
                    engines.busy = false
                    quiet.leave()
                }
            }
        }
    }

    /** "I'm done": ends the learner's turn without waiting for silence, or interrupts the other person. */
    fun tap() {
        tapped = true
        if (view.value.phase == CallPhase.SPEAKING) {
            partner?.stop()
            speaker.close()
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
        view.update { it.copy(phase = CallPhase.PAUSED) }
        while (view.value.phase == CallPhase.PAUSED && !hangUp) delay(120)
        away = false
    }

    /** The ring is not decoration: it covers the time the models need to wake up. */
    private suspend fun ring() = coroutineScope {
        val session = study.startCall(who, scenario)
        view.update { it.copy(sessionId = session) }
        val facts = dao.facts(who.id, 5).map { it.text }
        learner = learner.copy(memories = facts, practise = scenario.focusSkillIds.mapNotNull { Skills[it]?.english })
        val began = System.currentTimeMillis()
        val ready = listOf(
            launch { engines.voices.use { it.prepare(person) } },
            launch { engines.ears.warm() },
            launch(Dispatchers.Default) { engines.knowledge.lexicon },
        )
        partner = if (engines.hasMind) {
            runCatching { MindPartner(engines.mind.use { it.call(Prompts.persona(scenario, learner), scenario.opener) }, learner) }
                .onFailure { Log.w("Lingo", "language model unavailable, playing the guided scene", it) }.getOrNull()
        } else {
            null
        } ?: GuidedPartner(scenario, who.name)
        ready.joinAll()
        delay((RING_MS - (System.currentTimeMillis() - began)).coerceAtLeast(0))
    }

    private suspend fun talk() {
        val p = partner!!
        if (away) hold()
        actor.turn(Mood.GREETING)
        speak(listOf(scenario.opener).let { f -> flow { f.forEach { emit(it) } } }, slow = false)
        // Prepared while the learner gives the first answer, when nobody else needs the voice.
        if (engines.hasMind) scope.launch(Dispatchers.Default) { fillers.forEach { f -> runCatching { engines.voices.use { it.speak(person, f) { _, _ -> !hangUp } } } } }
        var silences = 0
        while (!hangUp && !p.finished) {
            if (away) hold()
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
                when (++silences) {
                    1 -> askForHints()
                    2 -> speak(flow { emit("Take your time. I'm still here.") }, slow = false)
                    else -> {
                        hold()
                        silences = 0
                    }
                }
                continue
            }
            silences = 0
            think(pcm, p)
        }
        finish()
    }

    /** What the learner writes, or null when they want to speak again. */
    private suspend fun read(): String? {
        written = null
        actor.turn(Mood.LISTENING)
        view.update { it.copy(phase = CallPhase.WRITING) }
        while (writing && !hangUp && !away) written?.let { return it } ?: delay(80)
        return null
    }

    private suspend fun hear(): FloatArray? {
        tapped = false
        actor.turn(Mood.LISTENING)
        heardNow.value = Hearing(0f, false, 0)
        view.update { it.copy(phase = CallPhase.LISTENING) }
        return listener.listen(TurnDetector(who.level, who.isChild), if (view.value.hints.isEmpty()) 9000 else 14000, { tapped || hangUp }) { heardNow.value = it }
    }

    private suspend fun think(pcm: FloatArray, p: Partner) {
        actor.nod()
        actor.turn(Mood.THINKING)
        view.update { it.copy(phase = CallPhase.THINKING, hints = emptyList(), caption = "") }
        val text = coroutineScope {
            val words = async { engines.transcribe(pcm) }
            // People make a little sound while they think; here it also hides the time of the model.
            if (engines.hasMind && Random.nextFloat() < 0.6f) fillers.randomOrNull()?.let { f ->
                engines.voices.use { it.ready(person, f) }?.let { s ->
                    withContext(Dispatchers.IO) {
                        speaker.open(s.sampleRate, who.voiceSpeed)
                        speaker.write(s.pcm)
                    }
                    speaker.finish()
                }
            }
            words.await()
        }
        if (text.isBlank()) return speak(flow { emit("Sorry, I didn't catch that. Could you say it again?") }, slow = false)
        reply(text, pcm, p)
    }

    private suspend fun reply(text: String, pcm: FloatArray?, p: Partner) {
        actor.turn(Mood.THINKING)
        view.update { it.copy(phase = CallPhase.THINKING, hints = emptyList(), caption = "") }
        turns += Turn(true, text)
        goals.hear(text, turns.count { it.byLearner } - 1)
        view.update { it.copy(heard = text, turns = it.turns + 1, goals = goals.achieved) }
        val at = position++
        study.addTurn(view.value.sessionId, at, true, text, pcm)
        judge(at, text, pcm)
        speak(p.answer(text, turns.count { it.byLearner }), p.slow)
    }

    private fun judge(at: Int, text: String, pcm: FloatArray?) {
        val session = view.value.sessionId
        suspend fun work() {
            val grammar = runCatching { engines.check(text) }.onFailure { Log.w("Lingo", "grammar", it) }.getOrNull()
            val speech = pcm?.let { runCatching { engines.judge(text, it, who) }.onFailure { e -> Log.w("Lingo", "judge", e) }.getOrNull() }
            study.saveJudgement(session, at, speech, grammar)
        }
        if (!engines.roomy) {
            later += ::work
            return
        }
        judging += scope.launch(Dispatchers.Default) {
            // The answer comes first: the sounds are looked at while the other person is already speaking.
            withTimeoutOrNull(8000) { view.first { it.phase != CallPhase.THINKING } }
            work()
        }
    }

    private class Part(val sentence: String, val pcm: FloatArray, val rate: Int)

    /**
     * Three things at once: the reply is written, each finished sentence becomes a voice, and what is
     * ready is played. The next sentence is prepared while the current one is heard.
     */
    private suspend fun speak(sentences: Flow<String>, slow: Boolean) = coroutineScope {
        tapped = false
        val parts = Channel<Part>(Channel.UNLIMITED)
        val maker = launch {
            val written = Channel<String>(Channel.UNLIMITED)
            launch {
                sentences.collect { written.send(it) }
                written.close()
            }
            for (s in written) {
                engines.speak(person, s) { pcm, rate -> !cut && parts.trySend(Part(s, pcm, rate)).isSuccess }
                if (cut) break
            }
            parts.close()
        }
        val said = ArrayList<String>()
        for (p in parts) {
            if (cut) break
            if (said.isEmpty()) {
                withContext(Dispatchers.IO) { speaker.open(p.rate, if (slow) who.voiceSpeed * 0.82f else who.voiceSpeed) }
                if (turns.isNotEmpty()) actor.turn(Mood.SPEAKING)
                view.update { it.copy(phase = CallPhase.SPEAKING, caption = "") }
            }
            if (said.lastOrNull() != p.sentence) {
                said += p.sentence
                view.update { it.copy(caption = said.joinToString(" ")) }
            }
            if (!withContext(Dispatchers.IO) { speaker.write(p.pcm) }) break
        }
        maker.cancel()
        if (said.isNotEmpty() && !cut) speaker.finish() else speaker.close()
        if (said.isNotEmpty()) {
            val text = said.joinToString(" ")
            turns += Turn(false, text)
            study.addTurn(view.value.sessionId, position++, false, text)
        }
    }

    /** Two ways to go on, for a learner who is stuck. */
    fun askForHints() {
        if (view.value.thinkingOfHints || view.value.hints.isNotEmpty()) return
        val last = turns.lastOrNull { !it.byLearner }?.text ?: scenario.opener
        view.update { it.copy(hints = Starters.forQuestion(last)) }
    }

    private suspend fun finish() {
        speaker.close()
        view.update { it.copy(phase = CallPhase.WRAPPING_UP) }
        partner?.close()
        partner = null
        val spoke = turns.count { it.byLearner }
        if (spoke == 0) {
            dao.deleteSession(view.value.sessionId)
            view.update { it.copy(phase = CallPhase.DONE, sessionId = 0) }
            return
        }
        val review = if (engines.hasMind && spoke >= 2) {
            runCatching {
                engines.mind.use { m -> Prompts.decode(m.ask("You help a learner of English after a conversation. Reply with JSON only.", Prompts.review(turns, learner, person.name), Prompts.REVIEW_SCHEMA), Prompts.CallReview.serializer()) }
            }.onFailure { Log.w("Lingo", "review", it) }.getOrNull()
        } else {
            null
        }
        if (!engines.roomy) engines.mind.free()
        later.forEach { it() }
        judging.joinAll()
        study.finishCall(dao.profileNow(who.id) ?: who, view.value.sessionId, goals.achieved, review)
        view.update { it.copy(phase = CallPhase.DONE) }
    }

    fun close() {
        main?.cancel()
        speaker.close()
    }

    private companion object {
        val fillers = GuidedTalk.fillers
        const val RING_MS = 2600L
    }
}
