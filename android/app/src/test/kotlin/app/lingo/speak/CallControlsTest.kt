package app.lingo.speak

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import app.lingo.core.scenario.Join
import app.lingo.core.scenario.Scenario
import app.lingo.core.talk.Aside
import app.lingo.core.talk.CaptionLines
import app.lingo.speak.data.Profile
import app.lingo.speak.talk.CallPhase
import app.lingo.speak.ui.CallScreen
import java.time.Duration
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Pausing, asking for more time and an aside on a call that is really going on (P2-06): the real session, stage and listener in real
 * time, with pretended voices and ears, see [World].
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class CallControlsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile
    private var call: RealCall? = null

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    @After
    fun goodbye() {
        call?.leave()
    }

    private fun cafe(): Scenario = kit.knowledge.situations.situations.first { it.title == "No café" }.let { Scenario(it, "olivia", opener = it.lines.first()) }
    private fun ring(s: Scenario = cafe()) = RealCall(ana, s).also { call = it; it.session.start() }

    /** Nine seconds of silence bring a hint. Whoever has just said that they need to think is left alone for as long again. */
    @Test
    fun moreTimeBeginsAtOnce() {
        World.enter()
        val c = ring()
        assertTrue(c.until(CallPhase.LISTENING))
        Thread.sleep(1_500)
        c.session.moreTime()
        Thread.sleep(9_500)
        assertEquals("eleven seconds, and nobody helps yet", emptyList<String>() to CallPhase.LISTENING, c.view.hints to c.view.phase)
        assertTrue("but nobody is left alone for ever", c.until(12) { it.hints.isNotEmpty() })
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue("and the answer is heard", c.until { it.turns == 1 })
    }

    @Test
    fun controlSilenceBringsAHint() {
        World.enter()
        val c = ring()
        assertTrue(c.until(CallPhase.LISTENING))
        assertTrue(c.until(11) { it.hints.isNotEmpty() })
    }

    /** On a real stage, with a written scene: somebody throws in a few words, and the floor stays where it was. */
    @Test
    fun anAsideLeavesTheFloorWhereItWas() {
        World.enter()
        val (scene, told) = kit.knowledge.groups.scenes.firstNotNullOf { g ->
            val lines = g.beats.first().lines.filter { it.who in 'A'..'C' && it.text.isNotEmpty() }
            val i = (1 until lines.size).firstOrNull { lines[it].join != Join.AFTER && lines[it].who != lines[it - 1].who && Aside.of(lines[it].text, lines[it].join) && !Aside.of(lines[it - 1].text, lines[it - 1].join) }
            if (i == null) null else g to (lines[i - 1].who to lines[i].who)
        }
        val people = scene.casts.first()
        val names = people.map { id -> app.lingo.core.people.People[id].name }
        val c = ring(Scenario(scene.situation, people.first(), opener = "", others = people.drop(1), place = scene.place))
        assertTrue("${c.view}", c.until(40) { v -> v.captions.any { it.aside } })
        val said = c.view.captions
        val at = said.indexOfFirst { it.aside }
        val floor = CaptionLines.of(said.take(at + 1), names)
        assertEquals("$said", names[told.first - 'A'], floor.holder!!.who)
        assertEquals(names[told.second - 'A'], said[at].who)
        assertTrue(c.until(CallPhase.LISTENING, 60))
        assertTrue("everything that was said in the turn is there: ${c.view.captions}", c.view.captions.size >= at + 1)
    }

    /** The screen lives in real time here, as the voices and the microphone do. */
    private fun until(what: String, seconds: Int = 40, ready: () -> Boolean) {
        val end = System.nanoTime() + seconds * 1_000_000_000L
        var last = System.nanoTime()
        while (!ready()) {
            assertTrue("$what: after $seconds s the screen says ${ui.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { it.config.toString().take(90) }}", System.nanoTime() < end)
            Thread.sleep(15)
            val ms = (System.nanoTime() - last) / 1_000_000
            last += ms * 1_000_000
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
            ui.mainClock.advanceTimeBy(ms)
        }
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun touch(label: String) = ui.onAllNodes(hasContentDescription(label) or hasText(label) and hasClickAction()).onFirst().performClick()

    /** From the ring to the report with the fingers: pause, come back, answer, hang up. */
    @Test
    fun aCallWithTheFingers() {
        World.enter()
        everythingIsHere()
        runBlocking { kit.settings.setStill(true) }
        var report = 0L
        var left = 0
        ui.mainClock.autoAdvance = false
        ui.show { CallScreen(ana, Json.encodeToString(Scenario.serializer(), cafe()), { report = it }) { left++ } }
        until("the ring") { seen("Chamando") }
        assertEquals("nothing to help with yet", 0, ui.onAllNodes(hasContentDescription("Pausar a ligação")).fetchSemanticsNodes().size)
        until("she speaks") { seen("Olivia está falando") }
        touch("Pausar a ligação")
        until("the pause") { seen("Pausado") }
        val opened = World.opened.get()
        assertEquals("no microphone is open in a pause", opened, World.closed.get())
        touch("Voltar a conversar")
        // What was cut is said again from its beginning, and then it is the learner's turn.
        until("my turn") { seen("Sua vez. Pode falar.") }
        World.say("I would like a coffee, please.", inMs = 400)
        until("it hears me") { seen("Ouvindo você") }
        until("she answers") { seen("Olivia está falando") }
        until("my turn again") { seen("Sua vez. Pode falar.") }
        touch("Desligar")
        until("the report") { report > 0 }
        assertEquals(0, left)
        assertEquals(listOf("I would like a coffee, please."), runBlocking { kit.dao.turns(report) }.filter { it.byLearner }.map { it.text })
        until("the marks") { runBlocking { kit.dao.session(report)!!.endedAt > 0 } }
        untilTheLineIsFree()
    }
}
