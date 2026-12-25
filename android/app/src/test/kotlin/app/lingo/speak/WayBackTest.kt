package app.lingo.speak

import app.lingo.core.people.People
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Ending
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Line
import app.lingo.core.voice.Purpose
import app.lingo.core.voice.Reason
import app.lingo.core.voice.Said
import app.lingo.core.voice.Timbre
import app.lingo.speak.models.ModelCatalog
import app.lingo.speak.models.ModelFile
import app.lingo.speak.models.ModelPack
import app.lingo.speak.models.ModelStore
import app.lingo.speak.models.PackState
import app.lingo.speak.speech.Engines
import app.lingo.speak.speech.Networks
import app.lingo.speak.speech.Phonons
import java.io.File
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements

/**
 * P0-05. The new voices of the options when their files are damaged, or go while they speak, and the way back to the voices that people
 * have approved: with the real desk, engines and store, and a pack as small as it can be. PackTest has the download itself, and
 * VoiceDeskTest what happens when a voice fails inside a call.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], shadows = [PretendVoice::class, PretendPhonons::class])
class WayBackTest {
    private val line = Line("grace", "It's good to see you.", owner = 1)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var on = true

    private fun file(name: String) = PretendPhonons.WHOLE.toByteArray().let { b -> ModelFile("$NEW/$name", "http://127.0.0.1:9/$name", b.size.toLong(), MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }) }
    private val pack = ModelPack(NEW, "Vozes novas", "", false, "", "", listOf(file("flow_lm.onnx"), file("tokenizer.json")))
    private lateinit var store: ModelStore
    private lateinit var engines: Engines
    private val desk get() = engines.desk

    /** Everything that the store has said about the pack. */
    private val told = CopyOnWriteArrayList<PackState?>()

    @Before
    fun install() {
        PretendPhonons.opened.set(0)
        PretendPhonons.closed.set(0)
        for (l in listOf("british", "american", "pocket")) File(kit.app.filesDir, "models/voices/$l/lexicon.txt").apply { parentFile!!.mkdirs(); writeText("") }
        store = ModelStore(kit.app, ModelCatalog(2, listOf(pack)))
        arrive()
        scope.launch { store.state.collect { told += it[NEW] } }
        engines = Engines(kit.app, store, kit.knowledge, wishes = { if (on) listOf(Engine.PHONON) else emptyList() }) { p -> scope.launch { store.verify(p) } }
    }

    @After
    fun leave() {
        scope.cancel()
        File(kit.app.filesDir, "models").deleteRecursively()
    }

    /** The files come, as after a download. */
    private fun arrive() {
        for (f in pack.files) store.file(f.path).apply { parentFile!!.mkdirs(); writeText(PretendPhonons.WHOLE) }
        store.refresh()
    }

    private suspend fun say(l: Line): Pair<Said, List<Chunk>> = ArrayList<Chunk>().let { all -> desk.say(l) { all += it; true } to all }
    private fun by(chunks: List<Chunk>) = chunks.map { it.by!!.engine }.distinct()

    /** Nothing is missing by name and size, and one letter is wrong. The line is heard once, in the voice of always; the file goes, and nobody fetches it in secret. */
    @Test
    fun aDamagedPackIsHeardByNobody() = runBlocking {
        store.file(pack.files[1].path).writeText(PretendPhonons.WHOLE.replaceFirstChar { '-' })
        assertEquals(Engine.PHONON, desk.choose(line).engine)
        say(line).let { (said, chunks) ->
            assertEquals(Engine.POCKET, said.spoke)
            assertEquals(Ending.Whole, said.ending)
            assertEquals(listOf(Engine.POCKET), by(chunks))
        }
        val state = withTimeout(10_000) { store.state.first { it[NEW] is PackState.Failed }.getValue(NEW) }
        assertEquals(PackState.Reason.BROKEN, (state as PackState.Failed).reason)
        assertFalse(store.file(pack.files[1].path).exists())
        assertTrue("what is whole stays", store.file(pack.files[0].path).exists())
        // As the app does when the files have changed.
        desk.changed()
        desk.choose(line).let { assertEquals(Engine.POCKET, it.engine); assertEquals(Reason.NOT_INSTALLED, it.because) }
        assertTrue("$told", told.none { it is PackState.Downloading || it is PackState.Checking })
        arrive()
        desk.changed()
        assertEquals("fetched again, it speaks again", Engine.PHONON, say(line).first.spoke)
    }

    /** Somebody deletes the pack while it speaks. The line ends as it began, in one voice, and the next one is the voice of always. */
    @Test
    fun itsFilesGoWhileItSpeaks() = runBlocking {
        val heard = CopyOnWriteArrayList<Chunk>()
        val begun = CompletableDeferred<Unit>()
        val speaking = async(Dispatchers.Default) { desk.say(line) { c -> heard += c; begun.complete(Unit); Thread.sleep(30); true } }
        begun.await()
        desk.forget(Engine.PHONON) { store.delete(NEW) }
        speaking.await().let { assertEquals(Engine.PHONON, it.spoke); assertEquals(Ending.Whole, it.ending) }
        assertEquals("nothing twice, and nothing missing", PretendPhonons.PIECES, heard.size)
        assertEquals(listOf(Engine.PHONON), by(heard))
        assertTrue(pack.files.none { store.file(it.path).exists() })
        assertEquals(PretendPhonons.opened.get(), PretendPhonons.closed.get())
        say(line).let { (said, chunks) ->
            assertEquals(Engine.POCKET, said.spoke)
            assertEquals(Reason.NOT_INSTALLED, said.because)
            assertEquals(listOf(Engine.POCKET), by(chunks))
        }
    }

    /** A line comes between the closing and the deleting. It is heard, and afterwards nothing holds on to files that are no longer there. */
    @Test
    fun nothingOfItStaysOpen() = runBlocking {
        say(line)
        desk.forget(Engine.PHONON) {
            runBlocking { say(line.copy(text = "And you?")) }.let { (said, chunks) -> assertEquals(Ending.Whole, said.ending); assertEquals(1, by(chunks).size) }
            store.delete(NEW)
        }
        assertEquals("opened ${PretendPhonons.opened} times", PretendPhonons.opened.get(), PretendPhonons.closed.get())
        assertEquals(Engine.POCKET, say(line.copy(text = "And you?")).first.spoke)
    }

    /** One switch. The very next line has the voice of always, made anew; nothing has to be fetched, neither for the way back nor for coming again. */
    @Test
    fun theWayBackIsOneSwitch() = runBlocking {
        assertEquals(listOf(Engine.PHONON), by(say(line).second))
        assertTrue(desk.ready(line))
        on = false
        desk.choose(line).let { assertEquals(Engine.POCKET, it.engine); assertNull("who asked for nothing is told no reason", it.because) }
        assertFalse("the sound of the other voice is not played for it", desk.ready(line))
        say(line).let { (said, chunks) -> assertFalse(said.kept); assertEquals(listOf(Engine.POCKET), by(chunks)) }
        desk.prepare(listOf(line), "Ana")
        assertEquals("the next call has no use for its memory", PretendPhonons.opened.get(), PretendPhonons.closed.get())
        assertEquals("the files stay until somebody deletes them", PackState.Ready, store.state.value[NEW])
        on = true
        assertEquals(Engine.PHONON, say(line).first.spoke)
        assertTrue("$told", told.none { it is PackState.Downloading })
    }

    /** So it is after installing the app. Everybody speaks, for everything, and of the two voices on trial nothing is fetched, opened or even prepared. */
    @Test
    fun whatIsSwitchedOffIsNotTouched() = runBlocking {
        store.delete(NEW)
        File(kit.app.filesDir, "models/$NEW").delete()
        val who = newProfile()
        kit.engines.desk.prepare(People.all.map { Line(it.id, "", owner = who.id) }, who.name)
        for (p in People.all) for (use in Purpose.entries) {
            val said = kit.engines.say(Line(p.id, "Hello there.", purpose = use, owner = who.id)) { true }
            assertTrue("${p.id}, $use: ${said.spoke}", said.spoke == Engine.PIPER || said.spoke == Engine.POCKET)
            assertNull(said.because)
        }
        kit.store.tidy()
        kit.store.fetchExtras()
        kit.store.refresh()
        for (id in listOf(NEW, Engines.QWEN)) {
            assertEquals(PackState.Missing, kit.store.state.value[id])
            assertFalse(id, File(kit.app.filesDir, "models/$id").exists())
        }
        assertEquals(0, PretendPhonons.opened.get())
        assertFalse(kit.engines.qwen.awake)
        val opened = kit.app.filesDir.walk().filter { it.name.startsWith("notes") }.flatMap { it.readLines() }.filter { "carregando" in it }.toList()
        assertTrue("$opened", opened.isNotEmpty() && opened.none { "vozes novas" in it || "Qwen" in it })
        assertNull("no download was begun", shadowOf(kit.app).nextStartedService)
    }

    private companion object {
        const val NEW = Engines.NEW_VOICES
    }
}

/** The new voices, for a computer that has no such networks: they open only what is whole, and say every line in pieces of a fifth of a second. */
@Implements(Phonons::class)
class PretendPhonons {
    @Implementation
    fun __constructor__(networks: Networks, dir: File, roomy: Boolean) {
        check(File(dir, "tokenizer.json").readText() == WHOLE) { "damaged" }
        opened.incrementAndGet()
    }

    @Implementation
    fun prepare(t: Timbre, pace: Float) = Unit

    @Implementation
    fun speak(t: Timbre, text: String, pace: Float, reading: Int, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) {
        for (i in 0 until PIECES) if (!wanted() || !onChunk(Chunk(FloatArray(4_800) { 0.1f }, 24_000))) return
    }

    @Implementation
    fun close() {
        closed.incrementAndGet()
    }

    companion object {
        const val WHOLE = "every letter"
        const val PIECES = 6
        val opened = AtomicInteger()
        val closed = AtomicInteger()
    }
}
