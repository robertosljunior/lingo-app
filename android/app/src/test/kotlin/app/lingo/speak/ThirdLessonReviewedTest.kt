package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.speech.NotAssessedReason
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.ui.LessonScreen
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the third independent review found in a lesson. */
@RunWith(RobolectricTestRunner::class)
class ThirdLessonReviewedTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }

    /** One sentence of this [kind] in a noisy place, and "Seguir". What is on the screen then? */
    private fun afterNoise(kind: StepKind, title: String) {
        val s = kit.knowledge.sentences.sentences.first { it.words in 5..7 }
        val steps = listOf(Step(kind, s.english, translation = s.portuguese, hint = "Comece com…", sentenceId = s.id), Step(StepKind.LEARN, "This is the idea of the lesson."))
        val m = LearningModule("snd.th-8", "snd.th", "Som", "teste", emptyList(), steps, 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
        kit.senses = PretendSenses(kit, Said(s.english, why = NotAssessedReason.NOISY), Said(s.english, 95))
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait(title)
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("Tinha barulho demais em volta.")
        ui.waitForIdle()
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { seen("Pular") || seen("Entendi") }
        ui.waitForIdle()
    }

    /** "Silence, noise and skipping say nothing about remembering", and yet a bus that passes is taken for forgetting. */
    @Test
    fun noiseIsNotForgetting() {
        afterNoise(StepKind.RECALL, "Como se diz?")
        assertTrue("nobody asks for it again, and the lesson has gone on", seen("Como se diz?") && !seen("Entendi"))
    }

    /** Control: a sentence that is there to be read is asked for once more after the same noise. */
    @Test
    fun controlASentenceToReadIsAskedForAgain() {
        afterNoise(StepKind.SAY_SENTENCE, "Diga a frase")
        assertTrue(seen("Diga a frase") && !seen("Entendi"))
    }
}
