package app.lingo.core.bench

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.TestData
import app.lingo.core.content.Decency
import app.lingo.core.learning.InPassing
import app.lingo.core.learning.SoundDiagnosis
import app.lingo.core.speech.AccentTarget
import app.lingo.core.speech.Breaths
import app.lingo.core.speech.Calibration
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Habit
import app.lingo.core.speech.Habits
import app.lingo.core.speech.InnerHead
import app.lingo.core.speech.Inside
import app.lingo.core.speech.Linking
import app.lingo.core.speech.LinksHeard
import app.lingo.core.speech.Misread
import app.lingo.core.speech.Misreadings
import app.lingo.core.speech.Phone
import app.lingo.core.speech.PhonePosteriors
import app.lingo.core.speech.PitchTracker
import app.lingo.core.speech.PronunciationAssessor
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.Witness
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Judges a list of recordings with the very code and files of the app and writes down everything
 * it said, so that tools/lab/habits.py can set the limits and count mistakes. Not part of the app.
 *
 * usage: java -Dlingo.assets=<assets> -cp "bench/&#42;" app.lingo.core.bench.Bench <phone model> <habits.json> <list.jsonl> <out.jsonl> [<folder> [<head>]]
 *
 * With a folder, and a phonetic network that also tells what some of its layers hear (tools/lab/inner.py open), the numbers of each sound are
 * kept there: signs.f32, what the judge marks it by, and inner.f16, what each of those layers heard over it and around it. With a head as well
 * (head.onnx and head.json, for a network opened at the layers of that head), head.f32 has what the second judge of the app marks each of them.
 */
object Bench {
    /** Frames on each side that still belong to a sound, when what is around it counts too: 80 ms. */
    private const val REACH = 4

    /** @param heard the text is what the recogniser wrote, as on a call, and goes through the same hands as there */
    @Serializable
    private class Item(val id: String, val wav: String, val text: String, val child: Boolean = false, val kind: String = "", val good: Boolean = false, val heard: Boolean = false,
        /** Free talk: what the app keeps quiet about there is not told here either, see [InPassing]. Such a word has no score. */
        val talk: Boolean = false,
        /** Share of the sounds whose numbers are kept; the one that was changed on purpose, [place] of [word], always is. */
        val keep: Double = 1.0, val word: Int = -1, val place: Int = -1,
    )

    @Serializable
    private class Word(
        val w: String, val little: Boolean, val score: Int?,
        /** Skill ids of what the learner would be told, with "!" when the app is sure; then the same in the advanced mode. */
        val said: List<String>, val hard: List<String>,
        /** Every sound: name, 0..100, verdict and what was heard instead. */
        val sounds: List<String>,
        /** Evidence of each candidate habit: place in the word, habit, sound before the word, ratio, then what the second ear gave to both sounds. */
        val slips: List<String>,
        val before: Double? = null, val after: Double? = null,
        /** What would be said to somebody who asked to be judged as an American, or as a Briton. Only for good English. */
        val us: List<String>? = null, val uk: List<String>? = null,
        /** Sounds with a support vowel, by their place: "0 BEFORE", "3 AFTER". */
        val added: List<String>? = null,
        /** Vowels that nobody asked for, whether they are told or not: place, vowel, and in milliseconds how near it was, for how long it was held and how far the next sound was. */
        val lasts: List<String>? = null,
        /** Which accepted way of saying the word was taken, when it was not the one of the dictionary. */
        val form: String? = null,
        /** What the second judge says of the sounds it has a say in, by their place: "1 marked", "2 fine" (P1-06). */
        val second: List<String>? = null,
        /** The difficulty each sound belongs to by its place, whatever became of it. */
        val kin: List<String> = emptyList(),
        /** Where it could touch the word before it: whether it did. Null where the app says nothing. */
        val link: String? = null,
        /** How it would do read letter by letter: trap, sound, how much better that explains the recording, and what the second ear gave to that sound and to what should be there. */
        val read: List<String>? = null,
        /** What the app says of that: trap and sound, with "!" when it is sure, or "well". */
        val readAs: String? = null,
    )

    @Serializable
    private class Row(val id: String, val why: String? = null, val overall: Int? = null, val pronunciation: Int? = null, val fluency: Int? = null, val melody: Int? = null, val words: List<Word> = emptyList(),
        /** The difficulties in which the second judge has a say, when it was asked. */
        val second: List<String>? = null,
        /** Word, place in the word, and the row in the files of numbers. */
        val kept: List<List<Int>>? = null,
        /** The words that could touch the one before them, as far as the text goes: only there does the app have anything to say about joining. */
        val links: List<Int> = emptyList(),
        /** The mark of the sounds, had other silences been forgiven; only when it was asked for (-Dlingo.pauses=1). */
        val forgiven: Map<String, Int>? = null,
    )

    /** The numbers of the sounds, one row after the other, in the order of the machine. */
    private class Numbers(folder: File, second: Boolean) : AutoCloseable {
        private val head = if (second) File(folder, "head.f32").outputStream().buffered(1 shl 16) else null
        private val signs = File(folder, "signs.f32").outputStream().buffered(1 shl 20)
        private val inner = File(folder, "inner.f16").outputStream().buffered(1 shl 20)
        private var rows = 0

        @Synchronized fun add(sign: FloatArray, heard: List<FloatArray>, mark: Float?): Int {
            head?.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(mark ?: Float.NaN).array())
            signs.write(ByteBuffer.allocate(4 * sign.size).order(ByteOrder.LITTLE_ENDIAN).also { b -> sign.forEach(b::putFloat) }.array())
            for (h in heard) inner.write(ByteBuffer.allocate(2 * h.size).order(ByteOrder.LITTLE_ENDIAN).also { b -> h.forEach { b.putShort(half(it)) } }.array())
            return rows++
        }

        override fun close() {
            signs.close()
            inner.close()
            head?.close()
        }

        /** The nearest number of 16 bits. */
        private fun half(v: Float): Short {
            val b = v.toRawBits()
            val sign = b ushr 16 and 0x8000
            val x = b and 0x7fffffff
            if (x >= 0x477ff000) return (sign or 0x7bff).toShort()
            if (x < 0x38800000) return (sign or (Math.abs(v) * (1 shl 24)).roundToInt()).toShort()
            return (sign or ((x - 0x38000000 + 0xfff + (x ushr 13 and 1)) ushr 13)).toShort()
        }
    }

    private val connected = ConnectedSpeech(TestData.lexicon)

    private fun name(h: Habit) = "${h.sound}>${h.becomes ?: "-"}@${h.where}"
    private fun r3(v: Double) = (v * 1000).roundToInt() / 1000.0

    private fun wav(f: File): FloatArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        check(b.getShort(20).toInt() == 1 && b.getShort(22).toInt() == 1 && b.getInt(24) == 16000 && b.getShort(34).toInt() == 16) { "$f is not 16 kHz mono" }
        return FloatArray((b.capacity() - 44) / 2) { b.getShort(44 + it * 2) / 32768f }
    }

    private fun posteriors(env: OrtEnvironment, s: OrtSession, pcm: FloatArray, inside: MutableList<Inside>? = null): PhonePosteriors {
        val mean = pcm.average()
        val sd = sqrt(pcm.sumOf { (it - mean) * (it - mean) } / pcm.size + 1e-7)
        val x = FloatArray(pcm.size) { ((pcm[it] - mean) / sd).toFloat() }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(1, x.size.toLong())).use { t ->
            s.run(mapOf("audio" to t)).use { r ->
                val out = r[0] as OnnxTensor
                val shape = out.info.shape
                val raw = FloatArray((shape[1] * shape[2]).toInt())
                out.floatBuffer.get(raw)
                if (inside != null) for (name in s.outputNames) if (name.startsWith("inner")) (r[name].get() as OnnxTensor).let { t -> inside += Inside(FloatArray(t.floatBuffer.remaining()).also(t.floatBuffer::get), t.info.shape[2].toInt()) }
                return PhonePosteriors.fold(raw, shape[2].toInt(), TestData.layout, 20.0)
            }
        }
    }

    private fun judge(item: Item, pcm: FloatArray, post: PhonePosteriors, assessor: PronunciationAssessor, inside: List<Inside> = emptyList(), numbers: Numbers? = null, others: Map<String, PronunciationAssessor> = emptyMap(), head: InnerHead? = null): Row {
        val slips = HashMap<Int, ArrayList<Triple<Habit, Double, FloatArray?>>>()
        val vowels = HashMap<Pair<Int, Boolean>, Double>()
        val lasting = HashMap<Int, String>()
        val reading = HashMap<Int, ArrayList<String>>()
        val witness = object : Witness {
            override fun slip(i: Int, habit: Habit, ratio: Double, ear: FloatArray?) {
                slips.getOrPut(i) { ArrayList() } += Triple(habit, ratio, ear)
            }

            override fun vowel(i: Int, before: Boolean, ratio: Double) {
                vowels[i to before] = ratio
            }

            override fun lasts(i: Int, vowel: Phone, near: Int, held: Int, quiet: Int) {
                lasting[i] = "$vowel $near $held $quiet"
            }

            override fun read(w: Int, how: Misread, right: List<Phone>, gain: Double, ear: FloatArray) {
                reading.getOrPut(w) { ArrayList() } += "${how.trap.replace(' ', '_')} ${how.sound} ${r3(maxOf(gain, -99.0))} ${r3(ear[how.sound.ordinal].toDouble())} ${r3(how.instead(right).maxOf { ear[it.ordinal] }.toDouble())}"
            }
        }
        val pitch = PitchTracker.track(pcm)
        val text = if (item.heard) Decency.meant(item.text) else item.text
        val a = assessor.assess(text, pcm, post, pitch, isChild = item.child, ear = TestData.ear, witness = witness)
        val places = connected.of(text).links.map { it.after + 1 }
        val r = (if (item.talk) InPassing.eased(a.result) else a.result) as? SpeechAssessment.Assessed ?: return Row(item.id, why = (a.result as SpeechAssessment.NotAssessed).reason.name, second = head?.families?.sorted(), links = places)
        val hard = assessor.assess(text, pcm, post, pitch, strictness = Strictness.ADVANCED, isChild = item.child, ear = TestData.ear).result as SpeechAssessment.Assessed
        val asked = if (item.kind == "native" || item.good) listOf(AccentTarget.AMERICAN, AccentTarget.BRITISH).map { t -> assessor.assess(text, pcm, post, pitch, accent = t, isChild = item.child, ear = TestData.ear).result as? SpeechAssessment.Assessed } else emptyList()
        val line = a.alignment!!
        val other = head?.beside(a, inside, item.child)?.associate { it.at to it.new }
        val links = LinksHeard.of(connected, r).byWord
        fun said(x: SpeechAssessment.Assessed, w: Int) = SoundDiagnosis.issues(x.words[w]).map { it.skill.id + if (it.sound.certain) "!" else "" }
        val words = r.words.mapIndexed { w, word ->
            val at = line.wordOf.indices.filter { line.wordOf[it] == w }
            val start = at.first()
            Word(
                word.word, Habits.isLittle(word.word), word.score, said(r, w), said(hard, w),
                word.sounds.map { s -> "${s.phone} ${s.score} ${s.verdict}${if (s.certain) "!" else ""} ${s.heardAs ?: "-"}" },
                at.flatMap { i ->
                    slips[i].orEmpty().map { (h, ratio, ear) ->
                        val b = if (i > 0 && line.spans[i].start - line.spans[i - 1].end < 8) line.sounds[i - 1].phone.name else "-"
                        val e = if (ear == null || h.becomes == null) "" else " ${r3(ear[h.sound.ordinal].toDouble())} ${r3(ear[h.becomes.ordinal].toDouble())}"
                        "${i - start} ${name(h)} $b ${r3(maxOf(ratio, -60.0))}$e"
                    }
                },
                at.firstNotNullOfOrNull { vowels[it to true] }?.let { r3(maxOf(it, -60.0)) }, at.firstNotNullOfOrNull { vowels[it to false] }?.let { r3(maxOf(it, -60.0)) },
                asked.getOrNull(0)?.let { said(it, w) }, asked.getOrNull(1)?.let { said(it, w) },
                word.sounds.withIndex().mapNotNull { (i, s) -> s.extraVowel?.let { "$i $it" } }.ifEmpty { null }, at.mapNotNull { i -> lasting[i]?.let { "${i - start} $it" } }.ifEmpty { null }, word.form?.name, at.mapNotNull { i -> other?.get(i)?.let { "${i - start} ${if (it) "marked" else "fine"}" } }.ifEmpty { null }, word.sounds.indices.map { SoundDiagnosis.difficulty(word, it).id }, links[w]?.name, reading[w],
                word.readAs?.let { "${it.trap.replace(' ', '_')} ${it.sound}${if (it.certain) "!" else ""}" } ?: if (word.readWell) "well" else null,
            )
        }
        val second = head?.marks(a, inside)
        val kept = numbers?.let { n ->
            val luck = Random(item.id.hashCode())
            line.wordOf.indices.mapNotNull { i ->
                val (w, k) = line.wordOf[i].let { it to i - line.wordOf.indexOf(it) }
                if (luck.nextDouble() >= item.keep && (w != item.word || k != item.place)) return@mapNotNull null
                listOf(w, k, n.add(a.signs!![i], inside.flatMap { listOf(it.of(line.spans, i), it.of(line.spans, i, REACH)) }.map { it ?: return@mapNotNull null }, second?.get(i)))
            }
        }
        val forgiven = others.mapValues { (_, o) -> (o.assess(text, pcm, post, pitch, isChild = item.child, ear = TestData.ear).result as SpeechAssessment.Assessed).scores.pronunciation }.ifEmpty { null }
        return Row(item.id, overall = r.scores.overall, pronunciation = r.scores.pronunciation, fluency = r.scores.fluency, melody = r.scores.rhythmAndMelody, words = words, second = head?.families?.sorted(), kept = kept, links = places, forgiven = forgiven)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val (model, habits, list, out) = args
        val head = args.getOrNull(5)?.let { f -> InnerHead(checkNotNull(TestData.head(File(f, "head.onnx"))), File(f, "head.json").readText()) }
        val numbers = args.getOrNull(4)?.takeIf { it != "-" }?.let { Numbers(File(it).apply { mkdirs() }, head != null) }
        val json = Json { ignoreUnknownKeys = true }
        val env = OrtEnvironment.getEnvironment()
        val workers = Runtime.getRuntime().availableProcessors()
        val session = env.createSession(model, OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) })
        val linking = Linking(checkNotNull(TestData.links), TestData.asset("links.json").readText())
        val calibration = Calibration.parse(TestData.asset("calibration.json").readText())
        val rules = Habits.parse(File(habits).readText())
        val misreadings = Misreadings(TestData.asset("misread.txt").readLines().asSequence(), TestData.asset("misread.json").readText())
        val assessor = PronunciationAssessor(TestData.lexicon, calibration, rules, "bench", linking, TestData.homographs, misreadings = misreadings)
        val others = if (System.getProperty("lingo.pauses") == null) emptyMap() else mapOf("none" to emptySet(), "ideas" to setOf(Breaths.Stop.IDEA), "all" to Breaths.Stop.entries.toSet())
            .mapValues { (_, f) -> PronunciationAssessor(TestData.lexicon, calibration, rules, "bench", null, TestData.homographs, f) }
        checkNotNull(TestData.ear)
        val folder = File(list).absoluteFile.parentFile
        val items = File(list).readLines().filter { it.isNotBlank() }.map { json.decodeFromString<Item>(it) }
        val done = AtomicInteger()
        File(out).bufferedWriter().use { w ->
            val pool = Executors.newFixedThreadPool(workers) { Thread(it).apply { isDaemon = true } }  // one recording that fails ends it all, and is told
            val jobs = items.map { item ->
                pool.submit {
                    val pcm = wav(File(folder, item.wav))
                    val inside = if (numbers == null && head == null) null else ArrayList<Inside>()
                    val row = json.encodeToString(judge(item, pcm, posteriors(env, session, pcm, inside), assessor, inside.orEmpty(), numbers, others, head))
                    synchronized(w) { w.append(row).append('\n') }
                    done.incrementAndGet().let { if (it % 100 == 0) println("$it of ${items.size}") }
                }
            }
            jobs.forEach { it.get() }
            pool.shutdown()
            pool.awaitTermination(1, TimeUnit.MINUTES)
        }
        numbers?.close()
        println("${items.size} recordings, ${Phone.COUNT} sounds")
    }
}
