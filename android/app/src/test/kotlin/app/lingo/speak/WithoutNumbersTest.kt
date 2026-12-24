package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.ui.LessonScreen
import app.lingo.speak.ui.LocalNumbers
import app.lingo.speak.ui.ProgressScreen
import app.lingo.speak.ui.Report
import app.lingo.speak.ui.ReportScreen
import app.lingo.speak.ui.Shell
import app.lingo.speak.ui.OptionsScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 54. Whoever looks after a child may turn the numbers off: then every mark is a word, on every screen. */
@RunWith(RobolectricTestRunner::class)
class WithoutNumbersTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var leo: Profile

    @Before
    fun someone() {
        allowMicrophone()
        leo = runBlocking { newProfile("Leo", child = true) }
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }

    /** Everything that can be read or heard on the screen. */
    private fun all(): List<String> = ui.onAllNodes(isRoot(), useUnmergedTree = true).fetchSemanticsNodes().flatMap { root ->
        fun below(n: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> = listOf(n) + n.children.flatMap(::below)
        below(root).flatMap { n -> n.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } + n.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }
    }

    private fun shown(content: @Composable () -> Unit) = ui.show { CompositionLocalProvider(LocalNumbers provides false) { content() } }

    private suspend fun call(): Long = pretendCall(
        leo, kit.knowledge.situations.situations.first { it.title == "No café" }.id, "olivia",
        "Hi! What can I get for you?" to Said("I would like a hot chocolate and a big sandwich with cheese and tomato, please.", 87),
        "Anything else?" to Said("Yes, my sister wants an orange juice without ice, and my father wants a small coffee.", 73, cut = setOf("orange")),
        "Here you are." to Said("Thank you very much, it looks really good today and we are very hungry.", 91),
        "Anything for later?" to Said("We want to come back tomorrow morning because my grandmother loves your cakes.", 82),
    )

    @Test
    fun theReportHasWordsForMarks() {
        val id = runBlocking { call() }
        shown { ReportScreen(leo, Report(id), rememberNavController()) }
        wait("Pronúncia")
        val marks = Regex("(?<![0-9+:])\\b(8[0-9]|7[0-9]|9[0-9])\\b")
        assertEquals(emptyList<String>(), all().filter { marks.containsMatchIn(it) })
        assertTrue(seen("muito bom") || seen("excelente"))
        ui.shot("relatorio-sem-numeros")
    }

    @Test
    fun soHaveTheProgressAndTheLesson() {
        runBlocking { call(); call() }
        shown { ProgressScreen(leo, rememberNavController()) }
        wait("Sua melhor frase da semana")
        wait("Suas últimas ligações")
        assertEquals(emptyList<String>(), all().filter { Regex("\\b(8[0-9]|9[0-9]) pontos|^[0-9]{2}$").containsMatchIn(it) })
        ui.onNodeWithText("Suas últimas ligações").performScrollTo()
        ui.shot("progresso-sem-numeros")
    }

    @Test
    fun aLessonPraisesInWords() {
        kit.senses = PretendSenses(kit, Said("I have a dog at home", 84))
        val m = LearningModule("snd.h-1", "snd.h", "O H", "teste", emptyList(), listOf(Step(StepKind.SHADOW, "I have a dog at home.")), 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, leo.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
        shown { LessonScreen(leo, m.id, rememberNavController()) }
        wait("Imite a melodia")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("muito bom")
        assertFalse(all().any { "84" in it })
        ui.shot("aula-sem-numeros")
    }

    /** The choice is made in the options, belongs to one learner, and reaches every screen. */
    @Test
    fun theChoiceBelongsToOneLearner() {
        val ana = runBlocking { newProfile("Ana") }
        ui.show { OptionsScreen(leo, rememberNavController()) }
        wait("Notas em números")
        assertTrue(seen("Com crianças, o número erra mais"))
        ui.onNodeWithText("Notas em números").performScrollTo()
        assertTrue(runBlocking { kit.settings.numbers(leo.id).first() })
        runBlocking { kit.settings.setNumbers(leo.id, false) }
        assertFalse(runBlocking { kit.settings.numbers(leo.id).first() })
        assertTrue(runBlocking { kit.settings.numbers(ana.id).first() })
    }

    @Test
    fun theWholeAppObeys() {
        runBlocking {
            call()
            kit.settings.setCurrentProfile(leo.id)
            kit.settings.setNumbers(leo.id, false)
        }
        ui.show { Shell() }
        wait("Progresso")
        ui.onNodeWithText("Progresso").performClick()
        wait("Sua melhor frase da semana")
        assertEquals(emptyList<String>(), all().filter { Regex("\\b[0-9]{2} pontos$|^[0-9]{2}$").containsMatchIn(it) })
    }
}
