package app.lingo.speak.talk

import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.EvidenceMaker
import app.lingo.core.learning.KeyWord
import app.lingo.core.learning.Setting
import app.lingo.core.learning.SpokenAnswer
import app.lingo.core.people.Person
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Heard
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.talk.TurnDetector
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Line
import app.lingo.core.voice.Purpose
import app.lingo.core.voice.Said
import app.lingo.speak.Kit
import app.lingo.speak.audio.Hearing
import app.lingo.speak.audio.Pause
import app.lingo.speak.audio.Quiet
import app.lingo.speak.audio.Speaker
import app.lingo.speak.data.Profile
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.speech.MIC_RATE
import app.lingo.speak.speech.Sound
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What a booth needs from the phone. Tests bring their own. */
interface Senses {
    /** One answer, or null when nobody spoke. */
    suspend fun listen(turn: TurnDetector, giveUpMs: Int, finishNow: () -> Boolean, onPause: (Pause) -> Unit, onHear: (Hearing) -> Unit): FloatArray?
    suspend fun transcribe(pcm: FloatArray): String

    /** The same with how sure the ears are of each word; with none at all nobody knows. */
    suspend fun hear(pcm: FloatArray): Heard = Heard(transcribe(pcm), emptyList())
    suspend fun check(sentence: String): GrammarResult
    suspend fun judge(text: String, pcm: FloatArray, who: Profile): SpeechAssessment
    suspend fun say(line: Line, onChunk: (Chunk) -> Boolean): Said

    /** The line in this kind of voice and in no other. */
    suspend fun preview(engine: Engine, line: Line, onChunk: (Chunk) -> Boolean): Said
}

/** The microphone, the ears and the voices of this phone. */
class PhoneSenses(private val kit: Kit) : Senses {
    override suspend fun listen(turn: TurnDetector, giveUpMs: Int, finishNow: () -> Boolean, onPause: (Pause) -> Unit, onHear: (Hearing) -> Unit) = kit.listener.listen(turn, giveUpMs, finishNow, onPause, onHear = onHear)
    override suspend fun transcribe(pcm: FloatArray) = kit.engines.transcribe(pcm)
    override suspend fun hear(pcm: FloatArray) = kit.engines.hear(pcm)
    override suspend fun check(sentence: String) = kit.engines.check(sentence)
    override suspend fun judge(text: String, pcm: FloatArray, who: Profile) = kit.engines.judge(text, pcm, who)
    override suspend fun say(line: Line, onChunk: (Chunk) -> Boolean) = kit.engines.say(line, onChunk)
    override suspend fun preview(engine: Engine, line: Line, onChunk: (Chunk) -> Boolean) = kit.engines.desk.preview(engine, line, onChunk)
}

/** One try at saying something, fully looked at. */
class Take(
    val pcm: FloatArray, val heard: String, val speech: SpeechAssessment?, val grammar: GrammarResult?,
    /** How much of the requested sentence was said, 0..1; null for free answers. */
    val matched: Double?,
    val missing: List<String> = emptyList(),
    /** For a sentence with a gap: whether the word that solves it was said, and what was understood there instead. */
    val key: KeyWord.Verdict? = null, val instead: String? = null,
    /** The ears were sure of the words of a free answer. Otherwise its sounds are shown and teach nothing: they may be those of words nobody said. */
    val clear: Boolean = true,
) {
    val assessed get() = speech as? SpeechAssessment.Assessed

    /** Whether the words that could touch did, as far as the sound could tell. */
    fun links(connected: ConnectedSpeech): LinksHeard? = assessed?.let { LinksHeard.of(connected, it) }

    /** The learner said which word it was, when the app could not tell. That settles the words, not the sounds. */
    fun confirmed(said: Boolean) = Take(pcm, heard, speech, grammar, matched, missing, if (said) KeyWord.Verdict.SAID else KeyWord.Verdict.MISSED, instead, clear)

    /** 0..100, the sounds and how much of the sentence there was; null when it could not be judged fairly. */
    val score: Int? get() = assessed?.let { a -> (a.scores.overall * (0.45 + 0.55 * (matched ?: 1.0))).toInt().coerceIn(0, 100) }

    /** Whether it could be judged in any way. What could not be changes nothing: neither what is on the screen nor what is counted. */
    val counts: Boolean get() = score != null || key != null || grammar != null

    /** Whether it says anything about the sentence: it has a mark, or was another sentence. Silence and noise say nothing. */
    val tells: Boolean get() = score != null || (speech as? SpeechAssessment.NotAssessed)?.reason == NotAssessedReason.DIFFERENT_TEXT

    /** Words to look at again, worst first. */
    val weak: List<String>
        get() = missing + assessed?.words.orEmpty().filter { w -> w.score != null && (w.score!! < 66 || w.sounds.any { it.verdict == SoundVerdict.WRONG || it.verdict == SoundVerdict.MISSING || it.extraVowel != null }) }
            .sortedBy { it.score }.map { it.word.lowercase() }
}

/**
 * A quiet place to listen to a sentence, say it and hear yourself: used by lessons and reviews. It
 * does one thing at a time: whatever begins tells the one before to stop.
 */
class Booth(private val kit: Kit, private val who: Profile) {
    enum class State { IDLE, SPEAKING, LISTENING, JUDGING }

    /** What is heard now. Every sentence has a player of its own: what a stopped one still writes never gets into the next. */
    private var speaker: Speaker? = null
    private val stand = Any()
    private val now = MutableStateFlow(State.IDLE)
    private val ear = MutableStateFlow(Hearing(0f, false, 0))
    private val trouble = MutableStateFlow<String?>(null)
    val state: StateFlow<State> = now.asStateFlow()
    val hearing: StateFlow<Hearing> = ear.asStateFlow()

    /** What went wrong with the last try, in words that help. */
    val problem: StateFlow<String?> = trouble.asStateFlow()

    private val turn = AtomicInteger()
    private var ticket: Quiet.Ticket? = null

    /** A real phone call took the sound, or the headphones were pulled out: it has to be asked for again. */
    @Volatile private var taken = false

    @Volatile private var enough = false

    var spokenMs = 0L
        private set

    private suspend fun <R> alone(s: State, excuse: String, work: suspend (current: () -> Boolean) -> R): R? {
        val mine = turn.incrementAndGet()
        val current = { turn.get() == mine }
        // Whoever records next would have the end of the sentence before in the microphone.
        silence()
        // Music stays silent from the first sentence until the lesson is closed, not only while a voice is heard.
        if (taken || ticket?.let(kit.quiet::holds) != true) {
            taken = false
            ticket = kit.quiet.ask { taken = true; hush() }
        }
        enough = false
        trouble.value = null
        now.value = s
        return try {
            work(current)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BlackBox.note("na cabine de treino", e)
            if (current()) trouble.value = excuse
            null
        } finally {
            if (current()) rest()
        }
    }

    /** Opening a player takes a moment. If somebody stops everything in that moment, it is closed at once and nothing is heard. */
    private fun open(rate: Int, stretch: Float, current: () -> Boolean): Speaker? = synchronized(stand) {
        if (!current()) return null
        speaker?.close()
        Speaker().also {
            it.open(rate, stretch)
            speaker = it
        }
    }

    private fun silence() = synchronized(stand) {
        speaker?.close()
        speaker = null
    }

    private fun rest() {
        silence()
        now.value = State.IDLE
        ear.value = Hearing(0f, false, 0)
    }

    /**
     * @param slow for who wants to hear every sound: slower than this learner is usually spoken to
     * @param natural as people melt it, "whatcha wanna do?", while the screen shows every word
     */
    suspend fun say(p: Person, text: String, slow: Boolean = false, natural: Boolean = false) {
        alone(State.SPEAKING, NO_SOUND) { current -> hear(current) { kit.senses.say(line(p, text, slow, natural), it) } }
    }

    /** [text] in one kind of voice, for whoever compares; null when that voice could not say it. Another [reading] is made anew. */
    suspend fun preview(p: Person, text: String, engine: Engine, reading: Int = 0): Said? =
        alone(State.SPEAKING, NO_SOUND) { current -> hear(current) { kit.senses.preview(engine, line(p, text, slow = false, natural = false).copy(purpose = Purpose.PREVIEW, reading = reading), it) } }

    /**
     * The voice makes the sound on one side and the player takes it on the other. In one line of work the voice would stand still while
     * its pieces are heard: it could never be ahead, and its time would count the listening too. Never on the thread of the screen.
     * Null when somebody stopped it.
     */
    private suspend fun <R : Any> hear(current: () -> Boolean, make: suspend ((Chunk) -> Boolean) -> R): R? = coroutineScope {
        val parts = Channel<Chunk>(Channel.UNLIMITED)
        val player = launch(Dispatchers.IO) {
            var out: Speaker? = null
            for (c in parts) {
                if (!current()) break
                val s = out ?: open(c.rate, c.stretch, current) ?: break
                out = s
                if (!s.write(c.pcm)) break
            }
            if (current()) out?.finish()
        }
        val maker = async {
            try {
                make { c -> current() && parts.trySend(c).isSuccess }
            } finally {
                parts.close()
            }
        }
        // Whoever stops the sound does not wait for the rest of the sentence to be made.
        val guard = launch {
            while (current()) delay(40)
            maker.cancel()
        }
        try {
            maker.await().also { player.join() }
        } catch (e: CancellationException) {
            // Only the sentence was cancelled, or everything around it as well?
            ensureActive()
            null
        } finally {
            guard.cancel()
        }
    }

    /** Wakes the voice that will teach here, so that the first sentence does not wait for it. */
    suspend fun wake(p: Person) = kit.engines.desk.prepare(listOf(line(p, "Hello there.", slow = false, natural = false)), who.name)

    private fun line(p: Person, text: String, slow: Boolean, natural: Boolean) = Line(
        p.id, text, if (natural) kit.knowledge.connected.of(text).voiced ?: text else text, if (slow) minOf(SLOWLY, who.voiceSpeed * 0.82f) else who.voiceSpeed,
        purpose = if (text.trim().any { it == ' ' }) Purpose.LESSON else Purpose.WORD, owner = who.id,
    )

    suspend fun play(s: Sound) {
        alone(State.SPEAKING, NO_SOUND) { current ->
            withContext(Dispatchers.IO) {
                val out = open(s.sampleRate, 1f, current) ?: return@withContext
                out.write(s.pcm)
                if (current()) out.finish()
            }
        }
    }

    suspend fun playMine(pcm: FloatArray, fromMs: Int = 0, toMs: Int = Int.MAX_VALUE) {
        val a = (fromMs - 90).coerceAtLeast(0) * MIC_RATE / 1000
        val b = minOf(pcm.size.toLong(), (toMs + 140L) * MIC_RATE / 1000).toInt()
        if (b > a) play(Sound(pcm.copyOfRange(a, b), MIC_RATE))
    }

    /** "I'm done": what was said so far is judged, without waiting for the silence. */
    fun done() {
        enough = true
    }

    /** Stops everything and keeps nothing. */
    fun hush() {
        turn.incrementAndGet()
        rest()
    }

    /**
     * Records and judges [target], or a free answer when it is null. Null means nobody spoke.
     *
     * @param key the word that solves an exercise, and [place] how many words come before it
     */
    suspend fun take(target: String?, key: String? = null, place: Int? = null): Take? = alone(State.LISTENING, NO_EARS) { current ->
        val turn = TurnDetector(who.level, who.isChild, kit.settings.patience(who.id).first())
        val ahead = Ahead(kit.scope) { kit.senses.hear(it) }
        val pcm = kit.senses.listen(turn, 8000, { enough || !current() }, { p ->
            val words = ahead.begin(p.answer)
            // Whoever reads has finished when the last words were said, and not before.
            if (target != null && words != null) kit.scope.launch { words.await().getOrNull()?.let { SpokenAnswer.arrived(target, it.text) }?.let { turn.opinion(p.number, if (it) 0.5 else 1.6) } }
            // For an answer in the learner's own words the melody and the words tell, as on a call.
            if (target == null) kit.scope.launch { kit.engines.wait(p.pcm, { words?.await()?.getOrNull()?.text }) { turn.opinion(p.number, it) } }
        }) { if (current()) ear.value = it }
        if (pcm == null || !current()) return@alone null
        spokenMs += pcm.size * 1000L / MIC_RATE
        now.value = State.JUDGING
        val all = ahead.of(pcm)
        val heard = all.text
        if (target == null) {
            val grammar = if (heard.isBlank()) null else kit.senses.check(heard)
            return@alone Take(pcm, heard, if (heard.isBlank()) null else kit.knowledge.approved.told(kit.senses.judge(heard, pcm, who), Setting.CONVERSATION), grammar, null, clear = all.sure.isEmpty() || all.certainty >= Heard.CLEAR)
        }
        val c = SpokenAnswer.compare(target, heard, key, place)
        if (c.matched < 0.34 && target.contains(' ')) {
            // Another sentence was said: saying so is fair, a mark would not be. When no word was understood at all, the sound itself may tell why.
            val why = if (heard.isNotBlank()) NotAssessedReason.DIFFERENT_TEXT else (kit.senses.judge(target, pcm, who) as? SpeechAssessment.NotAssessed)?.reason ?: NotAssessedReason.NOISY
            return@alone Take(pcm, heard, SpeechAssessment.NotAssessed(why), null, c.matched, c.missing)
        }
        val speech = kit.knowledge.approved.told(kit.senses.judge(target, pcm, who), Setting.READING)
        Take(pcm, heard, speech, null, c.matched, c.missing, key?.let { KeyWord(kit.knowledge.lexicon).judge(it, c, speech) }, c.instead)
    }

    fun evidence(t: Take, setting: Setting): List<Evidence> {
        val at = kit.clock()
        if (!t.clear) return emptyList()
        return EvidenceMaker.fromSpeech(t.speech ?: return emptyList(), setting, at) + t.grammar?.let { EvidenceMaker.fromGrammar(it, setting, at) }.orEmpty() +
            t.links(kit.knowledge.connected)?.let { EvidenceMaker.fromLinks(it, t.assessed!!.text, setting, at) }.orEmpty()
    }

    fun close() {
        hush()
        ticket?.let(kit.quiet::leave)
        ticket = null
    }

    private companion object {
        /** About 130 words a minute. */
        const val SLOWLY = 0.72f
        const val NO_SOUND = "Não consegui tocar o som agora. Tente de novo."
        const val NO_EARS = "Não consegui ouvir. Feche outros apps que usam o microfone e tente de novo."
    }
}

/** Why there is no mark, in words that help. In a [talk] there is no sentence to compare with: the app may simply have misheard. */
fun NotAssessedReason.message(talk: Boolean = false): String = when (this) {
    NotAssessedReason.TOO_SHORT -> "Foi rápido demais para eu avaliar."
    NotAssessedReason.SILENT, NotAssessedReason.TOO_QUIET -> "Ficou muito baixo. Chegue mais perto do celular."
    NotAssessedReason.CLIPPED -> "O som estourou. Afaste um pouco o celular."
    NotAssessedReason.NOISY -> "Tinha barulho demais em volta."
    NotAssessedReason.DIFFERENT_TEXT -> if (talk) "Não tenho certeza de que entendi direito, então não dei nota." else "Parece que saiu outra frase."
    NotAssessedReason.NO_KNOWN_WORDS -> "Não conheço essas palavras o bastante para avaliar."
    NotAssessedReason.MODEL_MISSING -> "Falta baixar uma parte do Lingo."
}
