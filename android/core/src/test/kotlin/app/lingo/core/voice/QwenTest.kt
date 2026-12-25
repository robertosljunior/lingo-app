package app.lingo.core.voice

import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Random
import kotlin.math.abs
import kotlin.math.sqrt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The experiment reads, prepares and speaks as the laboratory does (tools/lab/qwen.py); most of it without its networks, which are 800 MB. */
class QwenTest {
    @Serializable
    private class Case(val text: String, val ids: List<Int>)

    @Serializable
    private class Little(val pairs: List<JsonArray>, val cases: List<Case>)

    private val little = Json.decodeFromString<Little>(String(javaClass.getResourceAsStream("/voice/qwen-pieces.json")!!.readBytes()))
    private val text = QwenText(little.pairs.asSequence().map { IndexedValue(it[0].jsonPrimitive.int, it[1].jsonPrimitive.content) })

    /** As config.json has it, but for rows of four numbers and moments of eight samples. */
    private val shape = QwenShape(
        hidden = 4, layers = 2, heads = 1, head = 2, vocabulary = 3072, groups = 16, frame = 8, rate = 24_000, before = 25, most = 600, special = 2048,
        textBegins = 151_672, textEnds = 151_673, noText = 151_671, end = 2150, think = 2154, dontThink = 2155, thinkBegins = 2156, thinkEnds = 2157, silence = 2148, begin = 2149, languages = mapOf("english" to 2050),
    )

    /** A table in which every row tells its own number: text in the first three places, sounds in the last. */
    private val rows: QwenRows by lazy {
        val count = 151_936
        val f = File.createTempFile("rows", ".q8").apply { deleteOnExit() }
        val b = ByteBuffer.allocate(12 + 4 * count + 4 * count).order(ByteOrder.LITTLE_ENDIAN).put("QTE1".toByteArray()).putInt(count).putInt(4)
        repeat(count) { b.putFloat(if (it % 2 == 0) 1f else 0.5f) }
        repeat(count) { i -> (if (i % 2 == 0) 1 else 2).let { k -> b.put((i % 50 * k).toByte()).put((i / 50 % 50 * k).toByte()).put((i / 2500 * k).toByte()).put(0) } }
        f.writeBytes(b.array())
        QwenRows(f, FloatArray(128 * 4) { if (it % 4 == 3) 2048f + it / 4 else 0f }, 2048)
    }

    /** What a row of a prompt is made of: a piece of the text and a sound, or -1 for the likeness of the voice. */
    private fun FloatArray.read(at: Int): Pair<Int, Int> = (this[at * 4].toInt() + this[at * 4 + 1].toInt() * 50 + this[at * 4 + 2].toInt() * 2500) to this[at * 4 + 3].toInt()
    private val speaker = floatArrayOf(0f, 0f, 0f, -1f)

    /** Talks for [moments]; each moment sounds as loud as its first code. Remembers what it was asked. */
    private inner class Fake(val moments: Int, val slow: Long = 0, val dull: Long = 0) : QwenNets {
        /** Moments that were thought of while sound was being made. */
        @Volatile var meanwhile = 0
        @Volatile var busy = false
        val words = ArrayList<Int>()
        val pieces = ArrayList<Pair<Int, Int>>()
        val firsts = ArrayList<Int>()
        var said = 0
        var forgotten = 0
        override fun begin(rows: FloatArray) {
            said = 0
        }

        override fun likely() = FloatArray(3072).also { l ->
            l[2155] = 9000f
            if (said == moments) l[shape.end] = 1000f else {
                l[100 + said % 1900] = 60f
                l[7] = 59.5f
            }
        }

        override fun moment(first: Int, word: FloatArray, chance: FloatArray, warmth: Float, among: Int): IntArray {
            if (slow > 0) Thread.sleep(slow)
            assertEquals(15, chance.size)
            words += word.read(0).first
            firsts += first
            said++
            if (busy) meanwhile++
            return IntArray(16) { if (it == 0) first else it }
        }

        override fun sound(codes: IntArray): FloatArray {
            assertEquals(0, codes.size % 16)
            pieces += codes[0] to codes.size / 16
            busy = true
            if (dull > 0) Thread.sleep(dull)
            busy = false
            return FloatArray(codes.size / 16 * 8) { codes[it / 8 * 16] / 4096f }
        }

        override fun forget() {
            forgotten++
        }

        override fun close() = Unit
    }

    private fun qwen(nets: QwenNets, taste: Qwen.Taste = Qwen.Taste(), voice: QwenVoice = QwenVoice(speaker)) = Qwen(nets, text, rows, shape, { voice.takeIf { _ -> it == "grace" } }, taste)

    @Test
    fun textIsCutAsInTheLaboratory() {
        for (c in little.cases) assertEquals(c.text, c.ids, text.of(c.text).toList())
    }

    @Test
    fun aLineBecomesWhatTheModelWasTaughtToHear() {
        val p = qwen(Fake(1)).prompt("What do you want to do?", QwenVoice(speaker))
        val line = text.of("What do you want to do?").toList()
        val none = shape.noText
        val right = listOf(151_644 to 0, 77_091 to 0, 198 to 0, none to 2154, none to 2156, none to 2050, none to 2157, none to -1, shape.textBegins to 2148, line[0] to 2149)
        assertEquals(right, List(p.rows.size / 4) { p.rows.read(it) })
        assertEquals("the rest is told while it speaks", line.drop(1) + shape.textEnds, p.later.map { it.read(0).first })
        assertEquals(none, p.nothing.read(0).first)
    }

    /** With the recording of the voice the words lie over its sound, those of the recording first. */
    @Test
    fun aWholeVoiceIsHeardBeforeTheLine() {
        val moments = 20
        val voice = QwenVoice(speaker, "Where do you live?", IntArray(moments * 16) { 1500 + it / 16 }, FloatArray(moments * 4) { if (it % 4 == 3) 9000f + it / 4 else 0f })
        val p = qwen(Fake(1)).prompt("What do you want to do?", voice)
        val words = text.of("Where do you live?").toList() + text.of("What do you want to do?").toList() + shape.textEnds
        assertEquals(3 + 6 + 1 + moments, p.rows.size / 4)
        for (i in 0..moments) {
            val (word, sound) = p.rows.read(9 + i)
            assertEquals("word $i", words.getOrElse(i) { shape.noText }, word)
            assertEquals(if (i == 0) 2149 else 9000 + i - 1, sound)
        }
        assertTrue(p.later.isEmpty())
        assertEquals("only the likeness", 10, qwen(Fake(1)).prompt("Hi!", voice.light()).rows.size / 4)
        // A long line goes on being told after the recording has ended.
        val line = "What do you want to do? What do you want to do? What do you want to do?"
        assertEquals(text.of(voice.words).size + text.of(line).size + 1 - (moments + 1), qwen(Fake(1)).prompt(line, voice).later.size)
    }

    @Test
    fun theLikelyCodesAreTakenAndTheSteeringOnesNever() {
        val q = qwen(Fake(1))
        val l = FloatArray(3072)
        l[2155] = 50f
        l[shape.end] = 40f
        l[5] = 9f
        l[6] = 8.9f
        assertEquals("nobody ends before the third moment", 5, q.pick(l, 0, emptySet(), 0.0))
        assertEquals(shape.end, q.pick(l, 2, emptySet(), 0.0))
        l[shape.end] = 0f
        assertEquals("what was used loses a little", 6, q.pick(l, 5, setOf(5), 0.0))
        val drawn = (0 until 1000).groupingBy { q.pick(l, 5, emptySet(), it / 1000.0) }.eachCount()
        assertTrue("fifty are considered at most: ${drawn.size}", drawn.size <= 50)
        // e^(0.1 / 0.9) times as often.
        assertEquals(1.12, drawn.getValue(5) / drawn.getValue(6).toDouble(), 0.03)
        val greedy = qwen(Fake(1), Qwen.Taste(warmth = 0f))
        assertTrue((0..9).all { greedy.pick(l, 5, emptySet(), it / 10.0) == 5 })
    }

    @Test
    fun soundComesInPiecesThatJoin() = runTest {
        val nets = Fake(70)
        val got = ArrayList<FloatArray>()
        val line = "What do you want to do? What do you want to do?"
        qwen(nets, Qwen.Taste(warmth = 0f)).speak(line, QwenVoice(speaker, gain = 2f), Random(1)) { got += it; true }
        assertEquals("nothing is lost and nothing comes twice", 70 * 8, got.sumOf { it.size })
        assertEquals("a little at once, but for the edge that waits for the next piece", 6 * 8 - 2, got[0].size)
        assertTrue("then more at a time: ${got.map { it.size / 8 }}", got.size in 2..5)
        assertTrue("twelve moments are heard again before each piece", nets.pieces.drop(1).all { (first, n) -> n <= 50 + 12 && first in nets.firsts })
        val whole = got.flatMap { it.toList() }.chunked(8)
        // Within a moment all samples are alike here; two samples at the end of a piece are a mixture of both readings, which say the same.
        for ((i, m) in whole.withIndex()) for (v in m) assertEquals("moment $i", nets.firsts[i] / 4096f * 2, v, 1e-5f)
        assertEquals("one piece of the text at each moment, then nothing", (text.of(line).toList().drop(1) + shape.textEnds + List(70) { shape.noText }).take(70), nets.words)
        assertEquals(1, nets.forgotten)
    }

    /** What comes before the first piece is the recording of the voice itself. */
    @Test
    fun aWholeVoiceGoesOnWhereItsRecordingEnded() = runTest {
        val nets = Fake(10)
        val voice = QwenVoice(speaker, "Where do you live?", IntArray(30 * 16) { 1500 + it / 16 }, FloatArray(30 * 4))
        val got = ArrayList<FloatArray>()
        qwen(nets, voice = voice).speak("What do you want to do?", voice, Random(1)) { got += it; true }
        assertEquals("the last twelve of its thirty moments", 1518, nets.pieces[0].first)
        assertEquals(10 * 8, got.sumOf { it.size })
    }

    @Test
    fun whoeverInterruptsIsObeyedWithinAMoment() = runTest {
        val nets = Fake(500)
        var asked = 0
        val got = ArrayList<FloatArray>()
        qwen(nets).speak("What do you want to do?", QwenVoice(speaker), Random(1), { ++asked < 20 }) { got += it; true }
        assertTrue("${nets.said} moments", nets.said <= 20)
        val second = Fake(500)
        var parts = 0
        qwen(second).speak("What do you want to do? ".repeat(4), QwenVoice(speaker), Random(1)) { ++parts < 2 }
        assertEquals("nothing comes after the refusal", 2, parts)
        assertTrue("and nobody goes on thinking: ${second.said}", second.said < 200)
        assertEquals("nothing is remembered", 1, second.forgotten)
    }

    /** With a thread for each, sound is made while the next words are thought of. */
    @Test
    fun thinkingGoesOnWhileSoundIsMade() = runBlocking(Dispatchers.Default) {
        val nets = Fake(60, slow = 5, dull = 60)
        val began = System.nanoTime()
        qwen(nets).speak("What do you want to do? ".repeat(4), QwenVoice(speaker), Random(1)) { true }
        val took = (System.nanoTime() - began) / 1_000_000
        assertTrue("said while sound was made: ${nets.meanwhile}, $took ms", nets.meanwhile > 5)
    }

    /** What goes wrong in either half is told, and the line does not hang. */
    @Test
    fun aNetworkThatFailsIsNoSilence() = runTest {
        val thought = object : QwenNets by Fake(50) {
            override fun moment(first: Int, word: FloatArray, chance: FloatArray, warmth: Float, among: Int): IntArray = throw OutOfMemoryError("too large")
        }
        val sound = object : QwenNets by Fake(50) {
            override fun sound(codes: IntArray): FloatArray = error("no such sound")
        }
        for (nets in listOf(thought, sound)) {
            val why = runCatching { qwen(nets).speak("What do you want to do?", QwenVoice(speaker), Random(1)) { true } }.exceptionOrNull()
            assertTrue("$why", why != null && why !is CancellationException)
        }
    }

    /** A clock beside it gets its turn, even where there is one thread for everything. */
    @Test
    fun othersMayWorkMeanwhile() = runBlocking {
        val nets = Fake(400, slow = 1)
        var stop = false
        launch {
            delay(60)
            stop = true
        }
        qwen(nets).speak("What do you want to do? ".repeat(10), QwenVoice(speaker), Random(1), { !stop }) { true }
        assertTrue("${nets.said}", nets.said in 1..200)
    }

    @Test
    fun aModelThatFindsNoEndIsStopped() = runTest {
        var long = 0
        qwen(Fake(100_000)).speak("Yes.", QwenVoice(speaker), Random(1)) { long += it.size; true }
        assertEquals(Qwen.longest("Yes."), long / shape.frame)
        assertTrue("three seconds and a little for one word", long / shape.frame < 50)
    }

    /** Whoever asks to hear it again hears the same; another reading of the same words may differ. */
    @Test
    fun theSameReadingIsTheSameSound() = runTest {
        val able = Ability(Engine.QWEN, "1")
        suspend fun codes(reading: Int): List<Int> = Fake(40).also { n -> qwen(n).make(Line("grace", "What do you want to do?", reading = reading), "What do you want to do?", able, { true }) { true } }.firsts
        assertEquals(codes(0), codes(0))
        assertNotEquals(codes(0), codes(1))
        val slow = ArrayList<Chunk>()
        qwen(Fake(8)).make(Line("grace", "Hi!", pace = 0.72f), "Hi!", able, { true }) { slow += it; true }
        assertTrue("it has no pace of its own: the player does it", slow.isNotEmpty() && slow.all { it.stretch == 0.72f && it.rate == 24_000 })
        assertTrue("a person without such a voice is a failure, not silence", runCatching { qwen(Fake(8)).make(Line("tom", "Hi!"), "Hi!", able, { true }) { true } }.isFailure)
    }

    @Test
    fun longTextIsCutWhereASentenceEnds() {
        assertEquals(listOf("Hi! It's me."), Qwen.parts(" Hi!  It's me. "))
        assertTrue(Qwen.parts(" ... ").isEmpty())
        val parts = Qwen.parts("I went to the market and bought some apples. ".repeat(12))
        assertTrue("$parts", parts.size == 3 && parts.all { it.length <= 250 && it.endsWith(".") })
        val one = Qwen.parts("I went to the market, where I bought some apples, and then I walked home, " + "which took me quite a while, because it was raining, ".repeat(6) + "and slept.")
        assertTrue("$one", one.size == 2 && one.all { it.length <= 250 })
    }

    @Test
    fun aVoiceIsReadFromItsFile() {
        fun file(frames: Int, cut: Int = 0): ByteArray {
            val head = """{"name": "Grace", "description": "", "language": "english", "ref_text": "Hello there!", "frames": $frames, "hidden": 4}""".toByteArray()
            val b = ByteBuffer.allocate(4 * 4 + frames * (32 + 16)).order(ByteOrder.LITTLE_ENDIAN)
            repeat(4) { b.putFloat(it + 0.5f) }
            repeat(frames * 16) { b.putShort((it * 7 % 2048).toShort()) }
            repeat(frames * 4) { b.putFloat(-it.toFloat()) }
            val out = ByteArrayOutputStream().apply {
                write("QVOX".toByteArray())
                write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(head.size).array())
                write(head)
                write(b.array())
            }.toByteArray()
            return out.copyOf(out.size - cut)
        }
        val v = QwenVoice.parse(file(3))
        assertArrayEquals(floatArrayOf(0.5f, 1.5f, 2.5f, 3.5f), v.speaker, 0f)
        assertEquals("Hello there!", v.words)
        assertEquals(47 * 7, v.codes[47])
        assertEquals(-11f, v.rows[11], 0f)
        assertTrue(QwenVoice.parse(file(0)).codes.isEmpty())
        for (bad in listOf(file(3, cut = 1), "RIFF1234567890".toByteArray(), ByteArray(3))) assertTrue(runCatching { QwenVoice.parse(bad) }.isFailure)
    }

    @Test
    fun aPhoneIsJudgedByItsWorstLine() {
        fun t(first: Long, ratio: Float, silent: Boolean = false) = Trial(first, (ratio * 3000).toLong(), 3f, silent)
        assertEquals(Fit.CALLS, Trial.judge(listOf(t(900, .7f), t(1400, .9f), t(1000, .8f))))
        assertEquals("one that cannot keep up spoils it", Fit.PREVIEW, Trial.judge(listOf(t(900, .7f), t(1400, 1.1f), t(1000, .8f))))
        assertEquals(Fit.PREVIEW, Trial.judge(listOf(t(1600, .7f), t(900, .7f), t(900, .7f))))
        assertEquals("two good lines prove nothing", null, Trial.judge(listOf(t(900, .7f), t(900, .7f))))
        assertEquals(null, Trial.judge(emptyList()))
        assertEquals("a slow one is enough", Fit.PREVIEW, Trial.judge(listOf(t(900, 1.3f))))
        assertEquals("nobody waits for four lines that take minutes", Fit.NOWHERE, Trial.judge(listOf(t(46_000, 97f))))
        assertEquals(Fit.NOWHERE, Trial.judge(listOf(t(900, .7f), t(900, .7f), t(900, .7f, silent = true))))
        assertEquals(Fit.NOWHERE, Trial.judge(listOf(t(900, 12f), t(900, .7f), t(900, .7f))))
    }

    @Test
    fun whatTookTheAppDownIsNotTriedAgainByItself() = runTest {
        class Paper(override var trying: Boolean = false, override var falls: Int = 0) : QwenGuard.Notes
        val paper = Paper()
        val guard = QwenGuard(paper)
        guard.begin()
        assertFalse(guard.resting)
        guard.around { assertTrue(paper.trying) }
        // An error that comes back as one is told and forgotten here.
        assertTrue(runCatching { guard.around { error("no such file") } }.isFailure && !paper.trying)
        // The app ended in the middle: nobody took the note away.
        paper.trying = true
        val next = QwenGuard(paper)
        next.begin()
        assertTrue(next.resting && !paper.trying)
        next.begin()
        assertEquals("counted once", 1, paper.falls)
        next.forgive()
        assertFalse(QwenGuard(paper).resting)
    }

    /** The pack that the options will offer has every file that is opened, from one fixed revision, and nothing that could copy a voice. */
    @Test
    fun thePackIsWhole() {
        val pack = Json.parseToJsonElement(listOf("../tools/lab/data", "android/tools/lab/data").map { File(it, "qwen-pack.json") }.first { it.exists() }.readText()).jsonObject
        val files = pack.getValue("files").jsonArray.map { it.jsonObject }
        val paths = files.map { it.getValue("path").jsonPrimitive.content.removePrefix("qwen/") }
        assertEquals((QwenNet.files() + listOf("config.json", "tokenizer/merges.txt", "text_embeddings.q8", "codec_embeddings.bin")).sorted(), paths.sorted())
        for (f in files) {
            assertTrue("/resolve/[0-9a-f]{40}/".toRegex() in f.getValue("url").jsonPrimitive.content)
            assertEquals(64, f.getValue("sha256").jsonPrimitive.content.length)
        }
        assertFalse("never by itself", pack.getValue("required").jsonPrimitive.boolean)
        assertTrue(paths.none { "encoder" in it })
    }

    @Serializable
    private class Golden(val voice: String, val light: Boolean, val text: String, val rows: Int, val sum: Double, val later: Int, val codes: List<List<Int>>, val loudness: List<Double>)

    /**
     * The real networks, where they are. LINGO_QWEN is the folder that qwen.py fetches, with "voices" and "golden.json" beside its files;
     * the numbers were made on the same machine by another programme, without chance.
     */
    @Test
    fun itSpeaksAsInTheLaboratory() {
        val home = System.getenv("LINGO_QWEN")?.let(::File)
        assumeTrue("the networks are here", home?.isDirectory == true)
        val env = OrtEnvironment.getEnvironment()
        val shape = QwenShape.parse(File(home, "config.json").readText())
        val text = File(home, "tokenizer/merges.txt").useLines { QwenText.parse(it) }
        for (c in little.cases) assertEquals("with the whole list: ${c.text}", c.ids, text.of(c.text).toList())
        val nets = QwenNet.open(env, home!!, shape, "int4") { OrtSession.SessionOptions().apply { setIntraOpNumThreads(Runtime.getRuntime().availableProcessors()) } }
        Qwen(nets, text, QwenRows.open(home, shape), shape, { null }, Qwen.Taste(warmth = 0f, fine = 0f)).use { q ->
            var same = 0
            var all = 0
            for (g in Json.decodeFromString<List<Golden>>(File(home, "golden.json").readText())) {
                val voice = QwenVoice.parse(File(home, "voices/${g.voice}.qvoice").readBytes()).let { if (g.light) it.light() else it }
                val p = q.prompt(g.text, voice)
                assertEquals(g.text, g.rows, p.rows.size / shape.hidden)
                assertEquals(g.later, p.later.size)
                assertEquals("the same numbers", g.sum, p.rows.sumOf { abs(it.toDouble()) }, g.sum * 1e-5)
                // The likeliest codes, step by step, told the right ones so that one small difference does not change the rest.
                nets.begin(p.rows)
                val used = HashSet<Int>()
                for ((step, right) in g.codes.withIndex()) {
                    val first = q.pick(nets.likely(), step, used, 0.0)
                    val got = nets.moment(right[0], p.later.getOrNull(step) ?: p.nothing, FloatArray(15) { 0.5f }, 1e-5f, 1)
                    used += right[0]
                    all += 16
                    same += (if (first == right[0]) 1 else 0) + (1..15).count { got[it] == right[it] }
                }
                nets.forget()
                val pcm = nets.sound(g.codes.flatten().toIntArray())
                assertEquals(g.codes.size * shape.frame, pcm.size)
                g.loudness.forEachIndexed { i, l -> assertEquals("moment $i of ${g.text}", l, sqrt((0 until shape.frame).sumOf { k -> pcm[i * shape.frame + k].let { it.toDouble() * it } } / shape.frame), 0.004) }
            }
            println("the same codes as in the laboratory: $same of $all")
            assertTrue("$same of $all", same > all * 0.98)
        }
    }
}
