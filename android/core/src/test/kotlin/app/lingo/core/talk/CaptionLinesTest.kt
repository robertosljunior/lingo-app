package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.scenario.Join
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whose words stand where on a call, and that "mm-hmm" takes nothing away from anybody (P2-06). */
class CaptionLinesTest {
    private val two = listOf("Marcus", "Zoe")
    private val three = listOf("Marcus", "Zoe", "Aoife")
    private fun said(vararg s: Pair<String, String>, join: Join = Join.AFTER) = s.map { (who, text) -> Caption(who, text, Aside.of(text, join)) }
    private fun CaptionLines.texts() = lines.map { it?.text }

    @Test
    fun aFewWordsAtTheSameTimeAreAside() {
        for (t in listOf("Mm-hmm.", "Yes!", "Right, right.", "Oh, really?", "Aww.")) assertTrue(t, Aside.of(t, Join.AFTER))
        for (t in listOf("No way!", "That was one time!", "Me?", "Why not?", "Not so loud!")) {
            assertTrue(t, Aside.of(t, Join.WITH) && Aside.of(t, Join.OVER))
            assertFalse("by itself it is a turn: $t", Aside.of(t, Join.AFTER))
        }
        // Somebody wants an answer, or has something to tell.
        for (t in listOf("Is it a dog?", "What about you, Ana?", "I was going to say that!", "But what about the weekend?")) assertFalse(t, Aside.of(t, Join.OVER))
    }

    @Test
    fun everybodyHasOneLineAndKeepsIt() {
        assertEquals(listOf(null, null) to null, CaptionLines.of(emptyList(), two).let { it.lines to it.main })
        val a = CaptionLines.of(said("Zoe" to "I waited three hours!"), two)
        assertEquals(listOf(null, "I waited three hours!") to 1, a.texts() to a.main)
        val b = CaptionLines.of(said("Zoe" to "I waited three hours!", "Marcus" to "Three hours is nothing. I once waited eleven."), two)
        assertEquals("Zoe is still where she was", listOf("Three hours is nothing. I once waited eleven.", "I waited three hours!") to 0, b.texts() to b.main)
        val c = CaptionLines.of(said("Marcus" to "Who is there?", "Zoe" to "It is only me.", "Marcus" to "Come in, then."), three)
        assertEquals(listOf("Come in, then.", "It is only me.", null) to 0, c.texts() to c.main)
    }

    /** "Let's start with one store." "Mm-hmm." "We can compare costs." is one thing that Marcus says. */
    @Test
    fun anAsideTakesNeitherTheFloorNorTheText() {
        val all = said("Marcus" to "Let's start with one store.", "Zoe" to "Mm-hmm.", "Marcus" to "We can compare costs before we expand.")
        val before = CaptionLines.of(all.take(1), two)
        val during = CaptionLines.of(all.take(2), two)
        assertEquals(before.main to before.holder, during.main to during.holder)
        assertEquals("Mm-hmm.", during.lines[1]!!.text)
        val after = CaptionLines.of(all, two)
        assertEquals(0, after.main)
        assertEquals("Let's start with one store. We can compare costs before we expand.", after.holder!!.text)
        assertEquals("Mm-hmm.", after.lines[1]!!.text)
    }

    @Test
    fun aQuestionIsNeverAside() {
        val f = CaptionLines.of(said("Marcus" to "I like the small one.") + Caption("Zoe", "And you, Ana?", Aside.of("And you, Ana?", Join.OVER)), two)
        assertEquals("Zoe", f.holder!!.who)
    }

    /** Before anybody has the floor, "wow!" is all there is to read. */
    @Test
    fun anAsideAloneCanBeRead() {
        val f = CaptionLines.of(said("Zoe" to "Wow!"), two)
        assertEquals(1, f.main)
        assertEquals("Wow!", f.holder!!.text)
        assertNull(f.lines[0])
        assertEquals("then somebody tells something", 0, CaptionLines.of(said("Zoe" to "Wow!", "Marcus" to "I know. It is beautiful."), two).main)
    }

    /** In the written scenes: the last thing that is asked before the learner's turn is always the one in large letters. */
    @Test
    fun theLearnerAlwaysSeesWhatIsAsked() {
        var questions = 0
        var asides = 0
        for (scene in TestData.groups.scenes) for (beat in scene.beats) {
            val lines = beat.lines.filter { it.who in 'A'..'C' && it.text.isNotEmpty() }
            val said = ArrayList<Caption>()
            for (l in lines) Caption("${l.who}", l.text, Aside.of(l.text, l.join)).let { c ->
                val before = said.lastOrNull()
                if (before?.who == c.who) said[said.lastIndex] = Caption(c.who, before.text + " " + c.text, before.aside && c.aside) else said += c
            }
            asides += said.count { it.aside }
            val f = CaptionLines.of(said, listOf("A", "B", "C"))
            val asked = lines.lastOrNull { "{name}" in it.text && '?' in it.text } ?: continue
            questions++
            if (lines.last() === asked) assertEquals("${scene.situation.id}: ${asked.text}", "${asked.who}", f.holder!!.who)
        }
        println("$questions questions to the learner, $asides asides")
        assertTrue(questions > 40 && asides > 40)
    }
}
