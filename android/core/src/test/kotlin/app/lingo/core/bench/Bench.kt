package app.lingo.core.bench

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.TestData
import app.lingo.core.content.Decency
import app.lingo.core.learning.SoundDiagnosis
import app.lingo.core.speech.AccentTarget
import app.lingo.core.speech.Calibration
import app.lingo.core.speech.Habit
import app.lingo.core.speech.Habits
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

/**
 * Judges a list of recordings with the very code and files of the app and writes down everything
 * it said, so that tools/lab/habits.py can set the limits and count mistakes. Not part of the app.
 *
 * usage: java -Dlingo.assets=<assets> -cp "bench/&#42;" app.lingo.core.bench.Bench <phone model> <habits.json> <list.jsonl> <out.jsonl>
 */
object Bench {
    /** @param heard the text is what the recogniser wrote, as on a call, and goes through the same hands as there */
    @Serializable
    private class Item(val id: String, val wav: String, val text: String, val child: Boolean = false, val kind: String = "", val good: Boolean = false, val heard: Boolean = false)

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
        /** Which accepted way of saying the word was taken, when it was not the one of the dictionary. */
        val form: String? = null,
    )

    @Serializable
    private class Row(val id: String, val why: String? = null, val overall: Int? = null, val pronunciation: Int? = null, val fluency: Int? = null, val melody: Int? = null, val words: List<Word> = emptyList())

    private fun name(h: Habit) = "${h.sound}>${h.becomes ?: "-"}@${h.where}"
    private fun r3(v: Double) = (v * 1000).roundToInt() / 1000.0

    private fun wav(f: File): FloatArray {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        check(b.getShort(20).toInt() == 1 && b.getShort(22).toInt() == 1 && b.getInt(24) == 16000 && b.getShort(34).toInt() == 16) { "$f is not 16 kHz mono" }
        return FloatArray((b.capacity() - 44) / 2) { b.getShort(44 + it * 2) / 32768f }
    }

    private fun posteriors(env: OrtEnvironment, s: OrtSession, pcm: FloatArray): PhonePosteriors {
        val mean = pcm.average()
        val sd = sqrt(pcm.sumOf { (it - mean) * (it - mean) } / pcm.size + 1e-7)
        val x = FloatArray(pcm.size) { ((pcm[it] - mean) / sd).toFloat() }
        OnnxTensor.createTensor(env, FloatBuffer.wrap(x), longArrayOf(1, x.size.toLong())).use { t ->
            s.run(mapOf("audio" to t)).use { r ->
                val out = r[0] as OnnxTensor
                val shape = out.info.shape
                val raw = FloatArray((shape[1] * shape[2]).toInt())
                out.floatBuffer.get(raw)
                return PhonePosteriors.fold(raw, shape[2].toInt(), TestData.layout, 20.0)
            }
        }
    }

    private fun judge(item: Item, pcm: FloatArray, post: PhonePosteriors, assessor: PronunciationAssessor): Row {
        val slips = HashMap<Int, ArrayList<Triple<Habit, Double, FloatArray?>>>()
        val vowels = HashMap<Pair<Int, Boolean>, Double>()
        val witness = object : Witness {
            override fun slip(i: Int, habit: Habit, ratio: Double, ear: FloatArray?) {
                slips.getOrPut(i) { ArrayList() } += Triple(habit, ratio, ear)
            }

            override fun vowel(i: Int, before: Boolean, ratio: Double) {
                vowels[i to before] = ratio
            }
        }
        val pitch = PitchTracker.track(pcm)
        val text = if (item.heard) Decency.meant(item.text) else item.text
        val a = assessor.assess(text, pcm, post, pitch, isChild = item.child, ear = TestData.ear, witness = witness)
        val r = a.result as? SpeechAssessment.Assessed ?: return Row(item.id, why = (a.result as SpeechAssessment.NotAssessed).reason.name)
        val hard = assessor.assess(text, pcm, post, pitch, strictness = Strictness.ADVANCED, isChild = item.child, ear = TestData.ear).result as SpeechAssessment.Assessed
        val asked = if (item.kind == "native" || item.good) listOf(AccentTarget.AMERICAN, AccentTarget.BRITISH).map { t -> assessor.assess(text, pcm, post, pitch, accent = t, isChild = item.child, ear = TestData.ear).result as? SpeechAssessment.Assessed } else emptyList()
        val line = a.alignment!!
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
                word.sounds.withIndex().mapNotNull { (i, s) -> s.extraVowel?.let { "$i $it" } }.ifEmpty { null }, word.form?.name,
            )
        }
        return Row(item.id, overall = r.scores.overall, pronunciation = r.scores.pronunciation, fluency = r.scores.fluency, melody = r.scores.rhythmAndMelody, words = words)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val (model, habits, list, out) = args
        val json = Json { ignoreUnknownKeys = true }
        val env = OrtEnvironment.getEnvironment()
        val workers = Runtime.getRuntime().availableProcessors()
        val session = env.createSession(model, OrtSession.SessionOptions().apply { setIntraOpNumThreads(1); setInterOpNumThreads(1) })
        val assessor = PronunciationAssessor(TestData.lexicon, Calibration.parse(TestData.asset("calibration.json").readText()), Habits.parse(File(habits).readText()), "bench")
        checkNotNull(TestData.ear)
        val folder = File(list).absoluteFile.parentFile
        val items = File(list).readLines().filter { it.isNotBlank() }.map { json.decodeFromString<Item>(it) }
        val done = AtomicInteger()
        File(out).bufferedWriter().use { w ->
            val pool = Executors.newFixedThreadPool(workers)
            val jobs = items.map { item ->
                pool.submit {
                    val pcm = wav(File(folder, item.wav))
                    val row = json.encodeToString(judge(item, pcm, posteriors(env, session, pcm), assessor))
                    synchronized(w) { w.append(row).append('\n') }
                    done.incrementAndGet().let { if (it % 100 == 0) println("$it of ${items.size}") }
                }
            }
            jobs.forEach { it.get() }
            pool.shutdown()
            pool.awaitTermination(1, TimeUnit.MINUTES)
        }
        println("${items.size} recordings, ${Phone.COUNT} sounds")
    }
}
