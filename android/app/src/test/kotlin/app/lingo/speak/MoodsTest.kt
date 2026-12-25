package app.lingo.speak

import app.lingo.core.people.People
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Intent
import app.lingo.core.voice.Kept
import app.lingo.core.voice.Line
import app.lingo.speak.speech.Throat
import app.lingo.speak.speech.Voices
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Two people can be glad, surprised or welcoming with their voice (P3-08); nobody else pretends to. */
class MoodsTest {
    @Test
    fun everyMoodHasItsOwnPlaceInTheTable() {
        val some = Voices.CAST.filterValues { it is Throat.Recording }.mapValues { it.value as Throat.Recording }
        assertEquals(setOf("grace", "marcus"), some.keys)
        // As tools/lab/slim_pocket.py wrote them: the two of every day, then the moods of one and of the other.
        assertEquals(listOf(0, 1), some.values.map { it.number })
        assertEquals((2..9).toList(), some.values.flatMap { it.moods.values.map { m -> m.number } })
        for (t in some.values) assertEquals(listOf(Intent.WELCOME, Intent.PLEASED, Intent.GLAD, Intent.SURPRISED), t.moods.keys.toList())
    }

    @Test
    fun whoCannotShowAMoodSaysItPlainlyAndTheSoundIsKeptOnce() {
        for (p in People.all) {
            val a = Voices.ability(p.id)
            val plain = Kept.name(Line(p.id, "I love that plan."), a)
            val glad = Kept.name(Line(p.id, "I love that plan.", intent = Intent.GLAD), a)
            if (a.engine == Engine.POCKET) assertNotEquals("two sounds of ${p.name}", plain, glad) else assertEquals("${p.name} has one way", plain, glad)
            // Quiet moods went the wrong way in the laboratory, so nobody has them.
            assertTrue(p.id, a.intents.none { it in listOf(Intent.SUPPORT, Intent.SERIOUS, Intent.CLEAR) })
            assertEquals(plain, Kept.name(Line(p.id, "I love that plan.", intent = Intent.SERIOUS), a))
        }
    }
}
