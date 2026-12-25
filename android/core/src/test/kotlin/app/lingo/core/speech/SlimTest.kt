package app.lingo.core.speech

import app.lingo.core.TestData
import java.util.zip.GZIPInputStream
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SlimTest {
    /** A small file says where in the large one each weight begins: with another version of it the app would hear noise. */
    @Test
    fun everySmallFileBelongsToTheLargeOneThatIsDownloaded() {
        val sums = Json.parseToJsonElement(TestData.asset("models.json").readText()).jsonObject.getValue("packs").jsonArray.flatMap { it.jsonObject.getValue("files").jsonArray }.map { it.jsonObject }
            .associate { it.getValue("path").jsonPrimitive.content to it.getValue("sha256").jsonPrimitive.content }
        val root = TestData.asset("slim")
        val small = root.walk().filter { it.isFile }.toList()
        // The last one stands on its own: it took the place of a large file, see tools/lab/slim_pocket.py.
        assertEquals(setOf("ears/encoder.int8.slim", "phones/phone-en.int8.slim", "voices/pocket/lm_main.int8.slim", "voices/pocket/people.slim", "new-voices/flow_lm.slim", "new-voices/mimi_decoder.slim"), small.map { it.relativeTo(root).invariantSeparatorsPath }.toSet())
        for (f in small.filter { it.name != "people.slim" }) {
            val path = f.relativeTo(root).invariantSeparatorsPath.replace(".slim", ".onnx")
            val text = GZIPInputStream(f.inputStream()).use { it.readBytes() }.toString(Charsets.ISO_8859_1)
            val of = Regex("slim_of..([0-9a-f]{64})").find(text)?.groupValues?.get(1)
            assertEquals(path, sums.getValue(path), of)
            assertTrue("$path does not look for its large file", path.substringAfterLast('/') in text)
        }
    }
}
