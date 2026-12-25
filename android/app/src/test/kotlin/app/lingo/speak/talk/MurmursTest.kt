package app.lingo.speak.talk

import app.lingo.core.floor.Act
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The list of the short sounds comes from the laboratory, and may know more kinds than the app: that ends no call. */
class MurmursTest {
    @Test
    fun whatTheAppHasNoUseForIsLeftOut() {
        val rows = Murmurs.read(
            listOf(
                "tom\tLISTEN\ttom-listen-1\t320\tMm-hmm.", "tom\tLAUGH\ttom-laugh-1\t700\tHa ha!", "tom\tCHEER\ttom-cheer-1\t380\tYes!",
                // No rule has a place for these three yet.
                "tom\tSURPRISE\ttom-surprise-1\t400\tOh!", "tom\tDOUBT\ttom-doubt-1\t400\tHmm.", "tom\tSUPPORT\ttom-support-1\t900\tAww.",
                "", "tom", "tom\tLISTEN", "tom\tLISTEN\ttom-listen-2\tlong\tRight.", "tom\tLISTEN\ttom-listen-3\t0\tRight.",
            ),
        )
        assertEquals(listOf(Act.LISTEN, Act.LAUGH, Act.CHEER), rows.map { it.sound.act })
        assertEquals(listOf("Mm-hmm.", "Ha ha!", "Yes!"), rows.map { it.says })
        assertTrue(Murmurs.read(emptyList()).isEmpty())
    }
}
