package app.lingo.speak.speech

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.app.ActivityManager
import android.content.Context
import android.content.res.AssetManager
import app.lingo.core.voice.Ability
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Ending
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Fit
import app.lingo.core.voice.Line
import app.lingo.core.voice.Purpose
import app.lingo.core.voice.Qwen
import app.lingo.core.voice.QwenGuard
import app.lingo.core.voice.QwenVoice
import app.lingo.core.voice.Reason
import app.lingo.core.voice.Said
import app.lingo.core.voice.Trial
import app.lingo.speak.diagnostics.BlackBox
import java.io.Closeable
import java.io.File
import java.util.Locale
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The networks of the experiment, open on this phone: the same for everybody, and a thousand numbers for each person. */
class Qwens(private val assets: AssetManager, dir: File) : Closeable {
    private val known = HashMap<String, QwenVoice?>()

    /**
     * Thinking what to say fits on one core; making sound of it takes all the others that are quick. Measured on a server: on a phone
     * nobody has, see V05-10.
     */
    private val net = Qwen.open(OrtEnvironment.getEnvironment(), dir, ::voice) { file ->
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(if (file == "vocoder.onnx") (if (Runtime.getRuntime().availableProcessors() >= 8) 3 else 2) else 1)
            setInterOpNumThreads(1)
        }
    }

    @Synchronized
    private fun voice(id: String): QwenVoice? = known.getOrPut(id) { CAST[id]?.let { gain -> QwenVoice.parse(assets.open("qwen/$id.qvoice").use { it.readBytes() }, gain) } }

    suspend fun make(line: Line, said: String, ability: Ability, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) = net.make(line, said, ability, wanted, onChunk)

    override fun close() = net.close()

    companion object {
        /** The networks, and the way the voices were made. Whatever was measured with others counts no more. */
        const val VERSION = "qwen3-tts-0.6b-6022d843-1"

        /**
         * Who has a voice there, and how loud it is made. They are invented: written descriptions, read by Qwen3-TTS VoiceDesign. Only
         * people from the United States: whoever was described as English, Irish, Scottish or Indian sounded American as well, and
         * nobody changes where they come from. The children sounded grown up. See V05-13.
         */
        val CAST = mapOf("grace" to 0.98f, "marcus" to 0.92f, "mei" to 0.93f, "sofia" to 1.05f, "leila" to 0.95f, "elena" to 1.07f)

        /** It has no input for a mood or a pace, so it says that it can do neither. */
        fun ability(id: String): Ability? = if (id in CAST) Ability(Engine.QWEN, "$VERSION-$id", streams = true) else null
    }
}

/** What is remembered of the experiment over the end of the app. It has nothing to do with the notes about the language model. */
class QwenMemo(context: Context) : QwenGuard.Notes {
    /** @param fit what this phone can do with it; @param firstMs until the first sound and @param ratio seconds of work for a second of sound, the worst of what was measured */
    data class Measured(val fit: Fit, val firstMs: Long, val ratio: Float)

    /** @param measured null while nobody has tried it here with these files */
    data class State(val resting: Boolean, val measured: Measured?)

    private val memo = context.getSharedPreferences("qwen", Context.MODE_PRIVATE)
    private val states = MutableStateFlow(read())
    val state: StateFlow<State> = states.asStateFlow()

    private fun read() = State(memo.getInt(FALLS, 0) > 0, if (memo.getString(OF, null) != Qwens.VERSION) null else Fit.entries.firstOrNull { it.name == memo.getString(FIT, null) }?.let { Measured(it, memo.getLong(FIRST, 0), memo.getFloat(RATIO, 0f)) })

    // Written to disk before the risky part begins, because after a fall it is too late.
    override var trying: Boolean
        get() = memo.getBoolean(TRYING, false)
        set(v) {
            memo.edit().putBoolean(TRYING, v).commit()
        }

    override var falls: Int
        get() = memo.getInt(FALLS, 0)
        set(v) {
            memo.edit().putInt(FALLS, v).commit()
            states.value = read()
        }

    fun measured(m: Measured) {
        memo.edit().putString(OF, Qwens.VERSION).putString(FIT, m.fit.name).putLong(FIRST, m.firstMs).putFloat(RATIO, m.ratio).commit()
        states.value = read()
    }

    /** Its files are gone, and with them all that was known. */
    fun clear() {
        memo.edit().clear().commit()
        states.value = read()
    }

    private companion object {
        const val TRYING = "trying"
        const val FALLS = "falls"
        const val OF = "of"
        const val FIT = "fit"
        const val FIRST = "first"
        const val RATIO = "ratio"
    }
}

/**
 * Qwen3-TTS as one more kind of voice for the [VoiceDesk]: it is opened only for whoever turned it on or compares, needs most of the
 * memory of a phone, and speaks in calls only where it was measured that it keeps up.
 *
 * @param doubt asked to look at its files, because they could not be opened
 */
class QwenStudio(private val context: Context, dir: File, doubt: () -> Unit) : Studio {
    private val slot = Slot("voz Qwen", doubt) { Qwens(context.assets, dir) }
    val memo = QwenMemo(context)
    val guard = QwenGuard(memo)

    private fun memory() = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }

    /** Phones with 6 GB say that they have 5.5 or a little more. */
    val small: Boolean by lazy { memory().totalMem < 5_300_000_000L }

    override val awake: Boolean get() = slot.loaded
    override fun ability(person: String): Ability? = Qwens.ability(person)

    override fun obstacle(line: Line): Reason? {
        val known = memo.state.value
        return when {
            small -> Reason.SMALL_PHONE
            known.resting -> Reason.RESTING
            line.purpose == Purpose.WORD -> Reason.NOT_HERE
            line.purpose != Purpose.PREVIEW && known.measured == null -> Reason.UNTESTED
            line.purpose != Purpose.PREVIEW && known.measured!!.fit != Fit.CALLS -> Reason.TOO_SLOW
            !slot.loaded && memory().let { it.lowMemory || it.availMem < ROOM } -> Reason.NO_ROOM
            else -> null
        }
    }

    /** Asked once when the app begins. @param innocent the last run was closed by a person or by an update, whatever was going on */
    fun begin(innocent: Boolean) {
        if (innocent) memo.trying = false
        val before = memo.falls
        guard.begin()
        if (memo.falls > before) BlackBox.note("o app fechou enquanto a voz Qwen trabalhava: ela fica parada até alguém pedir")
    }

    override suspend fun wake() = guard.around { slot.warm() }
    override suspend fun free() = slot.free()
    override suspend fun make(line: Line, said: String, ability: Ability, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) = guard.around { slot.useSuspending { it.make(line, said, ability, wanted, onChunk) } }

    /**
     * What the [lines] of a trial say about this phone so far. The first only warms it up, unless it is hopeless already. Null while
     * nobody can tell.
     */
    fun judge(lines: List<Said>): Fit? {
        val all = lines.map { Trial(it.firstMs, it.wholeMs, it.seconds, silent = it.ending != Ending.Whole) }
        val warm = if (all.firstOrNull()?.let { it.ratio >= Trial.HOPELESS } == true) all.take(1) else all.drop(1)
        val fit = Trial.judge(warm) ?: return null
        memo.measured(QwenMemo.Measured(fit, warm.maxOf { it.firstMs }, warm.maxOf { it.ratio }.takeIf { it.isFinite() } ?: 0f))
        BlackBox.note("voz Qwen medida neste celular: $fit, ${summary()}")
        return fit
    }

    /** Somebody waited as long as anybody would, and it had not finished one sentence. */
    fun hopeless(waitedMs: Long) {
        memo.measured(QwenMemo.Measured(Fit.NOWHERE, waitedMs, 0f))
        BlackBox.note("voz Qwen medida neste celular: ${Fit.NOWHERE}, nenhuma frase inteira em ${waitedMs / 1000} s")
    }

    /** It did not keep up in a real talk, whatever the trial said: from here on it is only for comparing, until somebody measures again. */
    override fun late() {
        val m = memo.state.value.measured ?: return
        if (m.fit == Fit.CALLS) memo.measured(m.copy(fit = Fit.PREVIEW))
    }

    fun summary(): String = memo.state.value.let { s -> (if (s.resting) "parada por uma queda; " else "") + (s.measured?.let { "%s, primeiro som em %d ms, %.2f s para cada segundo".format(Locale.ROOT, it.fit, it.firstMs, it.ratio) } ?: "não medida") }

    companion object {
        /** Free memory that it needs to open: its peak was 1.8 GB. */
        private const val ROOM = 2_000_000_000L
    }
}
