package app.lingo.speak.speech

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Phonon
import app.lingo.core.voice.PhononText
import app.lingo.core.voice.Pieces
import app.lingo.core.voice.Timbre
import app.lingo.speak.diagnostics.BlackBox
import java.io.Closeable
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random

/**
 * The voices of Phonon on this phone: two networks for everybody and a small file for each person. Their weights stay in the files
 * that were downloaded, as those of the ears do: a talk takes 40 MB of memory of its own instead of 210, for a fifth more work,
 * and nothing of it can be lost when memory is short. Measured by tools/lab/phonon_memory.py.
 *
 * @param roomy there is memory for a second copy of the weights, arranged for speed: 170 MB, and that fifth is saved
 */
class Phonons(networks: Networks, private val dir: File, private val roomy: Boolean = false) : Closeable {
    private val net: Phonon

    init {
        val env = OrtEnvironment.getEnvironment()
        fun session(file: File, light: Boolean) = OrtSession.SessionOptions().use { o ->
            // Every step is small: shared among four it takes longer than among two.
            o.setIntraOpNumThreads(2)
            o.setInterOpNumThreads(1)
            // What it remembers grows with every step, so a plan of its memory would never fit twice.
            o.setMemoryPatternOptimization(false)
            if (light && !roomy) o.addConfigEntry("session.disable_prepacking", "1")
            env.createSession(file.path, o)
        }
        fun open(name: String) = runCatching { session(networks.small("${dir.name}/$name"), light = true) }.onFailure { BlackBox.note("$name sem leitura direta", it) }.getOrElse { session(File(dir, name), light = false) }
        val flow = open("flow_lm.onnx")
        net = try {
            Phonon(env, flow, open("mimi_decoder.onnx"), PhononText(Pieces.parse(File(dir, "tokenizer.json").readText())), ::voice)
        } catch (e: Throwable) {
            flow.close()
            throw e
        }
    }

    private fun voice(id: String): FloatArray = ByteBuffer.wrap(File(dir, "$id.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().let { b -> FloatArray(b.remaining()).also(b::get) }

    /** Hears a voice before it has to speak, so that the first words do not wait. */
    @Synchronized
    fun prepare(t: Timbre, pace: Float) = net.prepare(t.voice, t.delta(pace))

    /** @param reading the same number says the same text in the same way again */
    @Synchronized
    fun speak(t: Timbre, text: String, pace: Float, reading: Int, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) {
        if (!wanted()) return
        // Said slower and played faster by the same amount, a throat gets smaller. What is still too quick, the player draws out.
        val rate = (Phonon.RATE * t.pitch).toInt()
        val left = pace / pace.coerceIn(t.paces)
        net.speak(text, t.voice, t.delta(pace), chance = Random(text.hashCode() * 31L + reading)) { pcm ->
            wanted() && onChunk(Chunk(if (t.gain == 1f) pcm else FloatArray(pcm.size) { (pcm[it] * t.gain).coerceIn(-1f, 1f) }, rate, left))
        }
    }

    override fun close() = net.close()
}
