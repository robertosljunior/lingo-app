package app.lingo.speak

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.lifecycle.Lifecycle
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Line
import app.lingo.core.voice.Said as Spoken
import app.lingo.speak.data.LessonDraft
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.talk.Senses
import app.lingo.speak.ui.LingoTheme
import app.lingo.speak.ui.LocalKit
import app.lingo.speak.ui.Shell
import java.util.Collections
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** From one step to the next (P2-05): it slides, it takes a fifth of a second, one tap is one step, and whatever happens meanwhile changes nothing of that. */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class MovingTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())
    private lateinit var ana: Profile
    private val bank by lazy { kit.knowledge.sentences.sentences.filter { it.words in 4..6 }.take(4) }

    @Before
    fun someone() {
        allowMicrophone()
        World.enter()
        everythingIsHere()
        ana = runBlocking { newProfile() }
        val m = LearningModule("snd.th-1", "snd.th", "O TH de “think”", "teste", emptyList(), bank.map { Step(StepKind.SHADOW, it.english, translation = it.portuguese, sentenceId = it.id) } + Step(StepKind.MINI_CALL, "call"), 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), System.currentTimeMillis(), nextStep = 1)) }
        kit.senses = PretendSenses(kit, Said(bank[1].english, 95), Said(bank[2].english, 95), Said(bank[3].english, 95))
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }
    private fun touchable(text: String) = hasText(text) and hasClickAction()

    /** Where a sentence stands, from left to right; null when it is not on the screen at all. The words are asked for in Portuguese: only the step itself has them. */
    private fun place(i: Int): Float? = ui.onAllNodes(hasText(bank[i].portuguese)).fetchSemanticsNodes().firstOrNull()?.positionInRoot?.x

    private fun open() {
        ui.show { Shell() }
        begin()
    }

    private fun begin() {
        ui.waitUntil(20_000) { ui.onAllNodes(touchable("Continuar a aula")).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        ui.onNode(touchable("Continuar a aula")).performClick()
        ui.waitUntil(20_000) { place(1) != null }
        ui.waitForIdle()
    }

    private fun texts() = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].joinToString(" ") { it.text }.take(40) }

    private fun skip() = ui.onNode(touchable("Pular")).performClick()

    /** Picture by picture, until something is so. Returns how many milliseconds it took. */
    private fun pictures(what: String, most: Int = 200, done: () -> Boolean): Long {
        val from = ui.mainClock.currentTime
        repeat(most) {
            if (done()) return ui.mainClock.currentTime - from
            ui.mainClock.advanceTimeByFrame()
            // The answer is written down on another thread.
            Thread.sleep(2)
        }
        error("never: $what")
    }

    private fun drafts() = runBlocking { kit.dao.openSittings() }.mapNotNull { it.notesJson }.map { Json.decodeFromString(LessonDraft.serializer(), it).next }

    @Test
    fun aStepSlidesInAndTheOldOneOut() {
        open()
        val rest = place(1)!!
        ui.mainClock.autoAdvance = false
        skip()
        pictures("the next sentence") { place(2) != null }
        assertTrue("it is written down before anything moves", drafts() == listOf(2))
        val took = pictures("the old sentence goes") {
            val (old, new) = place(1) to place(2)
            if (old != null) assertTrue("one goes out on the left while the other comes in on the right: $old, $new", old <= rest + 1 && new!! >= rest - 1)
            old == null
        }
        assertTrue("$took ms", took in 180..260)
        assertEquals("and it stands where the other one stood", rest, place(2)!!, 1f)
    }

    /** "Remover animações", in the options of the phone. */
    @Test
    fun nothingMovesForWhoeverSwitchedItOff() {
        Settings.Global.putFloat(ui.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        open()
        val rest = place(1)!!
        ui.mainClock.autoAdvance = false
        skip()
        pictures("the next sentence") { place(2) != null }
        val took = pictures("the old sentence goes") { place(2)?.let { assertEquals("in its place from the first picture", rest, it, 1f) }; place(1) == null }
        assertTrue("$took ms", took <= 32)
    }

    /** Both buttons are on the screen while one step makes way for the other, and a nervous finger finds both. */
    @Test
    fun manyTapsAreOneStep() {
        open()
        ui.mainClock.autoAdvance = false
        skip()
        fun all() = ui.onAllNodes(touchable("Pular")).fetchSemanticsNodes().map { it.boundsInRoot.center }.forEach { at -> ui.onRoot().performTouchInput { click(at) } }
        all()
        pictures("the next sentence") { all(); place(2) != null }
        // Until a third of a second after it appeared: from then on a tap may well be meant for it.
        val from = ui.mainClock.currentTime
        while (ui.mainClock.currentTime - from < 330) { all(); ui.mainClock.advanceTimeByFrame() }
        assertEquals(listOf(2), drafts())
        ui.mainClock.autoAdvance = true
        ui.waitForIdle()
        assertTrue(place(2) != null && place(1) == null && place(3) == null)
        // And then it goes on.
        ui.mainClock.advanceTimeBy(500)
        skip()
        ui.waitUntil(20_000) { place(3) != null && place(2) == null }
        assertEquals(listOf(3), drafts())
    }

    /** The voice of the step before is not heard over the next one, and nothing waits for the end of its sentence. */
    @Test
    fun aSentenceThatIsStillHeardStops() {
        val log = Collections.synchronizedList(ArrayList<String>())
        kit.senses = object : Senses by PretendSenses(kit) {
            override suspend fun say(line: Line, onChunk: (Chunk) -> Boolean): Spoken = try {
                log += "begins: ${line.text}"
                CompletableDeferred<Spoken>().await()
            } finally {
                log += "stops: ${line.text}"
            }
        }
        open()
        ui.waitUntil(20_000) { log.size == 1 }
        skip()
        ui.waitUntil(20_000) { place(2) != null && place(1) == null && log.size == 3 }
        assertEquals(setOf("begins: ${bank[1].english}", "stops: ${bank[1].english}"), log.take(2).toSet())
        assertEquals("begins: ${bank[2].english}", log[2])
    }

    /** The app goes to the back while a step is on its way, and comes again. */
    @Test
    fun awayInTheMiddleOfAStep() {
        open()
        ui.mainClock.autoAdvance = false
        skip()
        pictures("the next sentence") { place(2) != null }
        repeat(3) { ui.mainClock.advanceTimeByFrame() }
        ui.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        ui.mainClock.autoAdvance = true
        ui.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        runCatching { ui.waitUntil(20_000) { place(2) != null && place(1) == null } }.onFailure { error("the screen shows ${texts()}, ${place(1)}, ${place(2)}") }
        assertEquals(listOf(2), drafts())
        ui.waitForIdle()
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("excelente")
    }

    /** Other letters, another language, a phone that needed the memory: the screen is made again from what it had put away. */
    @Test
    fun aScreenThatIsMadeAgain() {
        val again = StateRestorationTester(ui)
        again.setContent { androidx.compose.runtime.CompositionLocalProvider(LocalKit provides kit) { LingoTheme(app.lingo.speak.data.ThemeChoice.LIGHT) { Shell() } } }
        begin()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("excelente")
        ui.onNode(touchable("Seguir")).performClick()
        ui.waitUntil(20_000) { place(2) != null && place(1) == null }
        again.emulateSavedInstanceStateRestore()
        ui.waitUntil(20_000) { place(2) != null }
        ui.waitForIdle()
        assertTrue("the first sentence is not asked again", place(1) == null)
        runBlocking {
            assertEquals(2, kit.dao.module("snd.th-1")!!.nextStep)
            val once = kit.dao.allEvidence(ana.id).size
            assertTrue(once > 0)
            kit.study.settleAll()
            assertEquals("what was said counts once", once, kit.dao.allEvidence(ana.id).size)
        }
        ui.mainClock.advanceTimeBy(500)
        ui.onNodeWithContentDescription("Sair da aula").performClick()
        wait("Você parou no meio")
    }

    /** Back before the lesson was ever drawn, through the real pages: the first screen answers again, and nothing was begun. */
    @Test
    fun backBeforeTheFirstPicture() {
        ui.show { Shell() }
        ui.waitUntil(20_000) { ui.onAllNodes(touchable("Continuar a aula")).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        ui.mainClock.autoAdvance = false
        for (after in 1..3) {
            ui.onNode(touchable("Continuar a aula")).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!.let { tap -> ui.runOnUiThread { tap() } }
            // From the next picture on somebody listens for the way back; the lesson itself is still being read.
            repeat(after) { ui.mainClock.advanceTimeByFrame() }
            ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
            assertEquals("the app is still there", false, ui.activity.isFinishing)
            // Half a second for the pages, and as long as the database needs to tell again what waits.
            ui.mainClock.advanceTimeBy(500)
            pictures("the first screen is whole again") { ui.onAllNodes(touchable("Continuar a aula")).fetchSemanticsNodes().isNotEmpty() }
        }
        ui.mainClock.autoAdvance = true
        begin()
        assertTrue(runBlocking { kit.dao.openSittings() }.isEmpty())
        assertEquals(0, ui.onAllNodes(hasContentDescription("Perfil e opções")).fetchSemanticsNodes().size)
    }
}
