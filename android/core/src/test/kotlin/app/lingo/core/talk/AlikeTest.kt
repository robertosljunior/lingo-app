package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.scenario.PlayerContext
import app.lingo.core.scenario.Repair
import app.lingo.core.scenario.ScenarioFactory
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AlikeTest {
    private fun doubt(text: String, unsure: String, sure: Float = .5f) = Alike.doubt(text, text.split(' ').map { if (it.trim('.', ',') == unsure) sure else .95f })

    @Test
    fun peopleAskWhenANumberMayBeAnother() {
        val d = doubt("I need thirteen chairs for the party.", "thirteen")!!
        assertEquals("Sorry, thirteen or thirty?", d.question)
        assertEquals("I need thirty chairs for the party.", d.settled("Thirty, please."))
        assertEquals("I need thirteen chairs for the party.", d.settled("Thirteen. One three."))
        assertEquals("I need thirty chairs for the party.", d.settled("three zero"))
        assertNull("this answers something else", d.settled("Yes, for the party."))
        assertEquals("neither of the two", "I need forty chairs for the party.", d.settled("No, forty."))
        assertEquals("I need forty five chairs for the party.", d.settled("Sorry, I said forty five."))
        assertNull(d.settled("The first one."))
        assertNull(d.settled("thirteen or thirty, I don't know"))
    }

    @Test
    fun digitsStayDigits() {
        val d = doubt("It costs 50 dollars.", "50")!!
        assertEquals("Sorry, fifteen or fifty?", d.question)
        assertEquals("It costs 15 dollars.", d.settled("Fifteen."))
        assertEquals("It costs 15 dollars.", d.settled("15"))
        assertEquals("It costs 50 dollars.", d.settled("no, fifty"))
    }

    @Test
    fun nobodyAsksWithoutADoubt() {
        assertNull("the recogniser was sure", doubt("I need thirteen chairs", "thirteen", .97f))
        assertNull("twelve has no double", doubt("I need twelve chairs", "twelve"))
        assertNull("another word was unclear", doubt("I need thirteen chairs", "chairs"))
        assertNull("nobody knows which word was unclear", Alike.doubt("I need thirteen chairs", listOf(.2f)))
        assertNotNull(doubt("Ninety people came", "Ninety"))
    }

    /** 61. "I want two. Actually, just one": the last word is the one that counts. */
    @Test
    fun whatWasTakenBackIsNotHeard() {
        assertEquals("just one.", Repair.last("I want two. Actually, just one."))
        assertEquals("two nights", Repair.last("A week. No, wait, two nights"))
        assertEquals("the green one, please.", Repair.last("The blue one, sorry, I mean the green one, please."))
        assertEquals("three", Repair.last("Two coffees, make that three"))
        for (kept in listOf("The blue one is actually nice.", "I have to wait for my son", "Two, please.", "I like what you mean", "Actually.")) assertEquals(kept, Repair.last(kept))
        val s = TestData.book.situations.first { it.title == "Check-in no hotel" }
        fun reply(said: String) = GuidedTalk(ScenarioFactory(TestData.book, Random(1)).cast(s, PlayerContext(2.0, false), null), "Ana", Random(5), TestData.book.talk(s.id), meaning = TestData.meaning).run {
            answer("Yes, I have a booking.")
            answer(said).text
        }
        assertTrue(reply("A week. Actually, just one night."), "whole week" !in reply("A week. Actually, just one night.") && "Just one night?" in reply("A week. Actually, just one night."))
        assertTrue("whole week" in reply("I'm staying for a week."))
    }
}
