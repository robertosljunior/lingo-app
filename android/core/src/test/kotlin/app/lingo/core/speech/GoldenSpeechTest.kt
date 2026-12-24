package app.lingo.core.speech

import app.lingo.core.TestData
import app.lingo.core.learning.SoundDiagnosis
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs

/**
 * The phone must give the same numbers as the laboratory where the scorer was measured. The clips
 * are synthetic speech written by tools/lab/make_fixtures.py, some with typical Brazilian slips.
 */
class GoldenSpeechTest {
    @Serializable
    private class Clip(
        val name: String, val spoken: String, val expected: String, val frames: Int, val vocab: Int, val phones: List<String>, val canonical: Double, val sub: List<Double>, @SerialName("del") val deletion: List<Double>,
        val ins: List<Double>, val spans: List<List<Int>>, val f0: List<Double>, val db: List<Double>, val phoneScores: List<Double>, val wordScores: List<Double>, val sentenceFeatures: List<Double>, val sentence: Map<String, Double>,
        val freeGapPerSound: Double, val words: List<kotlinx.serialization.json.JsonArray>, val ear: List<Double>,
    )

    private fun bytes(name: String) = javaClass.getResourceAsStream("/speech/$name")!!.readBytes()
    private val clips = Json { ignoreUnknownKeys = true }.decodeFromString<List<Clip>>(String(bytes("clips.json")))
    private val calibration = Calibration.parse(TestData.asset("calibration.json").readText())
    private val habits = Habits.parse(TestData.asset("habits.json").readText())

    private fun half(h: Int): Float {
        val s = if (h and 0x8000 != 0) -1f else 1f
        val e = h shr 10 and 0x1f
        val m = h and 0x3ff
        return s * if (e == 0) m / 1024f * 6.1035156E-5f else (1 + m / 1024f) * Math.scalb(1f, e - 15)
    }

    private fun posteriors(c: Clip): PhonePosteriors {
        val b = ByteBuffer.wrap(bytes("${c.name}.logp")).order(ByteOrder.LITTLE_ENDIAN).asShortBuffer()
        return PhonePosteriors.fold(FloatArray(b.remaining()) { half(b.get(it).toInt() and 0xffff) }, c.vocab, TestData.layout, 20.0)
    }

    private fun pcm(c: Clip): FloatArray {
        val b = ByteBuffer.wrap(bytes("${c.name}.wav")).order(ByteOrder.LITTLE_ENDIAN)
        return FloatArray((b.capacity() - 44) / 2) { b.getShort(44 + it * 2) / 32768f }
    }

    @Test
    fun likelihoodRatiosAndTimingMatchTheLaboratory() {
        for (c in clips) {
            val post = posteriors(c)
            assertEquals(c.frames, post.frames)
            val seq = IntArray(c.phones.size) { Phone.valueOf(c.phones[it]).ordinal }
            val r = CtcScorer.score(post, seq)!!
            assertEquals(c.name, c.canonical, r.canonicalLogLik, 2e-3)
            for (i in seq.indices) {
                for (q in 0 until Phone.COUNT) assertEquals("${c.name} sub $i $q", c.sub[i * Phone.COUNT + q], maxOf(r.sub(i, q), -60.0), 2e-3)
                assertEquals("${c.name} del $i", c.deletion[i], maxOf(r.deletion[i], -60.0), 2e-3)
            }
            for (i in 0..seq.size) for (k in Phone.INSERTABLE.indices) assertEquals(c.ins[i * Phone.INSERTABLE.size + k], maxOf(r.ins(i, k), -60.0), 2e-3)
            assertEquals(c.name, c.spans, CtcScorer.align(post, seq)!!.map { listOf(it.start, it.end) })
        }
    }

    @Test
    fun pitchAndLoudnessMatchTheLaboratory() {
        for (c in clips) {
            val t = PitchTracker.track(pcm(c))
            assertEquals(c.name, c.f0.size, t.size)
            val off = c.f0.indices.count { abs(c.f0[it] - t.f0[it]) > 0.6 }
            assertTrue("${c.name}: $off of ${t.size} frames differ", off <= t.size / 100)
            for (i in c.db.indices) assertEquals(c.db[i], t.db[i].toDouble(), 0.05)
        }
    }

    @Test
    fun marksMatchTheLaboratory() {
        for (c in clips) {
            val post = posteriors(c)
            val seq = IntArray(c.phones.size) { Phone.valueOf(c.phones[it]).ordinal }
            val wordOf = c.words.flatMapIndexed { i, w -> List(w[1].toString().toInt()) { i } }.toIntArray()
            val r = CtcScorer.score(post, seq)!!
            val spans = CtcScorer.align(post, seq)!!
            val heard = c.ear.chunked(Phone.COUNT) { v -> FloatArray(v.size) { v[it].toFloat() } }.toTypedArray()
            val rows = ScoringFeatures.phoneRows(r, spans, post, seq, wordOf).let { if (calibration.phone.inputs > ScoringFeatures.PHONE_INPUTS) ScoringFeatures.withEar(it, heard, spans, seq, wordOf) else it }
            val scores = rows.map { calibration.phone.run(it).coerceIn(0.0, 2.0) }
            c.phoneScores.forEachIndexed { i, v -> assertEquals("${c.name} ${c.phones[i]} $i", v, scores[i], 0.004) }
            val words = c.words.indices.map { w ->
                val idx = seq.indices.filter { wordOf[it] == w }
                calibration.word.run(ScoringFeatures.word(idx.map { scores[it] }, idx.map { ScoringFeatures.doubtOf(rows[it]) }, scores.average())).coerceIn(0.0, 10.0)
            }
            c.wordScores.forEachIndexed { i, v -> assertEquals("${c.name} word $i", v, words[i], 0.02) }
            val x = ScoringFeatures.sentence(scores, words, r.canonicalLogLik / post.frames, ScoringFeatures.timing(spans, seq, wordOf, post.frames, PitchTracker.track(pcm(c))))
            assertEquals(c.sentenceFeatures.size, x.size)
            c.sentenceFeatures.forEachIndexed { i, v -> assertEquals("${c.name} feature $i", v, x[i].toDouble(), 0.03 + abs(v) * 0.01) }
            assertEquals(c.name, c.sentence.getValue("overall"), calibration.utterance.overall.run(x), 0.06)
        }
    }

    @Test
    fun theSecondEarHearsTheSameAsInTheLaboratory() {
        assumeTrue("needs a newer Java for Windows", TestData.ear != null)
        for (c in clips) {
            val heard = TestData.ear!!.listen(SecondEar.windows(pcm(c), c.spans.map { FrameSpan(it[0], it[1]) }))
            assertEquals(c.ear.size, heard.sumOf { it.size })
            for (i in heard.indices) for (q in 0 until Phone.COUNT) assertEquals("${c.name} ${c.phones[i]} $i ${Phone.entries[q]}", c.ear[i * Phone.COUNT + q], heard[i][q].toDouble(), 0.02)
        }
    }

    private fun assess(name: String, strictness: Strictness = Strictness.NORMAL): SpeechAssessment {
        val c = clips.first { it.name == name }
        return PronunciationAssessor(TestData.lexicon, calibration, habits, "test").assess(c.expected, pcm(c), posteriors(c), strictness = strictness, ear = TestData.ear).result
    }

    private fun describe(name: String, s: Strictness = Strictness.NORMAL): SpeechAssessment.Assessed {
        val a = assess(name, s) as SpeechAssessment.Assessed
        println("$name ${s.name}: ${a.scores} " + a.words.joinToString(" ") { w -> "${w.written}:${w.score}" + SoundDiagnosis.issues(w).joinToString("") { "[${it.skill.id}${if (it.sound.certain) "!" else ""}]" } })
        return a
    }

    @Test
    fun brazilianSlipsAreHeardAndGoodSpeechIsLeftAlone() {
        assumeTrue("needs a newer Java for Windows", TestData.ear != null)
        val good = describe("think_good")
        val bad = describe("think_bad")
        assertTrue(good.scores.pronunciation > bad.scores.pronunciation + 8)
        val skills = bad.words.flatMap(SoundDiagnosis::issues).map { it.skill.id }
        assertTrue("$skills", "snd.th" in skills)
        assertTrue(good.words.flatMap(SoundDiagnosis::issues).size <= 1)

        val school = describe("school_good")
        val eschool = describe("school_bad")
        assertTrue("extra vowels", eschool.words.flatMap { it.sounds }.count { it.extraVowel != null } >= 1)
        assertTrue(school.words.flatMap { it.sounds }.none { it.extraVowel != null })
        describe("question")
        // The strict mode can only be equal or harder.
        assertTrue(describe("think_good", Strictness.ADVANCED).scores.overall <= good.scores.overall)
    }

    @Test
    fun anotherSentenceIsNotGraded() {
        assertEquals(SpeechAssessment.NotAssessed(NotAssessedReason.DIFFERENT_TEXT), assess("other_text"))
        val silence = PronunciationAssessor(TestData.lexicon, calibration, habits, "test").assess("Hello", FloatArray(16000), PhonePosteriors(FloatArray(50 * Phone.COUNT), FloatArray(50), 20.0)).result
        assertTrue(silence is SpeechAssessment.NotAssessed)
    }
}
