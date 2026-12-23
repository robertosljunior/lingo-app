package app.lingo.speak.talk

import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.EvidenceMaker
import app.lingo.core.learning.Setting
import app.lingo.core.learning.SpokenAnswer
import app.lingo.core.people.Person
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.talk.TurnDetector
import app.lingo.speak.Kit
import app.lingo.speak.audio.Hearing
import app.lingo.speak.audio.Speaker
import app.lingo.speak.data.Profile
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.speech.MIC_RATE
import app.lingo.speak.speech.Sound
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** One try at saying something, fully looked at. */
class Take(
    val pcm: FloatArray, val heard: String, val speech: SpeechAssessment?, val grammar: GrammarResult?,
    /** How much of the requested sentence was said, 0..1; null for free answers. */
    val matched: Double?,
    val missing: List<String> = emptyList(),
) {
    val assessed get() = speech as? SpeechAssessment.Assessed

    /** 0..100; null when it could not be judged fairly. */
    val score: Int? get() = assessed?.let { a -> (a.scores.overall * (0.45 + 0.55 * (matched ?: 1.0))).toInt().coerceIn(0, 100) }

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

    private val speaker = Speaker()
    private val now = MutableStateFlow(State.IDLE)
    private val ear = MutableStateFlow(Hearing(0f, false, 0))
    private val trouble = MutableStateFlow<String?>(null)
    val state: StateFlow<State> = now.asStateFlow()
    val hearing: StateFlow<Hearing> = ear.asStateFlow()

    /** What went wrong with the last try, in words that help. */
    val problem: StateFlow<String?> = trouble.asStateFlow()

    private val turn = AtomicInteger()
    private var quiet = false

    @Volatile private var enough = false

    var spokenMs = 0L
        private set

    private suspend fun <R> alone(s: State, excuse: String, work: suspend (current: () -> Boolean) -> R): R? {
        val mine = turn.incrementAndGet()
        val current = { turn.get() == mine }
        // Music stays silent from the first sentence until the lesson is closed, not only while a voice is heard.
        if (!quiet) kit.quiet.ask { quiet = false; hush() }
        quiet = true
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

    private fun rest() {
        speaker.close()
        now.value = State.IDLE
        ear.value = Hearing(0f, false, 0)
    }

    suspend fun say(p: Person, text: String, slow: Boolean = false) {
        alone(State.SPEAKING, NO_SOUND) { current ->
            var open = false
            kit.engines.speak(p, text) { part, rate ->
                if (!open && current()) {
                    open = true
                    speaker.open(rate, if (slow) 0.72f else who.voiceSpeed)
                }
                current() && speaker.write(part)
            }
            if (current()) speaker.finish()
        }
    }

    suspend fun play(s: Sound) {
        alone(State.SPEAKING, NO_SOUND) { current ->
            speaker.open(s.sampleRate)
            withContext(Dispatchers.IO) { speaker.write(s.pcm) }
            if (current()) speaker.finish()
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

    /** Records and judges [target], or a free answer when it is null. Null means nobody spoke. */
    suspend fun take(target: String?, key: String? = null): Take? = alone(State.LISTENING, NO_EARS) { current ->
        val pcm = kit.listener.listen(TurnDetector(who.level, who.isChild), 8000, { enough || !current() }) { if (current()) ear.value = it }
        if (pcm == null || !current()) return@alone null
        spokenMs += pcm.size * 1000L / MIC_RATE
        now.value = State.JUDGING
        val heard = kit.engines.transcribe(pcm)
        if (target == null) {
            val grammar = if (heard.isBlank()) null else kit.engines.check(heard)
            return@alone Take(pcm, heard, if (heard.isBlank()) null else kit.engines.judge(heard, pcm, who), grammar, null)
        }
        val c = SpokenAnswer.compare(target, heard, key)
        // Another sentence was said: saying so is fair, a mark would not be.
        if (c.matched < 0.34 && target.contains(' ')) return@alone Take(pcm, heard, SpeechAssessment.NotAssessed(NotAssessedReason.DIFFERENT_TEXT), null, c.matched, c.missing)
        Take(pcm, heard, kit.engines.judge(target, pcm, who), null, c.matched, c.missing)
    }

    fun evidence(t: Take, setting: Setting): List<Evidence> {
        val at = System.currentTimeMillis()
        return EvidenceMaker.fromSpeech(t.speech ?: return emptyList(), setting, at) + t.grammar?.let { EvidenceMaker.fromGrammar(it, setting, at) }.orEmpty()
    }

    fun close() {
        hush()
        if (quiet) kit.quiet.leave()
        quiet = false
    }

    private companion object {
        const val NO_SOUND = "Não consegui tocar o som agora. Tente de novo."
        const val NO_EARS = "Não consegui ouvir. Feche outros apps que usam o microfone e tente de novo."
    }
}

/** Why there is no mark, in words that help. */
fun NotAssessedReason.message(): String = when (this) {
    NotAssessedReason.TOO_SHORT -> "Foi rápido demais para eu avaliar."
    NotAssessedReason.SILENT, NotAssessedReason.TOO_QUIET -> "Ficou muito baixo. Chegue mais perto do celular."
    NotAssessedReason.CLIPPED -> "O som estourou. Afaste um pouco o celular."
    NotAssessedReason.NOISY -> "Tinha barulho demais em volta."
    NotAssessedReason.DIFFERENT_TEXT -> "Parece que saiu outra frase."
    NotAssessedReason.NO_KNOWN_WORDS -> "Não conheço essas palavras o bastante para avaliar."
    NotAssessedReason.MODEL_MISSING -> "Falta baixar uma parte do Lingo."
}
