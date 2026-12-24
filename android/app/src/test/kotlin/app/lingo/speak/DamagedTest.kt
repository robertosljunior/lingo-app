package app.lingo.speak

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.lingo.speak.models.ModelCatalog
import app.lingo.speak.models.ModelFile
import app.lingo.speak.models.ModelPack
import app.lingo.speak.models.ModelStore
import app.lingo.speak.models.PackState
import app.lingo.speak.speech.Slot
import java.io.Closeable
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Storage fails too: what is damaged is found and only that is fetched again. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class DamagedTest {
    private fun file(path: String, text: String) = ModelFile(path, "https://example.org/$path", text.length.toLong(), MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) })

    private val pack = ModelPack("ears", "Ouvido", "", true, "", "", listOf(file("ears/a.bin", "first file"), file("ears/b.bin", "second file")))
    private fun store(): ModelStore {
        val c = ApplicationProvider.getApplicationContext<Application>()
        val root = java.io.File(c.filesDir, "models/ears").apply { deleteRecursively(); mkdirs() }
        java.io.File(root, "a.bin").writeText("first file")
        java.io.File(root, "b.bin").writeText("second file")
        return ModelStore(c, ModelCatalog(1, listOf(pack)))
    }

    @Test
    fun wholeFilesStay() = runBlocking {
        val s = store()
        assertTrue(s.ready("ears"))
        assertEquals(0, s.verify("ears"))
        assertTrue(s.ready("ears"))
    }

    @Test
    fun onlyTheDamagedOneGoes() = runBlocking {
        val s = store()
        // As long as before, but not the same: name and size alone would not tell.
        s.file("ears/b.bin").writeText("sec0nd file")
        assertTrue(s.ready("ears"))
        assertEquals(1, s.verify("ears"))
        assertTrue(s.file("ears/a.bin").exists())
        assertFalse(s.file("ears/b.bin").exists())
        assertEquals(PackState.Reason.BROKEN, (s.state.value["ears"] as PackState.Failed).reason)
        assertEquals(pack.files[1].bytes, s.left(pack))
    }

    /** 148. A new version may bring a file that makes the app better: whoever updates without internet goes on as before. */
    @Test
    fun nobodyWaitsForSomethingExtra() = runBlocking {
        store()
        val c = ApplicationProvider.getApplicationContext<Application>()
        val more = pack.copy(files = pack.files + file("ears/turn.bin", "something new").copy(extra = true))
        val s = ModelStore(c, ModelCatalog(2, listOf(more)))
        assertTrue(s.ready("ears") && s.essentialsReady)
        assertEquals("it is still told", "something new".length.toLong(), s.left(more))
        s.tidy()
        assertTrue(s.ready("ears"))
        // It came, and storage damaged it: it goes, and calls go on.
        s.file("ears/turn.bin").writeText("something odd")
        assertEquals(0L, s.left(more))
        assertEquals(1, s.verify("ears"))
        assertFalse(s.file("ears/turn.bin").exists())
        s.refresh()
        assertTrue(s.ready("ears") && s.essentialsReady)
        // Without the ears themselves nothing works.
        s.file("ears/a.bin").delete()
        s.refresh()
        assertFalse(s.essentialsReady)
    }

    @Test
    fun aModelThatDoesNotOpenRaisesADoubt() = runBlocking {
        var doubts = 0
        val slot = Slot<Closeable>("ouvido", { doubts++ }) { error("not a model") }
        assertTrue(runCatching { slot.warm() }.isFailure)
        assertEquals(1, doubts)
        assertFalse(slot.loaded)
    }

    @Test
    fun theNotesTellWhatWasBeingOpened() {
        val before = "10:00:01.000 carregando ouvido, memória: livre 900 de 5929 MB\n10:00:02.000 ouvido pronto em 900 ms, memória\n"
        assertNull(Slot.opening(before))
        assertEquals("vozes", Slot.opening(before + "10:00:03.000 carregando vozes, memória: livre 800 de 5929 MB\n"))
        assertNull(Slot.opening(before + "10:00:03.000 carregando vozes, memória\n10:00:03.500 vozes pronto em 500 ms\n10:00:04.000 ligação: RINGING"))
        assertNull(Slot.opening(""))
    }
}
