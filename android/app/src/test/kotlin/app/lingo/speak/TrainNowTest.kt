package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.speech.Habits
import app.lingo.core.speech.Phone
import app.lingo.speak.data.Profile
import app.lingo.speak.speech.Slot
import app.lingo.speak.ui.Lesson
import app.lingo.speak.ui.Progress
import app.lingo.speak.ui.ProgressScreen
import java.io.Closeable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the second independent review found: a lesson that is waiting is the one to open. */
@RunWith(RobolectricTestRunner::class)
class TrainNowTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile
    private val said = listOf("I need to leave the big city next week.", "My sister eats fish and cheese in the kitchen.", "He keeps his ticket in a green dish.", "Please bring six deep dishes to the beach.")

    @Before
    fun someone() {
        ana = runBlocking { newProfile() }
    }

    /** As in VowelsTest: a call in which the two vowels came out nearly the same. */
    private suspend fun call(seed: Long) {
        val r = java.util.Random(seed)
        val s = kit.study.call(ana, kit.knowledge.situations.situations.first(), "olivia")
        val id = kit.study.startCall(ana, s)
        said.forEachIndexed { i, text ->
            val a = assessed(kit, text)
            val heard = a.copy(
                words = a.words.map { w ->
                    w.copy(sounds = w.sounds.map { x -> if ((x.phone == Phone.IY || x.phone == Phone.IH) && x.stress > 0 && !Habits.isLittle(w.word)) x.copy(lean = ((if (x.phone == Phone.IY) 0.4 else 0.2) + 2.0 * r.nextGaussian()).toFloat()) else x })
                },
            )
            kit.study.addTurn(id, 2 * i, false, "And then?")
            kit.study.addTurn(id, 2 * i + 1, true, text, FloatArray(16_000))
            kit.study.saveJudgement(id, 2 * i + 1, heard, GrammarResult(text, text, emptyList()))
        }
        kit.study.finishCall(ana, id, s.situation.goals.map { false })
    }

    private fun waiting() = runBlocking { kit.dao.openModulesNow(ana.id) }.count { it.skillId == "snd.ih_iy" }

    @Test
    fun theLessonThatIsWaitingIsOpened() {
        runBlocking { repeat(3) { call(it + 1L) } }
        assertEquals("the call made one by itself", 1, waiting())
        // Half awake: NavHostController.go() opens nothing then, and only what was made is counted here.
        val half = object : LifecycleOwner {
            val registry = LifecycleRegistry.createUnsafe(this).apply { currentState = Lifecycle.State.STARTED }
            override val lifecycle: Lifecycle get() = registry
        }
        ui.show {
            CompositionLocalProvider(LocalLifecycleOwner provides half) {
                val nav = rememberNavController()
                NavHost(nav, Progress) {
                    composable<Progress> { ProgressScreen(ana, nav) }
                    composable<Lesson> { Text("a aula") }
                }
            }
        }
        ui.waitUntil(20_000) { ui.onAllNodes(hasText("Treinar agora")).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        ui.onNodeWithText("Treinar agora").performScrollTo().performClick()
        runCatching { ui.waitUntil(5_000) { waiting() != 1 } }
        assertEquals("the one that is waiting is opened, not a second one made", 1, waiting())
    }

    /** Every doubt reads a whole pack again: 0.7 GB for the ears, 2.5 GB for the free talk. */
    @Test
    fun aModelThatDoesNotOpenIsDoubtedOnce() {
        var doubts = 0
        val slot = Slot<Closeable>("fim da fala", { doubts++ }) { error("intact, and this phone cannot open it") }
        // One call: a try before it begins, and one at every pause of the learner.
        repeat(8) { runBlocking { runCatching { slot.use { } } } }
        assertEquals(1, doubts)
    }
}
