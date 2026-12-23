package app.lingo.speak.speech

import app.lingo.core.people.Person
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import com.k2fsa.sherpa.onnx.WaveReader
import java.io.Closeable
import java.io.File
import java.io.IOException

/** Speech ready to be played. */
class Sound(val pcm: FloatArray, val sampleRate: Int) {
    val seconds: Float get() = pcm.size / sampleRate.toFloat()
}

/**
 * Speaks as one of the people. Americans use an expressive voice that starts from a short public
 * recording; British people use voices trained on British speakers, because the first engine makes
 * everybody sound American. All voices are ready-made: nothing is trained and nobody is imitated.
 */
class Voices(private val dir: File, private val threads: Int) : Closeable {
    private var pocket: OfflineTts? = null
    private val british = HashMap<String, OfflineTts>()
    private val references = HashMap<String, Sound>()

    /** Sentences already spoken in this session; lessons play the same one several times. */
    private val memory = object : LinkedHashMap<String, Sound>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, Sound>) = size > 40
    }

    fun rate(p: Person): Int = if (p.id in BRITISH) piper(p).sampleRate() else pocket().sampleRate()

    /** Loads what a person needs, so the first words of a call do not wait. */
    fun prepare(p: Person) {
        if (p.id in BRITISH) piper(p) else reference(p)
        rate(p)
    }

    /** Hands over audio and its sample rate as it is produced; [onPart] returns false to stop, e.g. when the call ends. */
    @Synchronized
    fun speak(p: Person, text: String, onPart: (FloatArray, Int) -> Boolean): Sound {
        val rate = rate(p)
        val key = "${p.id}|$text"
        memory[key]?.let {
            onPart(it.pcm, it.sampleRate)
            return it
        }
        var stopped = false
        var problem: Throwable? = null
        // An exception must never travel through the native code that calls this: it would end the app.
        val take: (FloatArray) -> Int = { part ->
            val go = !stopped && try {
                onPart(part, rate)
            } catch (e: Throwable) {
                problem = e
                false
            }
            if (!go) stopped = true
            if (go) 1 else 0
        }
        val a = if (p.id in BRITISH) {
            piper(p).generateWithCallback(text, 0, 1f, take)
        } else {
            val ref = reference(p)
            pocket().generateWithConfigAndCallback(text, GenerationConfig(referenceAudio = ref.pcm, referenceSampleRate = ref.sampleRate), take)
        }
        problem?.let { throw it }
        return Sound(a.samples, a.sampleRate).also { if (!stopped) memory[key] = it }
    }

    /** Something short that was already voiced, ready this instant; null when there is nothing. */
    @Synchronized
    fun ready(p: Person, text: String): Sound? = memory["${p.id}|$text"]

    private fun reference(p: Person): Sound = references.getOrPut(p.id) {
        val w = WaveReader.readWave(File(dir, "people/${p.id}.wav").path)
        if (w.samples.isEmpty()) throw IOException("no voice for ${p.id}")
        Sound(w.samples, w.sampleRate)
    }

    private fun pocket(): OfflineTts = pocket ?: File(dir, "pocket").let { d ->
        OfflineTts(
            null,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    pocket = OfflineTtsPocketModelConfig(
                        lmFlow = File(d, "lm_flow.int8.onnx").path, lmMain = File(d, "lm_main.int8.onnx").path, encoder = File(d, "encoder.onnx").path, decoder = File(d, "decoder.int8.onnx").path,
                        textConditioner = File(d, "text_conditioner.onnx").path, vocabJson = File(d, "vocab.json").path, tokenScoresJson = File(d, "token_scores.json").path, voiceEmbeddingCacheCapacity = 16,
                    ),
                    numThreads = threads,
                ),
            ),
        )
    }.also { pocket = it }

    private fun piper(p: Person): OfflineTts = british.getOrPut(p.id) {
        val d = File(dir, "british")
        OfflineTts(
            null,
            OfflineTtsConfig(
                model = OfflineTtsModelConfig(
                    vits = OfflineTtsVitsModelConfig(model = File(d, "${p.id}.onnx").path, lexicon = File(d, "lexicon.txt").path, tokens = File(d, "${p.id}.tokens.txt").path, noiseScale = 0.6f, noiseScaleW = 0.75f),
                    numThreads = minOf(threads, 2),
                ),
            ),
        )
    }

    override fun close() {
        pocket?.release()
        british.values.forEach { it.release() }
        pocket = null
        british.clear()
        memory.clear()
    }

    companion object {
        /** People with a voice of their own instead of a reference recording. */
        val BRITISH = setOf("olivia", "tom")
    }
}
