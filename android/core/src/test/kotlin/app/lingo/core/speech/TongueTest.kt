package app.lingo.core.speech

import app.lingo.core.TestData
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.double
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TongueTest {
    private fun sound(vararg loud: Float) = FloatArray(1280 * loud.size) { (if (it % 2 == 0) 1 else -1) * loud[it / 1280] }

    /** Silence before and after a short answer weighed as much as the answer itself. */
    @Test
    fun onlyTheMomentsWithAVoiceCount() {
        // Two numbers over four moments; the first and the last are silent.
        val heard = floatArrayOf(9f, 1f, 3f, 9f, -5f, 4f, 4f, 7f)
        assertArrayEquals(floatArrayOf(2f, 4f, 1f, 0f), Tongue.numbers(heard, 4, sound(.001f, .5f, .4f, .002f)), 1e-5f)
        // The recogniser may hear one moment more than there is sound.
        assertArrayEquals(floatArrayOf(2f, 4f, 1f, 0f), Tongue.numbers(heard, 4, sound(.001f, .5f, .4f)), 1e-5f)
        assertArrayEquals("nothing but silence is not a crash", floatArrayOf(5.5f, 2.5f), Tongue.numbers(heard, 4, FloatArray(1280 * 4)).copyOf(2), 1e-5f)
    }

    @Test
    fun theLimitDecides() {
        var seen = 0
        val t = Tongue({ seen = it.size; it[0] - it.last() }, """{"version": 3, "limit": 1.5, "least": 0.16, "report": {"check portuguese": 0.95}}""")
        val heard = floatArrayOf(2f, 2f, 0f, 0f)
        assertTrue(t.isPortuguese(heard, 2, sound(.5f, .5f), 0.2f))
        assertEquals("average and spread of two numbers, and the certainty", 5, seen)
        assertFalse("the words were clear, so they were English", t.isPortuguese(heard, 2, sound(.5f, .5f), 0.95f))
        assertFalse(t.isPortuguese(FloatArray(0), 0, FloatArray(0), 0f))
    }

    @Test
    fun aVeryShortAnswerIsNotJudged() {
        var asked = 0
        val t = Tongue({ asked++; 9f }, """{"version": 3, "limit": 1.5, "least": 0.24}""")
        val heard = FloatArray(8)
        assertFalse(t.isPortuguese(heard, 4, sound(.001f, .5f, .5f, .001f), 0f))
        assertEquals(0, asked)
        // A pause in the middle belongs to what was said.
        assertTrue(t.isPortuguese(heard, 4, sound(.001f, .5f, .001f, .5f), 0f))
    }

    /** Its limit comes from the seventh exam, with people who were in none before: nine of ten found, at most one in a hundred taken for it by mistake. */
    @Test
    fun theNetworkInTheAppIsTheOneThatPassedItsExam() {
        val written = TestData.asset("tongue.json").readText()
        Tongue({ 0f }, written)
        val d = Json.parseToJsonElement(written).jsonObject
        assertEquals(2.0, d.getValue("least").jsonPrimitive.double, 0.0)
        val report = d.getValue("report").jsonObject.mapValues { it.value.jsonPrimitive.double }
        val judged = report.filterKeys { !it.startsWith("fit") }
        assertTrue("$judged", judged.count { it.key.startsWith("judge") } == 4)
        for ((who, share) in judged) assertTrue("$who $share", if ("portuguese" in who) share >= 0.9 else share <= 0.01)
    }

    @Test(expected = IllegalArgumentException::class)
    fun numbersOfAnotherLaboratoryMeanNothing() {
        Tongue({ 1f }, """{"version": 2, "limit": 1.5, "least": 2.0}""")
    }
}
