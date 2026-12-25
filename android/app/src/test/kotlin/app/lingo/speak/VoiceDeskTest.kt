package app.lingo.speak

import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Line
import app.lingo.core.voice.Maker
import app.lingo.core.voice.Purpose
import app.lingo.core.voice.Reason
import app.lingo.speak.speech.Phonons
import app.lingo.speak.speech.Slot
import app.lingo.speak.speech.VoiceDesk
import app.lingo.speak.speech.Voices
import app.lingo.speak.speech.Networks
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Who speaks on a phone: everything that is said asks the same desk, and a voice on trial can never take the talk down. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [PretendVoice::class])
class VoiceDeskTest {
    private var here = true
    private var wish = listOf(Engine.PHONON)
    private var opened = 0
    private val line = Line("grace", "It's good to see you.", owner = 1)

    private val networks by lazy { Networks(kit.app.assets) { File(kit.app.filesDir, "nowhere/$it").apply { parentFile!!.mkdirs() } } }

    /** The new voices of this phone have damaged files: they never open, unless [others] stand in for them. */
    private fun desk(others: Map<Engine, Maker> = emptyMap(), clock: () -> Long = { System.nanoTime() / 1_000_000 }) = VoiceDesk(
        Slot("vozes") { Voices(networks, File(kit.app.filesDir, "voices"), kit.app.cacheDir.apply { mkdirs() }, 2, { kit.knowledge.homographs }) { kit.knowledge.lexicon } },
        Slot("vozes novas") { opened++; Phonons(networks, File(kit.app.filesDir, "nothing")) }, wishes = { wish }, installed = { here }, others = others, clock = clock,
    )

    private fun VoiceDesk.said(l: Line) = runBlocking { val chunks = ArrayList<Chunk>(); say(l) { chunks += it; true } to chunks }

    @Before
    fun words() {
        File(kit.app.filesDir, "voices").let { d -> for (b in listOf("british", "american")) File(d, b).apply { mkdirs() }.let { File(it, "lexicon.txt").writeText("hello || h e l oʊ\n") } }
    }

    @Test
    fun whoAskedForNothingHasTheUsualVoices() {
        wish = emptyList()
        val d = desk()
        for (p in Purpose.entries) for (who in listOf("grace", "olivia", "isla", "zoe")) d.choose(line.copy(person = who, purpose = p)).let { assertNull(it.because); assertTrue(it.engine == Engine.PIPER || it.engine == Engine.POCKET) }
        assertEquals("the experiment is not even opened", 0, opened)
    }

    @Test
    fun theReasonIsToldAndTheUsualVoiceSpeaks() {
        here = false
        val d = desk()
        d.choose(line).let { assertEquals(Reason.NOT_INSTALLED, it.because); assertEquals(Engine.POCKET, it.engine) }
        here = true
        assertEquals("nobody from Scotland among them", Reason.NO_VOICE, d.choose(line.copy(person = "isla")).because)
        assertEquals(Engine.PHONON, d.choose(line).engine)
        assertNull(d.choose(line).because)
    }

    /** Files that do not open: the line is heard once, in the usual voice, and after three falls nobody tries any more. */
    @Test
    fun aVoiceThatDoesNotOpenTakesNothingDown() {
        val d = desk()
        val (said, chunks) = d.said(line)
        assertEquals(Engine.PHONON, said.asked)
        assertEquals(Engine.POCKET, said.spoke)
        assertEquals(Reason.RESTING, said.because)
        assertTrue(chunks.isNotEmpty())
        assertEquals(1, opened)
        d.said(line.copy(text = "How are you?", said = "How are you?"))
        assertEquals("within a call a person keeps the voice they have", 1, opened)
        for (who in listOf("marcus", "olivia")) d.said(line.copy(person = who))
        assertEquals(3, opened)
        d.said(line.copy(person = "tom"))
        assertEquals("three falls are enough", 3, opened)
        assertEquals(Reason.RESTING, d.choose(line.copy(person = "tom")).because)
        d.changed()
        assertNull("a new choice in the options is a new chance", d.choose(line).because)
        // Whoever compares is told, and is not given another voice in secret.
        assertTrue(runBlocking { runCatching { d.preview(Engine.PHONON, line) { true } } }.isFailure)
    }

    @Test
    fun theSameLineIsMadeOnce() {
        wish = emptyList()
        val d = desk()
        assertFalse(d.ready(line))
        assertFalse(d.said(line).first.kept)
        assertTrue(d.ready(line) && d.said(line).first.kept)
        assertFalse("another person says it in another way", d.ready(line.copy(person = "olivia")))
        d.changed()
        assertFalse("another choice, another sound", d.ready(line))
        assertNotNull(d.choose(line).ability)
    }

    /** Pauses between sentences belong to the voices that read a list; their pace is inside the sound. */
    @Test
    fun theVoicesOfTheListBreatheAndKeepThePace() {
        wish = emptyList()
        val d = desk()
        val (_, chunks) = d.said(line.copy(person = "olivia", text = "Hello. Hello. Hello.", said = "Hello. Hello. Hello.", pace = 0.8f))
        assertEquals(3, chunks.size)
        assertTrue("nothing is left for the player", chunks.all { it.stretch == 1f })
        assertTrue("a breath before the second sentence", chunks[1].pcm.size > chunks[0].pcm.size && chunks[1].pcm.take(100).all { it == 0f })
        val (_, slow) = d.said(line.copy(pace = 0.8f))
        assertTrue("the voices that read letters leave it to the player", slow.all { it.stretch == 0.8f })
    }

    /** A phone where each kind of voice takes its own time for a second of sound. Each line lasts two seconds and comes in ten pieces. */
    private inner class SlowPhone(vararg speeds: Pair<Engine, Float>) {
        private var now = 0L
        val speed = mutableMapOf(*speeds)
        private var n = 0
        val desk = desk(Engine.entries.associateWith { e -> Maker { _, _, _, wanted, onChunk ->
            repeat(10) {
                now += (speed.getValue(e) * 200).toLong()
                if (!wanted() || !onChunk(Chunk(FloatArray(4800) { 0.1f }, 24_000))) return@Maker
            }
        } }) { now }

        /** Who says the next [lines] of [who], and when the first of the last one is heard, in milliseconds. */
        fun talk(who: String, lines: Int = 1): List<Engine> = List(lines) { n++; desk.said(Line(who, "It is good to see you $n.", owner = 1)).first.spoke }
        fun call(vararg who: String) = runBlocking { desk.prepare(who.map { Line(it, "") }, "Ana") }
        fun waited(who: String): Long = runBlocking { val began = now; var first = -1L; desk.say(Line(who, "It is good to see you ${n++}.", owner = 1)) { if (first < 0) first = now - began; true }; first }
    }

    @Test
    fun aVoiceThatIsTooSlowGivesWayOnlyToAQuickerOne() {
        val p = SlowPhone(Engine.PHONON to 1.5f, Engine.PIPER to 0.5f, Engine.POCKET to 3f)
        p.call("olivia")
        assertEquals(listOf(Engine.PHONON, Engine.PHONON, Engine.PHONON, Engine.PIPER, Engine.PIPER, Engine.PIPER, Engine.PIPER), p.talk("olivia", 7))
        // The other voice of Grace is heavier than the new one on every machine that was measured.
        assertEquals(Engine.PHONON, p.talk("grace").single())
        assertEquals(Reason.TOO_SLOW, p.desk.choose(line.copy(person = "olivia")).because)
        p.call("olivia")
        assertEquals("the next call remembers it", Engine.PIPER, p.talk("olivia").single())
    }

    @Test
    fun onAPhoneWhereEverythingIsSlowTheNewVoicesComeBackWithTheNextCall() {
        val p = SlowPhone(Engine.PHONON to 1.5f, Engine.PIPER to 2.5f, Engine.POCKET to 5f)
        p.call("olivia")
        assertEquals("within a call nobody changes the voice twice", List(3) { Engine.PHONON } + List(5) { Engine.PIPER }, p.talk("olivia", 8))
        p.call("olivia")
        assertEquals(List(4) { Engine.PHONON }, p.talk("olivia", 4))
    }

    @Test
    fun aSlowVoiceThinksLongerInsteadOfStumbling() {
        val p = SlowPhone(Engine.PHONON to 1.4f, Engine.PIPER to 0.5f, Engine.POCKET to 3f)
        assertEquals("nothing is known of this phone yet", 280, p.waited("marcus"))
        repeat(2) { p.waited("marcus") }
        assertTrue("some pieces are kept back", p.waited("marcus") > 800)
        p.speed[Engine.PHONON] = 0.4f
        repeat(3) { p.waited("marcus") }
        assertEquals("a quick one begins at once", 80, p.waited("marcus"))
    }
}
