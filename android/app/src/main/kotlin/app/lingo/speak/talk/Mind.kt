package app.lingo.speak.talk

import android.content.Context
import android.util.Log
import app.lingo.core.scenario.Prompts
import com.google.ai.edge.litertlm.Backend
import com.google.ai.edge.litertlm.Content
import com.google.ai.edge.litertlm.Contents
import com.google.ai.edge.litertlm.Conversation
import com.google.ai.edge.litertlm.ConversationConfig
import com.google.ai.edge.litertlm.Engine
import com.google.ai.edge.litertlm.EngineConfig
import com.google.ai.edge.litertlm.Message
import com.google.ai.edge.litertlm.ResponseFormat
import com.google.ai.edge.litertlm.SamplerConfig
import com.google.ai.edge.litertlm.ThinkingConfig
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.Closeable
import java.io.File

/**
 * The language model on the phone (Gemma 4 E2B). It plays the other person, invents scenes from the
 * learner's words and suggests better wording afterwards. It never gives marks.
 */
class Mind(context: Context, model: File) : Closeable {
    private val engine: Engine

    /** "GPU" or "CPU", for the settings screen. */
    val runsOn: String

    init {
        val cache = File(context.cacheDir, "mind").apply { mkdirs() }.path
        fun start(b: Backend) = Engine(EngineConfig(modelPath = model.path, backend = b, maxNumTokens = CONTEXT, cacheDir = cache)).also { it.initialize() }
        var name = "GPU"
        engine = try {
            start(Backend.GPU())
        } catch (e: Exception) {
            Log.w("Lingo", "no GPU for the language model, using the processor", e)
            name = "CPU"
            start(Backend.CPU())
        }
        runsOn = name
    }

    /** One call. The opener was already spoken by the app, so the model starts from there. */
    fun call(instructions: String, opener: String) = Call(
        engine.createConversation(
            ConversationConfig(
                systemInstruction = Contents.of(instructions),
                initialMessages = listOf(Message.user(Prompts.CONNECT), Message.model(opener)),
                samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.8), thinkingConfig = ThinkingConfig(enableThinking = false), maxOutputToken = 120,
            ),
        ),
    )

    class Call(private val c: Conversation) : Closeable {
        /** The reply, piece by piece, while it is being written. */
        fun say(text: String): Flow<String> = c.sendMessageStream(text).map(::textOf)
        fun stop() = c.cancelProcess()
        val tokens: Int get() = c.getTokenCount()
        override fun close() = c.close()
    }

    /** One question outside a call; with [schema] the answer is guaranteed to be that JSON. */
    fun ask(instructions: String, question: String, schema: String? = null, maxTokens: Int = 420): String = engine.createConversation(
        ConversationConfig(
            systemInstruction = Contents.of(instructions), samplerConfig = SamplerConfig(topK = 40, topP = 0.95, temperature = 0.3), thinkingConfig = ThinkingConfig(enableThinking = false),
            maxOutputToken = maxTokens, enableResponseFormat = schema != null,
        ),
    ).use { textOf(it.sendMessage(question, responseFormat = schema?.let(ResponseFormat::json))) }

    override fun close() = engine.close()

    companion object {
        private const val CONTEXT = 4096
        private fun textOf(m: Message): String = m.contents.contents.filterIsInstance<Content.Text>().joinToString("") { it.text }
    }
}
