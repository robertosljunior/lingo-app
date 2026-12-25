package app.lingo.speak.ui

import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.InputMode
import androidx.compose.ui.input.InputModeManager
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.platform.LocalInputModeManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performKeyInput
import androidx.compose.ui.test.pressKey
import androidx.compose.ui.text.TextLayoutResult
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import app.lingo.core.floor.Mode
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.WordNote
import app.lingo.core.scenario.names
import app.lingo.core.talk.Caption
import app.lingo.speak.allowMicrophone
import app.lingo.speak.audio.Hearing
import app.lingo.speak.brokenWords
import app.lingo.speak.data.Profile
import app.lingo.speak.kit
import app.lingo.speak.shot
import app.lingo.speak.show
import app.lingo.speak.talk.CallPhase
import app.lingo.speak.talk.CallView
import app.lingo.speak.talk.Manner
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

private val ana = Profile(id = 1, name = "Ana", isChild = false, level = 2.5, createdAt = 1)

/** One moment of a call. */
private class Now(val view: CallView, val speaking: Set<String> = emptySet(), val look: CallLook = CallLook(seconds = 74), val heard: Hearing = Hearing(0f, false, 0))

private fun alone(): Scenario = kit.knowledge.situations.situations.first { it.title == "Vizinho barulhento" }.let { Scenario(it, "aoife", opener = it.lines.first()) }
private fun group(title: String, vararg people: String): Scenario = kit.knowledge.groups.scenes.first { it.situation.title == title }.let { Scenario(it.situation, people.first(), opener = "", others = people.drop(1), place = it.place) }
private fun two() = group("Voo atrasado", "marcus", "zoe")
private fun three() = group("O projeto atrasado", "priya", "marcus", "mei")

private val LONG = "I have been waiting at this gate since six o'clock in the morning, and nobody here can tell me anything. The screen says one thing, the lady at the desk says another. Ana, what's the longest you've ever waited for something?"

/** What the finger, the eye and the ear find on a call, on phones and with letters of every size: nothing is covered, cut or pushed away (P2-06). */
@RunWith(ParameterizedRobolectricTestRunner::class)
class CallPageTest(private val letters: Float, private val width: Int, private val height: Int) {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private var now by mutableStateOf<Now?>(null)
    private val hearing = MutableStateFlow(Hearing(0f, false, 0))

    companion object {
        @JvmStatic
        @Parameters(name = "letters {0}, {1} x {2} dp")
        fun sizes() = listOf(arrayOf<Any>(1f, 360, 780), arrayOf<Any>(1.35f, 360, 780), arrayOf<Any>(1.7f, 360, 780), arrayOf<Any>(1.35f, 320, 640), arrayOf<Any>(1f, 411, 914), arrayOf<Any>(1.35f, 411, 914))
    }

    @Before
    fun size() {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h${height}dp")
        RuntimeEnvironment.setFontScale(letters)
        allowMicrophone()
    }

    private fun open(s: Scenario, first: Now) {
        now = first
        ui.show { now?.let { n -> CallPage(s, ana, n.view, hearing, n.speaking, n.look, CallHands()) { m -> StillFaces(s.cast, m) } } }
        ui.waitForIdle()
        // The clock above and the line below take their part of a real phone.
        ui.runOnUiThread {
            val bars = Insets.of(0, (30 * dp).toInt(), 0, (24 * dp).toInt())
            val all = WindowInsetsCompat.Builder().setInsets(WindowInsetsCompat.Type.systemBars(), bars).setInsets(WindowInsetsCompat.Type.statusBars(), Insets.of(0, bars.top, 0, 0)).setInsets(WindowInsetsCompat.Type.navigationBars(), Insets.of(0, 0, 0, bars.bottom)).build()
            ViewCompat.dispatchApplyWindowInsets(ui.activity.findViewById<ViewGroup>(android.R.id.content).getChildAt(0), all)
        }
        ui.waitForIdle()
        assertEquals("the bars of the phone are there", 30 * dp, ui.onAllNodes(hasText(s.cast.names())).onFirst().fetchSemanticsNode().positionInRoot.y - 10 * dp, 1f)
    }

    private fun next(n: Now) {
        now = n
        hearing.value = n.heard
        ui.waitForIdle()
    }

    private val dp get() = ui.density.density
    private fun screen() = ui.onRoot().fetchSemanticsNode().boundsInRoot

    private fun all(): List<SemanticsNode> {
        fun below(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::below)
        return below(ui.onRoot(useUnmergedTree = true).fetchSemanticsNode())
    }

    private fun name(n: SemanticsNode) = n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString(" ") ?: n.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { it.text }.orEmpty()
    private fun whole(n: SemanticsNode) = Rect(n.positionInRoot, androidx.compose.ui.geometry.Size(n.size.width.toFloat(), n.size.height.toFloat()))

    /** Every button is there to its last corner, and none lies on another one that is not around it. */
    private fun buttons(at: String): Map<String, Rect> {
        val s = screen()
        // The words of the captions can be touched too, and are cut by the edge of their place when there are many of them.
        val found = ui.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { !it.config.contains(SemanticsProperties.LinkTestMarker) && name(it).isNotEmpty() }
        for (n in found) {
            val r = whole(n)
            assertTrue("$at: ${name(n)} is cut: $r in $s", r.left >= -1 && r.top >= -1 && r.right <= s.right + 1 && r.bottom <= s.bottom + 1)
            assertTrue("$at: ${name(n)} is small: ${n.touchBoundsInRoot}", minOf(n.touchBoundsInRoot.width, n.touchBoundsInRoot.height) >= 40 * dp)
        }
        for (a in found) for (b in found) if (a.id < b.id) {
            val (x, y) = whole(a).deflate(1f) to whole(b).deflate(1f)
            val inside = x.contains(y.topLeft) && x.contains(y.bottomRight - androidx.compose.ui.geometry.Offset(0.1f, 0.1f)) || y.contains(x.topLeft) && y.contains(x.bottomRight - androidx.compose.ui.geometry.Offset(0.1f, 0.1f))
            assertTrue("$at: ${name(a)} lies on ${name(b)}: $x and $y", !x.overlaps(y) || inside)
        }
        return found.associate { name(it) to whole(it) }
    }

    private fun bar(): Rect = whole(ui.onAllNodes(hasText("Sua vez", substring = true) or hasText("Ouvindo você") or hasText("falando", substring = true) or hasText("Já vão responder", substring = true) or hasText("pensando", substring = true) or hasText("Pausado")).fetchSemanticsNodes().maxBy { it.positionInRoot.y })

    /** How many lines of what [who] says are in sight, counted from the end, and whether the end itself is. */
    private fun sight(who: String): Pair<Float, Boolean> {
        val n = all().last { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text?.startsWith("$who  ") == true }
        val lines = ArrayList<TextLayoutResult>().also { n.config[SemanticsActions.GetTextLayoutResult].action!!(it) }.first().lineCount
        val r = whole(n)
        return n.boundsInRoot.height / (r.height / lines) to (n.boundsInRoot.bottom >= r.bottom - 1)
    }

    private fun lines(vararg said: Pair<String, String>) = said.map { (who, text) -> Caption(who, text) }
    private val goals = listOf(true, false, false)
    private fun view(phase: CallPhase, vararg said: Caption, heard: String = "", hints: List<String> = emptyList(), turns: Int = 2, patient: Boolean = false, note: WordNote? = null, notice: String? = null) =
        CallView(phase, said.toList(), heard, goals, hints, note = note, patient = patient, turns = turns, manner = Manner.GUIDED, notice = notice)

    private fun picture(name: String) {
        if (width == 360) ui.shot("ligacao-$name-letra-$letters")
    }

    @Test
    fun aGroupKeepsItsPlaces() {
        val marcus = Caption("Marcus", "Three hours is nothing. I once waited eleven.")
        val zoe = Caption("Zoe", "You're not helping, Dad. Ana, what did the screen say?")
        open(two(), Now(view(CallPhase.SPEAKING, marcus), setOf("marcus")))
        val speaking = bar()
        buttons("Marcus speaks")
        picture("grupo-fala")
        val head = whole(ui.onNodeWithText("1:14 · conversa guiada").fetchSemanticsNode())
        val face = all().filter { it.config.getOrNull(SemanticsProperties.ContentDescription) == listOf("Marcus") }.minOf { it.positionInRoot.y }
        assertTrue("the faces begin at $face, below $head", face >= head.bottom - 1)
        val zoesPlace = all().last { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == "Zoe" }.positionInRoot
        // "Mm-hmm." stands in the line of Zoe, and nothing else on the screen moves.
        fun place(who: String) = all().last { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text?.startsWith("$who  ") == true }.let { whole(it) }
        val before = place("Marcus")
        next(Now(view(CallPhase.SPEAKING, marcus, Caption("Zoe", "Mm-hmm.", aside = true)), setOf("marcus", "zoe")))
        assertEquals("the line of Marcus", before, place("Marcus"))
        assertEquals("the line of Zoe", zoesPlace, place("Zoe").topLeft)
        assertEquals("the bar still names whoever has the floor", 1, ui.onAllNodes(hasText("Marcus está falando")).fetchSemanticsNodes().size)
        picture("grupo-aparte")
        next(Now(view(CallPhase.SPEAKING, marcus, zoe), setOf("zoe")))
        // With large letters both do not fit, and what is being said now is what has to be in sight.
        if (letters == 1f) assertEquals("the line of Marcus", before.topLeft, place("Marcus").topLeft)
        assertTrue(sight("Zoe").second)
        assertEquals(speaking, bar())
        next(Now(view(CallPhase.LISTENING, marcus, zoe, heard = "I can bring the meat and some cold drinks for everybody.")))
        assertEquals("the bar does not move when the turn passes", speaking, bar())
        buttons("the turn of the learner")
        val (lines, end) = sight("Zoe")
        assertTrue("the question can be read: $lines lines, its end $end", end && lines >= 1.9f)
        picture("grupo-sua-vez")
        next(Now(view(CallPhase.LISTENING, marcus, zoe), heard = Hearing(0.7f, true, 0)))
        assertEquals(speaking, bar())
        picture("grupo-ouvindo")
        next(Now(view(CallPhase.THINKING, heard = "It said that we have to wait for two more hours.")))
        assertEquals(speaking, bar())
        picture("grupo-pensando")
        next(Now(view(CallPhase.PAUSED, marcus, zoe)))
        assertEquals(speaking, bar())
        assertTrue("Voltar a conversar" in buttons("paused"))
        assertEquals(emptyList<String>(), ui.brokenWords())
    }

    /** Whoever has the lively talk on finds the way out of it at every moment, in the same place, and nothing else moves because of it (P3-13). */
    @Test
    fun theWayOutIsAlwaysThere() {
        val marcus = Caption("Marcus", "Three hours is nothing. I once waited eleven.")
        val zoe = Caption("Zoe", "You're not helping, Dad. Ana, what did the screen say?")
        val out = "Voltar ao modo normal da conversa"
        for (people in listOf(two(), three())) {
            val said = if (people.cast.size == 2) arrayOf(marcus, zoe) else lines("Priya" to "Thanks for coming, everybody.", "Marcus" to "It's not my fault!", "Mei" to "Ana, can you tell us what happened?").toTypedArray()
            if (now == null) open(people, Now(view(CallPhase.SPEAKING, *said), setOf("marcus"))) else break
            val plain = bar()
            for (phase in listOf(CallPhase.SPEAKING, CallPhase.LISTENING, CallPhase.THINKING, CallPhase.PAUSED)) {
                next(Now(view(phase, *said).copy(lively = Mode.MEETING)))
                assertEquals("$phase", plain, bar())
                assertTrue("$phase", out in buttons("$phase, lively"))
            }
            picture("grupo-vivo")
            next(Now(view(CallPhase.LISTENING, *said).copy(lively = Mode.PRESSURE)))
            assertEquals("one can see that it is a game", 1, ui.onAllNodes(hasText("1:14 · simulação sob pressão")).fetchSemanticsNodes().size)
            next(Now(view(CallPhase.LISTENING, *said)))
            assertTrue(out !in buttons("plain again"))
        }
    }

    @Test
    fun aLongTurnEndsInSight() {
        open(two(), Now(view(CallPhase.LISTENING, Caption("Marcus", "Three hours is nothing. I once waited eleven, and that was only for the first plane."), Caption("Zoe", LONG), heard = "It said that we have to wait.")))
        sight("Zoe").let { (lines, end) -> assertTrue("$lines lines, the end $end", end && lines >= 1.9f) }
        picture("grupo-longo")
        next(Now(view(CallPhase.LISTENING, Caption("Zoe", "I waited three hours, Dad."), Caption("Marcus", LONG))))
        sight("Marcus").let { (lines, end) -> assertTrue("the first line: $lines lines, the end $end", end && lines >= 1.9f) }
        next(Now(view(CallPhase.LISTENING, Caption("Zoe", LONG), hints = listOf("The longest was…", "I once waited…"))))
        picture("grupo-ajuda")
        sight("Zoe").let { (lines, end) -> assertTrue("with a hint: $lines lines, the end $end", end && lines >= 0.99f) }
        // Said in words where there is room, and always to whoever listens to the screen.
        val help = whole(ui.onAllNodes(hasText("Pode começar assim") or hasContentDescription("Pode começar assim")).onFirst().fetchSemanticsNode())
        assertTrue("the hint is not cut", all().filter { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text in setOf("The longest was…", "I once waited…") }.all { it.boundsInRoot.bottom >= whole(it).bottom - 1 } && help.top > 0)
        buttons("with a hint")
        next(Now(view(CallPhase.LISTENING, Caption("Zoe", LONG)), look = CallLook(goalsOpen = true)))
        buttons("with the goals open")
        picture("grupo-objetivos")
    }

    @Test
    fun threePeopleAndTheLearner() {
        val said = lines("Priya" to "Thanks for coming, everybody. The new website is two weeks late.", "Marcus" to "It's not my fault! I'm waiting for the pictures.", "Mei" to "Ana, can you tell us what happened?").toTypedArray()
        open(three(), Now(view(CallPhase.SPEAKING, *said), setOf("mei")))
        val place = bar()
        buttons("three people")
        picture("tres-fala")
        next(Now(view(CallPhase.LISTENING, *said, heard = "Hello everybody.")))
        assertEquals(place, bar())
        sight("Mei").let { (lines, end) -> assertTrue("$lines lines, the end $end", end && lines >= 0.99f) }
        buttons("three people, my turn")
        picture("tres-sua-vez")
        assertEquals(emptyList<String>(), ui.brokenWords())
    }

    @Test
    fun withOnePerson() {
        val c = Caption("Aoife", "Oh. Hi. I wasn't sure you would come. What did you want to tell me?")
        open(alone(), Now(view(CallPhase.SPEAKING, c), setOf("aoife")))
        val place = bar()
        buttons("she speaks")
        picture("uma-fala")
        next(Now(view(CallPhase.LISTENING, c, heard = "Good evening. I live next door.")))
        assertEquals(place, bar())
        buttons("my turn").let { b -> assertTrue("$b", b.keys.any { "Mais tempo" in it } && b.keys.any { "Escrever" in it }) }
        picture("uma-sua-vez")
        next(Now(view(CallPhase.LISTENING, c), heard = Hearing(0.8f, true, 0)))
        assertEquals(place, bar())
        picture("uma-ouvindo")
        next(Now(view(CallPhase.THINKING, heard = "I would like to talk about the noise.")))
        assertEquals(place, bar())
        next(Now(view(CallPhase.PAUSED, c)))
        assertEquals(place, bar())
        picture("uma-pausada")
        next(Now(view(CallPhase.LISTENING, c, hints = listOf("I wanted to say…", "Well, first I…"), patient = true, note = WordNote("noise", "a loud sound", "barulho"))))
        assertEquals("what was granted takes no more room", place, bar())
        assertTrue("asked for once", buttons("with a hint").keys.none { "Mais tempo" in it } && ui.onAllNodes(hasContentDescription("Combinado: esperam mais por você")).fetchSemanticsNodes().size == 1)
        picture("uma-ajuda")
        val question = all().last { it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == c.text }
        assertTrue("the end of the question is above the hint: ${question.boundsInRoot} of ${whole(question)}", question.boundsInRoot.bottom >= whole(question).bottom - 1 && question.boundsInRoot.height >= 28 * letters * dp)
        assertEquals(emptyList<String>(), ui.brokenWords())
    }
}

/** The same page for whoever listens to the screen or comes with a keyboard. */
@RunWith(RobolectricTestRunner::class)
class CallPageByEarAndKeyTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private var view by mutableStateOf(CallView())
    private var speaking by mutableStateOf(emptySet<String>())
    private val hearing = MutableStateFlow(Hearing(0f, false, 0))
    private val done = ArrayList<String>()
    private lateinit var keys: InputModeManager
    private val hands = CallHands(
        tap = { done += "tap" }, pause = { done += "pause" }, resume = { done += "resume" }, help = { done += "help" }, moreTime = { done += "more time" }, hangUp = { done += "hang up" }, write = { done += "write" },
        sound = { done += "sound" }, captions = { done += "captions" }, goals = { done += "goals" }, word = { w, c -> done += "$w, ${c.who}" },
    )

    private fun open(s: Scenario) {
        ui.show {
            keys = LocalInputModeManager.current
            CallPage(s, ana, view, hearing, speaking, CallLook(), hands) { m -> StillFaces(s.cast, m) }
        }
        ui.waitForIdle()
    }

    private val said = listOf(Caption("Marcus", "Three hours is nothing."), Caption("Zoe", "Ana, what did the screen say?"))

    @Test
    fun aReaderHearsWhoSpeaksAndWhatEverythingDoes() {
        view = CallView(CallPhase.SPEAKING, said, goals = listOf(true, false, false), turns = 2)
        speaking = setOf("zoe")
        open(two())
        assertEquals("the line of whoever is heard", 1, ui.onAllNodes(hasStateDescription("falando agora")).fetchSemanticsNodes().size)
        assertTrue(ui.onNode(hasStateDescription("falando agora")).fetchSemanticsNode().config[SemanticsProperties.Text].first().text.startsWith("Zoe"))
        ui.onNode(hasText("Zoe está falando") and hasText("Toque para entrar") and hasClickAction()).performClick()
        ui.onNodeWithContentDescription("Pausar a ligação").performClick()
        ui.onNodeWithContentDescription("Uma ajuda").performClick()
        assertEquals("what is not there cannot be found", 0, ui.onAllNodes(hasText("Mais tempo")).fetchSemanticsNodes().size)
        view = CallView(CallPhase.LISTENING, said, goals = listOf(true, false, false), turns = 2)
        speaking = emptySet()
        ui.waitForIdle()
        ui.onNodeWithText("Mais tempo").performClick()
        ui.onNodeWithText("Escrever").performClick()
        ui.onNode(hasText("Sua vez. Pode falar.") and hasClickAction()).performClick()
        view = CallView(CallPhase.PAUSED, said, turns = 2)
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Voltar a conversar").performClick()
        ui.onNodeWithContentDescription("Desligar").performClick()
        assertEquals(listOf("tap", "pause", "help", "more time", "write", "tap", "resume", "hang up"), done)
        // Nothing speaks by itself: a voice that reads the screen aloud would be heard by the open microphone.
        fun below(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::below)
        assertTrue(below(ui.onRoot(useUnmergedTree = true).fetchSemanticsNode()).none { it.config.contains(SemanticsProperties.LiveRegion) })
    }

    @OptIn(ExperimentalTestApi::class)
    @Test
    fun aKeyboardBeginsWhereTheTurnIsTaken() {
        view = CallView(CallPhase.LISTENING, said, goals = listOf(true, false, false), turns = 2)
        open(two())
        ui.runOnIdle { keys.requestInputMode(InputMode.Keyboard) }
        ui.waitForIdle()
        fun press(k: Key) {
            ui.onRoot().performKeyInput { pressKey(k) }
            ui.waitForIdle()
        }
        fun focused() = ui.onAllNodes(isFocused()).fetchSemanticsNodes().firstOrNull()?.let { n -> n.config.getOrNull(SemanticsProperties.ContentDescription)?.joinToString() ?: n.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text }
        // Some phones give the first place away as soon as a keyboard comes, others when the first key is pressed.
        if (focused() == null) press(Key.Tab)
        assertEquals("Sua vez. Pode falar.", focused())
        press(Key.Enter)
        assertEquals(listOf("tap"), done)
        val met = ArrayList<String?>()
        repeat(6) {
            press(Key.Tab)
            met += focused()
        }
        assertEquals(listOf("Mais tempo", "Escrever", "Uma ajuda", "Pausar a ligação", "Desligar", "Objetivos"), met)
        ui.shot("ligacao-teclado")
        press(Key.Enter)
        assertEquals("goals", done.last())
        // And everything else can be reached: the buttons above, the goals and each word.
        repeat(40) {
            press(Key.Tab)
            met += focused()
        }
        assertTrue("$met", met.containsAll(listOf("Som do lugar", "Esconder legendas")) && met.any { it.orEmpty().startsWith("Objetivos: ") })
        assertEquals("a word is touched with the keyboard as with a finger", 1, ui.onAllNodes(hasContentDescription("Desligar")).fetchSemanticsNodes().size)
        ui.onAllNodes(hasContentDescription("Desligar")).onFirst().performClick()
        assertEquals("hang up", done.last())
    }
}
