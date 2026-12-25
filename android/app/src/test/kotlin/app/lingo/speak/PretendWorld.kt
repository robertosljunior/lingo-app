package app.lingo.speak

import android.app.ActivityManager
import android.content.Context
import android.content.res.AssetManager
import android.os.Looper
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Place
import app.lingo.core.scenario.Scenario
import app.lingo.core.speech.Heard
import app.lingo.core.speech.Phone
import app.lingo.core.speech.Tongue
import app.lingo.core.talk.Mouth
import app.lingo.core.talk.Spoken
import app.lingo.core.talk.Spread
import app.lingo.speak.audio.Ambience
import app.lingo.speak.audio.Listener
import app.lingo.speak.audio.Microphone
import app.lingo.speak.audio.Sounds
import app.lingo.speak.audio.Speaker
import app.lingo.speak.audio.VoiceMeter
import app.lingo.speak.data.Profile
import app.lingo.speak.speech.Ears
import app.lingo.speak.speech.MIC_RATE
import app.lingo.speak.speech.Networks
import app.lingo.speak.talk.CallPhase
import app.lingo.speak.talk.CallSession
import app.lingo.speak.talk.CallView
import app.lingo.speak.talk.Mind
import app.lingo.speak.talk.MindFile
import app.lingo.speak.talk.MindGuard
import com.google.ai.edge.litertlm.Conversation
import com.k2fsa.sherpa.onnx.GeneratedAudio
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.max
import kotlin.math.roundToInt
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow

/**
 * A room in which somebody speaks, in real time, whether or not a microphone is open. With it the real CallSession, Stage,
 * Script, Listener and partners run on this computer: only the libraries written in C are pretended (the shadows below).
 */
object World : VoiceMeter {
    private class Said(val id: Int, val text: String, val sure: Float, val from: Long, val to: Long)

    private val said = CopyOnWriteArrayList<Said>()

    /** Microphones that were opened and closed so far. */
    val opened = AtomicInteger()
    val closed = AtomicInteger()

    /** How long the voice of the phone needs before the first sound of a sentence, for sentences that begin like this. */
    val slowly = ConcurrentHashMap<String, Long>()

    /** Sentences whose sound is being made now, and those that were heard to the end. */
    val making = CopyOnWriteArrayList<String>()
    val made = CopyOnWriteArrayList<String>()

    /** How much of its own pauses the voice was to leave in each sentence. */
    val pauses = ConcurrentHashMap<String, Float>()

    /** When the last sound that a voice was given ends, as System.nanoTime(). */
    @Volatile var quietFrom = 0L

    /** Nobody on the call has made a sound for [ms]. */
    fun quietFor(ms: Long) = System.nanoTime() - quietFrom > ms * 1_000_000

    /** The sounds that the lips of somebody were told of, line by line. */
    val lips = CopyOnWriteArrayList<List<Phone>>()

    /** What the language model writes next, each after some milliseconds of thinking. */
    val written = ArrayDeque<Pair<Long, String>>()

    /** What the language model was asked. */
    val asked = CopyOnWriteArrayList<String>()

    fun clear() {
        said.clear()
        opened.set(0)
        closed.set(0)
        slowly.clear()
        making.clear()
        made.clear()
        lips.clear()
        written.clear()
        asked.clear()
    }

    /** Somebody in the room says [text] now, or in a while. @param sure how sure the ears will be of each word */
    fun say(text: String, ms: Long = 1200, inMs: Long = 0, sure: Float = 0.95f) {
        val from = System.nanoTime() + inMs * 1_000_000
        said += Said(said.size + 1, text, sure, from, from + ms * 1_000_000)
    }

    /** What is said in this recording. A number is the word that the ears are not sure of, when they are not sure of all. */
    fun heard(pcm: FloatArray): Heard {
        val ids = LinkedHashSet<Int>()
        for (i in pcm.indices step 64) if (pcm[i] > 0) ids += (pcm[i] * 100).roundToInt()
        val all = ids.mapNotNull { id -> said.firstOrNull { it.id == id } }
        val words = all.flatMap { s -> s.text.split(' ').map { w -> w to if (s.sure < 0.8f && Regex("(?i)(thir|for|four|fif|six|seven|eigh|nine)(teen|ty)\\W*").matches(w)) s.sure else 0.95f } }
        return Heard(words.joinToString(" ") { it.first }, words.map { it.second })
    }

    override fun reset(): Unit = Unit
    override fun of(frame: FloatArray) = if (frame[0] > 0) 0.95f else 0.02f
    override fun close() = Unit

    /** 16 kHz, in real time from the moment it is opened. */
    class Mic : Microphone {
        private var due = 0L
        private var open = false

        override fun open() {
            opened.incrementAndGet()
            open = true
            due = System.nanoTime()
        }

        override fun read(frame: FloatArray) {
            val s = said.firstOrNull { due in it.from until it.to }
            frame.fill(s?.let { it.id / 100f } ?: 0f)
            due += frame.size * 1_000_000_000L / MIC_RATE
            val wait = (due - System.nanoTime()) / 1_000_000
            if (wait > 0) Thread.sleep(wait)
        }

        override fun close() {
            if (open) closed.incrementAndGet()
            open = false
        }
    }

    /** The microphone of the app hears this room from now on. */
    fun enter(headphones: Boolean = false) {
        clear()
        Kit::class.java.getDeclaredField("listener\$delegate").apply { isAccessible = true }.set(kit, lazyOf(Listener(World) { Mic() }))
        File(kit.app.filesDir, "mic").apply { deleteRecursively() }.apply { if (headphones) { mkdirs(); File(this, "headphones").writeText("") } }
        // Voices made from a recording unpack a part of themselves next to the rest, which is not here.
        File(kit.app.filesDir, "models/voices/pocket").mkdirs()
        for (l in listOf("british", "american")) File(kit.app.filesDir, "models/voices/$l/lexicon.txt").apply { parentFile!!.mkdirs(); writeText("") }
        memory(low = false)
        kit.senses = PretendSenses(kit)
    }

    /** A phone with 6 GB, and whether Android says that it has run out of memory. */
    fun memory(low: Boolean) = shadowOf(kit.app.getSystemService(ActivityManager::class.java))
        .setMemoryInfo(ActivityManager.MemoryInfo().apply { totalMem = 6_000_000_000L; availMem = 4_000_000_000L; threshold = 200_000_000L; lowMemory = low })

    /** The last lines of the technical record: why something did not happen on another computer. */
    fun notes(): String = kit.app.filesDir.walk().filter { it.isFile && it.name.startsWith("notes") }.joinToString(" ... ") { it.readText().takeLast(3_000) }

    /** The package "conversa livre" is on this phone. */
    fun withMind() = File(kit.app.filesDir, "models/mind/dev.litertlm").apply { parentFile!!.mkdirs(); writeText("pretended") }
}

/**
 * Until a call whose screen is gone has let go of the line. It says goodbye on the thread of the screen, which only gets a turn when
 * somebody gives it one: a test that ends before that has the call say goodbye in the middle of the next test, on a phone that is no
 * longer its own.
 */
fun untilTheLineIsFree(seconds: Int = 20) {
    val end = System.nanoTime() + seconds * 1_000_000_000L
    while (true) {
        shadowOf(Looper.getMainLooper()).idle()
        // Set when the call began, before it had a number, and given back with the last thing that it does.
        if (!kit.engines.busy) return
        check(System.nanoTime() < end) { "after $seconds s call ${kit.calling.value} is still on the line. ${World.notes()}" }
        Thread.sleep(10)
    }
}

/** A real call in [World]. What the screen does with taps, the test does here. */
class RealCall(who: Profile, scenario: Scenario, before: Long = 0) {
    /** Everything the screen would do happens on one thread, as on a phone. */
    private val thread = Executors.newSingleThreadExecutor { Thread(it, "screen").apply { isDaemon = true } }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + thread)
    val session = CallSession(kit, who, scenario, Noise.OFF, scope, before)
    val view: CallView get() = session.state.value

    /** @return whether [ready] came true before [seconds] had passed */
    fun until(seconds: Int = 20, ready: (CallView) -> Boolean): Boolean = runBlocking { withTimeoutOrNull(seconds * 1000L) { session.state.first(ready) } != null }
    fun until(phase: CallPhase, seconds: Int = 20): Boolean = until(seconds) { it.phase == phase }

    fun soon(seconds: Int = 20, ready: () -> Boolean): Boolean {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < end) {
            if (ready()) return true
            Thread.sleep(10)
        }
        return false
    }

    fun turns(): List<String> = runBlocking { kit.dao.turns(view.sessionId).map { (if (it.byLearner) "me: " else "they: ") + it.text } }

    fun leave() {
        session.close()
        scope.cancel()
        Thread.sleep(150)
        thread.close()
    }
}

/** The voices: sound of the right length, after the time that a phone needs to make it. */
@Implements(OfflineTts::class)
class PretendVoice {
    @Implementation
    fun __constructor__(assets: AssetManager?, config: OfflineTtsConfig) = Unit

    @Implementation
    fun sampleRate(): Int = 24_000

    @Implementation
    fun generateWithCallback(text: String, sid: Int, speed: Float, callback: (FloatArray) -> Int): GeneratedAudio = make(text, callback)

    @Implementation
    fun generateWithConfigAndCallback(text: String, config: GenerationConfig, callback: (FloatArray) -> Int): GeneratedAudio {
        World.pauses[text] = config.silenceScale
        return make(text, callback)
    }

    @Implementation
    fun generateWithConfig(text: String, config: GenerationConfig): GeneratedAudio = make(text) { 1 }

    private fun make(text: String, callback: (FloatArray) -> Int): GeneratedAudio {
        World.making += text
        try {
            Thread.sleep(World.slowly.entries.firstOrNull { text.startsWith(it.key) }?.value ?: 5L)
            // About three words a second, in pieces of a fifth of a second.
            val pieces = max(2, text.split(' ').size * 5 / 3)
            for (i in 0 until pieces) if (callback(FloatArray(4_800) { 0.1f }) == 0) return GeneratedAudio(FloatArray(0), 24_000)
            World.made += text
            return GeneratedAudio(FloatArray(4_800 * pieces) { 0.1f }, 24_000)
        } finally {
            World.making -= text
        }
    }

    @Implementation
    fun release() = Unit

    @Implementation
    fun finalize() = Unit

    companion object {
        /** The real one looks for a library of the phone. */
        @JvmStatic
        @Implementation
        fun __staticInitializer__() = Unit
    }
}

/** Plays in real time with a quarter of a second in its buffer, as the real one does. */
@Implements(Speaker::class)
class PretendSpeaker {
    @Volatile private var playing = false
    @Volatile private var until = 0L
    private var rate = 24_000f

    /** Milliseconds of sound so far, and how many of them were cut off at the end. */
    @Volatile private var given = 0.0
    @Volatile private var lost = 0.0
    private val lips = Spread()

    companion object {
        /** What happens while any player is being opened, and what is given to it, for whoever wants to know. */
        @Volatile var opening: () -> Unit = {}
        @Volatile var writing: (FloatArray) -> Unit = {}
    }

    @Implementation
    fun __constructor__() = Unit

    @Implementation
    fun open(sampleRate: Int, speed: Float) {
        opening()
        rate = sampleRate * speed
        until = System.nanoTime()
        lost = 0.0
        playing = true
    }

    @Implementation
    fun write(pcm: FloatArray, says: Spoken?): Boolean {
        if (!playing) return false
        writing(pcm)
        says?.let { World.lips += it.sounds.filterNotNull() }
        given += pcm.size * 1000 / rate
        until = max(until, System.nanoTime()) + (pcm.size / rate * 1e9).toLong()
        World.quietFrom = until
        while (playing && until - System.nanoTime() > 250_000_000L) Thread.sleep(5)
        return playing
    }

    @Implementation
    suspend fun finish() {
        while (playing && System.nanoTime() < until) delay(10)
        playing = false
    }

    @Implementation
    fun left(): Float = if (playing) max(0L, until - System.nanoTime()) / 1e9f else 0f

    @Implementation
    fun mouth(): Mouth = Mouth.CLOSED

    @Implementation
    fun getGiven(): Double = given

    /** Here every sound is heard at once. */
    @Implementation
    fun getHeard(): Double = given - if (playing) max(0L, until - System.nanoTime()) / 1e6 else lost

    @Implementation
    fun getDelay(): Double = 0.0

    @Implementation
    fun getSure(): Boolean = true

    @Implementation
    fun getLips(): Spread = lips

    @Implementation
    fun getMoves(): Int = 0

    @Implementation
    fun close() {
        if (playing) {
            World.quietFrom = minOf(World.quietFrom, System.nanoTime())
            lost = max(0L, until - System.nanoTime()) / 1e6
        }
        playing = false
    }
}

@Implements(Ears::class)
class PretendEars {
    @Implementation
    fun __constructor__(net: Networks, tokens: File, threads: Int, tongue: Tongue?) = Unit

    @Implementation
    fun transcribe(pcm: FloatArray): Heard = World.heard(pcm)

    @Implementation
    fun close() = Unit
}

/** The street behind the voices is not needed, and here it would not wait for anybody to listen. */
@Implements(Ambience::class)
class PretendAmbience {
    @Implementation
    fun __constructor__(context: Context, sounds: Sounds) = Unit

    @Implementation
    fun start(place: Place, noise: Noise) = Unit

    @Implementation
    fun set(noise: Noise) = Unit

    @Implementation
    fun hush(on: Boolean) = Unit

    @Implementation
    fun play(kind: String) = Unit

    @Implementation
    fun prepare(kinds: Collection<String>) = Unit

    @Implementation
    fun stop() = Unit
}

/** The language model. */
@Implements(Mind::class)
class PretendMind {
    @Implementation
    fun __constructor__(context: Context, model: MindFile, guard: MindGuard) = Unit

    /** Nobody uses the conversation of the library, but Kotlin wants one: an empty one, that was never opened. */
    private val nobody: Any = Class.forName("sun.misc.Unsafe").let { c -> c.getMethod("allocateInstance", Class::class.java).invoke(c.getDeclaredField("theUnsafe").apply { isAccessible = true }.get(null), Conversation::class.java) }

    @Implementation
    fun call(instructions: String, opener: String, longest: Int): Mind.Call =
        Shadow.newInstance(Mind.Call::class.java, arrayOf(Mind::class.java, Conversation::class.java, Int::class.javaPrimitiveType, Int::class.javaPrimitiveType), arrayOf(null, nobody, longest, 0))

    @Implementation
    fun ask(instructions: String, question: String, schema: String?, maxTokens: Int): String = "{}"

    @Implementation
    fun stopAsking() = Unit

    @Implementation
    fun close() = Unit
}

@Implements(Mind.Call::class)
class PretendTalk {
    @Implementation
    fun __constructor__(mind: Mind?, c: Conversation?, longest: Int, letters: Int) = Unit

    @Implementation
    fun say(text: String): Flow<String> = flow {
        World.asked += text
        val (ms, answer) = World.written.removeFirstOrNull() ?: (100L to "Okay. ")
        delay(ms)
        emit("$answer ")
    }

    @Implementation
    fun getFull(): Boolean = false

    @Implementation
    fun close() = Unit
}
