package app.lingo.core.learning

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class WeekReviewTest {
    private val day = 86_400_000L
    private val now = 1_800_000_000_000L
    private fun seen(skill: String, daysAgo: Int, outcome: Double, n: Int = 1, said: String? = null, better: String? = null, sentence: String? = null, setting: Setting = Setting.CONVERSATION) =
        List(n) { Evidence(skill, outcome, 0.9, setting, now - daysAgo * day - 1000 - it, said, better, sentence) }

    @Test
    fun whatWentWrongAndComesOutWellNow() {
        val w = WeekReview.of(seen("snd.th", 12, 0.0, 6) + seen("snd.th", 20, 1.0, 4) + seen("snd.th", 1, 1.0, 4, "think", sentence = "I think so.") + seen("snd.th", 3, 1.0, 4), now)
        val b = w.better.single()
        assertEquals("snd.th", b.skill.id)
        assertEquals(0.4, b.before, 0.01)
        assertEquals(1.0, b.now, 0.01)
        assertEquals("I think so.", b.example)
        assertTrue(w.again.isEmpty())
    }

    @Test
    fun whatCameBackOnTwoDays() {
        val w = WeekReview.of(seen("grm.article", 1, 0.0, 2, "I am teacher", "I am a teacher") + seen("grm.article", 4, 0.0, 2, "I have car", "I have a car"), now)
        val a = w.again.single()
        assertEquals(4 to 2, a.slips to a.days)
        assertEquals("the newest example", "I am a teacher", a.better)
        assertTrue(w.better.isEmpty())
    }

    /** A bad afternoon is not a habit, a good one is not a victory, and listening says nothing about speaking. */
    @Test
    fun littleProvesNothing() {
        assertTrue(WeekReview.of(seen("snd.th", 1, 0.0, 9), now).again.isEmpty())
        assertTrue(WeekReview.of(seen("snd.th", 12, 0.0, 2) + seen("snd.th", 1, 1.0, 9) + seen("snd.th", 2, 1.0, 2), now).better.isEmpty())
        assertTrue(WeekReview.of(seen("snd.th", 12, 0.0, 9) + seen("snd.th", 1, 1.0, 9), now).better.isEmpty())
        val heard = seen("snd.th", 1, 0.0, 5, setting = Setting.LISTENING) + seen("snd.th", 2, 0.0, 5, setting = Setting.LISTENING)
        assertTrue(WeekReview.of(heard, now).again.isEmpty())
        assertTrue(WeekReview.of(emptyList(), now).let { it.better.isEmpty() && it.again.isEmpty() })
    }

    @Test
    fun nothingIsWonAndLostAtOnce() {
        val w = WeekReview.of(seen("snd.th", 12, 0.0, 8) + seen("snd.th", 1, 1.0, 9) + seen("snd.th", 3, 0.0, 2) + seen("snd.th", 1, 0.0, 2), now)
        assertEquals(1, w.better.size)
        assertTrue(w.again.isEmpty())
    }

    /** Choosing between two sounds ten times proves an ear, not a mouth. */
    @Test
    fun hearingIsNotSaying() {
        val slips = seen("snd.ih_iy", 5, 0.0, 6)
        val heard = seen("snd.ih_iy", 1, 1.0, 10, setting = Setting.LISTENING)
        fun model(e: List<Evidence>) = LearnerModel().apply { addAll(e) }
        assertEquals(model(slips)["snd.ih_iy"].mastery, model(slips + heard)["snd.ih_iy"].mastery, 1e-9)
        assertEquals("snd.ih_iy", model(slips + heard).needs(now).first().skill.id)
        val both = EarAndMouth.of(slips + heard)
        assertEquals(1.0, both.ear!!, 1e-9)
        assertEquals(0.0, both.talking!!, 1e-9)
        assertEquals("nobody read it aloud", null, both.reading)
        // What only works while reading has not arrived in the talk yet.
        val read = EarAndMouth.of(slips + seen("snd.ih_iy", 1, 1.0, 6, setting = Setting.READING))
        assertEquals(1.0 to 0.0, read.reading to read.talking)
        assertEquals("three times is luck", null, EarAndMouth.of(heard.take(3)).ear)
    }
}
