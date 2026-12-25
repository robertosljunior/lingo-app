package app.lingo.speak

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.scenario.Scenario
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.ui.Shell
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * How far it is from the first screen to the first sentence, whatever is waiting there, and what a finished exercise offers next
 * (P2-01). The people are those of tools/lab/data/profiles.json: Ana reads ordinary letters, Bia large ones. Every way is walked with
 * the finger and counted: a tap, and a scroll when what has to be touched is not in sight. What waits is one tap away (P2-03).
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class WayInTest(private val name: String, private val letters: Float) {
    /** Whatever waits for the database goes on where the screen lives, as on a phone: only there may another screen be opened. */
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())
    private lateinit var who: Profile
    private var taps = 0
    private var scrolls = 0

    companion object {
        @JvmStatic
        @Parameters(name = "{0}, letters {1}")
        fun people() = listOf(arrayOf<Any>("Ana", 1f), arrayOf<Any>("Bia", 1.35f))
    }

    @Before
    fun someone() {
        RuntimeEnvironment.setFontScale(letters)
        allowMicrophone()
        World.enter()
        everythingIsHere()
        who = runBlocking { newProfile(name) }
        kit.senses = PretendSenses(kit)
    }

    private fun about(text: String): SemanticsMatcher = hasText(text, substring = true) or hasContentDescription(text, substring = true)
    private fun seen(text: String) = ui.onAllNodes(about(text)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = try {
        ui.waitUntil(20_000) { seen(text) }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("“$text” does not come. The screen says ${ui.texts()}", e)
    }

    /** All of it, and not under the bar at the bottom, unless it belongs there. */
    private fun SemanticsNodeInteraction.inSight(): Boolean = fetchSemanticsNode().let { n -> n.config.contains(SemanticsProperties.Selected) || n.boundsInRoot.height >= n.size.height - 1 && n.boundsInRoot.bottom <= floor() }
    private fun floor(): Float = ui.onAllNodes(hasText("Conversar") and hasClickAction()).fetchSemanticsNodes().firstOrNull()?.positionInRoot?.y ?: ui.onRoot().fetchSemanticsNode().size.height.toFloat()

    private fun tap(text: String, thing: SemanticsMatcher = about(text) and hasClickAction()) {
        ui.waitUntil(20_000) { ui.onAllNodes(thing).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        val n = ui.onAllNodes(thing).onFirst()
        if (!n.inSight()) {
            scrolls++
            // The ready-made performScrollTo never ends where coroutines wait for the clock.
            val y = n.fetchSemanticsNode().positionInRoot.y
            ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst().performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, y - ui.onRoot().fetchSemanticsNode().size.height / 2f) }
            ui.mainClock.advanceTimeBy(500)
            ui.waitForIdle()
        }
        taps++
        n.performClick()
        ui.waitForIdle()
    }

    private fun oneTap() = assertEquals("one tap, and nothing to look for", 1 to 0, taps to scrolls)
    private fun told(way: String, next: String = "") = println("WAY $name, letters $letters: $way: $taps taps, $scrolls scrolls${if (next.isEmpty()) "" else "; then: $next"}").also { taps = 0; scrolls = 0 }

    /** Everything that can be touched now, as it is read. */
    private fun buttons(): List<String> = ui.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { n ->
        (n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }).orEmpty().take(40)
    }.filter { it.isNotEmpty() }

    private fun lesson(next: Int): LearningModule {
        val bank = kit.knowledge.sentences.sentences.filter { it.words in 4..6 && it.id !in setOf(0) }.take(4)
        val m = LearningModule("snd.th-1", "snd.th", "O TH de “think”", "teste", emptyList(), bank.map { Step(StepKind.SHADOW, it.english, translation = it.portuguese, sentenceId = it.id) }, 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, who.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), System.currentTimeMillis(), nextStep = next)) }
        return m
    }

    private fun review(n: Int) = runBlocking {
        kit.dao.insertReviews(kit.knowledge.sentences.sentences.filter { it.words in 4..6 }.drop(20).take(n).map { ReviewRow(profileId = who.id, kind = ReviewKind.SENTENCE, text = it.english, due = 1) })
    }

    /** They have talked before: the first day has a plan of its own. */
    private fun talkedBefore() = runBlocking { pretendCall(who, "culture-clube-do-livro", "isla", "What's it about?" to Said("It is about a man who lives on the moon", 85)) }

    @Test
    fun theFirstTime() {
        runBlocking { kit.dao.deleteProfile(who.id); kit.settings.setCurrentProfile(0) }
        kit.store.refresh()
        ui.show { Shell() }
        wait("Quem vai")
        ui.onNode(hasSetTextAction()).performTextInput(name)
        taps++
        ui.shot("caminho-comeco-1-$name")
        tap("Continuar")
        ui.shot("caminho-comeco-2-$name")
        tap("Continuar")
        ui.shot("caminho-comeco-3-$name")
        tap("Continuar")
        ui.shot("caminho-comeco-4-$name")
        tap("Pronto")
        ui.waitUntil(20_000) { seen("Uma vez só") || seen("quer falar com você") }
        ui.shot("caminho-comeco-5-$name")
        told("opening the app for the first time, until the download", buttons().take(6).joinToString(" | "))
    }

    @Test
    fun nothingIsWaiting() {
        talkedBefore()
        // A face that moves asks for the next picture for ever, and whoever waits for quiet would wait as long.
        Settings.Global.putFloat(ui.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        ui.show { Shell() }
        wait("Atender")
        ui.shot("caminho-hoje-novo-$name")
        tap("Atender", hasText("Atender") and hasClickAction())
        oneTap()
        told("something new, from the first screen to the ring", buttons().take(6).joinToString(" | "))
        // Nobody stays on the line behind the back of the next test.
        tap("Desligar")
        // The call says goodbye on the thread of the screen, which only gets its turn when somebody asks for it.
        ui.waitUntil(20_000) { ui.waitForIdle(); kit.calling.value == 0L }
    }

    @Test
    fun aLessonWasLeftInTheMiddle() {
        talkedBefore()
        lesson(next = 2)
        ui.show { Shell() }
        wait("Atender")
        ui.shot("caminho-hoje-aula-$name")
        tap("Continuar a aula")
        wait("Falar")
        oneTap()
        told("going on with a lesson that was left in the middle", buttons().joinToString(" | "))
        ui.shot("caminho-aula-$name")
    }

    @Test
    fun oneSentenceCameBack() {
        talkedBefore()
        runBlocking { kit.dao.allReviews(who.id).forEach { kit.dao.deleteReview(it.id) } }
        review(1)
        ui.show { Shell() }
        wait("Atender")
        ui.shot("caminho-hoje-revisao-$name")
        tap("Dizer de novo")
        wait("Falar")
        oneTap()
        told("the review of one sentence", buttons().joinToString(" | "))
        ui.shot("caminho-revisao-$name")
        kit.senses = PretendSenses(kit, Said(kit.knowledge.sentences.sentences.filter { it.words in 4..6 }[20].english, 90))
        tap("Falar")
        wait("Seguir")
        tap("Seguir")
        wait("Fechar")
        told("the end of a review", buttons().joinToString(" | "))
        ui.shot("caminho-revisao-fim-$name")
    }

    @Test
    fun aCallWasCutOff() {
        talkedBefore()
        runBlocking {
            val s: Scenario = kit.study.call(who, kit.knowledge.situations.situations.first { it.title == "No café" }, "olivia")
            val id = kit.study.startCall(who, s)
            kit.study.addTurn(id, 0, false, "Hi! What can I get for you?")
            kit.study.addTurn(id, 1, true, "I would like a coffee, please.")
        }
        ui.show { Shell() }
        wait("Atender")
        ui.shot("caminho-hoje-ligacao-$name")
        told("a call that was cut off", buttons().take(8).joinToString(" | "))
        assertTrue(seen("Olivia"))
    }

    @Test
    fun theEndOfALesson() {
        val m = lesson(next = 3)
        kit.senses = PretendSenses(kit, Said(m.steps[3].text, 92))
        ui.show { Shell() }
        tap("Continuar a aula")
        wait("Falar")
        tap("Falar")
        wait("Seguir")
        ui.shot("caminho-aula-resposta-$name")
        tap("Seguir")
        wait("Fechar")
        taps = 0
        scrolls = 0
        ui.shot("caminho-aula-fim-$name")
        told("the end of a lesson", buttons().joinToString(" | "))
    }
}
