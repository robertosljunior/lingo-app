package app.lingo.core.speech

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** Where a voice that speaks slowly takes a breath (P0-04). */
class PhrasingTest {
    @Test
    fun betweenTwoIdeasAndNowhereElse() {
        for ((plain, paused) in listOf(
            "My cousin is getting married on Saturday and I have nothing to wear." to "My cousin is getting married on Saturday, and I have nothing to wear.",
            "What would you do if you were me?" to "What would you do, if you were me?",
            // The little word goes with what it begins.
            "Does it hurt when you move or when you eat?" to "Does it hurt, when you move, or when you eat?",
            "He's great at maths but shy when he has to speak." to "He's great at maths, but shy, when he has to speak.",
            // Each sentence by itself, and only the one that is long.
            "Thank you. Let me offer you a drink while you wait. It's warm." to "Thank you. Let me offer you a drink, while you wait. It's warm.",
        )) assertEquals(paused, Phrasing.paused(plain))
        for (same in listOf(
            "I stayed because it rained.", "I would like some bread and butter for breakfast, please.", "One more question, and then you have to guess.", "I think I know, but I'm not sure what it is.", "", "8:15",
            // "Pick it up" stays in one piece, and so does the verb with its little word.
            "Can you pick it up and put it on the table?",
        )) assertSame(same, Phrasing.paused(same))
    }

    /** The words are never touched: whoever reads the screen reads what is said. */
    @Test
    fun onlyCommasAreAdded() {
        var some = 0
        for (s in TestData.bank.sentences) {
            val p = Phrasing.paused(s.english)
            if (p == s.english) continue
            some++
            assertEquals(s.english.replace(",", ""), p.replace(",", ""))
            // "10,000" has a comma of its own.
            if (p.any(Char::isDigit)) continue
            assertTrue("$p: never two marks together", !Regex("[,.;:!?],|,[^ ]").containsMatchIn(p))
            for (piece in p.split(',')) assertTrue("$p: every piece has words", ConnectedSpeech.word.containsMatchIn(piece))
        }
        println("$some of ${TestData.bank.sentences.size} sentences have a place to breathe that is not written")
        assertTrue(some > 100)
    }
}
