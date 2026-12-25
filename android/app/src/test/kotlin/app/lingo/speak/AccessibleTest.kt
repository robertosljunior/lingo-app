package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.scenario.Scenario
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.ui.AboutScreen
import app.lingo.speak.ui.FailuresScreen
import app.lingo.speak.ui.HomeScreen
import app.lingo.speak.ui.LessonScreen
import app.lingo.speak.ui.ModelsScreen
import app.lingo.speak.ui.OptionsScreen
import app.lingo.speak.ui.PracticeScreen
import app.lingo.speak.ui.ProgressScreen
import app.lingo.speak.ui.Report
import app.lingo.speak.ui.ReportScreen
import app.lingo.speak.ui.ReviewScreen
import app.lingo.speak.ui.SkillScreen
import app.lingo.speak.ui.TalkScreen
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 89. Whoever listens to the screen instead of looking at it has to know what every button does, and a finger has to find it. */
@RunWith(RobolectricTestRunner::class)
class AccessibleTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    private fun name(n: SemanticsNode): String = listOfNotNull(
        n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" "), n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text },
        n.config.getOrNull(SemanticsProperties.EditableText)?.text, n.config.getOrNull(SemanticsProperties.ToggleableState)?.let { "switch" },
    ).joinToString(" ").trim()

    /** @param shows something that is there when the screen is ready */
    private fun check(what: String, shows: String, buttons: Boolean = true, screen: @Composable () -> Unit) {
        ui.show(content = screen)
        look(what, shows, buttons)
    }

    private fun look(what: String, shows: String, buttons: Boolean = true) {
        ui.waitUntil(20_000) { ui.onAllNodes(hasText(shows, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        val density = ui.density.density
        val nodes = ui.onAllNodes(hasClickAction()).fetchSemanticsNodes()
        assertEquals("$what has buttons", buttons, nodes.isNotEmpty())
        assertEquals("$what: buttons without a name", emptyList<String>(), nodes.filter { name(it).isEmpty() }.map { it.boundsInRoot.toString() })
        // What is scrolled out of the window is cut, and measured when it is seen.
        val small = nodes.filter { n -> n.size.height > 0 && n.size.width > 0 && minOf(n.touchBoundsInRoot.height, n.touchBoundsInRoot.width).let { it > 1 && it / density < 40 } && n.boundsInRoot.height >= n.size.height - 1 }
        assertEquals("$what: too small for a finger", emptyList<String>(), small.map { "${name(it)} ${(it.touchBoundsInRoot.width / density).toInt()}x${(it.touchBoundsInRoot.height / density).toInt()} dp" })
    }

    @Test fun home() = check("home", "falando hoje") { HomeScreen(ana, rememberNavController()) }

    @Test fun talk() = check("talk", "Quem você quer ouvir?") { TalkScreen(ana, rememberNavController()) }

    @Test fun practice() = check("practice", "Praticar") { PracticeScreen(ana, rememberNavController()) }

    // Before the first call there is nothing to open there.
    @Test fun progress() = check("progress", "Progresso", buttons = false) { ProgressScreen(ana, rememberNavController()) }

    @Test fun options() = check("options", "Quem está falando?") { OptionsScreen(ana, rememberNavController()) }

    @Test fun models() = check("models", "Ouvido") { ModelsScreen { } }

    @Test fun about() = check("about", "Lingo") { AboutScreen { } }

    @Test fun failures() = check("failures", "Registro de falhas") { FailuresScreen { } }

    @Test fun skill() = check("skill", "Começar uma aula") { SkillScreen(ana, "snd.th", rememberNavController()) }

    @Test
    fun lesson() {
        val m = LearningModule("snd.th-1", "snd.th", "Som", "teste", emptyList(), listOf(Step(StepKind.SAY_SENTENCE, "Can you pick it up for me?")), 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
        check("lesson", "Diga a frase") { LessonScreen(ana, m.id, rememberNavController()) }
        // The arcs are named, or they would be read as nothing.
        ui.waitUntil(5_000) { ui.onAllNodes(androidx.compose.ui.test.hasContentDescription("Ligue as palavras", substring = true)).fetchSemanticsNodes().isNotEmpty() }
    }

    @Test
    fun review() {
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.FIX, text = "I went home early.", said = "I go home early yesterday", due = 1))) }
        check("review", "I go home early yesterday") { ReviewScreen(ana, rememberNavController()) }
    }

    /** What waits on the first screen (P2-03). */
    @Test
    fun whatWaits() {
        val m = LearningModule("snd.th-1", "snd.th", "O TH de “think”", "teste", emptyList(), List(3) { Step(StepKind.SAY_SENTENCE, "Can you pick it up for me?") }, 2, 1)
        runBlocking {
            kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), System.currentTimeMillis(), nextStep = 1))
            kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = "I went home early.", due = 1)))
        }
        check("home with something waiting", "Continuar a aula") { HomeScreen(ana, rememberNavController()) }
    }

    /** One hint, the piece to hear, and the way on (P2-04). */
    @Test
    fun hint() {
        val m = LearningModule("snd.th-1", "snd.th", "Som", "teste", emptyList(), listOf(Step(StepKind.SAY_SENTENCE, "Can you pick it up for me before six?")), 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
        kit.senses = PretendSenses(kit, Said("Can you pick it up for me before six", 93, alone = setOf("it")))
        check("lesson", "Diga a frase") { LessonScreen(ana, m.id, rememberNavController()) }
        ui.onNodeWithContentDescription("Falar").performClick()
        look("a hint", "saíram separadas")
    }

    @Test
    fun report() {
        val id = runBlocking {
            val id = kit.study.startCall(ana, Scenario(kit.knowledge.situations.situations.first { it.title == "No café" }, "olivia", opener = "Hi!"))
            kit.study.addTurn(id, 0, false, "Hi! What can I get for you?")
            kit.study.addTurn(id, 1, true, "I would like a coffee, please.")
            kit.study.finishCall(ana, id, listOf(true, false, false))
            id
        }
        check("report", "O que você disse") { ReportScreen(ana, Report(id), rememberNavController()) }
    }
}
