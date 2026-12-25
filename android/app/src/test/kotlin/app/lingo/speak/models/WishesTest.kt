package app.lingo.speak.models

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

/** Several things are asked for, one after the other, and one of them is taken back. */
class WishesTest {
    @Test
    fun takingOneBackLeavesTheOthers() = runTest {
        var over = 0
        val came = ArrayList<String>()
        val w = Wishes(this) { over++ }
        w.add(listOf("mind")) { delay(1000); came += "mind" }
        w.add(listOf("qwen")) { delay(1000); came += "qwen" }
        delay(100)
        assertEquals(setOf("mind", "qwen"), w.asked)
        w.stop(setOf("qwen"))
        assertEquals("the large one goes on", setOf("mind"), w.asked)
        assertEquals(0, over)
        delay(2000)
        assertEquals(listOf("mind"), came)
        assertEquals("told once, when nothing is left", 1, over)
        assertEquals(emptySet<String>(), w.asked)
    }

    @Test
    fun whatHasComeStillCountsWhileTheOthersCome() = runTest {
        var over = 0
        val w = Wishes(this) { over++ }
        w.add(listOf("ears")) { delay(100) }
        w.add(listOf("voices", "phones")) { delay(500) }
        delay(200)
        assertEquals("the number on the screen does not go back", setOf("ears", "voices", "phones"), w.asked)
        w.stop()
        assertEquals(1, over)
        delay(1000)
        assertEquals("and nothing goes on in secret", 1, over)
    }
}
