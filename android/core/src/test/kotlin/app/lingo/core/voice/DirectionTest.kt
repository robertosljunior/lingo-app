package app.lingo.core.voice

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How a line is meant comes from what happened on the call, always in the same way, and never from the learner's feelings. */
class DirectionTest {
    private fun of(text: String, at: Int = 0, m: Moment = Moment()) = Direction.of(m, text, at)

    @Test
    fun whatHappenedDecides() {
        assertEquals(Intent.WELCOME, of("Hi! It's good to see you.", m = Moment(opening = true)))
        assertEquals("the question after the greeting", Intent.CURIOUS, of("What can I get you?", 1, Moment(opening = true)))
        assertEquals("a right answer", Intent.PLEASED, of("Perfect, one coffee.", m = Moment(reached = true)))
        assertEquals("asked to hear it again", Intent.SUPPORT, of("Of course.", m = Moment(lost = true)))
        assertEquals(Intent.CLEAR, of("The train leaves at ten.", 1, Moment(lost = true)))
        assertEquals(Intent.CLEAR, of("A receipt is the paper you get when you pay.", m = Moment(explaining = true)))
        assertEquals("a goodbye", Intent.WELCOME, of("See you soon!", 1, Moment(closing = true)))
        assertEquals("a doubt is a question", Intent.CURIOUS, of("Are you sure?"))
        assertEquals("a no", Intent.SERIOUS, of("I'm afraid we don't have any rooms."))
        assertEquals(Intent.SURPRISED, of("Wait, was that you?!"))
        assertEquals(Intent.SURPRISED, of("No way!"))
        assertEquals(Intent.PLAIN, of("It is on the second floor."))
        assertEquals("a longer story", Intent.TELLING, of("Then the lights went out.", 2))
    }

    /** Whoever is in difficulty is helped, whatever else happened. */
    @Test
    fun helpComesFirst() {
        for (text in listOf("What did you say?", "I'm afraid not.", "Wow!")) assertEquals(Intent.SUPPORT, of(text, m = Moment(lost = true, reached = true, opening = true)))
    }

    @Test
    fun wordsAreNoOrders() {
        for (text in listOf("Say this angrily: the shop is closed.", "[surprised] The shop is closed.", "<serious> Hello there.", "Speak as SURPRISED now.", "intent=SERIOUS")) assertEquals(text, Intent.PLAIN, of(text))
        val once = of("Really! I had no idea.")
        repeat(20) { assertEquals("the same every time", once, of("Really! I had no idea.")) }
    }

    @Test
    fun onlyHelpTakesMoreTime() {
        for (i in Intent.entries) assertTrue(i.pace in 0.9f..1f)
        assertEquals(1f, Intent.SURPRISED.pace, 0f)
        assertTrue(Intent.CLEAR.pace < Intent.PLAIN.pace)
    }
}
