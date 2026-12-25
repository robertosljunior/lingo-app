package app.lingo.speak.speech

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.res.AssetManager
import app.lingo.core.grammar.Correction
import app.lingo.core.grammar.GreedyCorrector
import app.lingo.core.grammar.PieceTokenizer
import app.lingo.core.grammar.SentenceCorrector
import app.lingo.core.speech.LinkEar
import app.lingo.core.speech.Boundary
import app.lingo.core.speech.PhonePosteriors
import app.lingo.core.speech.HeadNet
import app.lingo.core.speech.Heard
import app.lingo.core.speech.Inside
import app.lingo.core.speech.SecondEar
import app.lingo.core.talk.Intention
import app.lingo.core.talk.TurnPicture
import app.lingo.core.talk.WordPieces
import app.lingo.core.speech.SoundPicture
import app.lingo.core.speech.TokenLayout
import app.lingo.core.speech.Tongue
import app.lingo.core.speech.TongueEar
import app.lingo.core.speech.Transducer
import app.lingo.speak.diagnostics.BlackBox
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.IntBuffer
import java.nio.LongBuffer
import java.util.zip.GZIPInputStream
import kotlin.math.sqrt

const val MIC_RATE = 16_000

/** A network that is ready to work. */
class Network(private val session: OrtSession, private val weights: Weights? = null, private val givesBack: Boolean = false) : Closeable {
    val inputs: List<String> = session.inputNames.toList()
    val answers: List<String> = session.outputNames.toList()

    fun run(given: Map<String, OnnxTensor>): OrtSession.Result {
        weights?.fetch()
        return if (givesBack) session.run(given, giveBack) else session.run(given)
    }

    override fun close() {
        session.close()
        weights?.close()
    }

    private companion object {
        /** Otherwise the longest sentence so far decides how much memory is kept until the app is closed. */
        val giveBack: OrtSession.RunOptions by lazy { OrtSession.RunOptions().apply { addRunConfigEntry("memory.enable_memory_arena_shrinkage", "cpu:0") } }
    }
}

/**
 * Opens networks. The two largest are not copied into memory: their weights stay in the file that was
 * downloaded, the system reads them from there and may forget any page when memory is short. That
 * takes a small file next to the large one, made by tools/lab/slim.py. On the phone the recogniser
 * went from 830 to 80 MB, without getting slower.
 */
class Networks(private val assets: AssetManager, private val file: (String) -> File) {
    /**
     * @param path as in models.json
     * @param hurry somebody is waiting: working memory is taken in large pieces, which is faster but takes twice as much for a moment
     * @param inner with a small file that also tells what some of the layers hear, see [app.lingo.core.speech.InnerHead]. The weights are the very same
     */
    fun open(path: String, threads: Int, hurry: Boolean = true, inner: Boolean = false): Network {
        val large = file(path)
        if (path !in LIGHT) return Network(session(large, threads, light = false, hurry))
        return runCatching { Network(session(small(path, inner), threads, light = true, hurry), Weights(large).also { it.fetch() }, hurry) }
            .onFailure { BlackBox.note("$path sem leitura direta", it) }.getOrElse { Network(session(large, threads, light = false, hurry), givesBack = hurry) }
    }

    /** The small file of [path], unpacked next to where the large one is. */
    fun small(path: String, inner: Boolean = false): File {
        val bytes = assets.open(if (inner) "inner/" + path.substringAfterLast('/').replace(".onnx", ".slim") else "slim/" + path.replace(".onnx", ".slim")).use { GZIPInputStream(it).readBytes() }
        val f = file(path.replace(".onnx", if (inner) ".inner$SLIM" else SLIM))
        if (f.length() != bytes.size.toLong() || !f.readBytes().contentEquals(bytes)) f.writeBytes(bytes)
        return f
    }

    private fun session(f: File, threads: Int, light: Boolean, hurry: Boolean): OrtSession = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(threads)
        o.setInterOpNumThreads(1)
        o.setCPUArenaAllocator(hurry)
        // A second copy of the weights, arranged for speed, saves little when each sentence is read only once.
        if (light) o.addConfigEntry("session.disable_prepacking", "1")
        OrtEnvironment.getEnvironment().createSession(f.path, o)
    }

    companion object {
        /** How the small files end, on the phone. */
        const val SLIM = ".slim.onnx"
        private val LIGHT = setOf("ears/encoder.int8.onnx", "phones/phone-en.int8.onnx")
    }
}

/** Listens for sounds instead of words: how likely each English phone is in every 20 ms. */
class PhoneModel(net: Networks, threads: Int, inner: Boolean = false) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val network = net.open("phones/phone-en.int8.onnx", threads, hurry = false, inner)

    /** What the network wrote down, and what some of its layers heard when it was opened with those; otherwise nothing. */
    class Sounds(val written: PhonePosteriors, val inside: List<Inside>)

    fun posteriors(pcm: FloatArray): PhonePosteriors = hear(pcm).written

    /** @param pcm mono 16 kHz, -1..1. Long speech is cut: nobody can be judged fairly on half a minute at once. */
    fun hear(pcm: FloatArray): Sounds {
        val x = if (pcm.size > MAX_SAMPLES) pcm.copyOf(MAX_SAMPLES) else pcm
        var mean = 0.0
        for (v in x) mean += v
        mean /= x.size
        var variance = 0.0
        for (v in x) variance += (v - mean) * (v - mean)
        val k = 1 / sqrt(variance / x.size + 1e-7)
        val input = FloatArray(x.size) { ((x[it] - mean) * k).toFloat() }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(input), longArrayOf(1, input.size.toLong())).use { t ->
            network.run(mapOf("audio" to t)).use { r ->
                val out = r[0] as OnnxTensor
                val vocab = out.info.shape[2].toInt()
                val raw = FloatArray(out.info.shape[1].toInt() * vocab)
                out.floatBuffer.get(raw)
                val inside = network.answers.filter { it.startsWith("inner") }.map { name -> (r[name].get() as OnnxTensor).let { t -> Inside(FloatArray(t.floatBuffer.remaining()).also(t.floatBuffer::get), t.info.shape[2].toInt()) } }
                return Sounds(PhonePosteriors.fold(raw, vocab, LAYOUT, 20.0), inside)
            }
        }
    }

    override fun close() = network.close()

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

/** Reads a goal and a sentence and says how surely one does the other. Taught by tools/lab/intent. */
class IntentionNet(model: File, words: List<String>, override val sure: Float) : Intention, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val pieces = WordPieces(words)
    private val session = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(2)
        env.createSession(model.path, o)
    }

    override fun of(goal: String, said: String): Float {
        val p = pieces.pair(goal, said)
        val shape = longArrayOf(1, p.ids.size.toLong())
        return OnnxTensor.createTensor(env, LongBuffer.wrap(p.ids), shape).use { ids ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(p.types), shape).use { types ->
                session.run(mapOf("ids" to ids, "types" to types)).use { (it[0] as OnnxTensor).floatBuffer.get(0) }
            }
        }
    }

    override fun close() = session.close()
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

/** Hears whether two words touched; made by tools/lab/links_gpu.py. */
class LinkNet(model: ByteArray) : LinkEar, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { o ->
        o.setIntraOpNumThreads(2)
        env.createSession(model, o)
    }

    override fun listen(pcm: FloatArray, at: List<Boundary>): FloatArray {
        if (at.isEmpty()) return FloatArray(0)
        fun row(f: (Boundary) -> Int) = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(at.size) { f(at[it]).toLong() }), longArrayOf(at.size.toLong()))
        val sound = OnnxTensor.createTensor(env, FloatBuffer.wrap(pcm), longArrayOf(1, pcm.size.toLong()))
        val inputs = mapOf("sound" to sound, "a" to row { it.from }, "b" to row { it.to }, "first" to row { it.last.ordinal }, "second" to row { it.first.ordinal })
        return try {
            session.run(inputs).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) } }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    override fun close() = session.close()
}

/** The second judge of the sounds, see [app.lingo.core.speech.InnerHead]. Taught by tools/lab/inner.py. */
class HeadModel(model: ByteArray) : HeadNet, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = OrtSession.SessionOptions().use { o ->
        // Nobody waits for it, and whoever is speaking needs the rest.
        o.setIntraOpNumThreads(1)
        env.createSession(model, o)
    }

    override fun marks(inner: Array<FloatArray>, signs: Array<FloatArray>, phone: LongArray): FloatArray {
        fun rows(r: Array<FloatArray>): OnnxTensor {
            val all = FloatBuffer.allocate(r.size * r[0].size)
            r.forEach(all::put)
            all.rewind()
            return OnnxTensor.createTensor(env, all, longArrayOf(r.size.toLong(), r[0].size.toLong()))
        }
        val given = mapOf("inner" to rows(inner), "signs" to rows(signs), "phone" to OnnxTensor.createTensor(env, LongBuffer.wrap(phone), longArrayOf(phone.size.toLong())))
        return try {
            session.run(given).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) } }
        } finally {
            given.values.forEach { it.close() }
        }
    }

    override fun close() = session.close()
}

/** Hears in the melody of the last eight seconds whether somebody has finished: Smart Turn by Daily, BSD 2-Clause. */
class TurnNet(net: Networks) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val network = net.open("ears/turn.onnx", 1)
    private val picture = TurnPicture()

    /** 0 in the middle of a sentence, 1 at its end. @param pcm with the half second of silence after the last word */
    fun finished(pcm: FloatArray): Float =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(picture.draw(pcm)), longArrayOf(1, TurnPicture.BANDS.toLong(), TurnPicture.FRAMES.toLong())).use { t -> network.run(mapOf("input_features" to t)).use { (it[0] as OnnxTensor).floatBuffer.get(0) } }

    override fun close() = network.close()
}

/** Tells Portuguese from English; made by tools/lab/tongue.py. */
class TongueNet(model: ByteArray) : TongueEar, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val session = env.createSession(model)

    override fun portuguese(numbers: FloatArray): Float =
        OnnxTensor.createTensor(env, FloatBuffer.wrap(numbers), longArrayOf(1, numbers.size.toLong())).use { t -> session.run(mapOf("numbers" to t)).use { r -> (r[0] as OnnxTensor).floatBuffer.get(0) } }

    override fun close() = session.close()
}

/**
 * Turns speech into words with Parakeet, a network with three parts: one listens to the whole
 * sentence, one remembers the words so far, and one puts both together (see [Transducer]).
 */
class Ears(net: Networks, tokens: File, threads: Int, private val tongue: Tongue? = null) : Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val listener = net.open("ears/encoder.int8.onnx", threads)
    private val memory = net.open("ears/decoder.int8.onnx", 1)
    private val judge = net.open("ears/joiner.int8.onnx", 1)
    private val picture = SoundPicture()
    private val words = Transducer(Transducer.pieces(tokens.readText()))

    fun transcribe(pcm: FloatArray): Heard {
        val seen = picture.draw(pcm)
        if (seen.frames < SHORTEST) return Heard("", emptyList())
        val heard: FloatArray
        val moments: Int
        floats(seen.values, 1, seen.values.size / seen.frames, seen.frames).use { x ->
            OnnxTensor.createTensor(env, LongBuffer.wrap(longArrayOf(seen.frames.toLong())), longArrayOf(1)).use { n ->
                listener.run(mapOf("audio_signal" to x, "length" to n)).use { r ->
                    val o = r[0] as OnnxTensor
                    moments = o.info.shape[2].toInt()
                    heard = r.floats()
                }
            }
        }
        val width = heard.size / moments
        val now = FloatArray(width)
        var last: OrtSession.Result? = null
        try {
            val read = words.read<OrtSession.Result>(
                moments,
                remember = { piece, before ->
                    remember(piece, before).also {
                        before?.close()
                        last = it
                    }
                },
            ) { at, soFar ->
                for (i in 0 until width) now[i] = heard[i * moments + at]
                floats(now, 1, width, 1).use { e -> judge.run(mapOf("encoder_outputs" to e, "decoder_outputs" to soFar[0] as OnnxTensor)).use { it.floats() } }
            }
            val portuguese = tongue?.isPortuguese(heard, moments, pcm, read.certainty)
            return Heard(read.text, read.sure, portuguese == true)
        } finally {
            last?.close()
        }
    }

    private fun remember(piece: Int, before: OrtSession.Result?): OrtSession.Result {
        val fresh = if (before == null) List(2) { floats(FloatArray(LAYERS * MEMORY), LAYERS, 1, MEMORY) } else emptyList()
        try {
            ints(intArrayOf(piece), 1, 1).use { y ->
                ints(intArrayOf(1), 1).use { n ->
                    fun state(i: Int) = fresh.getOrNull(i) ?: before!![2 + i] as OnnxTensor
                    return memory.run(memory.inputs.zip(listOf(y, n, state(0), state(1))).toMap())
                }
            }
        } finally {
            fresh.forEach(OnnxTensor::close)
        }
    }

    private fun OrtSession.Result.floats() = (this[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) }
    private fun floats(v: FloatArray, vararg shape: Int) = OnnxTensor.createTensor(env, FloatBuffer.wrap(v), LongArray(shape.size) { shape[it].toLong() })
    private fun ints(v: IntArray, vararg shape: Int) = OnnxTensor.createTensor(env, IntBuffer.wrap(v), LongArray(shape.size) { shape[it].toLong() })

    override fun close() {
        listener.close()
        memory.close()
        judge.close()
    }

    private companion object {
        /** A tenth of a second. */
        const val SHORTEST = 10
        const val LAYERS = 2
        const val MEMORY = 640
    }
}

/** Rewrites one sentence correctly with a small network that runs in a few tens of milliseconds. */
class GrammarModel(net: Networks, pieces: PieceTokenizer, threads: Int) : SentenceCorrector, Closeable {
    private val env = OrtEnvironment.getEnvironment()
    private val enc = net.open("grammar/grammar-encoder.int8.onnx", threads)
    private val dec = net.open("grammar/grammar-decoder.int8.onnx", threads)
    private val greedy = GreedyCorrector(pieces)

    override suspend fun correct(sentence: String): Correction {
        val open = ArrayList<AutoCloseable>()
        try {
            return greedy.run(sentence) { said ->
                val read = ids(said).use { enc.run(mapOf("ids" to it)) }.also { open += it }
                GreedyCorrector.Decoder { soFar -> ids(soFar).use { y -> dec.run(mapOf("ids" to y, "memory" to read[0] as OnnxTensor)).use { (it[0] as OnnxTensor).floatBuffer } } }
            }
        } finally {
            open.forEach(AutoCloseable::close)
        }
    }

    private fun ids(v: IntArray) = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(v.size) { v[it].toLong() }), longArrayOf(1, v.size.toLong()))

    override fun close() {
        enc.close()
        dec.close()
    }
}
