package app.lingo.core.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import java.io.File
import java.nio.FloatBuffer
import java.util.zip.GZIPInputStream
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The little network that stands where the ear of Pocket was: it is asked for a number and answers with how somebody speaks (P3-08). */
class MoodTableTest {
    @Test
    fun everyMoodIsSomebodyAndNoneIsLikeAnother() {
        val env = OrtEnvironment.getEnvironment()
        val bytes = GZIPInputStream(File("../app/src/main/assets/slim/voices/pocket/people.slim").inputStream()).readBytes()
        env.createSession(bytes).use { s ->
            fun ask(i: Int): FloatArray = OnnxTensor.createTensor(env, FloatBuffer.wrap(floatArrayOf(i.toFloat())), longArrayOf(1, 1, 1)).use { t ->
                s.run(mapOf("audio" to t)).use { r ->
                    val out = r.get(0) as OnnxTensor
                    assertEquals("person $i", listOf(1L, 125L, 1024L), out.info.shape.toList())
                    out.floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) }
                }
            }
            val all = (0 until 10).map(::ask)
            for ((i, a) in all.withIndex()) {
                assertTrue("$i", a.all { it.isFinite() } && a.any { abs(it) > 0.1f })
                for (j in 0 until i) assertTrue("$i and $j are the same recording", a.indices.count { abs(a[it] - all[j][it]) > 0.05f } > a.size / 4)
            }
        }
    }
}
