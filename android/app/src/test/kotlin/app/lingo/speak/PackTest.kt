package app.lingo.speak

import android.app.Application
import android.net.ConnectivityManager
import android.net.NetworkInfo
import androidx.test.core.app.ApplicationProvider
import app.lingo.speak.models.ModelCatalog
import app.lingo.speak.models.ModelFile
import app.lingo.speak.models.ModelPack
import app.lingo.speak.models.ModelStore
import app.lingo.speak.models.PackState
import com.sun.net.httpserver.HttpServer
import java.io.File
import java.net.InetSocketAddress
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowNetworkInfo

/** V05-11. A pack that somebody has to ask for: not a byte before that, and nothing of it is used before all of it was checked. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class PackTest {
    private val c get() = ApplicationProvider.getApplicationContext<Application>()
    private val threads = Executors.newCachedThreadPool()
    private lateinit var server: HttpServer

    /** What was asked for, and from which byte on. */
    private val asked = CopyOnWriteArrayList<Pair<String, String?>>()
    private val body = mapOf("/ears.bin" to ByteArray(2_000) { 1 }, "/a.bin" to ByteArray(700_000) { (it * 7).toByte() }, "/b.bin" to ByteArray(900_000) { (it * 13).toByte() })

    /** How many answers end in the middle; whether something else comes than was promised; how long each piece takes. */
    @Volatile private var cut = 0
    @Volatile private var wrong = false
    @Volatile private var slow = 0L

    /** Nobody answers any more, also in the middle of a file. */
    @Volatile private var down = false

    @Before
    fun serve() {
        File(c.filesDir, "models").deleteRecursively()
        wifi(true)
        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0).apply { executor = threads }
        for ((path, bytes) in body) server.createContext(path) { x ->
            val range = x.requestHeaders.getFirst("Range")
            asked += path to range
            val from = range?.removePrefix("bytes=")?.removeSuffix("-")?.toInt() ?: 0
            val part = bytes.copyOfRange(from, bytes.size).also { if (wrong) it[it.size / 2] = (it[it.size / 2] + 1).toByte() }
            if (!down) runCatching {
                x.sendResponseHeaders(if (range == null) 200 else 206, part.size.toLong())
                val until = if (cut > 0 && part.size > 100_000) part.size / 3 else part.size
                if (until < part.size) cut--
                for (k in 0 until until step 50_000) {
                    if (slow > 0) Thread.sleep(slow)
                    if (down) break
                    x.responseBody.write(part, k, minOf(50_000, until - k))
                    x.responseBody.flush()
                }
            }
            x.close()
        }
        server.start()
    }

    @After
    fun stop() {
        server.stop(0)
        threads.shutdownNow()
    }

    private fun wifi(on: Boolean) = shadowOf(c.getSystemService(ConnectivityManager::class.java)).setActiveNetworkInfo(
        ShadowNetworkInfo.newInstance(NetworkInfo.DetailedState.CONNECTED, if (on) ConnectivityManager.TYPE_WIFI else ConnectivityManager.TYPE_MOBILE, 0, true, NetworkInfo.State.CONNECTED),
    )

    /** The switch with the little aeroplane. */
    private fun flying(on: Boolean) {
        shadowOf(c.getSystemService(ConnectivityManager::class.java)).setDefaultNetworkActive(!on)
        down = on
    }

    private fun file(folder: String, name: String) = body.getValue("/$name").let { b -> ModelFile("$folder/$name", "http://127.0.0.1:${server.address.port}/$name", b.size.toLong(), MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }) }
    private val ears get() = ModelPack("ears", "Ouvido", "", true, "", "", listOf(file("ears", "ears.bin")))
    private val trial get() = ModelPack("trial", "Experimento", "", false, "", "", listOf(file("trial", "a.bin"), file("trial", "b.bin")), manual = true)
    private fun store() = ModelStore(c, ModelCatalog(2, listOf(ears, trial)))
    private fun of(path: String) = asked.filter { it.first == path }
    private fun whole(s: ModelStore) {
        assertEquals(PackState.Ready, s.state.value["trial"])
        for (n in listOf("a.bin", "b.bin")) assertArrayEquals(n, body.getValue("/$n"), s.file("trial/$n").readBytes())
        assertEquals("nothing half done stays", emptyList<String>(), s.file("trial").list()!!.filter { it.endsWith(".part") })
    }

    @Test
    fun notAByteBeforeSomebodyAsks() = runBlocking {
        val s = store()
        s.download(listOf("ears"), allowMobileData = false)
        assertTrue(s.essentialsReady)
        s.fetchExtras()
        s.tidy()
        s.refresh()
        assertEquals(0, s.verify("trial"))
        store().fetchExtras()
        assertEquals(listOf("/ears.bin"), asked.map { it.first })
        assertEquals(PackState.Missing, s.state.value["trial"])
        s.download(listOf("trial"), allowMobileData = false)
        whole(s)
    }

    @Test
    fun aLineThatBreaksIsTakenUpAgain() = runBlocking {
        cut = 1
        val s = store()
        s.download(listOf("trial"), allowMobileData = false)
        whole(s)
        assertEquals("from the beginning, and then from where it broke", 2, of("/a.bin").size)
        assertTrue("${of("/a.bin")}", of("/a.bin")[1].second!!.removePrefix("bytes=").removeSuffix("-").toInt() > 100_000)
    }

    /** Somebody stops it, or the phone goes off: what has come stays, and only the rest is fetched later. */
    @Test
    fun whatHasComeIsNotFetchedTwice() = runBlocking {
        slow = 60
        val first = store()
        val work = launch(Dispatchers.Default) { first.download(listOf("trial"), allowMobileData = false) }
        while (first.file("trial/a.bin.part").length() < 200_000) delay(20)
        work.cancelAndJoin()
        assertEquals("nothing is ready that is not whole", PackState.Missing, first.state.value["trial"])
        assertFalse(first.file("trial/a.bin").exists())
        val begun = first.file("trial/a.bin.part").length()
        assertEquals(trial.bytes - begun, first.remaining(trial))
        slow = 0
        val later = store()
        assertEquals(PackState.Missing, later.state.value["trial"])
        later.download(listOf("trial"), allowMobileData = false)
        whole(later)
        assertEquals("bytes=$begun-", of("/a.bin").last().second)
    }

    @Test
    fun whatIsNotWhatWasPromisedIsThrownAway() = runBlocking {
        wrong = true
        val s = store()
        s.download(listOf("trial"), allowMobileData = false)
        assertEquals(PackState.Reason.DAMAGED, (s.state.value["trial"] as PackState.Failed).reason)
        assertFalse(s.file("trial/a.bin").exists() || s.file("trial/a.bin.part").exists())
        assertTrue("the rest is not even asked for", of("/b.bin").isEmpty())
        wrong = false
        s.download(listOf("trial"), allowMobileData = false)
        whole(s)
    }

    @Test
    fun nobodyPaysForItWithoutKnowing() = runBlocking {
        wifi(false)
        val s = store()
        s.download(listOf("trial"), allowMobileData = false)
        assertEquals(PackState.Reason.NEEDS_WIFI, (s.state.value["trial"] as PackState.Failed).reason)
        assertTrue(asked.isEmpty())
        s.download(listOf("trial"), allowMobileData = true)
        whole(s)
    }

    @Test
    fun aFullPhoneIsToldBeforeAnythingComes() = runBlocking {
        val large = trial.copy(files = trial.files + ModelFile("trial/huge.bin", "http://127.0.0.1:${server.address.port}/a.bin", 1L shl 50, "0"))
        val s = ModelStore(c, ModelCatalog(2, listOf(ears, large)))
        s.download(listOf("trial"), allowMobileData = true)
        assertEquals(PackState.Reason.NO_SPACE, (s.state.value["trial"] as PackState.Failed).reason)
        assertTrue(asked.isEmpty())
    }

    /** P0-05. In an aeroplane nothing is asked for. Once in the air it stops, says why, and goes on after the landing where it was. */
    @Test
    fun anAeroplaneCostsNothingButTime() = runBlocking {
        flying(true)
        val s = ModelStore(c, ModelCatalog(2, listOf(ears, trial)), pause = 5)
        s.download(listOf("trial"), allowMobileData = true)
        assertEquals(PackState.Reason.NO_NETWORK, (s.state.value["trial"] as PackState.Failed).reason)
        assertTrue(asked.isEmpty())
        flying(false)
        slow = 30
        val work = launch(Dispatchers.Default) { s.download(listOf("trial"), allowMobileData = false) }
        while (s.file("trial/a.bin.part").length() < 200_000) delay(10)
        flying(true)
        work.join()
        assertEquals("the server is not to blame", PackState.Reason.NO_NETWORK, (s.state.value["trial"] as PackState.Failed).reason)
        assertFalse(s.file("trial/a.bin").exists())
        val begun = s.file("trial/a.bin.part").length()
        assertTrue("$begun", begun >= 200_000)
        flying(false)
        slow = 0
        s.download(listOf("trial"), allowMobileData = false)
        whole(s)
        assertEquals("bytes=$begun-", of("/a.bin").last().second)
    }

    /** P0-05. There was room when it began, and something else took it. Where a folder lies no file can be written, as on a full phone. */
    @Test
    fun aPhoneThatFillsUpOnTheWayIsToldSo() = runBlocking {
        var full = true
        val s = ModelStore(c, ModelCatalog(2, listOf(ears, trial)), free = { if (full && File(it, "trial/a.bin").exists()) 1000 else 10L shl 30 }, pause = 5)
        val folder = s.file("trial/b.bin.part").apply { mkdirs() }
        s.download(listOf("trial"), allowMobileData = false)
        assertEquals("the server is not to blame", PackState.Reason.NO_SPACE, (s.state.value["trial"] as PackState.Failed).reason)
        assertArrayEquals("what has come stays", body.getValue("/a.bin"), s.file("trial/a.bin").readBytes())
        val before = asked.size
        s.download(listOf("trial"), allowMobileData = false)
        assertEquals(PackState.Reason.NO_SPACE, (s.state.value["trial"] as PackState.Failed).reason)
        assertEquals("nothing is asked for as long as there is no room", before, asked.size)
        full = false
        folder.delete()
        s.download(listOf("trial"), allowMobileData = false)
        whole(s)
        assertEquals("only what was missing", listOf("/b.bin"), asked.drop(before).map { it.first })
    }

    /** Two taps, or a tap while something else is coming. */
    @Test
    fun askedForTwiceItComesOnce() = runBlocking {
        slow = 5
        val s = store()
        List(3) { async(Dispatchers.Default) { s.download(listOf("trial", "ears"), allowMobileData = false) } }.awaitAll()
        whole(s)
        assertEquals(listOf("/a.bin", "/b.bin", "/ears.bin"), asked.map { it.first }.sorted())
    }

    /** Another pack is asked for while the first is coming: it waits, is seen to wait, and pushes nothing aside. */
    @Test
    fun aSecondWishWaitsForTheFirst() = runBlocking {
        slow = 30
        val s = store()
        val first = launch(Dispatchers.Default) { s.download(listOf("trial"), allowMobileData = false) }
        while (s.file("trial/a.bin.part").length() < 100_000) delay(10)
        val second = launch(Dispatchers.Default) { s.download(listOf("ears"), allowMobileData = false) }
        while (s.state.value["ears"] !is PackState.Downloading) delay(10)
        assertTrue("the first goes on", s.state.value["trial"] is PackState.Downloading)
        second.cancelAndJoin()
        assertEquals("whoever stops waiting is not shown for ever", PackState.Missing, s.state.value["ears"])
        val third = launch(Dispatchers.Default) { s.download(listOf("ears"), allowMobileData = false) }
        first.join()
        third.join()
        whole(s)
        assertTrue(s.essentialsReady)
        assertTrue("nothing was begun twice: $asked", asked.all { it.second == null } && asked.size == 3)
    }

    /** It goes when somebody says so, takes nothing else along, and does not come back by itself. */
    @Test
    fun itGoesAndStaysAway() = runBlocking {
        val s = store()
        s.download(listOf("ears", "trial"), allowMobileData = false)
        s.delete("trial")
        assertEquals(PackState.Missing, s.state.value["trial"])
        assertTrue(s.essentialsReady && s.file("ears/ears.bin").exists())
        assertTrue(s.file("trial").list().isNullOrEmpty())
        val before = asked.size
        store().fetchExtras()
        assertEquals(before, asked.size)
    }

    /** One byte turned over on the disk: that file goes, the pack is not ready any more, and nobody fetches it in secret. */
    @Test
    fun damageIsFoundAndNotRepairedInSecret() = runBlocking {
        val s = store()
        s.download(listOf("trial"), allowMobileData = false)
        s.file("trial/b.bin").let { f -> f.writeBytes(f.readBytes().also { it[5] = 0 }) }
        assertEquals(1, s.verify("trial"))
        assertEquals(PackState.Reason.BROKEN, (s.state.value["trial"] as PackState.Failed).reason)
        val before = asked.size
        s.fetchExtras()
        assertEquals(before, asked.size)
        s.download(listOf("trial"), allowMobileData = false)
        whole(s)
        assertEquals("only what was damaged", 1, asked.size - before)
    }
}
