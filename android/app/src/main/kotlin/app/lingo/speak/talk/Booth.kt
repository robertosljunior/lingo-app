package app.lingo.speak.talk

import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.EvidenceMaker
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.Setting
import app.lingo.core.learning.SpokenAnswer
import app.lingo.core.people.Person
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.talk.TurnDetector
import app.lingo.speak.audio.Hearing
import app.lingo.speak.audio.Speaker
import app.lingo.speak.data.Profile
import app.lingo.speak.speech.MIC_RATE
import app.lingo.speak.speech.Sound
import app.lingo.speak.Kit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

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

/** A quiet place to listen to a sentence, say it and hear yourself: used by lessons and reviews. */
class Booth(private val kit: Kit, private val who: Profile) {
    enum class State { IDLE, SPEAKING, LISTENING, JUDGING }

    private val speaker = Speaker()
    private val now = MutableStateFlow(State.IDLE)
    private val ear = MutableStateFlow(Hearing(0f, false, 0))
    val state: StateFlow<State> = now.asStateFlow()
    val hearing: StateFlow<Hearing> = ear.asStateFlow()

    @Volatile private var stop = false
    private var quiet = false

    /** Music stays silent from the first sentence until the lesson is closed, not only while a voice is heard. */
    private fun begin(s: State) {
        if (!quiet) kit.quiet.ask { quiet = false; hush() }
        quiet = true
        stop = false
        now.value = s
    }

    var spokenMs = 0L
        private set

    suspend fun say(p: Person, text: String, slow: Boolean = false) {
        begin(State.SPEAKING)
        try {
            var open = false
            kit.engines.speak(p, text) { part, rate ->
                if (!open) {
                    open = true
                    speaker.open(rate, if (slow) 0.72f else who.voiceSpeed)
                }
                !stop && speaker.write(part)
            }
            if (!stop) speaker.finish()
        } finally {
            speaker.close()
            now.value = State.IDLE
        }
    }

    suspend fun play(s: Sound) {
        begin(State.SPEAKING)
        try {
            speaker.open(s.sampleRate)
            speaker.write(s.pcm)
            if (!stop) speaker.finish()
        } finally {
            speaker.close()
            now.value = State.IDLE
        }
    }

    suspend fun playMine(pcm: FloatArray, fromMs: Int = 0, toMs: Int = Int.MAX_VALUE) {
        val a = (fromMs - 90).coerceAtLeast(0) * MIC_RATE / 1000
        val b = minOf(pcm.size.toLong(), (toMs + 140L) * MIC_RATE / 1000).toInt()
        if (b > a) play(Sound(pcm.copyOfRange(a, b), MIC_RATE))
    }

    fun hush() {
        stop = true
        speaker.close()
    }

    /** Records and judges [target], or a free answer when it is null. Null means nobody spoke. */
    suspend fun take(target: String?, key: String? = null): Take? {
        begin(State.LISTENING)
        try {
            val pcm = kit.listener.listen(TurnDetector(who.level, who.isChild), 8000, { stop }) { ear.value = it } ?: return null
            spokenMs += pcm.size * 1000L / MIC_RATE
            now.value = State.JUDGING
            val heard = kit.engines.transcribe(pcm)
            if (target == null) {
                val grammar = if (heard.isBlank()) null else kit.engines.check(heard)
                return Take(pcm, heard, if (heard.isBlank()) null else kit.engines.judge(heard, pcm, who), grammar, null)
            }
            val c = SpokenAnswer.compare(target, heard, key)
            // Another sentence was said: saying so is fair, a mark would not be.
            if (c.matched < 0.34 && target.contains(' ')) return Take(pcm, heard, SpeechAssessment.NotAssessed(NotAssessedReason.DIFFERENT_TEXT), null, c.matched, c.missing)
            return Take(pcm, heard, kit.engines.judge(target, pcm, who), null, c.matched, c.missing)
        } finally {
            now.value = State.IDLE
            ear.value = Hearing(0f, false, 0)
        }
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
