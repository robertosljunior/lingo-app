package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import app.lingo.core.speech.SideBySide
import app.lingo.speak.ui.FailuresScreen
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The judge that stands beside the one that decides (P1-06): off until somebody asks for it, and nothing that a learner has is changed by it. */
@RunWith(RobolectricTestRunner::class)
class SecondJudgeTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun itIsOffUntilSomebodyTurnsItOn() = runBlocking {
        assertFalse(kit.settings.secondJudge.first())
        assertNull(kit.settings.sideBySide.first().agree)
        assertTrue("nothing about it in the notes either", "segundo juiz" !in kit.summary().lowercase())
    }

    /** Where the record is sent from, and not among the options of whoever learns. */
    @Test
    fun itIsTurnedOnWhereTheRecordIs() {
        ui.show { FailuresScreen { } }
        ui.onNodeWithText("Comparar dois juízes dos sons").performScrollTo().assertIsOff().performClick()
        ui.waitUntil(10_000) { runBlocking { kit.settings.secondJudge.first() } }
        ui.onNodeWithText("Comparar dois juízes dos sons").assertIsOn().performClick()
        ui.waitUntil(10_000) { runBlocking { !kit.settings.secondJudge.first() } }
    }

    @Test
    fun itCountsAndTouchesNothingElse() = runBlocking {
        val ana = newProfile()
        val call = pretendCall(ana, kit.knowledge.situations.situations.first().id, "olivia", "And then?" to Said("I think that my sister works here.", 60, setOf("think")))
        suspend fun hers() = listOf(kit.dao.session(call), kit.dao.turns(call), kit.dao.allEvidence(ana.id), kit.dao.skills(ana.id), kit.dao.allReviews(ana.id), kit.dao.allModules(ana.id), kit.dao.daysNow(ana.id), kit.dao.profileNow(ana.id)).toString()
        val before = hers()
        kit.settings.setSecondJudge(true)
        kit.settings.compared(listOf(SideBySide.Both("snd.th", today = true, new = false), SideBySide.Both("snd.th", today = false, new = false)))
        kit.settings.compared(listOf(SideBySide.Both("snd.ih_iy", today = false, new = true)))
        val n = kit.settings.sideBySide.first()
        assertEquals(3, n.sounds)
        assertEquals(mapOf("snd.th" to listOf(0, 1, 0, 1), "snd.ih_iy" to listOf(0, 0, 1, 0)), n.counts)
        withTimeout(10_000) { while ("Segundo juiz: 3 sons" !in kit.summary()) delay(20) }
        assertEquals("not a line of what she has", before, hers())
        kit.settings.setSecondJudge(false)
    }
}
