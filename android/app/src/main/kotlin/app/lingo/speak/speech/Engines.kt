package app.lingo.speak.speech

import android.app.ActivityManager
import android.content.Context
import app.lingo.core.content.MinimalPairs
import app.lingo.core.content.SentenceBank
import app.lingo.core.grammar.GrammarChecker
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.grammar.PieceTokenizer
import app.lingo.core.people.Person
import app.lingo.core.scenario.ScenarioBook
import app.lingo.core.speech.Calibration
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Habits
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.speech.PronunciationAssessor
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.speak.data.Profile
import app.lingo.speak.models.ModelStore
import app.lingo.speak.talk.Mind
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.Closeable

/** Dictionaries, sentences and situations shipped inside the app. Loaded once, on first use. */
class Knowledge(private val context: Context) {
    private fun open(name: String) = context.assets.open(name)
    private fun text(name: String) = open(name).bufferedReader().use { it.readText() }

    val lexicon: Lexicon by lazy { open("lexicon.bin").use(Lexicon::load) }
    val sentences: SentenceBank by lazy { open("sentences.bin").use(SentenceBank::load) }
    val pairs: MinimalPairs by lazy { MinimalPairs.parse(text("minimal_pairs.tsv")) }
    val situations: ScenarioBook by lazy { ScenarioBook.parse(text("scenarios.txt")) }
    val connected: ConnectedSpeech by lazy { ConnectedSpeech(lexicon) }
    val assessor: PronunciationAssessor by lazy { PronunciationAssessor(lexicon, Calibration.parse(text("calibration.json")), Habits.parse(text("habits.json")), PhoneModel.VERSION) }
    val pieces: PieceTokenizer by lazy { PieceTokenizer.load(text("grammar-vocab.tsv")) }
}

/** A model that is loaded when first needed and used by one task at a time. */
class Slot<T : Closeable>(private val load: () -> T) {
    private val lock = Mutex()
    private var value: T? = null
    val loaded: Boolean get() = value != null

    suspend fun <R> use(block: (T) -> R): R = lock.withLock { withContext(Dispatchers.Default) { block(value ?: load().also { value = it }) } }

    suspend fun <R> useSuspending(block: suspend (T) -> R): R = lock.withLock { withContext(Dispatchers.Default) { block(value ?: load().also { value = it }) } }

    suspend fun warm() = use { }

    suspend fun free() = lock.withLock {
        value?.close()
        value = null
    }
}

/** Everything that listens, judges, speaks and thinks, all on the phone. */
class Engines(private val context: Context, private val store: ModelStore, val knowledge: Knowledge) {
    private val threads = Runtime.getRuntime().availableProcessors().let { if (it >= 8) 4 else maxOf(2, it - 1) }

    val ears = Slot { Ears(store.file("ears"), threads) }
    val phones = Slot { PhoneModel(store.file("phones/phone-en.int8.onnx"), threads) }
    val voices = Slot { Voices(store.file("voices"), threads) }
    val grammar = Slot { GrammarModel(store.file("grammar/grammar-encoder.int8.onnx"), store.file("grammar/grammar-decoder.int8.onnx"), knowledge.pieces, 2) }
    val mind = Slot { Mind(context, store.file("mind/gemma-4-E2B-it.litertlm")) }

    /** Phones with little memory judge the sounds after the call, when the language model is gone. */
    val roomy: Boolean by lazy {
        val m = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        m.totalMem > 7_000_000_000L
    }
    val hasMind: Boolean get() = store.ready("mind")

    suspend fun transcribe(pcm: FloatArray): String = ears.use { it.transcribe(pcm) }

    suspend fun check(sentence: String): GrammarResult = grammar.useSuspending { GrammarChecker(it).check(sentence) }

    /** Judges how [text] was said. What cannot be judged comes back as such, never as a low mark. */
    suspend fun judge(text: String, pcm: FloatArray, who: Profile): SpeechAssessment {
        if (SpokenText.words(text).isEmpty()) return SpeechAssessment.NotAssessed(NotAssessedReason.NO_KNOWN_WORDS)
        val post = phones.use { it.posteriors(pcm) }
        return withContext(Dispatchers.Default) { knowledge.assessor.assess(text, pcm, post, strictness = who.strictness, accent = who.accent, isChild = who.isChild).result }
    }

    /** Speaks through [onPart] while the voice is still being made. */
    suspend fun speak(p: Person, text: String, onPart: (FloatArray, Int) -> Boolean): Sound = voices.use { it.speak(p, text, onPart) }

    /** Called when the app goes to the background: the largest models are given back to the phone. */
    suspend fun rest() {
        mind.free()
        phones.free()
        ears.free()
        voices.free()
        grammar.free()
    }
}
