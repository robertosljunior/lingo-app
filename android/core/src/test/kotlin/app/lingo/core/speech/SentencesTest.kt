package app.lingo.core.speech

import org.junit.Assert.assertEquals
import org.junit.Test

class SentencesTest {
    @Test
    fun oneSentenceAtATime() {
        assertEquals(listOf("Well, hi!", "How are you?"), Sentences.of("Well, hi! How are you?"))
        assertEquals(listOf("It's 8:15.", "Really?!"), Sentences.of("It's 8:15. Really?!"))
        assertEquals(listOf("It costs 3.50.", "No, wait"), Sentences.of("It costs 3.50. No, wait"))
        assertEquals(listOf("So...", "yes."), Sentences.of("So... yes."))
        assertEquals(emptyList<String>(), Sentences.of("...!"))
        // A point that ends nothing: nobody breathes between "Mr." and "Smith".
        for (whole in listOf("Good morning, Mr. Smith.", "Dr. Lee and Mrs. Hall live in St. Louis.", "We open at 8 a.m. on Monday.", "It's room No. 5.", "Look at lingo.app today."))
            assertEquals(listOf(whole), Sentences.of(whole))
        assertEquals(listOf("It was 8 p.m.", "We left."), Sentences.of("It was 8 p.m. We left."))
        assertEquals(listOf("No.", "I'm fine."), Sentences.of("No. I'm fine."))
        assertEquals(listOf("I saw it.", "So did he!"), Sentences.of("I saw it. So did he!"))
    }
}
