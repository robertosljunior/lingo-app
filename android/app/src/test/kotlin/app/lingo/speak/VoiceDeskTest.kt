package app.lingo.speak

import android.media.AudioTrack
import app.lingo.core.people.People
import app.lingo.core.voice.Ability
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Ending
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Line
import app.lingo.core.voice.Maker
import app.lingo.core.voice.Purpose
import app.lingo.core.voice.Reason
import app.lingo.core.voice.WordList
import app.lingo.speak.speech.Phonons
import app.lingo.speak.speech.Slot
import app.lingo.speak.speech.Studio
import app.lingo.speak.speech.VoiceDesk
import app.lingo.speak.speech.Voices
import app.lingo.speak.speech.Networks
import app.lingo.speak.talk.Booth
import app.lingo.speak.talk.Senses
import java.io.File
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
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
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadows.ShadowAudioTrack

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
    private fun desk(others: Map<Engine, Studio> = emptyMap(), patience: Long = 6000, clock: () -> Long = { System.nanoTime() / 1_000_000 }) = VoiceDesk(
        Slot("vozes") { Voices(networks, File(kit.app.filesDir, "voices"), kit.app.cacheDir.apply { mkdirs() }, 2, { kit.knowledge.homographs }) { kit.knowledge.lexicon } },
        Slot("vozes novas") { opened++; Phonons(networks, File(kit.app.filesDir, "nothing")) }, wishes = { wish }, installed = { here }, others = others, clock = clock, sounds = kit.knowledge::spoken, patience = patience,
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
        for (who in listOf("marcus", "tom")) d.said(line.copy(person = who))
        assertEquals(3, opened)
        d.said(line.copy(person = "tom"))
        assertEquals("three falls are enough", 3, opened)
        assertEquals(Reason.RESTING, d.choose(line.copy(person = "tom")).because)
        d.changed()
        assertNull("a new choice in the options is a new chance", d.choose(line).because)
        // Whoever compares is told, and is not given another voice in secret.
        assertTrue(runBlocking { runCatching { d.preview(Engine.PHONON, line) { true } } }.isFailure)
    }

    /** Hearing oneself is playing a recording: no voice of any kind is asked for it. */
    @Test
    fun nobodyImitatesTheLearner() = runBlocking {
        val asked = ArrayList<String>()
        kit.senses = object : Senses by kit.senses {
            override suspend fun say(line: Line, onChunk: (Chunk) -> Boolean): app.lingo.core.voice.Said { asked += line.text; error("nobody was to speak") }
            override suspend fun preview(engine: Engine, line: Line, onChunk: (Chunk) -> Boolean): app.lingo.core.voice.Said { asked += line.text; error("nobody was to speak") }
        }
        val booth = Booth(kit, newProfile())
        booth.playMine(FloatArray(16_000) { 0.1f }, 100, 600)
        assertNull(booth.problem.value)
        assertEquals(emptyList<String>(), asked)
        // The same booth does ask when somebody else is to speak.
        booth.say(app.lingo.core.people.People["olivia"], "Hello there.")
        assertEquals(listOf("Hello there."), asked)
        booth.close()
    }

    /**
     * P0-04. Asked to speak slowly, Dorothy pauses between two ideas, for as long as her voice does it, and Grace where a comma is written: only
     * they gained by it in the exam of tools/lab/voice_phrasing.py. At the pace of a conversation, and for everybody else, nothing changes.
     */
    @Test
    fun nobodyPausesInAnotherWayBeforePeopleHaveListened() {
        wish = emptyList()
        assertTrue(People.cast.map { Voices.ability(it.id) }.all { it.breathes == 0f && it.rests == 0f })
        val d = desk()
        fun given(who: String, pace: Float, text: String = "My cousin is getting married on Saturday and I have nothing to wear."): Pair<Boolean, Float> {
            World.pauses.clear()
            d.said(line.copy(person = who, text = text, said = text, pace = pace))
            return World.pauses.entries.single().let { (it.key.count { c -> c == ',' } == 1) to it.value }
        }
        for (who in listOf("dorothy", "olivia")) for (pace in listOf(0.72f, 0.85f, 1f)) assertEquals("$who at $pace", false to 0.2f, given(who, pace))
        // Of her the player does the pace: one sound serves them all.
        assertEquals(false to 0.2f, given("grace", 0.72f))
        assertEquals("a comma that is written stays", true to 0.2f, given("grace", 0.72f, "When you get home, call me and tell me all about it."))
    }

    /** "We could start small, [mm-hmm] and then see": a pause that was cut to a fifth has no room for that. Only this line keeps its own. */
    @Test
    fun whereSomebodyMurmursThePauseStays() {
        wish = emptyList()
        val d = desk()
        fun pause(l: Line): Float? {
            World.pauses.clear()
            d.said(l)
            return World.pauses.values.singleOrNull()
        }
        for (who in listOf("olivia", "grace")) {
            val l = line.copy(person = who, text = "We could start small, and then we see.", said = "We could start small, and then we see.")
            assertEquals(1f, pause(l.copy(pauses = true)))
            assertEquals("what was made for that is not played as plain talk", 0.2f, pause(l))
            assertEquals("each is made once", null, pause(l.copy(pauses = true)))
        }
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

    /** The lips get the sounds of a line once, with its first piece: those that this very voice says, also when it helps out or when the line was kept (P0-07). */
    @Test
    fun theFirstPieceTellsTheLipsWhatIsSaid() {
        val d = desk()
        val melting = line.copy(text = "What do you want to do?", said = "Whatcha wanna do?")
        fun told(chunks: List<Chunk>): String {
            assertTrue("the others go on", chunks.drop(1).all { it.says == null })
            return chunks.first().says!!.sounds.filterNotNull().joinToString(" ")
        }
        // Grace asks for the new voice, whose files are damaged. The one that helps out says every word.
        val (said, chunks) = d.said(melting)
        assertEquals(Engine.POCKET, said.spoke)
        assertTrue(told(chunks), chunks.size > 1 && "D UW Y UW" in told(chunks))
        assertTrue("Olivia melts them", "CH" in told(d.said(melting.copy(person = "olivia")).second))
        assertTrue("kept, and told again", d.said(melting).let { (again, all) -> again.kept && told(all) == told(chunks) })
    }

    /** Pauses between sentences belong to the voices that read a list; their pace is inside the sound. */
    @Test
    fun theVoicesOfTheListKeepThePaceThemselves() {
        wish = emptyList()
        val d = desk()
        World.made.clear()
        val slowly = line.copy(person = "olivia", text = "Hello. Hello. Hello.", said = "Hello. Hello. Hello.", pace = 0.8f)
        assertTrue("nothing is left for the player", d.said(slowly).second.all { it.stretch == 1f })
        assertEquals("the whole text in one go, as people who listened liked it", listOf("Hello. Hello. Hello."), World.made.toList())
        assertEquals("slower than the voice can the player does the rest", 0.44f / 0.55f, d.said(slowly.copy(pace = 0.44f)).second.first().stretch, 1e-3f)
        val (_, slow) = d.said(line.copy(pace = 0.8f))
        assertTrue("the voices that read letters leave it to the player", slow.all { it.stretch == 0.8f })
    }

    /** A kind of voice that does what [work] says, for Grace and Marcus. */
    private class Pretending(private val work: Maker) : Studio, Maker by work {
        override var awake = false
        var obstacle: Reason? = null
        var late = 0
        override fun ability(person: String) = if (person == "grace" || person == "marcus") Ability(Engine.QWEN, "pretend-$person", streams = true) else null
        override fun obstacle(line: Line) = obstacle
        override suspend fun wake() { awake = true }
        override suspend fun free() { awake = false }
        override fun late() { late++ }
    }

    private val sound = Chunk(FloatArray(4800) { 0.1f }, 24_000)

    /** Everybody has their own switch, people without that voice keep theirs, and what stands in the way is told. */
    @Test
    fun theExperimentSpeaksOnlyWhereItMay() {
        val q = Pretending { _, _, _, _, onChunk -> onChunk(sound) }
        val d = VoiceDesk(desk().let { Slot("vozes") { error("nobody opens it") } }, Slot("vozes novas") { error("nobody opens it") }, wishes = { owner -> if (owner == 1L) listOf(Engine.QWEN) else emptyList() }, installed = { here }, others = mapOf(Engine.QWEN to q))
        assertEquals(Engine.QWEN, d.choose(line).engine)
        assertEquals("another learner", Engine.POCKET, d.choose(line.copy(owner = 2)).engine)
        for (who in listOf("olivia", "isla", "zoe")) d.choose(line.copy(person = who)).let { assertEquals(Engine.PIPER, it.engine); assertEquals(Reason.NO_VOICE, it.because) }
        for (r in listOf(Reason.UNTESTED, Reason.TOO_SLOW, Reason.NO_ROOM, Reason.RESTING)) {
            q.obstacle = r
            d.choose(line).let { assertEquals(Engine.POCKET, it.engine); assertEquals(r, it.because); assertEquals(Engine.QWEN, it.asked) }
        }
        q.obstacle = null
        here = false
        assertEquals(Reason.NOT_INSTALLED, d.choose(line).because)
        here = true
        runBlocking {
            d.prepare(listOf(line), "Ana")
            assertTrue("awake for a call that needs it", q.awake && d.awake)
            wish = emptyList()
            desk(mapOf(Engine.QWEN to q)).prepare(listOf(line), "Ana")
            assertFalse("and gone for one that does not", q.awake)
        }
    }

    /** It breaks before anybody has heard anything: the usual voice says the line, once. It breaks later: nobody begins again. */
    @Test
    fun aLineIsNeverHeardTwice() {
        wish = listOf(Engine.QWEN)
        var pieces = 0
        val d = desk(mapOf(Engine.QWEN to Pretending { _, _, _, _, onChunk -> repeat(pieces) { onChunk(sound) }; error("broken") }))
        d.said(line).let { (said, chunks) ->
            assertEquals(Engine.POCKET, said.spoke)
            assertEquals(Reason.RESTING, said.because)
            assertEquals(Ending.Whole, said.ending)
            assertTrue(chunks.isNotEmpty() && chunks.none { it === sound })
        }
        d.changed()
        pieces = 2
        d.said(line).let { (said, chunks) ->
            assertEquals(Engine.QWEN, said.spoke)
            assertTrue((said.ending as Ending.Failed).heard)
            assertEquals("what was heard, and nothing else", 2, chunks.size)
        }
        assertEquals("the rest of the call is said by the usual voice", Engine.POCKET, d.choose(line).engine)
    }

    /** Whoever hangs up or interrupts is obeyed, and that is no failure. */
    @Test
    fun whoeverInterruptsIsObeyed() {
        wish = listOf(Engine.QWEN)
        var made = 0
        val d = desk(mapOf(Engine.QWEN to Pretending { _, _, _, wanted, onChunk -> while (made < 100 && wanted()) { made++; onChunk(sound) } }))
        val said = runBlocking { var n = 0; d.say(line) { ++n < 3 } }
        assertEquals(Ending.Stopped, said.ending)
        assertEquals(3, made)
        assertEquals("nobody lost their voice for that", Engine.QWEN, d.choose(line).engine)
        assertFalse("half a line is not kept", d.ready(line))
    }

    /** What cannot keep up with itself is compared as a whole, and says nothing in secret. */
    @Test
    fun aPreviewIsHeardWhenItIsFinished() {
        wish = emptyList()
        val order = ArrayList<String>()
        val d = desk(mapOf(Engine.QWEN to Pretending { _, _, _, _, onChunk -> repeat(3) { order += "made"; onChunk(sound) } }))
        val said = runBlocking { d.preview(Engine.QWEN, line.copy(purpose = Purpose.PREVIEW)) { order += "heard"; true } }
        assertEquals(List(3) { "made" } + List(3) { "heard" }, order)
        assertEquals(Engine.QWEN, said.spoke)
        assertEquals("a preview turns nothing on", Engine.POCKET, d.choose(line).engine)
    }

    /** The new voice gives way, and the usual one says the name as at home, although nobody had prepared it for this call. */
    @Test
    fun whoeverHelpsOutKnowsTheNameToo() {
        wish = listOf(Engine.QWEN)
        val d = desk(mapOf(Engine.QWEN to Pretending { _, _, _, _, _ -> error("broken") }))
        runBlocking { d.prepare(listOf(line), "João") }
        World.made.clear()
        d.said(line.copy(person = "olivia", text = "Hi, João!", said = "Hi, João!"))
        assertEquals("the list has the name under a name of its own", listOf("Hi, ${WordList.ownName("joao")}!"), World.made.toList())
    }

    /** One and a half gigabytes do not stay next to the voice that helps out. */
    @Test
    fun aVoiceThatGaveWayGivesBackItsMemory() {
        wish = listOf(Engine.QWEN)
        var broken = false
        val q = Pretending { _, _, _, _, onChunk -> if (broken) error("broken"); onChunk(sound) }
        val d = desk(mapOf(Engine.QWEN to q))
        val two = listOf(line, line.copy(person = "marcus"))
        runBlocking { d.prepare(two, "Ana") }
        d.said(line)
        assertTrue(q.awake)
        broken = true
        d.said(line.copy(text = "One.", said = "One."))
        assertTrue("Marcus may still speak with it", q.awake)
        d.said(two[1].copy(text = "Two.", said = "Two."))
        assertFalse("nobody here will ask it again", q.awake)
    }

    /** It had to be opened first, and came too late for one line: that says nothing about how quick it is. */
    @Test
    fun aColdStartIsNoProofOfSlowness() {
        wish = listOf(Engine.QWEN)
        val q = Pretending { _, _, _, wanted, onChunk -> while (wanted()) delay(20); onChunk(sound) }
        val d = desk(mapOf(Engine.QWEN to q), patience = 200)
        assertEquals(Engine.POCKET, d.said(line).first.spoke)
        assertEquals("nothing is written down against it", 0, q.late)
        assertEquals("another person may try", Engine.QWEN, d.choose(line.copy(person = "marcus")).engine)
        q.awake = true
        d.said(line.copy(person = "marcus"))
        assertEquals("awake and still too late", 1, q.late)
    }

    /** Listening to a sentence takes as long as it lasts. That is no time of making it, and never spent on the thread of the screen. */
    @Test
    @Config(sdk = [35], shadows = [PretendVoice::class, SlowTrack::class])
    fun listeningIsNoWork() = runBlocking {
        var inHere = 0L
        SlowTrack.begin()
        kit.senses = object : Senses by kit.senses {
            override suspend fun say(line: Line, onChunk: (Chunk) -> Boolean): app.lingo.core.voice.Said {
                val t = System.nanoTime()
                repeat(5) { onChunk(sound) }
                inHere = (System.nanoTime() - t) / 1_000_000
                return app.lingo.core.voice.Said(Engine.PIPER, Engine.PIPER, null, "", false, Ending.Whole, 1, inHere, 1f)
            }
        }
        val booth = Booth(kit, newProfile())
        val t = System.nanoTime()
        booth.say(app.lingo.core.people.People["olivia"], "Hello there.")
        val whole = (System.nanoTime() - t) / 1_000_000
        assertTrue("the voice stood still for $inHere ms", inHere < 100)
        assertTrue("and the sentence was heard to its end, $whole ms", whole >= 900)
        assertTrue("${SlowTrack.threads}", SlowTrack.threads.isNotEmpty() && Thread.currentThread().name !in SlowTrack.threads)
        booth.close()
    }

    /** Opening a player takes a moment. Whoever stops the sentence in that moment does not hear it afterwards, and the next one is heard. */
    @Test
    @Config(sdk = [35], shadows = [PretendVoice::class, SlowTrack::class])
    fun aStopWhileThePlayerOpensIsNotLost() = runBlocking {
        SlowTrack.begin(opening = 400)
        kit.senses = object : Senses by kit.senses {
            override suspend fun say(line: Line, onChunk: (Chunk) -> Boolean) = onChunk(sound).let { app.lingo.core.voice.Said(Engine.PIPER, Engine.PIPER, null, "", false, Ending.Whole, 1, 1, 1f) }
        }
        val booth = Booth(kit, newProfile())
        val olivia = app.lingo.core.people.People["olivia"]
        val saying = launch(Dispatchers.Default) { booth.say(olivia, "Hello there.") }
        while (SlowTrack.opened == 0) delay(5)
        booth.hush()
        saying.join()
        assertTrue("written after the stop by ${SlowTrack.threads}", SlowTrack.threads.isEmpty())
        SlowTrack.begin()
        booth.say(olivia, "Hello there.")
        assertTrue("the next one is heard", SlowTrack.threads.isNotEmpty())
        booth.close()
    }

    /** The end of the example would be taken for the learner. */
    @Test
    @Config(sdk = [35], shadows = [PretendVoice::class, SlowTrack::class])
    fun whoeverRecordsDoesItInSilence() = runBlocking {
        SlowTrack.begin()
        val before = kit.senses
        var late = -1
        kit.senses = object : Senses by before {
            override suspend fun say(line: Line, onChunk: (Chunk) -> Boolean) = onChunk(Chunk(FloatArray(4096 * 40) { 0.1f }, 24_000)).let { app.lingo.core.voice.Said(Engine.PIPER, Engine.PIPER, null, "", false, Ending.Whole, 1, 1, 7f) }
            override suspend fun listen(turn: app.lingo.core.talk.TurnDetector, giveUpMs: Int, finishNow: () -> Boolean, onPause: (app.lingo.speak.audio.Pause) -> Unit, onHear: (app.lingo.speak.audio.Hearing) -> Unit): FloatArray? {
                val heard = SlowTrack.written
                delay(500)
                late = SlowTrack.written - heard
                return null
            }
        }
        val booth = Booth(kit, newProfile())
        val saying = launch(Dispatchers.Default) { booth.say(app.lingo.core.people.People["olivia"], "A long sentence that goes on.") }
        while (SlowTrack.written < 2) delay(5)
        booth.take("Hello there.")
        assertTrue("$late pieces of the example went into the microphone", late in 0..1)
        saying.join()
        booth.close()
    }

    /** A loudspeaker that takes a tenth of a second for whatever it is given, as a full one does. */
    @Implements(AudioTrack::class)
    class SlowTrack : ShadowAudioTrack() {
        @Volatile private var gone = false

        @Implementation
        override fun play() {
            super.play()
            opened++
            Thread.sleep(toOpen)
        }

        @Implementation
        fun write(pcm: FloatArray, offset: Int, size: Int, mode: Int): Int {
            if (gone) return AudioTrack.ERROR_INVALID_OPERATION
            threads += Thread.currentThread().name
            written++
            Thread.sleep(100)
            return size
        }

        @Implementation
        fun release() {
            gone = true
        }

        companion object {
            val threads: MutableSet<String> = Collections.synchronizedSet(HashSet())
            @Volatile var opened = 0
            @Volatile var written = 0
            private var toOpen = 0L

            fun begin(opening: Long = 0) {
                threads.clear()
                opened = 0
                written = 0
                toOpen = opening
            }
        }
    }

    /** With the language model in memory there is no room left for the large voice: it goes, and the talk goes on. */
    @Test
    fun theLargeVoiceGoesBeforeTheTalkDoes() {
        wish = listOf(Engine.QWEN)
        val q = Pretending { _, _, _, _, onChunk -> onChunk(sound) }
        val d = desk(mapOf(Engine.QWEN to q))
        val two = listOf(line, line.copy(person = "marcus"))
        runBlocking { d.prepare(two, "Ana") }
        assertEquals(Engine.QWEN, d.said(line).first.spoke)
        runBlocking { d.without(Engine.QWEN) }
        assertFalse(q.awake)
        for (l in two) d.choose(l).let { assertEquals(Engine.POCKET, it.engine); assertEquals(Reason.NO_ROOM, it.because) }
        d.said(line.copy(text = "And you?", said = "And you?"))
        assertFalse("nobody wakes it again in this call", q.awake)
        runBlocking { d.prepare(two, "Ana") }
        assertTrue("the next call tries anew", q.awake && d.choose(line).engine == Engine.QWEN)
    }

    @Test
    fun whoeverStumblesInACallIsTold() {
        wish = listOf(Engine.QWEN)
        var now = 0L
        val q = Pretending { _, _, _, _, onChunk -> repeat(6) { now += 300; onChunk(sound) } }
        val d = desk(mapOf(Engine.QWEN to q)) { now }
        repeat(2) { d.said(line.copy(text = "Number $it is here.", said = "Number $it is here.")) }
        assertEquals(0, q.late)
        d.said(line.copy(text = "Number 3 is here.", said = "Number 3 is here."))
        assertEquals("three in a row", 1, q.late)
    }

    /** A phone where each kind of voice takes its own time for a second of sound. Each line lasts two seconds and comes in ten pieces. */
    private inner class SlowPhone(vararg speeds: Pair<Engine, Float>) {
        private var now = 0L
        val speed = mutableMapOf(*speeds)
        private var n = 0
        val desk = desk(speed.keys.associateWith { e -> Pretending { _, _, _, wanted, onChunk ->
            repeat(10) {
                now += (speed.getValue(e) * 200).toLong()
                if (!wanted() || !onChunk(Chunk(FloatArray(4800) { 0.1f }, 24_000))) return@Pretending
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
        p.call("tom", "isla")
        // Wherever it was measured the usual voice was as heavy, and it speaks later: nobody is sent there on a guess.
        assertEquals(List(7) { Engine.PHONON }, p.talk("tom", 7))
        // Isla has no new voice. By her this phone shows that it is quicker with the usual one, and within a call nothing changes for it.
        assertEquals(List(3) { Engine.PIPER }, p.talk("isla", 3))
        assertEquals(Engine.PHONON, p.talk("tom").single())
        p.call("tom", "grace")
        assertEquals("the next call knows it", Engine.PIPER, p.talk("tom").single())
        assertEquals(Reason.TOO_SLOW, p.desk.choose(line.copy(person = "tom")).because)
        // The other voice of Grace is heavier than the new one on every machine that was measured.
        assertEquals(Engine.PHONON, p.talk("grace").single())
    }

    /** The large voice stumbles: there everybody else is quicker, and nobody has to show it first. */
    @Test
    fun theHeavyVoiceGivesWayAtOnce() {
        wish = listOf(Engine.QWEN)
        val p = SlowPhone(Engine.QWEN to 1.5f, Engine.POCKET to 0.8f)
        p.call("grace")
        assertEquals(List(3) { Engine.QWEN } + List(2) { Engine.POCKET }, p.talk("grace", 5))
    }

    @Test
    fun onAPhoneWhereEverythingIsSlowTheNewVoicesStay() {
        val p = SlowPhone(Engine.PHONON to 1.5f, Engine.PIPER to 1.4f, Engine.POCKET to 5f)
        p.call("tom", "isla")
        assertEquals(List(5) { Engine.PHONON }, p.talk("tom", 5))
        p.talk("isla", 3)
        p.call("tom")
        assertEquals("a little quicker is no reason", List(4) { Engine.PHONON }, p.talk("tom", 4))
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
