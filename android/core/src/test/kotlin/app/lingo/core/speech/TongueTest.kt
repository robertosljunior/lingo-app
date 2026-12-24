package app.lingo.core.speech

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TongueTest {
    private val t = Tongue.parse("""{"version": 1, "limit": 1.5, "bias": -0.5, "weights": [2.0, -1.0, 0.0], "report": {"check portuguese": 0.95}}""")

    @Test
    fun oneCutThroughTheNumbers() {
        assertTrue(t.isPortuguese(floatArrayOf(1.5f, 0.5f, 9f)))
        assertFalse("not sure enough", t.isPortuguese(floatArrayOf(1f, 0f, 9f)))
        assertFalse(t.isPortuguese(floatArrayOf(-1f, 1f, 9f)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun numbersOfAnotherRecogniserMeanNothing() {
        t.isPortuguese(FloatArray(1024))
    }
}
