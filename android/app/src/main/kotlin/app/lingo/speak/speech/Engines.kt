package app.lingo.speak.speech

import android.app.ActivityManager
import android.content.Context
import app.lingo.core.content.Decency
import app.lingo.core.content.MinimalPairs
import app.lingo.core.content.SentenceBank
import app.lingo.core.grammar.GrammarChecker
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.grammar.PieceTokenizer
import app.lingo.core.learning.Approved
import app.lingo.core.learning.InPassing
import app.lingo.core.learning.Setting
import app.lingo.core.scenario.GroupBook
import app.lingo.core.scenario.ScenarioBook
import app.lingo.core.scenario.Situation
import app.lingo.core.speech.AnotherWord
import app.lingo.core.speech.Calibration
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Heard
import app.lingo.core.speech.Habits
import app.lingo.core.speech.Homographs
import app.lingo.core.speech.InnerHead
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.Linking
import app.lingo.core.speech.Misreadings
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.speech.PronunciationAssessor
import app.lingo.core.speech.SideBySide
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Stress
import app.lingo.core.speech.Tongue
import app.lingo.core.talk.Follower
import app.lingo.core.talk.Meaning
import app.lingo.core.talk.Names
import app.lingo.core.talk.SoundShapes
import app.lingo.core.talk.Spoken
import app.lingo.core.talk.TurnRule
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Line
import app.lingo.core.voice.Reason
import app.lingo.core.voice.Said
import app.lingo.speak.data.Profile
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.models.ModelStore
import app.lingo.speak.talk.Mind
import app.lingo.speak.talk.MindGuard
import app.lingo.speak.talk.mindFile
import java.io.Closeable
import java.io.File
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.Json

/**
 * Dictionaries, sentences and situations shipped inside the app. Loaded once, on first use.
 *
 * @param stored where a file of the models is, once it was downloaded
 */
class Knowledge(private val context: Context, private val stored: (String) -> File = { File(context.filesDir, "nowhere/$it") }) {
    private fun open(name: String) = context.assets.open(name)
    private fun text(name: String) = open(name).bufferedReader().use { it.readText() }

    val lexicon: Lexicon by lazy { open("lexicon.bin").use(Lexicon::load) }

    /** Words that are written the same and said in another way, by what they mean. */
    val homographs: Homographs by lazy { Homographs.parse(text("homographs.txt")) }

    /** Names of Brazil in the letters that the voices read best, found by listening to them: tools/lab/names_spelled.py. */
    val namesForReaders: Map<String, String> by lazy { text("names.tsv").lines().filter { '\t' in it }.associate { it.substringBefore('\t') to it.substringAfter('\t').trim() } }

    /** Which syllable of a word is the strong one. */
    val stress: Stress by lazy { Stress(lexicon, homographs) }
    val sentences: SentenceBank by lazy { open("sentences.bin").use(SentenceBank::load) }
    val pairs: MinimalPairs by lazy { MinimalPairs.parse(text("minimal_pairs.tsv")) }

    /** What whoever listens hears instead of a word in which a sound went wrong. */
    val another: AnotherWord by lazy { AnotherWord(lexicon, text("known_words.txt").lineSequence()) }
    val situations: ScenarioBook by lazy { ScenarioBook.parse(text("scenarios.txt")) }

    /** Examples of what reaches each goal of a scene. */
    fun waysToReachGoals(s: Situation): List<List<String>> = situations.talk(s.id)?.goals ?: groups[s.id]?.goals ?: s.ways
    val groups: GroupBook by lazy { GroupBook.parse(text("groups.txt")) }

    /** Which words mean nearly the same: whoever asks in their own words gets an answer too. */
    val meaning: Meaning by lazy { open("meaning.bin").use(Meaning::load) }
    val connected: ConnectedSpeech by lazy { ConnectedSpeech(lexicon) }
    val assessor: PronunciationAssessor by lazy { PronunciationAssessor(lexicon, Calibration.parse(text("calibration.json")), Habits.parse(text("habits.json")), PhoneModel.VERSION, linking, homographs, misreadings = Misreadings(text("misread.txt").lineSequence(), text("misread.json"))) }

    /** Which corrections may be told, see [Approved]. A file that cannot be read changes nothing: then it is what the app corrected before there was a list. */
    var approved: Approved
        get() = list ?: runCatching { Approved.parse(text("approved.json")) }.onFailure { BlackBox.note("lista do que se corrige", it) }.getOrDefault(Approved.TODAY).also { list = it }
        internal set(value) {
            list = value
        }
    @Volatile private var list: Approved? = null

    /** What may be told about free talk: neither what everybody blurs in passing, see [InPassing], nor what is not on the list. */
    fun inTalk(a: SpeechAssessment): SpeechAssessment = approved.told(InPassing.eased(a), Setting.CONVERSATION)

    /** Null while its network is not in the app, because it did not pass its exam (tools/lab/links.py): nothing about links is shown then. */
    private val linking: Linking? by lazy { runCatching { Linking(LinkNet(open("links.onnx").use { it.readBytes() }), text("links.json")) }.getOrNull() }
    /** Null while its network is not in the app, because it did not pass its exam (tools/lab/tongue.py): then everything counts as English. */
    val tongue: Tongue? by lazy { runCatching { Tongue(TongueNet(open("tongue.onnx").use { it.readBytes() }), text("tongue.json")) }.getOrNull() }

    /** Null while the rule did not pass its exam (tools/lab/turns.py): then only the silence is counted. */
    val turns: TurnRule? by lazy { runCatching { TurnRule(text("turns.json")) }.getOrNull() }

    /** How the sounds of English lie in the voices of the app, for the lips that say them: tools/lab/voice_lips.py. */
    private val lips: SoundShapes? by lazy { runCatching { SoundShapes.parse(text("lips.tsv")) }.onFailure { BlackBox.note("lips.tsv", it) }.getOrNull() }

    /** The sounds of a line, for the lips of whoever says it. */
    fun spoken(text: String): Spoken = Spoken(lips, Follower.sounds(text, lexicon) { w -> connected.melted[w] ?: Names.read(w) })

    /** Null until the limits of [Habits] are measured with it. */
    val ear: SoundEar? by lazy { runCatching { open("ear.onnx").use { SoundEar(it.readBytes()) } }.getOrNull() }

    /** The judge that stands beside the one that decides (P1-06). Null while its network is not in the app. */
    val head: InnerHead? by lazy { runCatching { InnerHead(HeadModel(open("inner/head.onnx").use { it.readBytes() }), text("inner/head.json")) }.onFailure { BlackBox.note("segundo juiz", it) }.getOrNull() }

    @Volatile private var intent: IntentionNet? = null

    /** Null until its network has come, after the app itself and only if somebody put it in models.json: goals then follow the words alone. */
    val intention: IntentionNet?
        get() = intent ?: synchronized(this) {
            intent ?: stored("grammar/intent.onnx").takeIf { it.isFile }?.let { f ->
                runCatching { IntentionNet(f, text("intent-words.txt").trimEnd().lines(), Json.parseToJsonElement(text("intent.json")).jsonObject.getValue("sure").jsonPrimitive.float) }
                    .onFailure { BlackBox.note("rede de intenção", it) }.getOrNull()
            }?.also { intent = it }
        }
    val pieces: PieceTokenizer by lazy { PieceTokenizer.load(text("grammar-vocab.tsv")) }
}

/**
 * A model that is loaded when first needed and used by one task at a time.
 *
 * @param refused told when it could not be opened: one of its files may be damaged
 */
class Slot<T : Closeable>(private val name: String, private val refused: () -> Unit = {}, private val load: () -> T) {
    private val lock = Mutex()
    @Volatile private var value: T? = null

    /** The files were looked at already: a phone that cannot open an intact model is not asked to read it all again at every sentence. */
    private var doubted = false
    val loaded: Boolean get() = value != null

    /** For what can be done while somebody else is using it, such as asking it to hurry. */
    val current: T? get() = value

    private fun get(): T = value ?: run {
        val t = System.nanoTime()
        BlackBox.note("$LOADING$name, ${BlackBox.memory()}")
        try {
            load()
        } catch (e: Exception) {
            if (!doubted) refused()
            doubted = true
            throw e
        }.also {
            value = it
            doubted = false
            BlackBox.note("$name$LOADED ${(System.nanoTime() - t) / 1_000_000} ms, ${BlackBox.memory()}")
        }
    }

    suspend fun <R> use(block: (T) -> R): R = lock.withLock { withContext(Dispatchers.Default) { block(get()) } }

    suspend fun <R> useSuspending(block: suspend (T) -> R): R = lock.withLock { withContext(Dispatchers.Default) { block(get()) } }

    suspend fun warm() = use { }

    /** Forgotten first and closed to the end, even if whoever asked has left: a model closed halfway must never be used again. */
    suspend fun free() = lock.withLock {
        val old = value ?: return@withLock
        value = null
        withContext(NonCancellable + Dispatchers.Default) { runCatching { old.close() }.onFailure { BlackBox.note("$name não fechou bem", it) } }
        BlackBox.note("$name solto, ${BlackBox.memory()}")
    }

    companion object {
        private const val LOADING = "carregando "
        private const val LOADED = " pronto em"

        /** The model that was being opened when these notes end: whoever ends the app there has a file that deserves a look. */
        fun opening(notes: String): String? {
            val at = notes.lastIndexOf(LOADING).takeIf { it >= 0 } ?: return null
            val name = notes.substring(at + LOADING.length).substringBefore(',').substringBefore('\n')
            return name.takeIf { "$it$LOADED" !in notes.substring(at) }
        }
    }
}

/**
 * Everything that listens, judges, speaks and thinks, all on the phone.
 *
 * @param doubt asked to look at the files of a pack, because its model could not be opened
 */
class Engines(
    private val context: Context, private val store: ModelStore, val knowledge: Knowledge, wishes: (owner: Long) -> List<Engine> = { emptyList() },
    /** Told how the second judge compares with the one that decides; null while nobody asked for it, and then nothing of it is opened. */
    private val beside: () -> ((List<SideBySide.Both>) -> Unit)? = { null },
    private val doubt: (pack: String) -> Unit = {},
) {
    private val threads = Runtime.getRuntime().availableProcessors().let { if (it >= 8) 4 else maxOf(2, it - 1) }

    private val net = Networks(context.assets, store::file)
    val ears = Slot("ouvido", { doubt("ears") }) { Ears(net, store.file("ears/tokens.txt"), threads, knowledge.tongue) }
    val phones = Slot("fonética", { doubt("phones") }) { PhoneModel(net, threads, inner = beside() != null && knowledge.head != null) }
    private val turn = Slot("fim da fala", { doubt("ears") }) { TurnNet(net) }
    private val voices = Slot("vozes", { doubt("voices") }) { Voices(net, store.file("voices"), context.cacheDir, threads, { knowledge.homographs }) { knowledge.lexicon } }
    private val phonons = Slot("vozes novas", { doubt(NEW_VOICES) }) { Phonons(net, store.file(NEW_VOICES), roomy = total > 7_000_000_000L) }

    /** The experiment of the options. Nothing of it is opened before somebody asks for it. */
    val qwen = QwenStudio(context, store.file(QWEN)) { doubt(QWEN) }

    /** Everything that is said goes through here. */
    val desk = VoiceDesk(voices, phonons, wishes, installed = { e -> packOf[e]?.let(store::ready) ?: true }, others = mapOf(Engine.QWEN to qwen), spell = { name -> knowledge.namesForReaders.filterKeys { it in CALLED } + Names.forReaders(name, knowledge.namesForReaders) { it in knowledge.lexicon } }, sounds = knowledge::spoken)

    /**
     * Gives back everything large, so that the experiment can be heard outside of a call. Null when there is room for it now, otherwise
     * what is in the way.
     */
    suspend fun roomForQwen(line: Line): Reason? {
        if (busy) return Reason.NOT_HERE
        if (!qwen.awake) rest()
        return qwen.obstacle(line)
    }
    val grammar = Slot("gramática", { doubt("grammar") }) { GrammarModel(net, knowledge.pieces, 2) }
    val guard = MindGuard(context)
    val mind = Slot("modelo de linguagem", { doubt("mind") }) { Mind(context, checkNotNull(mindFile(store)) { "no language model" }, guard) }

    /** The pack of the model that was being opened when the last run ended by itself, from the notes of that run. */
    fun suspect(notes: String): String? = mapOf("ouvido" to "ears", "fim da fala" to "ears", "fonética" to "phones", "vozes" to "voices", "vozes novas" to NEW_VOICES, "voz Qwen" to QWEN, "gramática" to "grammar", "modelo de linguagem" to "mind")[Slot.opening(notes)]

    private fun memory() = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
    private val total by lazy { memory().totalMem }

    /**
     * Phones with little memory judge the sounds after the call, when the other models are gone. The
     * language model takes as much as everything else together, so next to it only the largest phones
     * can do both at once.
     */
    fun roomy(withMind: Boolean): Boolean = total > if (withMind) 11_000_000_000L else 7_000_000_000L
    val hasMind: Boolean get() = mindFile(store) != null && guard.allowed && total > 5_000_000_000L

    /** It is on the phone but was put to rest after taking the app down. */
    val mindResting: Boolean get() = mindFile(store) != null && !guard.allowed

    /**
     * Asked right before a call: other apps may have taken the memory the language model needs. On the processor a
     * whole call takes 0.5 to 0.6 GB (measured on emulators). On the graphics chip of a real phone nobody has measured
     * it, so there one fall asks for much more room the next time; see [MindGuard] for when that is forgiven.
     *
     * A model that is awake already (it may have just invented a scene) has taken its part, and says nothing about the
     * rest: the ears and the voices still have to come in.
     */
    fun roomForMind(): Boolean = memory().let { m ->
        val asked = if (!mind.loaded) 1_300_000_000L + (if (guard.cpuOnly) 0L else guard.falls * 1_000_000_000L) else if (!ears.loaded || !desk.awake) 700_000_000L else 0L
        !m.lowMemory && m.availMem > asked
    }.also { if (!it) BlackBox.note("sem memória para o modelo de linguagem; ${BlackBox.memory()}") }

    /**
     * Asked when everything a call needs is awake and nobody has spoken yet. Close to the limit the
     * system closes apps, and one this large is the first to go: better to give the language model back.
     */
    fun gasping(): Boolean = BlackBox.gasping().also { if (it) BlackBox.note("pouca memória com tudo carregado; ${BlackBox.memory()}") }

    /** The system says that the phone has run out of memory: from here on it closes apps, the largest first. */
    fun starving(): Boolean = memory().lowMemory.also { if (it) BlackBox.note("o celular ficou sem memória; ${BlackBox.memory()}") }

    private suspend fun <R> timed(what: String, seconds: Float, block: suspend () -> R): R {
        val t = System.nanoTime()
        return block().also { BlackBox.note("$what: ${tenths(seconds)} s de fala em ${(System.nanoTime() - t) / 1_000_000} ms") }
    }

    /** The words, and how sure the network is of them. */
    suspend fun hear(pcm: FloatArray): Heard = timed("palavras", pcm.size / 16000f) { ears.use { it.transcribe(pcm) } }.let { Heard(Decency.meant(it.text), it.sure, it.portuguese) }

    suspend fun transcribe(pcm: FloatArray): String = hear(pcm).text

    /**
     * How much longer than usual to wait for somebody who has just fallen silent; told once for the melody and once more when
     * the [words] are known. Nothing is told while the rule or its network are not on the phone.
     */
    suspend fun wait(pcm: FloatArray, words: suspend () -> String?, tell: (Double) -> Unit) {
        val rule = knowledge.turns?.takeIf { hearsEnds } ?: return
        val melody = runCatching { timed("fim da fala", pcm.size / 16000f) { turn.use { it.finished(pcm) } } }.getOrElse { e ->
            if (e is CancellationException) throw e
            // Without it the silence is counted, as always.
            BlackBox.note("fim da fala", e)
            return
        }
        tell(rule.stretch(melody))
        words()?.let { tell(rule.stretch(melody, it)) }
    }

    /** The rule passed its exam, and the network it needs has arrived. */
    private val hearsEnds: Boolean get() = knowledge.turns != null && store.file("ears/turn.onnx").exists()

    /** Everything that listens to an answer, awake before the first one comes. */
    suspend fun warmEars() {
        withContext(Dispatchers.Default) { knowledge.another.warm() }
        ears.warm()
        if (hearsEnds) runCatching { turn.warm() }.onFailure { if (it is CancellationException) throw it }
    }

    suspend fun freeEars() {
        ears.free()
        turn.free()
    }

    suspend fun check(sentence: String): GrammarResult = grammar.useSuspending { GrammarChecker(it).check(sentence) }

    /** Judges how [text] was said. What cannot be judged comes back as such, never as a low mark. */
    suspend fun judge(text: String, pcm: FloatArray, who: Profile): SpeechAssessment {
        if (SpokenText.words(text).isEmpty()) return SpeechAssessment.NotAssessed(NotAssessedReason.NO_KNOWN_WORDS)
        val heard = timed("sons", pcm.size / 16000f) { phones.use { it.hear(pcm) } }
        val a = withContext(Dispatchers.Default) { knowledge.assessor.assess(text, pcm, heard.written, strictness = who.strictness, accent = who.accent, isChild = who.isChild, ear = knowledge.ear) }
        // The marks are ready and go their way. Only then, and for nobody to wait, the other judge is asked.
        val tell = beside()
        if (tell != null && heard.inside.isNotEmpty()) later.launch { oneAtATime.withLock { runCatching { knowledge.head?.beside(a, heard.inside, who.isChild)?.let(tell) }.onFailure { BlackBox.note("segundo juiz", it) } } }
        return a.result
    }

    private val later = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val oneAtATime = Mutex()

    /** Says a line through [onChunk] while it is still being made. Who says it is decided by the [desk]. */
    suspend fun say(line: Line, onChunk: (Chunk) -> Boolean): Said = desk.say(line, onChunk)

    private fun tenths(s: Float) = "%.1f".format(Locale.ROOT, s)

    @Volatile private var caller: Any? = null

    /** A call is going on, perhaps paused behind another app: its models must stay. */
    val busy: Boolean get() = caller != null

    @Synchronized fun engage(who: Any) {
        caller = who
    }

    /** False when another call has begun meanwhile: then nothing that both share may be touched. */
    @Synchronized fun release(who: Any): Boolean = (caller === who).also { if (it) caller = null }

    /** Called when the app goes to the background: the largest models are given back to the phone. */
    suspend fun rest() {
        if (busy) return
        mind.free()
        phones.free()
        freeEars()
        desk.free()
        grammar.free()
    }

    companion object {
        /** The pack of the voices that are still being tried, and where its files are. */
        const val NEW_VOICES = "new-voices"

        /** The pack of the experiment. */
        const val QWEN = "qwen"

        /** People of the app whose names mislead whoever reads letters. */
        private val CALLED = setOf("aoife", "priya")
        private val packOf = mapOf(Engine.PHONON to NEW_VOICES, Engine.QWEN to QWEN)
    }
}
