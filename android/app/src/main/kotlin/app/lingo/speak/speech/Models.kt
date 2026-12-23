package app.lingo.speak.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.grammar.PieceTokenizer
import app.lingo.core.grammar.SentenceCorrector
import app.lingo.core.speech.PhonePosteriors
import app.lingo.core.speech.SecondEar
import app.lingo.core.speech.TokenLayout
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.sqrt

const val MIC_RATE = 16_000

private fun session(file: File, threads: Int): OrtSession = OrtSession.SessionOptions().use { o ->
    o.setIntraOpNumThreads(threads)
    o.setInterOpNumThreads(1)
    OrtEnvironment.getEnvironment().createSession(file.path, o)
}

/** Listens for sounds instead of words: how likely each English phone is in every 20 ms. */
class PhoneModel(file: File, threads: Int) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = session(file, threads)

    /** @param pcm mono 16 kHz, -1..1. Long speech is cut: nobody can be judged fairly on half a minute at once. */
    fun posteriors(pcm: FloatArray): PhonePosteriors {
        val x = if (pcm.size > MAX_SAMPLES) pcm.copyOf(MAX_SAMPLES) else pcm
        var mean = 0.0
        for (v in x) mean += v
        mean /= x.size
        var variance = 0.0
        for (v in x) variance += (v - mean) * (v - mean)
        val k = 1 / sqrt(variance / x.size + 1e-7)
        val input = FloatArray(x.size) { ((x[it] - mean) * k).toFloat() }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, input.size.toLong())).use { t ->
            session.run(mapOf("audio" to t)).use { r ->
                val out = r[0] as OnnxTensor
                val vocab = out.info.shape[2].toInt()
                val raw = FloatArray(out.info.shape[1].toInt() * vocab)
                out.floatBuffer.get(raw)
                return PhonePosteriors.fold(raw, vocab, LAYOUT, 20.0)
            }
        }
    }

    override fun close() = session.close()

    companion object {
        const val VERSION = "phone-en-1"
        private const val MAX_SAMPLES = 24 * MIC_RATE

        /** Token ids in the order of [app.lingo.core.speech.Phone]; see tools/lab/ctc_gop.py. */
        val LAYOUT = TokenLayout(
            intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39),
            intArrayOf(0, 10, 16, 40, 41),
        )
    }
}

/** Hears one sound at a time and never guesses the word; small enough to live inside the app. */
class SoundEar(model: ByteArray) : SecondEar, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(2)
        env.createSession(model, o)
    }

    override fun listen(windows: Array<FloatArray>): Array<FloatArray> {
        val flat = FloatBuffer.allocate(windows.size * SecondEar.WINDOW)
        windows.forEach(flat::put)
        flat.rewind()
        return OnnxTensor.createTensor(env, flat, longArrayOf(windows.size.toLong(), SecondEar.WINDOW.toLong())).use { t ->
            session.run(mapOf("windows" to t)).use { r ->
                val b = (r[0] as OnnxTensor).floatBuffer
                Array(windows.size) { FloatArray(b.remaining() / (windows.size - it)).also(b::get) }
            }
        }
    }

    override fun close() = session.close()
}

/** Turns speech into words. */
class Ears(dir: File, threads: Int) : Closeable {
    private val recognizer = OfflineRecognizer(
        null,
        OfflineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = MIC_RATE, featureDim = 80, dither = 0f),
            modelConfig = OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(File(dir, "encoder.int8.onnx").path, File(dir, "decoder.int8.onnx").path, File(dir, "joiner.int8.onnx").path),
                tokens = File(dir, "tokens.txt").path, numThreads = threads, modelType = "nemo_transducer",
            ),
        ),
    )

    fun transcribe(pcm: FloatArray): String {
        val s = recognizer.createStream()
        try {
            s.acceptWaveform(pcm, MIC_RATE)
            recognizer.decode(s)
            return recognizer.getResult(s).text.trim()
        } finally {
            s.release()
        }
    }

    override fun close() = recognizer.release()
}

/** Rewrites one sentence correctly with a small network that runs in a few tens of milliseconds. */
class GrammarModel(encoder: File, decoder: File, private val pieces: PieceTokenizer, threads: Int) : SentenceCorrector, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val enc = session(encoder, threads)
    private val dec = session(decoder, threads)

    override suspend fun correct(sentence: String): String {
        val ids = pieces.encode(PieceTokenizer.PREFIX + sentence) + PieceTokenizer.END
        if (ids.size > 120) return sentence
        ids(ids).use { x ->
            enc.run(mapOf("ids" to x)).use { m ->
                val memory = m[0] as OnnxTensor
                val out = arrayListOf(PieceTokenizer.PAD)
                repeat(ids.size * 2 + 12) {
                    val next = ids(out.toIntArray()).use { y ->
                        dec.run(mapOf("ids" to y, "memory" to memory)).use { r ->
                            val b = (r[0] as OnnxTensor).floatBuffer
                            var best = 0
                            for (i in 1 until b.remaining()) if (b.get(i) > b.get(best)) best = i
                            best
                        }
                    }
                    if (next == PieceTokenizer.END) return pieces.decode(out.toIntArray())
                    out += next
                }
                return pieces.decode(out.toIntArray())
            }
        }
    }

    private fun ids(v: IntArray) = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(v.size) { v[it].toLong() }), longArrayOf(1, v.size.toLong()))

    override fun close() {
        enc.close()
        dec.close()
    }
}
