package app.lingo.speak.diagnostics

import android.os.Handler
import android.os.Looper
import android.os.SharedMemory
import android.system.Os
import android.system.OsConstants
import app.lingo.core.voice.Engine as Kind
import app.lingo.core.voice.Line
import app.lingo.speak.Kit
import app.lingo.speak.audio.Wav
import app.lingo.speak.speech.Ears
import app.lingo.speak.speech.Engines
import app.lingo.speak.speech.Networks
import app.lingo.speak.speech.PhoneModel
import app.lingo.speak.speech.Voices
import app.lingo.speak.talk.Mind
import app.lingo.speak.talk.mindFile
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.File
import java.nio.ByteBuffer
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Makes the app fall on purpose, to see whether the black box tells the truth, and measures parts of
 * it on the phone itself:
 * adb shell am start -n app.lingo.speak/.MainActivity --es lab <java|native|frozen|memory|raw-close|raw-twice|safe|ears|voices>
 */
object Lab {
    fun run(kit: Kit, what: String?) {
        when (what) {
            "java" -> Handler(Looper.getMainLooper()).postDelayed({ error("teste da caixa-preta") }, 1500)
            "native" -> thread(name = "queda-de-teste") { Thread.sleep(1500); Os.kill(Os.getpid(), OsConstants.SIGABRT) }
            "frozen" -> Handler(Looper.getMainLooper()).postDelayed({ Thread.sleep(60_000) }, 1500)
            // Memory outside the Java heap, like that of the models, until the system has had enough.
            "memory" -> thread { val kept = ArrayList<ByteBuffer>(); while (true) { kept += SharedMemory.create("m${kept.size}", 64 shl 20).mapReadWrite().also { b -> for (i in 0 until b.capacity() step 512) b.put(i, (i * 31).toByte()) }; BlackBox.note(BlackBox.memory()) } }
            "raw-close", "raw-twice", "raw-free" -> thread { raw(kit, what) }
            "safe" -> kit.scope.launch { safe(kit) }
            "ears" -> thread { ears(kit) }
            "voices" -> kit.scope.launch { voices(kit) }
        }
    }

    /** The recogniser of the app next to the one it replaced, on the recordings in files/ears: same words, how fast, how much memory? */
    private fun ears(kit: Kit) {
        val files = File(kit.store.file("ears").parentFile!!.parentFile, "ears").listFiles().orEmpty().filter { it.extension.equals("wav", true) }.sorted()
        val threads = 3
        val said = ArrayList<List<String>>()
        fun test(name: String, load: () -> Pair<AutoCloseable, (FloatArray) -> String>) {
            var t = System.nanoTime()
            fun ms() = ((System.nanoTime() - t) / 1_000_000).also { t = System.nanoTime() }
            BlackBox.note("lab $name: antes, ${BlackBox.memory()}")
            val (open, hear) = load()
            BlackBox.note("lab $name: pronto em ${ms()} ms, ${BlackBox.memory()}")
            var seconds = 0f
            said += files.map { f -> Wav.read(f).pcm.let { pcm -> seconds += pcm.size / 16000f; hear(pcm) } }
            BlackBox.note("lab $name: ${files.size} gravações, $seconds s de fala em ${ms()} ms, ${BlackBox.memory()}")
            open.close()
        }
        test("novo") { Ears(Networks(kit.app.assets, kit.store::file), kit.store.file("ears/tokens.txt"), threads).let { e -> e to { pcm: FloatArray -> e.transcribe(pcm).text } } }
        test("antigo") {
            fun p(n: String) = kit.store.file("ears/$n").path
            val r = OfflineRecognizer(
                null, OfflineRecognizerConfig(
                    featConfig = FeatureConfig(sampleRate = 16000, featureDim = 80, dither = 0f),
                    modelConfig = OfflineModelConfig(transducer = OfflineTransducerModelConfig(p("encoder.int8.onnx"), p("decoder.int8.onnx"), p("joiner.int8.onnx")), tokens = p("tokens.txt"), numThreads = threads, modelType = "nemo_transducer"),
                ),
            )
            AutoCloseable { r.release() } to { pcm: FloatArray -> r.createStream().let { s -> s.acceptWaveform(pcm, 16000); r.decode(s); r.getResult(s).text.trim().also { s.release() } } }
        }
        test("fonética") { PhoneModel(Networks(kit.app.assets, kit.store::file), threads).let { it to { pcm: FloatArray -> "${it.posteriors(pcm).frames}" } } }
        File(files.first().parentFile, "heard.tsv").bufferedWriter().use { w -> for (i in files.indices) w.appendLine(listOf(files[i].name, said[0][i], said[1][i]).joinToString("\t")) }
        BlackBox.note("lab ears: fim, ${files.indices.count { said[0][it] == said[1][it] }} de ${files.size} iguais")
    }

    /** How much memory do the voices keep, one after the other, and how long do they take? */
    private suspend fun voices(kit: Kit) {
        val texts = listOf("Hello! How are you today?", "I was going to the station when it started to rain, so I ran into a small cafe, ordered a hot chocolate, and waited for almost an hour until the sun came out again.", "That sounds like a lovely idea. What time do you want to meet?")
        val usual = listOf("grace", "marcus", "olivia", "tom", "mei", "aoife", "dorothy").map { it to Voices.ability(it).engine }
        val trial = if (kit.store.ready(Engines.NEW_VOICES)) listOf("grace", "marcus", "olivia", "tom", "zoe").map { it to Kind.PHONON } else emptyList()
        for ((p, engine) in usual + trial) {
            kit.engines.desk.free()
            delay(400)
            val before = BlackBox.held()
            val out = StringBuilder()
            for (text in texts) {
                val t = System.nanoTime()
                var first = 0L
                val s = kit.engines.desk.preview(engine, Line(p, text)) { if (first == 0L) first = (System.nanoTime() - t) / 1_000_000; true }
                out.append(" | %.1f s em %d ms, começo %d, guarda %d MB".format(s.seconds, (System.nanoTime() - t) / 1_000_000, first, BlackBox.held() - before))
            }
            BlackBox.note("lab voices: $p, $engine$out")
        }
        BlackBox.note("lab voices: fim, ${BlackBox.memory()}")
    }

    /** The library as the first version of the app used it. */
    private fun raw(kit: Kit, what: String) {
        val file = mindFile(kit.store) ?: return BlackBox.note("lab: sem modelo")
        val engine = Engine(EngineConfig(modelPath = file.file.path, backend = Backend.CPU(), maxNumTokens = file.tokens, cacheDir = kit.engines.guard.cache.apply { mkdirs() }.path)).also { it.initialize() }
        fun talk() = engine.createConversation(ConversationConfig(systemInstruction = Contents.of("You are a chatty friend. Always answer with ten long sentences.")))
        fun Conversation.start(tag: String) = sendMessageStream("Tell me everything about your last holiday.", object : MessageCallback {
            var n = 0
            override fun onMessage(message: Message) { if (n++ % 20 == 0) BlackBox.note("lab $tag: $n pedaços") }
            override fun onDone() = BlackBox.note("lab $tag: fim, $n pedaços")
            override fun onError(throwable: Throwable) = BlackBox.note("lab $tag: erro $throwable")
        })
        repeat(6) { k ->
            val c = talk()
            c.start("a$k")
            Thread.sleep(300L + 900L * k)
            BlackBox.note("lab: agora $what")
            when (what) {
                "raw-close" -> c.close()
                "raw-twice" -> { runCatching { c.cancelProcess() }; runCatching { c.start("b$k") }.onFailure { BlackBox.note("lab", it) }; Thread.sleep(3000); c.close() }
                "raw-free" -> { engine.close(); return }
            }
            BlackBox.note("lab: $what passou, rodada $k")
        }
    }

    /** The same abuse through [Mind]: whatever happens, the next question has to be answered. */
    private suspend fun safe(kit: Kit) {
        val rules = "You are a chatty friend. Always answer with four long sentences."
        suspend fun Mind.Call.count(q: String): Int { var n = 0; say(q).collect { n++ }; return n }
        repeat(6) { k ->
            val call = kit.engines.mind.use { it.call(rules, "Hello! How are you?") }
            val job = kit.scope.launch { runCatching { call.say("Tell me about your last holiday.").collect { } }.onFailure { BlackBox.note("lab safe: ${it.javaClass.simpleName}") } }
            delay(300L + 900L * k)
            if (k % 2 == 0) {
                job.cancel()
                BlackBox.note("lab safe: ${call.count("And now?")} pedaços na mesma conversa, depois de interrompida")
                call.close()
            } else {
                call.close()
                val next = kit.engines.mind.use { it.call(rules, "Hello! How are you?") }
                BlackBox.note("lab safe: ${next.count("What is your name?")} pedaços numa conversa nova, depois de fechar a outra no meio")
                next.close()
            }
        }
        val call = kit.engines.mind.use { it.call(rules, "Hello! How are you?") }
        val job = kit.scope.launch { runCatching { call.say("Tell me about your last holiday.").collect { } } }
        delay(4000)
        job.cancel()
        call.close()
        kit.engines.mind.free()
        BlackBox.note("lab safe: tudo passou")
    }
}
