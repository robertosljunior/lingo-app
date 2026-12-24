package app.lingo.speak.talk

import android.content.Context
import app.lingo.core.scenario.Prompts
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.diagnostics.Failure
import app.lingo.speak.speech.Weights
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.MessageCallback
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.buffer
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.Closeable
import java.io.File
import java.util.concurrent.CancellationException
import java.util.concurrent.ConcurrentHashMap

/**
 * The language model on the phone (Gemma 4 E2B). It plays the other person, invents scenes from the
 * learner's words and suggests better wording afterwards. It never gives marks.
 *
 * The library behind it goes on writing when nobody listens any more, and has two traps, both seen in
 * Lab.kt: a conversation that was told to stop never answers again, and closing one that is still
 * writing freezes whoever closes it until the last word. So here nobody is told to stop before the
 * very end: an interrupted answer is simply not listened to, the next question waits for silence, and
 * conversations are closed away from the screen.
 */
class Mind(context: Context, private val model: MindFile, private val guard: MindGuard) : Closeable {
    private val engine: Engine
    private val weights: List<Weights>
    private val open: MutableSet<Call> = ConcurrentHashMap.newKeySet()

    /** "GPU" or "CPU", for the settings screen. */
    val runsOn: String

    init {
        val cache = guard.cache.apply { mkdirs() }.path
        fun start(b: Backend) = Engine(EngineConfig(modelPath = model.file.path, backend = b, maxNumTokens = model.tokens, cacheDir = cache)).also { it.initialize() }
        var name = if (guard.cpuOnly) "CPU" else "GPU"
        guard.enter()
        try {
            engine = if (guard.cpuOnly) start(Backend.CPU()) else try {
                start(Backend.GPU())
            } catch (e: Exception) {
                BlackBox.note("modelo de linguagem sem placa de vídeo, usando o processador", e)
                name = "CPU"
                start(Backend.CPU())
            }
        } finally {
            guard.leave()
        }
        runsOn = name
        BlackBox.note("modelo de linguagem pronto em $name")
        // The processor reads the model in place, out of a copy arranged for it; the graphics chip has its own.
        weights = if (name == "CPU") guard.cache.listFiles().orEmpty().filter { it.length() > 50_000_000 }.map(::Weights) else emptyList()
        weights.forEach { it.fetch() }
    }

    /** One call. The opener was already spoken by the app, so the model starts from there. */
    fun call(instructions: String, opener: String, longest: Int = 120): Call {
        val c = engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(instructions),
                initialMessages = listOf(Message.user(Prompts.CONNECT), Message.model(opener)),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.8), thinkingConfig = ThinkingConfig(enableThinking = false), maxOutputToken = longest,
            ),
        )
        guard.enter()
        return Call(c, longest, instructions.length + opener.length).also { open += it }
    }

    /** @param longest tokens an answer may have; @param letters what it was told before the first question */
    inner class Call internal constructor(private val c: Conversation, private val longest: Int, letters: Int) : Writer, Closeable {
        private val gate = Any()

        /** About how many tokens the talk has taken: one is rarely shorter than three and a half letters. */
        @Volatile private var spent = letters / 3.5 + 40
        override val full: Boolean get() = spent + longest + 100 > model.tokens
        private var writing: CompletableDeferred<Unit>? = null
        private var over = false

        /** The reply, piece by piece, while it is being written. */
        override fun say(text: String): Flow<String> = callbackFlow {
            val done = CompletableDeferred<Unit>()
            val free = quiet()
            if (!free || synchronized(gate) { if (!over) writing = done; over }) {
                BlackBox.note("modelo de linguagem: ${if (free) "a conversa já tinha acabado" else "não parou de escrever a resposta anterior"}")
                channel.close()
                return@callbackFlow
            }
            val began = System.nanoTime()
            var pieces = 0
            fun ms() = (System.nanoTime() - began) / 1_000_000
            if (weights.isNotEmpty()) withContext(Dispatchers.IO) { weights.forEach { it.fetch() } }
            BlackBox.note("modelo de linguagem: pergunta de ${text.length} letras, ${spent.toInt()} de ${model.tokens} da memória em uso")
            spent += text.length / 3.5 + 12
            try {
                c.sendMessageStream(
                    text,
                    object : MessageCallback {
                        override fun onMessage(message: Message) {
                            if (pieces++ == 0) BlackBox.note("modelo de linguagem: primeira palavra em ${ms()} ms")
                            val piece = textOf(message)
                            spent += piece.length / 3.5
                            trySend(piece)
                        }

                        override fun onDone() {
                            BlackBox.note("modelo de linguagem: $pieces pedaços em ${ms()} ms")
                            done.complete(Unit)
                            channel.close()
                        }

                        override fun onError(throwable: Throwable) {
                            BlackBox.note("modelo de linguagem: parou depois de $pieces pedaços e ${ms()} ms, ${throwable.javaClass.simpleName} ${throwable.message.orEmpty().take(160)}")
                            done.complete(Unit)
                            // Being asked to stop is not a problem to be told about. And a "cancelled" of the library must
                            // not pass for one of ours: it would end the call in silence.
                            if (over || throwable is CancellationException) channel.close() else channel.close(throwable)
                        }
                    },
                )
            } catch (e: Throwable) {
                done.complete(Unit)
                throw e
            }
            awaitClose { }
        }.buffer(Channel.UNLIMITED)

        /** Waits for the last word of the previous answer; false when it never comes. */
        private suspend fun quiet(): Boolean {
            val w = synchronized(gate) { writing } ?: return true
            return w.isCompleted || withTimeoutOrNull(PATIENCE) { w.await() } != null
        }

        /** Returns at once; the conversation itself is let go when it has finished writing. */
        override fun close() {
            val w = synchronized(gate) {
                if (over) return
                over = true
                // Nobody will ask it anything again, so now it may be told to stop.
                if (writing?.isActive == true) runCatching { c.cancelProcess() }.onFailure { BlackBox.note("ao interromper o modelo", it) }
                writing
            }
            if (w == null || w.isCompleted) release() else Thread({
                val quiet = runBlocking { withTimeoutOrNull(PATIENCE) { w.await() } } != null
                if (quiet) release() else BlackBox.note("modelo de linguagem: conversa abandonada, ainda escrevia")
            }, "mind-close").start()
        }

        private fun release() {
            runCatching { c.close() }.onFailure { BlackBox.note("ao fechar a conversa", it) }
            open -= this
            guard.leave()
        }
    }

    /** One question outside a call; with [schema] the answer is guaranteed to be that JSON. */
    fun ask(instructions: String, question: String, schema: String? = null, maxTokens: Int = 420): String {
        val began = System.nanoTime()
        guard.enter()
        try {
            return engine.createConversation(
                ConversationConfig(
                    systemInstruction = Contents.of(instructions), samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.3), thinkingConfig = ThinkingConfig(enableThinking = false),
                    maxOutputToken = maxTokens, enableResponseFormat = schema != null,
                ),
            ).use { c ->
                synchronized(asking) { asked = c }
                try {
                    textOf(c.sendMessage(question, responseFormat = schema?.let(ResponseFormat::json)))
                } finally {
                    synchronized(asking) { asked = null }
                }
            }
        } finally {
            guard.leave()
            BlackBox.note("modelo de linguagem: um pedido em ${(System.nanoTime() - began) / 1_000_000} ms")
        }
    }

    private val asking = Any()
    private var asked: Conversation? = null

    /** Somebody wants to talk: the answer to [ask], which nobody is waiting for, ends here. */
    fun stopAsking() = synchronized(asking) {
        asked?.let { c -> runCatching { c.cancelProcess() }.onFailure { BlackBox.note("ao interromper um pedido", it) } }
        Unit
    }

    override fun close() {
        open.toList().forEach { it.close() }
        val until = System.nanoTime() + (PATIENCE + 2_000) * 1_000_000
        while (open.isNotEmpty() && System.nanoTime() < until) Thread.sleep(20)
        // Better to lose the memory until the app is closed than to lose the app now.
        if (open.isEmpty()) engine.close() else BlackBox.note("modelo de linguagem: não foi solto, ainda escrevia")
        weights.forEach { it.close() }
    }

    companion object {
        private const val PATIENCE = 25_000L
        private fun textOf(m: Message): String = m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
    }
}

/**
 * Remembers whether the app fell while the language model was working, and makes the next attempt
 * gentler: first its cache is made again, since a file cut in half would fall for ever, and it only
 * starts with more memory to spare; then it runs on the processor instead of the graphics chip, unless
 * memory was the problem; at last the calls go on without it. One good call wipes the slate.
 *
 * Some phones never have the room that is asked for after a fall, and so could never have that good call:
 * after a week without falls the model gets one more chance with the usual room, and only one.
 */
class MindGuard(context: Context) {
    private val memo = context.getSharedPreferences("mind-guard", Context.MODE_PRIVATE)
    private var inside = 0
    val cache = File(context.cacheDir, "mind")

    val falls: Int get() = memo.getInt(FALLS, 0)
    val cpuOnly: Boolean get() = falls >= 2
    val allowed: Boolean get() = falls < 3

    /**
     * Called when the app starts, before the model may be used. [end] is how the last run ended, when
     * the system knows. The first time, what older versions left behind counts too: a fall inside the
     * graphics chip will happen again, so that phone starts on the processor; one for lack of memory
     * asks for more room before the next try.
     *
     * @param unseen the app was closed behind others, for its size: that says nothing about how the model works
     */
    fun review(end: String?, past: List<Failure>, now: Long = System.currentTimeMillis(), unseen: Boolean = false) {
        if (!memo.contains(FALLS)) {
            val chip = past.any { f -> f.kind == Failure.Kind.NATIVE && runCatching { inTheChip.containsMatchIn(f.file.readText().substringBefore(Failure.SYSTEM).substringBefore(Failure.NOTES)) }.getOrDefault(false) }
            val hungry = past.any { it.kind == Failure.Kind.MEMORY || it.kind == Failure.Kind.KILLED }
            memo.edit().putInt(FALLS, if (chip) 2 else if (hungry) 1 else 0).putLong(FELL_AT, now).commit()
            if (past.isNotEmpty()) cache.deleteRecursively()
            BlackBox.note("quedas de versões anteriores: ${past.size}${if (chip) ", alguma na placa de vídeo: conversa livre no processador" else if (hungry) ", alguma por memória: conversa livre só com folga" else ""}")
        }
        if (!memo.getBoolean(BUSY, false)) return forgive(now)
        memo.edit().putBoolean(BUSY, false).commit()
        // Closed by a person in the middle of a call, or by an update: nobody's fault.
        if (end in BlackBox.harmless || unseen && end in BlackBox.starved) return
        // The processor takes more of the app's memory than the graphics chip: no way out when memory was missing.
        val n = if (falls == 1 && end in BlackBox.starved) 3 else falls + 1
        memo.edit().putInt(FALLS, n).putLong(FELL_AT, now).commit()
        cache.deleteRecursively()
        BlackBox.note("o app caiu com o modelo de linguagem trabalhando ($n): " + when (n) { 1 -> "cache refeito"; 2 -> "agora no processador"; else -> "conversa livre em repouso" })
    }

    private fun forgive(now: Long) {
        if (falls != 1 || memo.getBoolean(FORGIVEN, false)) return
        // Falls noted by older versions have no date: their week begins now.
        val since = memo.getLong(FELL_AT, 0L)
        if (since == 0L) return memo.edit().putLong(FELL_AT, now).apply()
        if (now - since < WEEK) return
        memo.edit().putInt(FALLS, 0).putBoolean(FORGIVEN, true).apply()
        BlackBox.note("uma semana sem quedas: a conversa livre tenta de novo com a folga normal")
    }

    /** Written to disk before the risky part begins, because after a fall it is too late. */
    @Synchronized
    fun enter() {
        if (inside++ == 0) memo.edit().putBoolean(BUSY, true).commit()
    }

    @Synchronized
    fun leave() {
        if (--inside == 0) memo.edit().putBoolean(BUSY, false).commit()
    }

    /** A whole call went well; what works stays as it is. */
    fun worked() {
        if (falls == 1) memo.edit().putInt(FALLS, 0).apply()
    }

    fun tryAgain() {
        memo.edit().putInt(FALLS, 0).putBoolean(FORGIVEN, false).commit()
        cache.deleteRecursively()
    }

    private companion object {
        /** Libraries of the language model and of the graphics chips, as they appear in the list of a fall. */
        val inTheChip = Regex("lib(litert|OpenCL|GLES|mali|gsl|llvm-qcom|CB\\.so|PVR)|adreno|vulkan", RegexOption.IGNORE_CASE)
        const val BUSY = "busy"
        const val FALLS = "falls"
        const val FELL_AT = "fell-at"
        const val FORGIVEN = "forgiven"
        const val WEEK = 7 * 24 * 3600_000L
    }
}
