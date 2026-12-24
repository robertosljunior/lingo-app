package app.lingo.core.speech

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TongueTest {
    // Two numbers: the first counts by its average, the second by how much it moves.
    private val t = Tongue.parse("""{"version": 1, "limit": 1.5, "bias": -0.5, "weights": [2.0, 0.0, 0.0, 3.0], "certainty": -2.0, "report": {"check portuguese": 0.95}}""")

    @Test
    fun oneCutThroughTheNumbers() {
        val still = floatArrayOf(5f, 5f, 5f, 5f)
        assertTrue(t.isPortuguese(floatArrayOf(1f, 2f, 1f, 2f) + still, 4, 0f))
        assertFalse("not sure enough", t.isPortuguese(floatArrayOf(1f, 1f, 1f, 1f) + still, 4, 0f))
        assertTrue("it moves as Portuguese does", t.isPortuguese(floatArrayOf(1f, 1f, 1f, 1f) + floatArrayOf(4f, 6f, 4f, 6f), 4, 0f))
        assertFalse("the words were clear, so they were English", t.isPortuguese(floatArrayOf(1f, 2f, 1f, 2f) + still, 4, 0.95f))
    }

    @Test(expected = IllegalArgumentException::class)
    fun numbersOfAnotherRecogniserMeanNothing() {
        t.isPortuguese(FloatArray(1024 * 4), 4, 0f)
    }
}
