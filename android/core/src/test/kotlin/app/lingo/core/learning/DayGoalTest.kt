package app.lingo.core.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The goal of a day, what was remembered, and what comes next (P2-07). */
class DayGoalTest {
    @Test
    fun theGoalIsCountedInTheLearnersOwnVoice() {
        assertEquals(listOf(2, 4, 8, 12), listOf(5, 10, 20, 30).map(DayGoal::speakingMinutes))
        assertEquals("a goal nobody can reach by silence", 1, DayGoal.speakingMinutes(1))
        val spoken = mapOf(100L to 240_000L, 99L to 239_999L, 94L to 300_000L, 93L to 999_999L, 101L to 999_999L)
        assertEquals("today and six days ago; one second less, a week ago and tomorrow do not count", 2, DayGoal.reached(spoken, 10, 100))
        assertEquals(0, DayGoal.reached(emptyMap(), 10, 100))
    }

    @Test
    fun onlyWhatWasRememberedIsToldAsRemembered() {
        assertTrue(CameBack("a", 72).remembered && !CameBack("a", 71).remembered)
        val all = listOf(CameBack("yesterday", 95, 1), CameBack("a month", 80, 30), CameBack("forgotten", 40, 60), CameBack("a week", 90, 7), CameBack("a month", 90, 30))
        assertEquals("after the longest time first, and each once", listOf("a month", "a week"), CameBack.best(all).map { it.text })
        assertTrue(CameBack.best(listOf(CameBack("forgotten", 40, 60))).isEmpty())
        assertFalse(CameBack("never judged", 0).remembered)
    }

    @Test
    fun whatComesNextIsTheNextDayWithSomethingOnIt() {
        assertNull(Coming.of(emptyList()))
        assertEquals(Coming(101, 2, "first"), Coming.of(listOf(101L to "first", 101L to "second", 104L to "third")))
        assertEquals(Coming(104, 1, "only"), Coming.of(listOf(104L to "only")))
    }
}
