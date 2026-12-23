package app.lingo.speak.diagnostics

import android.os.Handler
import android.os.Looper
import android.os.SharedMemory
import android.system.Os
import android.system.OsConstants
import app.lingo.speak.Kit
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Makes the app fall on purpose, to see whether the black box tells the truth:
 * adb shell am start -n app.lingo.speak/.MainActivity --es lab <java|native|frozen|memory|raw-close|raw-twice|safe>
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
        }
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
