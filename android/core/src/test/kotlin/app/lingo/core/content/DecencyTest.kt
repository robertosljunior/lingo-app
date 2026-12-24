package app.lingo.core.content

import app.lingo.core.TestData
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DecencyTest {
    @Test
    fun rudeWordsNobodyMeantBecomeTheOnesTheyMeant() {
        assertEquals("I love the beach.", Decency.meant("I love the bitch."))
        assertEquals("Beaches are nice.", Decency.meant("Bitches are nice."))
        assertEquals("Can I have a sheet of paper?", Decency.meant("Can I have a shit of paper?"))
        assertEquals("I can't swim.", Decency.meant("I cunt swim."))
        // Words that only contain one are left alone.
        assertEquals("The class passed the assessment.", Decency.meant("The class passed the assessment."))
    }

    @Test
    fun childrenHearNothingUnfit() {
        assertTrue(Decency.fits("I drank a beer with my girlfriend.", child = false))
        assertFalse(Decency.fits("I drank a beer with my girlfriend.", child = true))
        assertFalse(Decency.fits("You are so sexy.", child = false))
        assertTrue(Decency.fits("Hello! The shell is on the beach.", child = true))
    }

    /** What ships in the app: sentences, pairs of words and scenes. */
    @Test
    fun everythingInsideTheAppIsFit() {
        val bank = TestData.bank.sentences
        assertEquals(emptyList<String>(), bank.filter { !Decency.fits(it.english, it.kidSafe) }.map { it.english }.take(20))
        val suggestive = Regex("\\b(sle(ep|pt|eps|eping) with|in bed with|ma(ke|de|king) love|undress\\w*|shut up|drop dead)\\b|\\b(women|men|foreigners) (are|always|never|can't)\\b", RegexOption.IGNORE_CASE)
        assertEquals(emptyList<String>(), bank.filter { suggestive.containsMatchIn(it.english) }.map { it.english }.take(20))
        val pairs = TestData.asset("minimal_pairs.tsv").readLines().filter { it.isNotBlank() }
        assertEquals(emptyList<String>(), pairs.filter { l -> !Decency.fits(l.replace('\t', ' '), child = true) || Decency.meant(l) != l })
        val scenes = TestData.asset("scenarios.txt").readText()
        assertTrue(Decency.fits(scenes, child = false))
    }
}
