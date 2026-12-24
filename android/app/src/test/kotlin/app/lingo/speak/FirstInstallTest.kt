package app.lingo.speak

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.lingo.speak.models.ModelCatalog
import app.lingo.speak.models.ModelFile
import app.lingo.speak.models.ModelPack
import app.lingo.speak.models.ModelStore
import com.sun.net.httpserver.HttpServer
import java.net.InetSocketAddress
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "The app works without it, and nobody has to wait for it to come" has to be true on the first day too. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class FirstInstallTest {
    private fun install(extraIsThere: Boolean): ModelStore = runBlocking {
        val c = ApplicationProvider.getApplicationContext<Application>()
        java.io.File(c.filesDir, "models").deleteRecursively()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        fun serve(path: String, text: String?) = server.createContext(path) { x ->
            if (text == null) x.sendResponseHeaders(404, -1) else x.sendResponseHeaders(200, text.length.toLong()).also { x.responseBody.write(text.toByteArray()) }
            x.close()
        }
        serve("/a.bin", "first file")
        serve("/turn.bin", "something new".takeIf { extraIsThere })
        server.start()
        try {
            fun file(name: String, text: String, extra: Boolean = false) = ModelFile(
                "ears/$name", "http://127.0.0.1:${server.address.port}/$name", text.length.toLong(), MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).joinToString("") { "%02x".format(it) }, extra,
            )
            ModelStore(c, ModelCatalog(2, listOf(ModelPack("ears", "Ouvido", "", true, "", "", listOf(file("a.bin", "first file"), file("turn.bin", "something new", extra = true)))))).also { it.download(listOf("ears"), allowMobileData = true) }
        } finally {
            server.stop(0)
        }
    }

    /** Control: with everything in its place the first install is ready. */
    @Test
    fun controlEverythingComes() = assertTrue(install(extraIsThere = true).essentialsReady)

    @Test
    fun anExtraThatDoesNotComeKeepsNobodyOut() {
        val s = install(extraIsThere = false)
        assertTrue("all that is needed is there", s.file("ears/a.bin").exists())
        assertTrue("and yet: ${s.state.value["ears"]}", s.essentialsReady)
    }
}
