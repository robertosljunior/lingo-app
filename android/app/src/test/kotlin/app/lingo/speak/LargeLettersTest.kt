package app.lingo.speak

import app.lingo.speak.ui.LocalKit
import app.lingo.speak.ui.Sentence
import app.lingo.core.learning.StepKind
import app.lingo.core.learning.Step
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.onRoot
import org.junit.Assert.assertTrue
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import app.lingo.core.speech.NotAssessedReason
import app.lingo.speak.data.Profile
import app.lingo.speak.ui.Buttons
import app.lingo.speak.ui.Choice
import app.lingo.speak.ui.HomeScreen
import app.lingo.speak.ui.NewProfileScreen
import app.lingo.speak.ui.OptionsScreen
import app.lingo.speak.ui.PracticeScreen
import app.lingo.speak.ui.ProgressScreen
import app.lingo.speak.ui.Report
import app.lingo.speak.ui.ReportScreen
import app.lingo.speak.ui.SkillScreen
import app.lingo.speak.ui.TalkScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment

/** The owner reads with large letters. No button and no word may be cut in pieces because of that. */
@RunWith(ParameterizedRobolectricTestRunner::class)
class LargeLettersTest(private val scale: Float, private val width: Int) {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile

    companion object {
        @JvmStatic
        @Parameters(name = "letters {0}, {1} dp")
        fun sizes() = listOf(arrayOf<Any>(1f, 360), arrayOf<Any>(1.35f, 360), arrayOf<Any>(1.7f, 360), arrayOf<Any>(1.35f, 320))
    }

    @Before
    fun large() {
        RuntimeEnvironment.setQualifiers("+w${width}dp")
        RuntimeEnvironment.setFontScale(scale)
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    private fun wait(text: String) = ui.waitUntil(20_000) { ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }

    private fun look(name: String, until: String, content: @Composable () -> Unit) {
        ui.show(content = content)
        wait(until)
        if (width == 360) ui.shot("$name-letra-$scale")
        assertEquals("$name", emptyList<String>(), ui.brokenWords())
    }

    @Test
    fun shortCall() {
        val id = runBlocking {
            pretendCall(
                ana, "culture-clube-do-livro", "isla",
                "Good evening, everyone. Who wants to recommend something? You?" to Said("It's your own.", why = NotAssessedReason.DIFFERENT_TEXT),
                "Lovely. What's it about, without spoiling it?" to Said("What do you mean by spoiling?", 85, cut = setOf("spoiling")),
            )
        }
        look("relatorio-curto", "Ainda sem nota") { ReportScreen(ana, Report(id, fresh = true), rememberNavController()) }
        wait("Não tenho certeza de que entendi direito")
        ui.onNode(hasContentDescription("spoiling, ", substring = true)).performScrollTo().performClick()
        wait("Ouvir minha voz")
        ui.onNode(hasText("Ouvir minha voz")).performScrollTo()
        if (width == 360) ui.shot("palavra-letra-$scale")
        assertEquals(emptyList<String>(), ui.brokenWords())
    }

    /** The scene that was asked for appears below everything else, and comes into sight by itself. */
    @Test
    fun aCreatedSceneIsSeenAtOnce() {
        val cafe = kit.knowledge.situations.situations.first { it.title == "No café" }
        val made = androidx.compose.runtime.mutableStateOf<app.lingo.core.scenario.Situation?>(null)
        ui.show {
            androidx.compose.foundation.lazy.LazyColumn(androidx.compose.ui.Modifier.fillMaxSize()) {
                item {
                    androidx.compose.foundation.layout.Column {
                        androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(620.dp))
                        made.value?.let { app.lingo.speak.ui.Invented(it, onDrop = {}) { } }
                    }
                }
                item { androidx.compose.foundation.layout.Spacer(androidx.compose.ui.Modifier.height(1200.dp)) }
            }
        }
        ui.waitForIdle()
        made.value = cafe
        wait("Ligar agora")
        ui.waitForIdle()
        // As much of it as fits: with ordinary letters all of it, from the title to the button.
        if (scale == 1f) {
            ui.onNode(hasText("Ligar agora")).assertIsDisplayed()
            ui.onNode(hasText("No café")).assertIsDisplayed()
        } else {
            val top = ui.onNode(hasText("No café")).fetchSemanticsNode().boundsInRoot.top
            assertTrue("the scene begins at $top", top < ui.onRoot().fetchSemanticsNode().size.height / 2f)
        }
        if (width == 360) ui.shot("cena-criada-letra-$scale")
        // The easiest scene there is has nothing easier to offer.
        assertEquals(if (cafe.level > 1) 1 else 0, ui.onAllNodes(hasText("Mais fácil")).fetchSemanticsNodes().size)
        assertEquals(emptyList<String>(), ui.brokenWords())
    }

    @Test
    fun longCall() {
        val id = runBlocking {
            val long = "I read a book about a man who lives alone on the moon and talks to his plants every day"
            pretendCall(ana, "culture-clube-do-livro", "isla", "What's it about?" to Said(long, 84), "Which character did you like the most?" to Said("I liked the man because he never gave up and he made me laugh a lot of times", 78))
        }
        look("relatorio", "Uma ligação deste tamanho") { ReportScreen(ana, Report(id, fresh = true), rememberNavController()) }
    }

    /** Strong syllables, arcs and what melts, in sentences like those of the lessons. */
    @Test fun sentence() = look("frase", "Na fala") {
        Column(Modifier.padding(24.dp)) {
            for (t in listOf("Did you see the genius on TV?", "I want to pick it up at the hotel tomorrow.", "What do you mean by spoiling?")) Column(Modifier.padding(bottom = 26.dp)) { Sentence(LocalKit.current, Step(StepKind.SAY_SENTENCE, t), ana.id) }
        }
    }
    @Test fun home() = look("hoje", "quer falar com você") { HomeScreen(ana, rememberNavController()) }
    @Test fun talk() = look("conversar", "Quem você quer ouvir?") { TalkScreen(ana, rememberNavController()) }
    @Test fun practice() = look("praticar", "Tudo que dá para treinar") { PracticeScreen(ana, rememberNavController()) }
    @Test fun progress() = look("progresso", "Sua semana") { ProgressScreen(ana, rememberNavController()) }
    @Test fun options() = look("opcoes", "Quem está falando?") { OptionsScreen(ana, rememberNavController()) }
    @Test fun skill() = look("habilidade", "Começar uma aula") { SkillScreen(ana, "snd.nasal_end", rememberNavController()) }
    @Test fun welcome() = look("comeco", "Quem vai") { NewProfileScreen(true, {}, {}) }

    /** The choice that came out as T-r-ê-s. */
    @Test fun company() = look("quantas-pessoas", "Uma pessoa") { Column(Modifier.padding(horizontal = 38.dp)) { Buttons { listOf("Uma pessoa", "Duas", "Três").forEachIndexed { i, n -> Choice(n, i == 0) { } } } } }
}
