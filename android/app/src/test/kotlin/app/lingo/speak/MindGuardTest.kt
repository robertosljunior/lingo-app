package app.lingo.speak

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.lingo.speak.talk.MindGuard
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MindGuardTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val day = 24 * 3600_000L

    @Before
    fun clean() {
        context.getSharedPreferences("mind-guard", Context.MODE_PRIVATE).edit().clear().commit()
    }

    /** The app closes with the model working and is opened again at [now]. */
    private fun fall(now: Long): MindGuard {
        MindGuard(context).enter()
        return MindGuard(context).also { it.review("ANR", emptyList(), now) }
    }

    private fun open(now: Long) = MindGuard(context).also { it.review(null, emptyList(), now) }

    @Test
    fun anOldFallIsForgivenOnce() {
        open(0)
        assertEquals(1, fall(day).falls)
        assertEquals("too soon", 1, open(7 * day).falls)
        assertEquals("a quiet week", 0, open(9 * day).falls)
        assertEquals("it fell again", 1, fall(10 * day).falls)
        assertEquals("not a second time", 1, open(60 * day).falls)
    }

    @Test
    fun twoFallsLeaveTheGraphicsChipForGood() {
        open(0)
        fall(day)
        val g = fall(2 * day)
        assertTrue(g.cpuOnly && g.allowed)
        assertTrue("time does not mend a chip", open(90 * day).cpuOnly)
        assertFalse(fall(91 * day).allowed)
    }

    @Test
    fun aFallOfAnOlderVersionStartsItsWeekNow() {
        context.getSharedPreferences("mind-guard", Context.MODE_PRIVATE).edit().putInt("falls", 1).commit()
        assertEquals(1, open(100 * day).falls)
        assertEquals(1, open(106 * day).falls)
        assertEquals(0, open(108 * day).falls)
    }

    @Test
    fun closedBehindOthersIsNobodysFault() {
        fun closed(how: String, unseen: Boolean): Int {
            clean()
            open(0)
            MindGuard(context).enter()
            return MindGuard(context).also { it.review(how, emptyList(), day, unseen) }.falls
        }
        assertEquals("phones close the largest app that waits", 0, closed("falta de memória", unseen = true))
        assertEquals(0, closed("encerrado por sinal", unseen = true))
        assertEquals("in front of the learner it counts", 1, closed("falta de memória", unseen = false))
        assertEquals("a crash counts, seen or not", 1, closed("falha nativa", unseen = true))
    }
}
