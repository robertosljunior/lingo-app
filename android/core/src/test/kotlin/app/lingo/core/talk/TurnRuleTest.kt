package app.lingo.core.talk

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TurnRuleTest {
    // As the laboratory writes it: melody, full stop, comma, dangling word, preposition, how many words, constant.
    private val rule = TurnRule("""{"version": 1, "melody": [0.5, 0.0], "both": [0.35, 1.4, -0.9, -2.5, -0.7, 0.4, -0.5], "high": 0.8, "quick": 0.6, "low": 0.25, "slow": 1.8, "report": {}}""")

    @Test
    fun whoSoundsFinishedIsAnsweredSooner() {
        assertEquals(0.6, rule.stretch(0.99f), 0.0)
        assertEquals("the words cannot take that back", 0.6, rule.stretch(0.99f, "I went to the"), 0.0)
        assertEquals("nothing is known yet", 1.0, rule.stretch(0.3f), 0.0)
    }

    @Test
    fun whoIsLookingForAWordGetsTime() {
        assertEquals(1.8, rule.stretch(0.1f, "Yesterday I went to the"), 0.0)
        assertEquals(1.0, rule.stretch(0.5f, "Yesterday I went to the beach."), 0.0)
    }

    /** The same answers as dangling() in tools/lab/turns.py. */
    @Test
    fun someWordsCannotBeTheLast() {
        for (s in listOf("I went to the", "and I", "to work and", "because um", "She is a", "my brother is")) assertTrue(s, TurnRule.dangling(s.split(' ').takeLast(3)))
        for (s in listOf("Where are you from?", "Yes, I am.", "I don't know who they are", "My name is Ana.", "I like it.", "")) assertFalse(s, TurnRule.dangling(s.split(' ').takeLast(3)))
    }

    @Test(expected = IllegalArgumentException::class)
    fun numbersOfAnotherLaboratoryMeanNothing() {
        TurnRule("""{"version": 1, "melody": [0.5], "both": [1.0], "high": 0.8, "quick": 0.6, "low": 0.25, "slow": 1.8}""")
    }
}
