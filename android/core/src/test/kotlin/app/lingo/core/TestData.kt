package app.lingo.core

import app.lingo.core.scenario.SceneTalk
import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.content.MinimalPairs
import app.lingo.core.content.SentenceBank
import app.lingo.core.scenario.GroupBook
import app.lingo.core.scenario.ScenarioBook
import app.lingo.core.speech.Boundary
import app.lingo.core.speech.HeadNet
import app.lingo.core.speech.Homographs
import app.lingo.core.speech.Lexicon
import app.lingo.core.speech.LinkEar
import app.lingo.core.speech.SecondEar
import app.lingo.core.speech.TokenLayout
import app.lingo.core.talk.Meaning
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/** The real files shipped in the app: tests run against what people will use. */
object TestData {
    private val assets = File(System.getProperty("lingo.assets") ?: "../app/src/main/assets")

    /** Token ids of the phone model in the order of [app.lingo.core.speech.Phone]. */
    val layout = TokenLayout(
        intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 9, 11, 12, 13, 14, 15, 17, 18, 19, 20, 21, 22, 23, 24, 25, 26, 27, 28, 29, 30, 31, 32, 33, 34, 35, 36, 37, 38, 39), intArrayOf(0, 10, 16, 40, 41),
    )

    fun asset(name: String) = File(assets, name)

    val lexicon: Lexicon by lazy { asset("lexicon.bin").inputStream().use(Lexicon::load) }
    val bank: SentenceBank by lazy { asset("sentences.bin").inputStream().use(SentenceBank::load) }
    val homographs: Homographs by lazy { Homographs.parse(asset("homographs.txt").readText()) }
    val pairs: MinimalPairs by lazy { MinimalPairs.parse(asset("minimal_pairs.tsv").readText()) }
    val book: ScenarioBook by lazy { ScenarioBook.parse(asset("scenarios.txt").readText()) }
    val meaning: Meaning by lazy { asset("meaning.bin").inputStream().use(Meaning::load) }
    val groups: GroupBook by lazy { GroupBook.parse(asset("groups.txt").readText()) }

    /** The network that hears whether two words touched, when it is in the app and this computer can run it. */
    val links: LinkEar? by lazy {
        if (oldMicrosoftLibrary() || !asset("links.onnx").exists()) return@lazy null
        val env = OrtEnvironment.getEnvironment()
        val session = env.createSession(asset("links.onnx").path)
        LinkEar { pcm, at ->
            fun row(f: (Boundary) -> Int) = OnnxTensor.createTensor(env, LongArray(at.size) { f(at[it]).toLong() })
            val inputs = mapOf("sound" to OnnxTensor.createTensor(env, arrayOf(pcm)), "a" to row { it.from }, "b" to row { it.to }, "first" to row { it.last.ordinal }, "second" to row { it.first.ordinal })
            answer(session, inputs)
        }
    }

    /**
     * The network that ships in the app, on the computer. Null with a Java for Windows that brings a
     * Microsoft library older than 14.40 (Android Studio does): ONNX Runtime would crash the tests.
     */
    val ear: SecondEar? by lazy {
        if (oldMicrosoftLibrary()) return@lazy null
        val env = OrtEnvironment.getEnvironment()
        val session = env.createSession(asset("ear.onnx").path)
        SecondEar { windows ->
            val flat = FloatBuffer.allocate(windows.size * SecondEar.WINDOW)
            windows.forEach(flat::put)
            flat.rewind()
            OnnxTensor.createTensor(env, flat, longArrayOf(windows.size.toLong(), SecondEar.WINDOW.toLong())).use { t ->
                session.run(mapOf("windows" to t)).use { r ->
                    val b = (r[0] as OnnxTensor).floatBuffer
                    val n = b.remaining() / windows.size
                    Array(windows.size) { FloatArray(n).also(b::get) }
                }
            }
        }
    }

    /**
     * What a network says. The numbers it is given are held until it has finished: once the last line that names them has been passed, the memory of Java may
     * take them back while the network still reads them. That ended an exam once ("indices element out of data bounds, idx=140433150036928").
     */
    private fun answer(session: OrtSession, given: Map<String, OnnxTensor>): FloatArray = try {
        session.run(given).use { r -> (r[0] as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) } }
    } finally {
        given.values.forEach { it.close() }
    }

    /** The second judge of the sounds, see [app.lingo.core.speech.InnerHead]; null when this computer cannot run it. */
    fun head(model: File): HeadNet? {
        if (oldMicrosoftLibrary()) return null
        val env = OrtEnvironment.getEnvironment()
        val session = env.createSession(model.path)
        return HeadNet { inner, signs, phone ->
            val given = mapOf("inner" to OnnxTensor.createTensor(env, inner), "signs" to OnnxTensor.createTensor(env, signs), "phone" to OnnxTensor.createTensor(env, phone))
            answer(session, given)
        }
    }

    private fun oldMicrosoftLibrary(): Boolean {
        val b = File(System.getProperty("java.home"), "bin/msvcp140.dll").takeIf { it.exists() }?.readBytes()?.let { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN) } ?: return false
        // The version number of a Windows file follows this signature.
        val at = (0..b.capacity() - 16 step 4).firstOrNull { b.getInt(it) == 0xFEEF04BD.toInt() } ?: return false
        return b.getInt(at + 8) < (14 shl 16 or 40)
    }

    /** "error type, wrong sentence, accepted corrections" written for this project. */
    class Pair(val type: String, val wrong: String, val right: List<String>)

    val grammarPairs: List<Pair> by lazy {
        File("../tools/lab/data/grammar_pairs.tsv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
            val c = l.split('\t')
            Pair(c[0], c[1], c.getOrNull(2)?.split('|').orEmpty())
        }
    }
}

/** Every line that a scene says with something in mind, with each thing it may have in mind, by the number of the line. */
fun SceneTalk.remindedLines(): List<Pair<Int, String>> = reminded.flatMapIndexed { i, ways ->
    ways.flatMap { w ->
        val values = w.names.associateWith { n -> if (n == "name") listOf("Ana") else reactions.take(i).flatten().filter { n in it.names }.flatMap { it.values }.distinct() }
        // One after another, and not every one with every other: they are read by a person.
        List(values.values.maxOfOrNull { it.size } ?: 0) { k -> i + 1 to Regex("\\{([A-Za-z]+)\\}").replace(w.text) { m -> values[m.groupValues[1].lowercase()].orEmpty().let { if (it.isEmpty()) m.value else it[k % it.size] } } }
    }
}
