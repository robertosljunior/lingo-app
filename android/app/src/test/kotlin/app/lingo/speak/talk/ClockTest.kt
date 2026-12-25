package app.lingo.speak.talk

import app.lingo.core.people.People
import app.lingo.core.scenario.Join
import app.lingo.core.scenario.Scenario
import app.lingo.core.talk.CallClock
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Progress
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Origin
import app.lingo.speak.PretendAmbience
import app.lingo.speak.PretendEars
import app.lingo.speak.PretendMind
import app.lingo.speak.PretendSpeaker
import app.lingo.speak.PretendTalk
import app.lingo.speak.PretendVoice
import app.lingo.speak.RealCall
import app.lingo.speak.World
import app.lingo.speak.allowMicrophone
import app.lingo.speak.kit
import app.lingo.speak.newProfile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The clock of a call, told by the real stage and the real call. Only the voices and the loudspeaker are pretended, and that one plays in real time. */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class ClockTest {
    private val mei = People["mei"]
    private val tom = People["tom"]
    @Volatile private var cut = false

    /** Every line is a second long, made in five pieces. */
    private fun stage() = Stage(listOf(mei, tom), { cue, _, _, part ->
        delay(40)
        repeat(5) { part(Chunk(FloatArray(4800) { 0.1f }, 24_000, by = Origin(if (cue.who === tom) Engine.PIPER else Engine.PHONON))) }
    }, kit.sounds, kit.ambience)

    private fun CallClock.Entry.seconds(from: Long, to: Long) = (to - from) / 1e9

    @Test
    fun theStageTellsWhenEachLineIsHeard() = runBlocking(Dispatchers.Default) {
        val stage = stage()
        val seen = ArrayList<Progress>()
        assertNull(stage.progress("mei"))
        withTimeout(20_000) {
            val watch = launch { while (true) { stage.progress("mei")?.let { seen += it }; delay(20) } }
            stage.perform(flowOf(Cue(mei, "I have three cakes today."), Cue(mei, "They are all for you."), Cue(tom, "Lovely.")), 1f, { cut }) { }
            watch.cancel()
        }
        val (a, b, c) = stage.clock.lines
        for (e in listOf(a, b, c)) {
            assertEquals(1000.0, e.heard, 1.0)
            assertEquals("in the order in which it happens", listOf(e.asked, e.queued, e.ready, e.given, e.audible, e.over).sorted(), listOf(e.asked, e.queued, e.ready, e.given, e.audible, e.over))
            assertEquals("a second is heard for a second", 1.0, e.seconds(e.audible, e.over), 0.15)
            assertFalse(e.cut)
        }
        assertEquals(listOf(Engine.PHONON, Engine.PHONON, Engine.PIPER), listOf(a, b, c).map { it.by?.engine })
        assertEquals("said in one breath", 0.0, b.seconds(a.over, b.audible), 0.1)
        assertTrue("the next one waits for the end", c.audible >= b.over - 30_000_000)
        assertEquals(setOf(0, 1), seen.map { it.line }.toSet())
        assertTrue("it only grows: $seen", seen.filter { it.line == 0 }.let { s -> s.size > 20 && s.zipWithNext().all { (p, q) -> q.heard >= p.heard } && s.last().heard > 850 })
        assertTrue(seen.filter { it.whole }.all { it.heard + it.queued in 998..1000 })
        assertNull("nobody is speaking any more", stage.progress("mei"))
    }

    @Test
    fun whoIsCutOffIsCountedUpToThere() = runBlocking(Dispatchers.Default) {
        val stage = stage()
        withTimeout(20_000) {
            launch { while ((stage.progress("mei")?.heard ?: 0) < 400) delay(5); cut = true; stage.hush() }
            stage.perform(flowOf(Cue(mei, "I have three cakes today."), Cue(tom, "Lovely.")), 1f, { cut }) { }
        }
        val (a, b) = stage.clock.lines
        assertTrue("${a.heard}", a.cut && a.heard in 400.0..620.0)
        assertTrue("never heard", b.cut && b.audible == CallClock.NEVER && b.over != CallClock.NEVER)
        cut = false
        // The same words again: another line, from its beginning.
        withTimeout(20_000) { stage.perform(flowOf(Cue(mei, "I have three cakes today.")), 1f, { cut }) { } }
        assertEquals(1000.0, stage.clock.lines[2].heard, 1.0)
        assertFalse(stage.clock.lines[2].cut)
    }

    @Test
    fun twoWhoSpeakAtOnceAreBothFollowed() = runBlocking(Dispatchers.Default) {
        val stage = stage()
        var both = 0
        withTimeout(20_000) {
            val watch = launch { while (true) { if (stage.progress("mei") != null && stage.progress("tom") != null) both++; delay(20) } }
            stage.perform(flowOf(Cue(mei, "I have three cakes today."), Cue(tom, "No, wait!", Join.OVER)), 1f, { cut }) { }
            watch.cancel()
        }
        val (a, b) = stage.clock.lines
        assertTrue("cuts in before the end", b.audible < a.over)
        assertTrue("$both", both in 8..25)
    }

    /** What a real call leaves in the technical record: numbers and letters, no names and no words. */
    @Test
    fun theRecordOfACallHasNumbersOnly() {
        allowMicrophone()
        val ana = runBlocking { newProfile() }
        World.enter()
        val scene = kit.knowledge.situations.situations.first { it.title == "No café" }
        val c = RealCall(ana, Scenario(scene, "olivia", opener = scene.lines.first()))
        c.session.start()
        try {
            assertTrue("${c.view}", c.until(CallPhase.LISTENING))
            World.say("I would like a coffee, please.", inMs = 300)
            assertTrue("${c.view}", c.until { it.turns == 1 && it.phase == CallPhase.SPEAKING })
            assertTrue("${c.view}", c.until(CallPhase.LISTENING))
            c.session.end()
            assertTrue("${c.view}", c.until(CallPhase.DONE))
            assertTrue(c.soon(5) { "relógio A, boca" in World.notes() })
            assertTrue("the lips know what every line says, ${World.lips}", World.lips.size >= 2 && World.lips.all { it.size > 2 })
            val said = c.turns().filter { it.startsWith("they: ") }.flatMap { it.lowercase().split(Regex("[^a-z']+")) }.filter { it.length > 3 }.toSet()
            val notes = World.notes().lines().filter { "relógio" in it }.map { it.substringAfter("relógio") }
            println(notes.joinToString("\n"))
            assertTrue("$notes", notes.any { "A, PIPER quente" in it && "espera" in it })
            for (n in notes) assertTrue("$n: $said", n.lowercase().split(Regex("[^a-zà-ú']+")).none { it in said || it == "olivia" || it == "ana" })
        } finally {
            c.leave()
        }
    }
}
