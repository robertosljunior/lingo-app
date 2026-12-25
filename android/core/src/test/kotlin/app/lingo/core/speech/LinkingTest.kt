package app.lingo.core.speech

import app.lingo.core.TestData
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

/** The phone asks the network about the same places as the laboratory, and hears the same answer (tools/lab/links.py golden). */
class LinkingTest {
    @Serializable
    private class Case(val name: String, val phones: List<String>, val words: List<Int>, val lengths: List<Int>, val tones: List<Int>, val silence: Int, val spans: List<List<Int>>, val open: List<Double>)

    private val golden = Json.decodeFromString<List<Case>>(String(javaClass.getResourceAsStream("/speech/links.json")!!.readBytes()))

    private fun sound(c: Case): FloatArray {
        val x = ArrayList<Double>()
        repeat(3200) { x += 0.0 }
        c.lengths.zip(c.tones).forEachIndexed { i, (ms, f) ->
            if (i == 3) repeat(c.silence * 16) { x += 0.0 }
            for (n in 0 until ms * 16) x += if (f == 0) 0.0 else (1..19).sumOf { k -> sin(2 * PI * f * k * (n / 16000.0)) / k } * 0.1
        }
        repeat(3200) { x += 0.0 }
        var z = 7L + c.phones.size
        return FloatArray(x.size) {
            z = (z * 1103515245 + 12345) % (1L shl 31)
            (x[it] + (z / (1L shl 30).toDouble() - 1) * 4e-4).toFloat()
        }
    }

    private fun spans(c: Case) = c.spans.map { FrameSpan(it[0], it[1]) }

    @Test
    fun theAnswersAreThoseOfTheLaboratory() {
        val ear = TestData.links
        assumeTrue("the network is in the app and this computer can run it", ear != null)
        for (c in golden) {
            val at = Linking.boundaries(c.phones.map(Phone::valueOf), c.words.toIntArray(), spans(c))
            assertEquals("the first word has nobody before it", null, at[0])
            val got = ear!!.listen(sound(c), at.filterNotNull())
            assertEquals(c.name, c.open.size, got.size)
            for (k in got.indices) assertEquals("${c.name} $k", c.open[k], got[k].toDouble(), 0.01)
        }
    }

    @Test
    fun aSoundThatWasNotFoundSaysNothing() {
        val asked = ArrayList<Boundary>()
        val linking = Linking({ _, at -> asked += at; FloatArray(at.size) { floatArrayOf(-3f, 0f, 3f)[it] } }, """{"version": 3, "candidate": 1, "slow": 110, "joined": [-1.0, -4.0], "apart": [1.0, 4.0], "report": {}}""")
        val phones = "AY S IY Y UW T UW K AE N".split(' ').map(Phone::valueOf)
        val spans = listOf(FrameSpan(0, 3), FrameSpan(4, 6), FrameSpan(7, 9), FrameSpan(-1, -1), FrameSpan(12, 14), FrameSpan(15, 16), FrameSpan(17, 19), FrameSpan(20, 21), FrameSpan(22, 25), FrameSpan(26, 27))
        val got = linking.touches(FloatArray(16_000), phones, intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 4), spans)
        assertEquals(listOf(null, Touch.JOINED, null, Touch.UNSURE, Touch.APART), got)
        assertEquals("the middle of AY and of S, in steps of 5 ms", 8 to 22, asked[0].from to asked[0].to)
        assertEquals(Phone.AY to Phone.S, asked[0].last to asked[0].first)
        // The same sounds, each three times as long: what was a clear answer is none for somebody who speaks slowly.
        val slowly = spans.map { if (it.isEmpty) it else FrameSpan(it.start * 3, it.end * 3 + 2) }
        assertEquals(56.0, Linking.pace(spans), 0.01)
        assertEquals(168.0, Linking.pace(slowly), 0.01)
        assertEquals(listOf(null, Touch.UNSURE, null, Touch.UNSURE, Touch.UNSURE), linking.touches(FloatArray(48_000), phones, intArrayOf(0, 1, 1, 2, 2, 3, 3, 4, 4, 4), slowly))
    }

    /** "Yes." The network was once asked about nothing at all, and that is no question for it. */
    @Test
    fun aWordByItselfMeetsNobody() {
        val linking = Linking({ _, at -> check(at.isNotEmpty()) { "asked about nothing" }; FloatArray(at.size) }, """{"version": 3, "candidate": 1, "slow": 110, "joined": [-1.0, -4.0], "apart": [1.0, 4.0], "report": {}}""")
        val yes = "Y EH S".split(' ').map(Phone::valueOf)
        assertEquals(listOf(null), linking.touches(FloatArray(16_000), yes, intArrayOf(0, 0, 0), listOf(FrameSpan(5, 6), FrameSpan(8, 9), FrameSpan(12, 13))))
        assertEquals("nor two words of which one was not found", listOf(null, null), linking.touches(FloatArray(16_000), yes, intArrayOf(0, 0, 1), listOf(FrameSpan(5, 6), FrameSpan(8, 9), FrameSpan(-1, -1))))
    }

    /** Only an opportunity of the text with an answer of the sound says something about the learner. */
    @Test
    fun opportunitiesMeetWhatWasHeard() {
        fun word(w: String, at: Int, touch: Touch?) = WordResult(w, w.lowercase(), 90, emptyList(), "", 0, 0, at = at, touch = touch)
        val text = "Pick it up at the hotel."
        val a = SpeechAssessment.Assessed(
            text, Strictness.NORMAL,
            listOf(word("Pick", 0, null), word("it", 5, Touch.APART), word("up", 8, Touch.JOINED), word("at", 11, Touch.UNSURE), word("the", 14, Touch.APART), word("hotel", 18, Touch.JOINED)),
            SentenceScores(90, 90, 90, 90), FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.NATURAL), null, 1.0, "test",
        )
        val h = LinksHeard.of(ConnectedSpeech(TestData.lexicon), a)
        assertEquals("pick it", listOf("Pick" to "it"), h.apart.filter { it.word == 1 }.map { it.first to it.second })
        assertEquals("the sound could not tell about up and at", false, 3 in h.byWord)
        assertEquals("nothing links the and hotel", false, 5 in h.byWord)
        assertEquals(h.joined + h.apart.size, h.decided)
    }
}
