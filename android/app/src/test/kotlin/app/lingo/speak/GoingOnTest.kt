package app.lingo.speak

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import app.lingo.core.people.People
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.Turn
import app.lingo.core.talk.Cue
import app.lingo.core.talk.GroupTalk
import app.lingo.speak.data.Profile
import app.lingo.speak.talk.CallPhase
import app.lingo.speak.talk.CallSession
import app.lingo.speak.talk.GoingOn
import app.lingo.speak.talk.GroupPartner
import app.lingo.speak.talk.GuidedPartner
import app.lingo.speak.talk.Partner
import app.lingo.speak.ui.Shell
import kotlin.random.Random
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A call whose line was cut goes on (P2-03): the same scene from where it was, with everything that was said, counted once. */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class GoingOnTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())
    private lateinit var ana: Profile

    @Before
    fun someone() {
        allowMicrophone()
        everythingIsHere()
        ana = runBlocking { newProfile() }
    }

    private val answers = listOf("I am fine, thank you", "I think it is a good idea", "Yes, I would like that very much", "We can go there tomorrow with my sister")
    private fun words(c: List<Cue>) = c.map { "${it.who?.name}: ${it.text}" }

    /** Every written scene: cut after each of its answers, it says the same afterwards as if nothing had happened. */
    @Test
    fun theSceneIsWhereItWas() = runTest(timeout = 5.minutes) {
        var compared = 0
        suspend fun same(name: String, people: Int, make: () -> Partner) {
            for (cutAt in 1..3) {
                val whole = make()
                val before = ArrayList<Turn>()
                before += Turn(false, words(whole.begin().toList()).joinToString("\n"))
                for (i in 0 until cutAt) {
                    before += Turn(true, answers[i])
                    before += Turn(false, words(whole.answer(answers[i], i + 1).toList()).joinToString("\n"))
                }
                if (whole.finished) continue
                val next = words(whole.answer(answers[cutAt], cutAt + 1).toList())
                // Cut while somebody spoke, and cut before anybody had answered.
                val again = make().also { assertEquals(null, it.caughtUp(before)) }
                assertEquals("$name, cut after $cutAt", next, words(again.answer(answers[cutAt], cutAt + 1).toList()))
                val waiting = make().caughtUp(before.dropLast(1) + Turn(false, "x") + Turn(true, answers[cutAt]))
                assertEquals("$name, cut before an answer", next, words(waiting!!.toList()))
                compared++
            }
            assertTrue(people > 0)
        }
        for (g in kit.knowledge.groups.scenes) {
            val people = g.casts.first().map { People[it] }
            same(g.situation.title, people.size) { GroupPartner(GroupTalk(g, people, "Ana", Random(5), kit.knowledge.meaning)) }
        }
        for (s in kit.knowledge.situations.situations.filter { it.lines.isNotEmpty() }.take(60)) {
            val scenario = Scenario(s, "olivia", opener = s.lines.first())
            same(s.title, 1) { GuidedPartner(scenario, "Ana", kit.knowledge.situations.talk(s.id), kit.knowledge.meaning, Random(5)) }
        }
        println("GOING ON: $compared cuts compared")
        assertTrue("$compared", compared > 150)
    }

    @Test
    fun whoSpokeLastAsksAgain() {
        val people = listOf("marcus", "zoe").map { People[it] }
        val said = listOf(Turn(false, "Marcus: Three hours is nothing.\nZoe: You're not helping, Dad. I am tired. Ana, what did the screen say?"), Turn(true, "It says two hours"))
        val (who, words) = GoingOn.last(said, people)
        assertEquals("Zoe" to listOf("I am tired.", "Ana, what did the screen say?"), who.name to words)
        assertEquals("Olivia", GoingOn.last(listOf(Turn(false, "Hi! What can I get for you?")), listOf(People["olivia"])).first.name)
        assertEquals("", GoingOn.soFar(emptyList(), people, "Ana"))
        assertTrue("Ana: It says two hours" in GoingOn.soFar(said, people, "Ana"))
    }

    private fun flight(): Scenario = kit.knowledge.groups.scenes.first { it.situation.title == "Voo atrasado" }.let { Scenario(it.situation, "marcus", opener = "", others = listOf("zoe"), place = it.place) }

    /** A call as the battery left it: rung, asked, answered, and answered again. */
    private fun cutOff(): Long = runBlocking {
        val id = kit.study.startCall(ana, flight())
        kit.study.addTurn(id, 0, false, "Marcus: Three hours is nothing. I once waited eleven.\nZoe: You're not helping, Dad. Ana, what did the screen say?")
        kit.study.addTurn(id, 1, true, "It says that we have to wait for two hours", FloatArray(16_000))
        kit.study.addTurn(id, 2, false, "Zoe: Two hours! Ana, what can we do until then?")
        id
    }

    private fun soon(seconds: Int = 30, ready: () -> Boolean): Boolean {
        val until = System.nanoTime() + seconds * 1_000_000_000L
        while (System.nanoTime() < until) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            if (ready()) return true
            Thread.sleep(20)
        }
        return false
    }

    /** The real session: the same row, the same goals, the next number, and one report at the end. */
    @Test
    fun theCallGoesOn() {
        World.enter()
        val id = cutOff()
        val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        val session = CallSession(kit, ana, flight(), Noise.OFF, scope, id)
        fun turns() = runBlocking { kit.dao.turns(id) }
        try {
            session.start()
            assertTrue("it is the same call", soon { session.state.value.sessionId == id && session.state.value.turns == 1 })
            assertTrue("${session.state.value.phase}", soon { session.state.value.phase == CallPhase.LISTENING })
            val back = turns().last()
            assertTrue(back.text, back.text.startsWith("Zoe: ") && listOf("cut off", "line went dead", "lost the connection").any { it in back.text } && back.text.endsWith("Ana, what can we do until then?"))
            World.say("We can walk around and buy some coffee")
            assertTrue(soon { turns().any { it.text.startsWith("We can walk around") } })
            assertTrue("somebody answers", soon { session.state.value.phase == CallPhase.LISTENING && turns().size >= 6 })
            session.end()
            assertTrue(soon { session.state.value.phase == CallPhase.DONE })
            assertTrue("the report", soon(60) { runBlocking { kit.dao.session(id)!!.endedAt > 0 } })
        } finally {
            session.end()
            scope.cancel()
        }
        assertEquals("one after the other, and none twice", turns().indices.toList(), turns().map { it.position })
        assertEquals(1, runBlocking { kit.dao.allSessions(ana.id) }.size)
        assertEquals("what was said before counts too", 2, runBlocking { kit.dao.session(id)!! }.turns)
        assertEquals(1, runBlocking { kit.dao.daysNow(ana.id) }.single().calls)
    }

    /** Taken up again and left before anybody has said a word: nothing of what was there is lost. */
    @Test
    fun hangingUpAtOnceLosesNothing() {
        World.enter()
        val id = cutOff()
        repeat(3) {
            val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
            val session = CallSession(kit, ana, flight(), Noise.OFF, scope, id)
            session.start()
            Thread.sleep(150L * it)
            scope.cancel()
            soon(3) { kit.calling.value == 0L }
            assertEquals(3, runBlocking { kit.dao.turns(id) }.size)
            assertEquals(0L, runBlocking { kit.dao.session(id) }!!.endedAt)
        }
    }

    /** From the first screen, with a finger. */
    @Test
    fun theFirstScreenOffersIt() {
        World.enter()
        Settings.Global.putFloat(ui.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val id = cutOff()
        fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        ui.show { Shell() }
        ui.waitUntil(20_000) { seen("A ligação caiu no meio") }
        ui.waitForIdle()
        assertTrue(seen("Voo atrasado") && seen("Com Marcus e Zoe.") && seen("objetivo"))
        assertFalse("not offered a second time", seen("ficou sem relatório"))
        assertEquals("one large button", 1, ui.onAllNodes(hasText("Continuar a ligação") and hasClickAction()).fetchSemanticsNodes().size)
        assertTrue("and its report is there for whoever has had enough", seen("Ver o relatório"))
        ui.shot("hoje-ligacao-que-caiu")
        ui.onNodeWithText("Continuar a ligação").performClick()
        ui.waitUntil(30_000) { ui.onAllNodes(hasContentDescription("Desligar")).fetchSemanticsNodes().isNotEmpty() }
        ui.waitUntil(30_000) { kit.calling.value == id }
        ui.onAllNodes(hasContentDescription("Desligar")).onFirst().performClick()
        ui.waitUntil(60_000) { runBlocking { kit.dao.session(id)!!.endedAt > 0 } }
        assertEquals("nothing was lost by hanging up", true, runBlocking { kit.dao.turns(id) }.count { it.byLearner } == 1)
    }
}
