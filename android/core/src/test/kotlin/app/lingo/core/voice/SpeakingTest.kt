package app.lingo.core.voice

import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Who speaks, what is kept, and what happens when a voice fails; without any network. */
class SpeakingTest {
    private val usual = Ability(Engine.PIPER, "piper-1", melts = true, paces = 0.6f..1.2f)
    private val qwen = Ability(Engine.QWEN, "qwen-1", streams = true)

    private val phonon = Ability(Engine.PHONON, "phonon-1", streams = true, paces = 0.9f..1.2f)

    private class Facts(val usual: Ability, val qwen: Ability, var on: Boolean = true, var obstacle: Reason? = null, val with: Set<String> = setOf("grace", "olivia"), val phonon: Ability? = null) : VoiceFacts {
        override fun wanted(owner: Long) = if (owner == 1L) listOfNotNull(Engine.QWEN.takeIf { on }, Engine.PHONON.takeIf { phonon != null }) else emptyList()
        override fun obstacle(engine: Engine, line: Line) = if (engine != Engine.QWEN) null else obstacle ?: Reason.NOT_HERE.takeIf { line.purpose == Purpose.WORD }
        override fun ability(engine: Engine, person: String) = when (engine) { Engine.QWEN -> qwen.takeIf { person in with }; Engine.PHONON -> phonon; else -> usual }
        override fun usual(person: String) = Engine.PIPER
    }

    /** Says a line in [parts] pieces, one every [each] milliseconds; each engine has a loudness of its own, to be told from the other. */
    private class Fake(val loud: Float, val parts: Int = 4, val each: Long = 100, val before: Long = 0, val breaksAfter: Int = -1, val value: Float? = null) : Maker {
        var asked = 0
        var made = 0
        val texts = ArrayList<String>()
        override suspend fun make(line: Line, said: String, ability: Ability, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) {
            asked++
            texts += said
            var waited = 0L
            while (waited < before) { delay(50); waited += 50; if (!wanted()) return }
            repeat(parts) { i ->
                if (i == breaksAfter) throw OutOfMemoryError("too large")
                delay(each)
                made++
                if (!onChunk(Chunk(FloatArray(240) { value ?: loud }, 24_000, ability.left(line.pace)))) return
            }
        }
    }

    private class Heard {
        val chunks = ArrayList<Chunk>()
        val loud get() = chunks.map { Math.round(it.pcm[0] * 10) }
        fun take(c: Chunk) = true.also { chunks += c }
    }

    private val line = Line("grace", "What do you want to do?", said = "Whatcha wanna do?", owner = 1)

    private fun speaking(f: Facts, piper: Maker, qwen: Maker, kept: Kept = Kept(), told: MutableList<Said> = ArrayList(), failures: MutableList<Reason> = ArrayList(), phonon: Maker? = null) =
        Speaking(Router(f), { Engine.PIPER }, mapOf(Engine.PIPER to piper, Engine.QWEN to qwen) + listOfNotNull(phonon?.let { Engine.PHONON to it }), kept, clock = { 0 }, failed = { _, r -> failures += r }, note = { told += it })

    @Test
    fun switchedOffNobodyAsksForTheExperiment() = runTest {
        val f = Facts(usual, qwen, on = false, obstacle = Reason.NOT_INSTALLED)
        val (p, q) = Fake(0.2f) to Fake(0.7f)
        val said = speaking(f, p, q).say(line, Heard()::take)
        assertEquals(Engine.PIPER, said.spoke)
        assertNull("nothing was asked for, so nothing is explained", said.because)
        assertEquals(0, q.asked)
        assertEquals("a voice that can melts the words", "Whatcha wanna do?", p.texts.single())
    }

    @Test
    fun theWishThenTheFilesThenThePersonThenThePlace() {
        val f = Facts(usual, qwen)
        val r = Router(f)
        assertEquals(Engine.QWEN, r.choose(line).engine)
        assertEquals(Reason.NO_VOICE, r.choose(line.copy(person = "tom")).because)
        assertEquals(Reason.NOT_HERE, r.choose(line.copy(purpose = Purpose.WORD)).because)
        assertEquals("another profile has not asked for it", Engine.PIPER, r.choose(line.copy(owner = 2)).engine)
        f.obstacle = Reason.NO_ROOM
        r.choose(line).let { assertEquals(Engine.PIPER, it.engine); assertEquals(Engine.QWEN, it.asked); assertEquals(Reason.NO_ROOM, it.because) }
    }

    @Test
    fun theSameLineIsMadeOnceAndAnotherIntentIsAnotherSound() = runTest {
        val told = ArrayList<Said>()
        val q = Fake(0.7f)
        val able = Ability(Engine.QWEN, "qwen-1", intents = setOf(Intent.SURPRISED))
        val s = speaking(Facts(usual, able), Fake(0.2f), q, told = told)
        s.say(line, Heard()::take)
        val again = Heard()
        s.say(line, again::take)
        assertEquals(1, q.asked)
        assertTrue("whole and in one piece", told[1].kept && again.chunks.single().pcm.size == 960)
        s.say(line.copy(intent = Intent.SURPRISED), Heard()::take)
        assertEquals("surprise is another sound", 2, q.asked)
        s.say(line.copy(intent = Intent.WELCOME), Heard()::take)
        assertEquals("what this voice cannot show is the plain one", 2, q.asked)
        s.say(line.copy(owner = 1, reading = 1), Heard()::take)
        assertEquals("another reading of the same words", 3, q.asked)
    }

    /** "Can you say that again, slowly?" A voice with one pace gives the same sound, and the player draws it out more than before. */
    @Test
    fun slowlyIsSlowAlsoWhenTheSoundIsThere() = runTest {
        val q = Fake(0.7f)
        val s = speaking(Facts(usual, Ability(Engine.QWEN, "qwen-1")), Fake(0.2f), q)
        s.say(line, Heard()::take)
        val slow = Heard()
        val said = s.say(line.copy(pace = 0.7f), slow::take)
        assertTrue("made once", said.kept && q.asked == 1)
        assertEquals(0.7f, slow.chunks.single().stretch, 1e-4f)
        val again = Heard()
        s.say(line, again::take)
        assertEquals(1f, again.chunks.single().stretch, 1e-4f)
    }

    /** What stood in the way when the call began is not asked again at every line: nobody changes their voice because memory became free. */
    @Test
    fun whoSpeaksForWhomIsSettledWhenTheCallBegins() {
        val f = Facts(usual, qwen).apply { obstacle = Reason.NO_ROOM }
        val s = speaking(f, Fake(0.2f), Fake(0.7f))
        s.begin(listOf(line))
        f.obstacle = null
        s.choose(line).let { assertEquals(Engine.PIPER, it.engine); assertEquals(Reason.NO_ROOM, it.because) }
        s.begin(listOf(line))
        assertEquals("the next call finds the room", Engine.QWEN, s.choose(line).engine)
    }

    /** The first pieces of a slow voice are kept back, and nobody is offered any: whoever hangs up is obeyed all the same. */
    @Test
    fun aVoiceThatIsNotHeardYetIsStoppedToo() = runTest {
        var made = 0
        val slow = Maker { _, _, _, wanted, onChunk -> while (wanted() && made < 1000) { made++; delay(100); onChunk(Chunk(FloatArray(2400) { 0.5f }, 24_000)) } }
        val s = Speaking(Router(Facts(usual, qwen)), { Engine.PIPER }, mapOf(Engine.PIPER to slow, Engine.QWEN to slow), Kept(), clock = { testScheduler.currentTime })
        var given = 0
        val start = HeadStart(3f, 60f) { given++; true }
        val job = launch { s.say(line, start::take) }
        delay(450)
        job.cancelAndJoin()
        assertEquals("nothing was given away yet", 0, given)
        assertTrue("$made pieces", made in 4..6)
    }

    @Test
    fun whatIsMeltedOrStretchedElsewhereIsNotAnotherSound() {
        val plain = Ability(Engine.PHONON, "1", melts = false, paces = 0.7f..1.1f)
        assertEquals(Kept.name(line, plain), Kept.name(line.copy(said = line.text), plain))
        assertNotEquals(Kept.name(line, usual), Kept.name(line.copy(said = line.text), usual))
        assertNotEquals("its own pace is in the sound", Kept.name(line, plain), Kept.name(line.copy(pace = 0.8f), plain))
        assertEquals("beyond its own the player does the rest", Kept.name(line.copy(pace = 0.7f), plain), Kept.name(line.copy(pace = 0.5f), plain))
        assertEquals(0.5f / 0.7f, plain.left(0.5f), 1e-4f)
        assertEquals(1f, plain.left(0.9f), 1e-4f)
        assertNotEquals("nothing of one learner is played to another", Kept.name(line, plain), Kept.name(line.copy(owner = 2), plain))
        assertNotEquals(Kept.name(line, plain), Kept.name(line, Ability(Engine.PHONON, "2", paces = 0.7f..1.1f)))
    }

    /**
     * P0-04. Slowly, and only with a voice that gained by it in the exam, there is a pause between two ideas. The screen never shows it,
     * and at the pace of a conversation nothing changes.
     */
    @Test
    fun slowSpeechPausesBetweenTwoIdeas() {
        val text = "My cousin is getting married on Saturday and I have nothing to wear."
        val slow = line.copy(text = text, said = text, pace = 0.72f)
        val breathing = Ability(Engine.PHONON, "1", melts = true, breathes = 0.85f)
        assertEquals("My cousin is getting married on Saturday, and I have nothing to wear.", Kept.said(slow, breathing))
        assertEquals("as people talk", text, Kept.said(slow.copy(pace = 1f), breathing))
        assertEquals("a voice that lost something by it says it as before", text, Kept.said(slow, usual))
        assertEquals("a short sentence stays in one piece", "I stayed because it rained.", Kept.said(slow.copy(text = "I stayed because it rained.", said = "I stayed because it rained."), breathing))
        assertNotEquals("another sound has another name", Kept.name(slow, breathing).said, Kept.name(slow.copy(pace = 0.9f), breathing).said)
        // The player does the pace of this one: what differs is only how long the voice rests at its commas.
        val resting = Ability(Engine.POCKET, "1", rests = 0.72f, shortens = true)
        assertNotEquals("nor is the slow one played as talk", Kept.name(slow, resting), Kept.name(slow.copy(pace = 1f), resting))
        assertEquals(Kept.name(slow.copy(pace = 0.85f), resting), Kept.name(slow.copy(pace = 1f), resting))
        // Who does, by the second run of tools/lab/voice_phrasing.py.
        assertEquals(mapOf("amina" to 0.72f, "noah" to 0.72f, "sofia" to 0.72f, "zoe" to 0.72f), Timbre.CAST.filterValues { it.breathes > 0 }.mapValues { it.value.breathes })
    }

    @Test
    fun itFailsBeforeAnybodyHeardIt() = runTest {
        val told = ArrayList<Said>()
        val failures = ArrayList<Reason>()
        val (p, q) = Fake(0.2f) to Fake(0.7f, breaksAfter = 0)
        val s = speaking(Facts(usual, qwen), p, q, told = told, failures = failures)
        val h = Heard()
        val said = s.say(line, h::take)
        assertEquals(Engine.PIPER, said.spoke)
        assertEquals(Engine.QWEN, said.asked)
        assertEquals(Reason.RESTING, said.because)
        assertEquals("the usual voice alone, once", listOf(2, 2, 2, 2), h.loud)
        assertEquals(1, failures.size)
        assertEquals("both attempts are told", 2, told.size)
        s.say(line.copy(text = "And you?", said = "And you?"), h::take)
        assertEquals("the person does not change voices to and fro", 1, q.asked)
        s.begin()
        s.say(line.copy(text = "Bye!", said = "Bye!"), h::take)
        assertEquals("in the next call it may try again", 2, q.asked)
    }

    @Test
    fun itFailsInTheMiddleAndNobodyBeginsAgain() = runTest {
        val (p, q) = Fake(0.2f) to Fake(0.7f, breaksAfter = 2)
        val kept = Kept()
        val h = Heard()
        val said = speaking(Facts(usual, qwen), p, q, kept).say(line, h::take)
        assertEquals(listOf(7, 7), h.loud)
        assertEquals(0, p.asked)
        assertTrue((said.ending as Ending.Failed).heard)
        assertEquals("half a line is not kept", 0, kept.size)
    }

    @Test
    fun itIsTooSlow() = runTest {
        val failures = ArrayList<Reason>()
        val (p, q) = Fake(0.2f) to Fake(0.7f, before = 60_000)
        val h = Heard()
        val said = speaking(Facts(usual, qwen), p, q, failures = failures).say(line, h::take)
        assertEquals(Engine.PIPER, said.spoke)
        assertEquals(Reason.TOO_SLOW, said.because)
        assertEquals(listOf(Reason.TOO_SLOW), failures)
        assertEquals(listOf(2, 2, 2, 2), h.loud)
        assertTrue("whoever waited did not wait a minute", testScheduler.currentTime < 7_000)
    }

    @Test
    fun silenceAndNonsenseAreFailures() = runTest {
        for (bad in listOf(0f, Float.NaN)) {
            val (p, q) = Fake(0.2f) to Fake(0.7f, value = bad)
            val h = Heard()
            assertEquals("$bad", Engine.PIPER, speaking(Facts(usual, qwen), p, q).say(line, h::take).spoke)
            assertEquals(listOf(2, 2, 2, 2), h.loud.takeLast(4))
        }
        val (p, q) = Fake(0.2f) to Fake(0.7f, parts = 0)
        assertEquals(Engine.PIPER, speaking(Facts(usual, qwen), p, q).say(line, Heard()::take).spoke)
    }

    /** Two wishes: when the favourite cannot, the second one speaks, and only then the usual voice. */
    @Test
    fun theSecondWishComesBeforeTheUsualVoice() = runTest {
        val f = Facts(usual, qwen, obstacle = Reason.NOT_INSTALLED, phonon = phonon)
        Router(f).choose(line).let { assertEquals(Engine.PHONON, it.engine); assertEquals(Engine.QWEN, it.asked); assertEquals(Reason.NOT_INSTALLED, it.because) }
        f.obstacle = null
        val (p, q) = Fake(0.2f) to Fake(0.7f, breaksAfter = 0)
        val told = ArrayList<Said>()
        val h = Heard()
        val s = speaking(f, p, q, told = told, phonon = Fake(0.5f))
        assertEquals(Engine.PHONON, s.say(line, h::take).spoke)
        assertEquals(listOf(5, 5, 5, 5), h.loud)
        assertEquals(listOf(Engine.QWEN, Engine.PHONON), told.map { it.spoke })
        // Both of them broken: each is asked once, and the line is heard once.
        val all = Heard()
        val failures = ArrayList<Reason>()
        val last = speaking(f, p, q, failures = failures, phonon = Fake(0.5f, breaksAfter = 0)).say(line.copy(text = "And now?", said = "And now?"), all::take)
        assertEquals(Engine.PIPER, last.spoke)
        assertEquals(listOf(2, 2, 2, 2), all.loud)
        assertEquals(2, failures.size)
        assertNull("without a wish nothing has to be explained", Router(f).choose(line.copy(owner = 2)).because)
    }

    /** A voice keeps its own pace as far as it can; the player does the rest. */
    @Test
    fun everyVoiceHasAPaceOfItsOwn() {
        assertEquals(14, Timbre.CAST.size)
        assertEquals("nobody sounds like somebody else", 14, Timbre.CAST.values.map { it.voice }.toSet().size)
        for ((who, t) in Timbre.CAST) {
            assertTrue("$who ${t.paces}", t.paces.start in 0.8f..1.12f && t.paces.endInclusive in 1.1f..1.5f)
            assertEquals(who, 0f, t.delta(2f), 0f)
            assertEquals(who, 1.6f, t.delta(0.5f), 0f)
            var before = -1f
            for (p in 160 downTo 40) t.delta(p / 100f).let { d -> assertTrue("$who at $p: $d after $before", d >= before); before = d }
        }
        val grace = Timbre.CAST.getValue("grace")
        assertTrue("${grace.delta(1f)}", grace.delta(1f) in 0.3f..0.6f)
    }

    /** Whoever interrupts does not want to hear the same sentence from somebody else. */
    @Test
    fun interruptingIsNoFailure() = runTest {
        val failures = ArrayList<Reason>()
        val kept = Kept()
        val (p, q) = Fake(0.2f) to Fake(0.7f)
        var n = 0
        val said = speaking(Facts(usual, qwen), p, q, kept, failures = failures).say(line) { ++n < 2 }
        assertEquals(Ending.Stopped, said.ending)
        assertEquals("it stopped at once", 2, q.made)
        assertEquals(0, p.asked)
        assertTrue(failures.isEmpty() && kept.size == 0)
        val job = launch { speaking(Facts(usual, qwen), p, Fake(0.7f, before = 5_000), kept, failures = failures).say(line) { true } }
        delay(500)
        job.cancel()
        job.join()
        assertTrue("whoever left before the first sound neither", failures.isEmpty() && p.asked == 0)
    }

    /** The usual voice has nobody behind it: the call has to know. */
    @Test
    fun theUsualVoiceDoesNotHideItsFailures() = runTest {
        val s = speaking(Facts(usual, qwen, on = false), Fake(0.2f, breaksAfter = 1), Fake(0.7f))
        assertTrue(runCatching { s.say(line, Heard()::take) }.exceptionOrNull() is OutOfMemoryError)
    }

    @Test
    fun whatIsKeptHasALimit() {
        val kept = Kept(most = 30_000)
        fun name(i: Int) = Kept.name(line.copy(text = "line $i", said = "line $i"), usual)
        fun clip(n: Int) = Clip(ShortArray(n), 24_000, 1f)
        for (i in 1..10) kept.keep(name(i), clip(2_000))
        assertTrue("${kept.bytes}", kept.bytes <= 30_000 && kept.size == 7)
        assertFalse("the oldest went first", kept.has(name(1)))
        assertTrue(kept.find(name(4)) != null)
        kept.keep(name(11), clip(2_000))
        assertTrue("what was heard again lately stays", kept.has(name(4)) && !kept.has(name(5)))
        kept.keep(name(12), clip(20_000))
        assertFalse("one long line may not push out the others", kept.has(name(12)))
        kept.keep(name(4), clip(1_000))
        kept.forget { it.said.endsWith("4") }
        assertFalse(kept.has(name(4)))
        kept.forget()
        assertEquals(0, kept.bytes)
        assertEquals(1, kept.hits)
    }

    /** Whoever keeps the time knows of every piece who said it, also when somebody else had to help out, and whether that voice was awake (P0-02). */
    @Test
    fun everyPieceTellsWhereItComesFrom() = runTest {
        var asleep = true
        val (p, q) = Fake(0.2f) to Fake(0.7f, breaksAfter = 0)
        val s = Speaking(Router(Facts(usual, qwen)), { Engine.PIPER }, mapOf(Engine.PIPER to p, Engine.QWEN to q), Kept(), clock = { 0 }, cold = { it == Engine.PIPER && asleep })
        suspend fun origins(l: Line) = Heard().also { s.say(l, it::take) }.chunks.map { it.by }.toSet()
        assertEquals(setOf(Origin(Engine.PIPER, cold = true)), origins(line))
        asleep = false
        assertEquals(setOf(Origin(Engine.PIPER)), origins(line.copy(text = "And you?", said = "And you?")))
        assertEquals("what was made before is nobody's quickness", setOf(Origin(Engine.PIPER, kept = true)), origins(line))
        assertEquals("as long as it is heard", 125.0, Chunk(FloatArray(2400), 24_000, stretch = 0.8f).ms, 1e-9)
    }

    /** What is written down about a line tells who spoke and how fast, and none of its words. */
    @Test
    fun theDiaryHasNoWords() = runTest {
        val told = ArrayList<Said>()
        speaking(Facts(usual, qwen, obstacle = Reason.NOT_INSTALLED), Fake(0.2f), Fake(0.7f), told = told).say(line, Heard()::take)
        val s = told.single().toString()
        assertTrue(s, "QWEN" in s && "PIPER" in s && "NOT_INSTALLED" in s)
        assertFalse(s, line.text.split(' ').any { it.length > 3 && it in s } || "wanna" in s)
    }
}
