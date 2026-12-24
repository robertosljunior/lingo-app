package app.lingo.core.bench

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.voice.Fit
import app.lingo.core.voice.Qwen
import app.lingo.core.voice.QwenNet
import app.lingo.core.voice.QwenNets
import app.lingo.core.voice.QwenRows
import app.lingo.core.voice.QwenShape
import app.lingo.core.voice.QwenText
import app.lingo.core.voice.QwenVoice
import app.lingo.core.voice.Trial
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

/**
 * The experiment on a machine of the laboratory, with the very code of the app (V05-10).
 *
 * usage: QwenBench say <pack> <voices> <voice_lines.tsv> <out folder> <int4|int8> <threads> <whole|light> <every n-th line> <id,id,...>
 *        QwenBench speed <pack> <voices> <voice_lines.tsv> <int4|int8> <threads, 2+2 for each half> <lean|usual> <title>
 *        QwenBench load <pack> <int4|int8> <threads> <seconds>     a language model that writes all the time: the talker is one
 */
object QwenBench {
    /** @param threads "2+2": for thinking of what comes next, and for making sound of it, which go on at the same time */
    private fun options(threads: String, lean: Boolean): (String) -> OrtSession.SessionOptions = { net ->
        OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads.split('+').let { if (net == "vocoder.onnx") it.last() else it.first() }.toInt())
            setMemoryPatternOptimization(false)
            if (lean) {
                // Weights are not laid out a second time for speed, and nothing that was used once is held back.
                setCPUArenaAllocator(false)
                addConfigEntry("session.disable_prepacking", "1")
            }
        }
    }

    private fun lines(f: String) = File(f).readLines().drop(1).map { it.split('\t') }.filter { it[1] == "dev" }

    private fun wav(to: File, pcm: FloatArray) {
        val b = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(24_000).putInt(48_000).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(pcm.size * 2)
        for (v in pcm) b.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        to.writeBytes(b.array())
    }

    /** Where the time goes: into deciding what comes next, or into making sound of it. */
    private class Timed(private val nets: QwenNets) : QwenNets by nets {
        var thinking = 0L
        var sounding = 0L
        private inline fun <T> clock(add: (Long) -> Unit, work: () -> T): T = System.nanoTime().let { t -> work().also { add(System.nanoTime() - t) } }
        override fun begin(rows: FloatArray) = clock({ thinking += it }) { nets.begin(rows) }
        override fun moment(first: Int, word: FloatArray, chance: FloatArray, warmth: Float, among: Int): IntArray = clock({ thinking += it }) { nets.moment(first, word, chance, warmth, among) }
        override fun sound(codes: IntArray): FloatArray = clock({ sounding += it }) { nets.sound(codes) }
    }

    private class Made(val pcm: FloatArray, val firstMs: Long, val wholeMs: Long)

    private fun Qwen.time(text: String, voice: QwenVoice, seed: Long): Made = runBlocking(Dispatchers.Default) {
        val began = System.nanoTime()
        var first = 0L
        val all = ArrayList<FloatArray>()
        speak(text, voice, Random(seed)) {
            if (all.isEmpty()) first = System.nanoTime() - began
            all += it
            true
        }
        val out = FloatArray(all.sumOf { it.size })
        var at = 0
        for (p in all) {
            p.copyInto(out, at)
            at += p.size
        }
        Made(out, first / 1_000_000, (System.nanoTime() - began) / 1_000_000)
    }

    /** What the system says this process has taken at most, and now, in megabytes. */
    private fun memory(): Pair<Int, Int> {
        val l = File("/proc/self/status").takeIf { it.exists() }?.readLines().orEmpty()
        fun of(k: String) = l.firstOrNull { it.startsWith(k) }?.filter(Char::isDigit)?.toInt()?.div(1024) ?: 0
        return of("VmHWM") to of("VmRSS")
    }

    private fun voice(folder: String, id: String, light: Boolean) = QwenVoice.parse(File(folder, "$id.qvoice").readBytes()).let { if (light) it.light() else it }

    private fun <T : Comparable<T>> List<T>.at(p: Double) = sorted()[((size - 1) * p).toInt()]

    @JvmStatic
    fun main(a: Array<String>) {
        val env = OrtEnvironment.getEnvironment()
        when (a[0]) {
            "say" -> {
                val out = File(a[4]).apply { mkdirs() }
                val clips = ArrayList<JsonObject>()
                Qwen.open(env, File(a[1]), { null }, weights = a[5], options = options(a[6], false)).use { q ->
                    for (id in a[9].split(',')) {
                        val v = voice(a[2], id, a[7] == "light")
                        for (l in lines(a[3]).filterIndexed { i, _ -> i % a[8].toInt() == 0 }) {
                            val m = q.time(l[3], v, 1)
                            val name = "${a[5]}-${a[7]}--$id--${l[0]}.wav"
                            wav(File(out, name), m.pcm)
                            val row = mapOf("who" to id, "arm" to "${a[5]} ${a[7]}", "id" to l[0], "kind" to l[2], "text" to l[3], "file" to name).mapValues { JsonPrimitive(it.value) } +
                                mapOf("first" to m.firstMs / 1000.0, "made" to m.wholeMs / 1000.0, "long" to m.pcm.size / 24_000.0).mapValues { JsonPrimitive(it.value) }
                            clips += JsonObject(row)
                        }
                        println("$id done")
                    }
                }
                File(out, "clips.json").writeText(JsonArray(clips).toString())
            }
            "speed" -> {
                val (threads, lean) = a[5] to (a[6] == "lean")
                val began = System.nanoTime()
                val home = File(a[1])
                val shape = QwenShape.parse(File(home, "config.json").readText())
                val nets = Timed(QwenNet.open(env, home, shape, a[4], options(threads, lean)))
                Qwen(nets, File(home, "tokenizer/merges.txt").useLines { QwenText.parse(it) }, QwenRows.open(home, shape), shape, { null }).use { q ->
                    val open = (System.nanoTime() - began) / 1_000_000
                    val opened = memory().second
                    val v = voice(a[2], "grace", true)
                    val some = lines(a[3]).filterIndexed { i, _ -> i % 5 == 0 }
                    val cold = q.time("Good morning.", v, 1)
                    nets.thinking = 0
                    nets.sounding = 0
                    val warm = some.mapIndexed { i, l -> q.time(l[3], v, i + 2L) }
                    val seconds = warm.sumOf { it.pcm.size / 24_000.0 }
                    val (thinking, sounding) = nets.thinking / 1e9 / seconds to nets.sounding / 1e9 / seconds
                    val whole = q.time(some[0][3], voice(a[2], "grace", false), 2)
                    val firsts = warm.map { it.firstMs }
                    val ratios = warm.map { it.wholeMs / 1000.0 / (it.pcm.size / 24_000.0) }
                    val fit = Trial.judge(warm.map { Trial(it.firstMs, it.wholeMs, it.pcm.size / 24_000f) })
                    val (most, now) = memory()
                    println(
                        "%-46s opened in %5d ms, cold first sound %5d ms | warm first %5d ms, 95%% %5d | work for a second of sound %.2f, 95%% %.2f (codes %.2f, sound %.2f) | whole voice first %5d ms | memory opened %4d MB, at most %4d, after %4d | %s".format(
                            Locale.ROOT, a[7], open, open + cold.firstMs, firsts.at(.5), firsts.at(.95), ratios.at(.5), ratios.at(.95), thinking, sounding, whole.firstMs, opened, most, now, if (fit == Fit.CALLS) "keeps up with a call here" else "too slow for a call here",
                        ),
                    )
                }
            }
            "load" -> {
                val folder = File(a[1])
                val shape = QwenShape.parse(File(folder, "config.json").readText())
                QwenNet.open(env, folder, shape, a[2], options(a[3], false)).use { n ->
                    val end = System.nanoTime() + a[4].toLong() * 1_000_000_000
                    val r = Random(1)
                    val word = FloatArray(shape.hidden)
                    while (System.nanoTime() < end) {
                        n.begin(FloatArray(12 * shape.hidden) { r.nextFloat() * 0.02f })
                        repeat(200) { if (System.nanoTime() < end) n.moment(r.nextInt(2000), word, FloatArray(15) { r.nextFloat() }, 0.9f, 50) }
                    }
                }
            }
        }
    }
}
