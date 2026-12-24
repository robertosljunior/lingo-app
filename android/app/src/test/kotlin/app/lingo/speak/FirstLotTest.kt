package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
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
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.ui.LessonScreen
import app.lingo.speak.ui.ReviewScreen
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** From the finger on the screen to the row in the database. */
@RunWith(RobolectricTestRunner::class)
class FirstLotTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    private fun wait(text: String) = ui.waitUntil(20_000) { ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
    private fun speak() {
        ui.waitUntil(20_000) { ui.onAllNodes(hasContentDescription("Falar")).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
    }

    @Test
    fun silenceAndNoiseLeaveAReviewAsItWas() = runBlocking {
        kit.senses = PretendSenses(kit, Said("", why = NotAssessedReason.NOISY), Said("I went home early", 88))
        kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.FIX, text = "I went home early.", said = "I go home early", skillId = "grm.past", stability = 3.7, difficulty = 5.0, last = 1000, due = 2000, reviews = 1)))
        val before = kit.dao.allReviews(ana.id).single()
        ui.show { ReviewScreen(ana, rememberNavController()) }

        wait("Você disse assim um dia")
        speak()
        wait("Tinha barulho demais em volta")
        ui.onNodeWithText("Seguir").performClick()
        wait("continua na fila")
        ui.shot("revisao-sem-nota")
        assertEquals(before, kit.dao.allReviews(ana.id).single())
        assertTrue("nothing was learned from noise", kit.dao.allEvidence(ana.id).isEmpty())
        assertEquals("no points either", 0, kit.dao.daysNow(ana.id).sumOf { it.xp })
    }

    @Test
    fun aValidTryCountsOnce() = runBlocking {
        kit.senses = PretendSenses(kit, Said("I went home early", 88))
        kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.FIX, text = "I went home early.", said = "I go home early", skillId = "grm.past", stability = 3.7, difficulty = 5.0, last = 1000, due = 2000, reviews = 1)))
        ui.show { ReviewScreen(ana, rememberNavController()) }
        wait("Você disse assim um dia")
        speak()
        wait("Quer tentar de novo?")
        ui.onNodeWithText("Seguir").performClick()
        wait("Tudo em dia")
        ui.waitUntil(20_000) { runBlocking { kit.dao.daysNow(ana.id).isNotEmpty() } }
        val r = kit.dao.allReviews(ana.id).single()
        assertEquals(2, r.reviews)
        assertTrue(r.due > System.currentTimeMillis())
    }

    private fun lesson(vararg steps: Step) = LearningModule("grm.sva-1", "grm.sva", "O verbo segue a pessoa", "teste", emptyList(), steps.toList(), 2, 1).also {
        runBlocking { kit.dao.upsert(ModuleRow(it.id, ana.id, it.skillId, Json.encodeToString(LearningModule.serializer(), it), 1)) }
    }

    private val gap = Step(StepKind.GAP, "She works here every single day.", hint = "(work)", options = listOf("She ____ here every single day."), answer = "works", sentenceId = 7)

    @Test
    fun aGoodAccentDoesNotFillTheGap() = runBlocking {
        kit.senses = PretendSenses(kit, Said("She work here every single day", 95, cut = setOf("works")), Said("She works here every single day", 80))
        val m = lesson(gap)
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Complete falando")
        speak()
        wait("Ouvi “work” no lugar de “works”")
        ui.shot("lacuna-errada")
        ui.onNodeWithText("Seguir").performClick()
        // The same sentence comes back, and says what was missing.
        wait("Faltou “works”")
        speak()
        wait("Forma certa: “works”")
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.module(m.id)!!.doneAt > 0 } }
        val e = kit.dao.allEvidence(ana.id).filter { it.skillId == "grm.sva" }
        assertEquals(listOf(0.0, 1.0), e.map { it.outcome })
        assertEquals(listOf(7), kit.dao.seen(ana.id))
    }

    @Test
    fun whenTheEarsDisagreeTheLearnerDecides() = runBlocking {
        // The words say "work", the sounds say "works".
        kit.senses = PretendSenses(kit, Said("She work here every single day", 95))
        val m = lesson(gap)
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Complete falando")
        speak()
        wait("Fiquei na dúvida")
        ui.shot("lacuna-duvida")
        // The sentence above also has a "works" that can be tapped.
        ui.onNode(hasText("works") and hasClickAction() and !hasContentDescription("de 100", substring = true)).performClick()
        wait("Forma certa: “works”")
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.module(m.id)!!.doneAt > 0 } }
        val e = kit.dao.allEvidence(ana.id).single { it.skillId == "grm.sva" }
        assertEquals(1.0, e.outcome, 0.0)
        assertTrue("a word given counts less than a word heard", e.weight < 0.6)
    }

    @Test
    fun recordingTenTimesIsOneOccasion() = runBlocking {
        val said = List(10) { Said("I think about it", 92) }
        val senses = PretendSenses(kit, *said.toTypedArray())
        kit.senses = senses
        // A sentence that goes well may be followed by the same one linked, by chance; this kind of step never is.
        val m = lesson(Step(StepKind.SHADOW, "I think about it.", sentenceId = 9))
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Imite a melodia")
        repeat(10) { i ->
            speak()
            // The words of the try before are still on the screen for a moment: count, do not only read.
            ui.waitUntil(20_000) { senses.judged == i + 1 }
            ui.waitForIdle()
            wait("Quer tentar de novo?")
        }
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.module(m.id)!!.doneAt > 0 } }
        val th = kit.dao.allEvidence(ana.id).filter { it.skillId == "snd.th" }
        assertEquals("the first and the last", 2, th.size)
        assertTrue("${th.map { it.weight }}", th.sumOf { it.weight } < 0.35 * 1.5)
    }
}
