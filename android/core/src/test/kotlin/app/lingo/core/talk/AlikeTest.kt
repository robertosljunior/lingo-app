package app.lingo.core.talk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
}
