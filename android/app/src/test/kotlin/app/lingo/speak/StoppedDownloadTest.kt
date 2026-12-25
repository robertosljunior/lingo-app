package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import app.lingo.speak.models.PackState
import app.lingo.speak.speech.Engines
import app.lingo.speak.ui.NewVoices
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** A download that stopped says why, also in the options: the button alone looks as if nobody had ever asked for it. */
@RunWith(RobolectricTestRunner::class)
class StoppedDownloadTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    @Test
    fun theNewVoicesSayWhyTheyDidNotCome() {
        everythingIsHere()
        val ana = runBlocking { newProfile() }
        var asked = 0
        ui.show { NewVoices(ana) { asked++ } }
        val button = ui.onNode(hasText("Baixar para comparar", substring = true) and hasClickAction())
        button.assertIsDisplayed()
        for (r in PackState.Reason.entries) assertFalse("nobody has asked for them yet: ${r.message}", seen(r.message))
        for (r in PackState.Reason.entries) {
            ui.runOnIdle { packIs(Engines.NEW_VOICES, PackState.Failed(r, 1, 2)) }
            ui.waitForIdle()
            assertTrue("$r: ${r.message}", seen(r.message))
            button.assertIsDisplayed()
        }
        button.performClick()
        assertEquals(1, asked)
        ui.runOnIdle { packIs(Engines.NEW_VOICES, PackState.Downloading(1, 2)) }
        ui.waitForIdle()
        assertTrue("on its way again, and the old reason is gone", seen("Baixando.") && PackState.Reason.entries.none { seen(it.message) })
    }
}
