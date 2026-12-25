package app.lingo.core.speech

import app.lingo.core.TestData
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Base64
import java.util.zip.GZIPInputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/** The second judge says here what it said in the laboratory, fits into the installer, and only counts (P1-06). */
class InnerHeadTest {
    private val rules = TestData.asset("inner/head.json").readText()

    /** What tools/lab/beside.py wrote down: some sounds of synthetic clips, with the numbers they were marked by and the mark. */
    @Serializable
    private class Marked(val head: List<Int>, val sounds: Int, val phone: List<Long>, val signs: String, val inner: String, val mark: List<Float>)

    private val marked by lazy { Json.decodeFromString(Marked.serializer(), GZIPInputStream(javaClass.getResourceAsStream("/speech/inner-head.json.gz")!!).readBytes().decodeToString()) }

    private fun bytes(s: String): ByteBuffer = ByteBuffer.wrap(Base64.getDecoder().decode(s)).order(ByteOrder.LITTLE_ENDIAN)

    @Test
    fun theSameMarksAsInTheLaboratory() {
        val net = TestData.head(TestData.asset("inner/head.onnx"))
        assumeTrue("this Java cannot run networks", net != null)
        val m = marked
        val wide = m.head.size * 1024
        val signs = bytes(m.signs).asFloatBuffer().let { b -> Array(m.sounds) { FloatArray(131).also(b::get) } }
        val inner = bytes(m.inner).asShortBuffer().let { b -> Array(m.sounds) { FloatArray(wide) { Clips.half(b.get().toInt() and 0xffff) } } }
        val marks = net!!.marks(inner, signs, m.phone.toLongArray())
        for (i in marks.indices) assertEquals("sound $i", m.mark[i], marks[i], 0.002f)
        assertTrue("some sounds of the clips are better than others", m.mark.max() - m.mark.min() > 0.5f)
    }

    @Test
    fun itFitsIntoTheInstallerAndBelongsToTheNetworkThatIsDownloaded() {
        val files = TestData.asset("inner").walk().filter { it.isFile }.toList()
        assertTrue("${files.sumOf { it.length() }} bytes", files.sumOf { it.length() } < 5_000_000)
        val sum = Json.parseToJsonElement(TestData.asset("models.json").readText()).jsonObject.getValue("packs").jsonArray.flatMap { it.jsonObject.getValue("files").jsonArray }.map { it.jsonObject }
            .single { it.getValue("path").jsonPrimitive.content == "phones/phone-en.int8.onnx" }.getValue("sha256").jsonPrimitive.content
        val text = GZIPInputStream(TestData.asset("inner/phone-en.int8.slim").inputStream()).use { it.readBytes() }.toString(Charsets.ISO_8859_1)
        assertEquals(sum, Regex("slim_of..([0-9a-f]{64})").find(text)?.groupValues?.get(1))
        for (l in InnerHead({ _, _, _ -> FloatArray(0) }, rules).layers) assertTrue("it tells what layer $l hears", "inner_$l" in text)
    }

    /** "Hearing" with the vowel of "sit" is English, and the one that decides says so. Asked whether it hears better, the other is not asked about that. */
    @Test
    fun whatIsExcusedIsExcusedByBoth() {
        fun both(arpa: String): List<SideBySide.Both> {
            val a = Spoken(arpa).assessed("She is hearing it.")
            val head = InnerHead({ inner, _, _ -> FloatArray(inner.size) }, rules)  // whatever it hears is wrong
            return head.beside(a, head.layers.map { Inside(FloatArray(a.alignment!!.spans.maxOf { it.end } * 1024 + 1024), 1024) }, isChild = false).filter { it.family == "snd.ih_iy" }
        }
        val said = both("SH IY | IH Z | HH IY R IH NG | IH T")
        val other = both("SH IY | IH Z | HH IH R IH NG | IH T")
        assertEquals("she, is, hea-ring, it", 5, said.count { it.new })
        assertEquals("the vowel before the R is excused", 4, other.count { it.new })
        assertTrue("and by the judge as well", other.none { it.today })
    }

    /** One sentence, and a net that calls every third sound wrong: only difficulties in which it won are compared, each sound once. */
    @Test
    fun onlyWhereItWonAndOnlyNumbers() {
        assumeTrue("this Java cannot run networks", TestData.ear != null)
        val a = Clips.judge().assess(Clips.expected.getValue("think_bad"), Clips.pcm("think_bad"), Clips.posteriors("think_bad"), ear = TestData.ear)
        val line = a.alignment!!
        val frames = line.spans.maxOf { it.end } + 1
        val head = InnerHead({ inner, _, _ -> FloatArray(inner.size) { if (it % 3 == 0) 0f else 2f } }, rules)
        val inside = head.layers.map { Inside(FloatArray(frames * 1024), 1024) }
        assertEquals(line.sounds.size, head.marks(a, inside).size)
        val both = head.beside(a, inside, isChild = false)
        assertTrue(both.isNotEmpty() && both.all { it.family in head.families })
        val n = (SideBySide() + both) + both
        assertEquals(2 * both.size, n.sounds)
        assertEquals(100.0 * both.count { it.today == it.new } / both.size, n.agree!!, 1e-9)
        assertEquals(n, SideBySide.read(n.write()))
        for (w in SpokenText.words(Clips.expected.getValue("think_bad"))) assertFalse("$w was said, and is nobody's business", w.length > 3 && w in n.write())
        assertNull(SideBySide.read("half a fi").agree)
        assertTrue("without what the layers heard there is nothing to say", InnerHead({ _, _, _ -> error("nobody asked") }, rules).beside(a, emptyList(), false).isEmpty())
    }
}
