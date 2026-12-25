package app.lingo.speak.ui

import androidx.compose.ui.unit.dp
import org.junit.Assert.assertTrue
import org.junit.Test

/** The faces of a group are nice to look at, but the sentence that has to be answered comes first. */
class GroupScreenTest {
    // As in Theme.kt: captions 31 sp a line and a little smaller in groups, the small texts 18, the labels 19.
    private fun lines(screen: Int, letters: Float, people: Int): Float {
        val line = (31 * 0.88f * letters).dp
        val (small, label) = (18 * letters).dp to (19 * letters).dp
        val faces = tableHeight(screen.dp, people, line, small, label)
        return (screen.dp - faces - 384.dp - small * 2 - label) / line
    }

    @Test
    fun aSentenceFitsUnderTheFaces() {
        for (people in 2..3) {
            // One for each person, and two more for whoever has the floor.
            for (screen in 780..1000 step 20) assertTrue("$screen dp", lines(screen, 1f, people) >= people + 1.99f)
            // The owner's phone: large letters.
            for (screen in 840..1000 step 20) assertTrue("$screen dp with large letters", lines(screen, 1.35f, people) >= 3.99f)
            assertTrue("the largest letters", lines(914, 1.7f, people) >= 3f)
        }
    }

    @Test
    fun thereIsStillAFaceToTalkTo() {
        for (screen in 640..1000 step 40) for (letters in listOf(1f, 1.35f, 1.7f)) {
            val faces = tableHeight(screen.dp, 2, (31 * 0.88f * letters).dp, (18 * letters).dp, (19 * letters).dp)
            assertTrue("$faces of $screen", faces >= screen.dp * 0.24f && faces <= screen.dp * 0.43f)
        }
    }
}
