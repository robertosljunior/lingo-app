package app.lingo.speak.models

import android.content.Context
import android.net.ConnectivityManager
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.speech.Networks
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.coroutines.coroutineContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** One file of a model, pinned by size and SHA-256 so nothing else can take its place. */
@Serializable
data class ModelFile(
    val path: String, val url: String, val bytes: Long, val sha256: String,
    /** The app works without it, only not as well. A new version may bring one, and nobody has to wait for it to come. */
    val extra: Boolean = false,
)

/** A group of files that gives the app one ability. */
@Serializable
data class ModelPack(
    val id: String, val title: String, val about: String,
    /** Without it the app cannot listen, speak or judge. The conversation model is optional. */
    val required: Boolean,
    val licence: String, val source: String, val files: List<ModelFile>,
    /** Never offered by itself: only whoever looks for it in the options is told about it, and asked before anything is fetched. */
    val manual: Boolean = false,
) {
    val bytes: Long get() = files.sumOf { it.bytes }
}

@Serializable
data class ModelCatalog(val version: Int, val packs: List<ModelPack>) {
    operator fun get(id: String): ModelPack = packs.first { it.id == id }

    companion object {
        fun read(context: Context): ModelCatalog = Json { ignoreUnknownKeys = true }.decodeFromString(context.assets.open("models.json").bufferedReader().use { it.readText() })
    }
}

sealed interface PackState {
    data object Missing : PackState
    data class Downloading(val done: Long, val total: Long) : PackState
    data class Checking(val done: Long, val total: Long) : PackState
    data object Ready : PackState
    data class Failed(val reason: Reason, val done: Long, val total: Long) : PackState

    enum class Reason(val message: String) {
        NO_NETWORK("Sem internet. Continuo de onde parei quando a conexão voltar."),
        NEEDS_WIFI("Esperando o Wi-Fi para não gastar seus dados."),
        NO_SPACE("Falta espaço no celular."),
        SERVER("O servidor não respondeu. Tente de novo daqui a pouco."),
        DAMAGED("O arquivo chegou com defeito e foi apagado. Tente de novo."),
        BROKEN("Um arquivo se estragou no celular e foi apagado. Baixe de novo: é só ele que falta."),
    }
}

/**
 * Keeps the models on the phone. They are downloaded once, resumed after any interruption and
 * checked byte by byte before being used; after that the app never needs the internet again.
 *
 * @param free how many bytes this app may still write in a folder
 * @param pause how long to wait before asking again after a failure, a little longer each time
 */
class ModelStore(private val context: Context, val catalog: ModelCatalog, private val free: (File) -> Long = File::getUsableSpace, private val pause: Long = 1500) {
    private val root = File(context.filesDir, "models").apply { mkdirs() }
    private val states = MutableStateFlow(catalog.packs.associate { it.id to if (present(it)) PackState.Ready else PackState.Missing })
    private val busy = Mutex()

    val state: StateFlow<Map<String, PackState>> = states.asStateFlow()

    fun file(path: String): File = File(root, path)
    fun ready(id: String): Boolean = states.value[id] == PackState.Ready
    val essentialsReady: Boolean get() = catalog.packs.filter { it.required }.all { ready(it.id) }

    /** Looks at the disk again, e.g. after files were copied by hand while developing. */
    fun refresh() = states.update { old -> catalog.packs.associate { p -> p.id to if (present(p)) PackState.Ready else old[p.id].let { if (it == PackState.Ready) PackState.Missing else it ?: PackState.Missing } } }

    /** What still has to be fetched: an update may bring only a few new files of a pack. */
    fun left(p: ModelPack): Long = p.files.filterNot(::here).sumOf { it.bytes }

    /** The same, without what an interrupted download has brought already. */
    fun remaining(p: ModelPack): Long = p.files.filterNot(::here).sumOf { it.bytes - part(it).length() }

    /** Free space on this phone. */
    val space: Long get() = free(root)

    /** A finished file only gets its final name after the check, so name and size are enough here. */
    private fun here(f: ModelFile) = file(f.path).length() == f.bytes
    private fun present(p: ModelPack) = p.files.all { it.extra || here(it) }

    /**
     * What a new version of the app does better with one more file is fetched by itself, when nobody pays for the data. The app
     * goes on as before until it is there.
     */
    suspend fun fetchExtras() {
        val net = context.getSystemService(ConnectivityManager::class.java)
        val packs = catalog.packs.filter { p -> present(p) && left(p) > 0 }
        if (packs.isNotEmpty() && net.activeNetwork != null && !net.isActiveNetworkMetered) download(packs.map { it.id }, allowMobileData = false)
    }

    /** Gives back the space of files that an older version of the app needed and this one does not. */
    fun tidy() {
        val known = catalog.packs.flatMap { it.files }.flatMap { listOf(file(it.path), part(it)) }.toSet() + file("mind/dev.litertlm")
        root.walkBottomUp().filter { it.isFile && it !in known && !it.name.endsWith(Networks.SLIM) }.forEach(File::delete)
    }

    fun delete(id: String) {
        catalog[id].files.forEach {
            file(it.path).delete()
            part(it).delete()
        }
        set(id, PackState.Missing)
    }

    private fun part(f: ModelFile) = File(root, f.path + ".part")
    private fun set(id: String, s: PackState) = states.update { it + (id to s) }

    /**
     * Reads every byte of a pack again: storage fails too, and a damaged model may not open, or take the app down. What is
     * damaged is deleted, so that only that is fetched again.
     *
     * @return how many files were damaged
     */
    suspend fun verify(id: String): Int = busy.withLock {
        withContext(Dispatchers.IO) {
            val p = catalog[id]
            val bad = p.files.filter { f -> here(f) && hash(file(f.path)) { } != f.sha256 }
            bad.forEach { file(it.path).delete() }
            if (bad.isNotEmpty()) {
                BlackBox.note("arquivos estragados e apagados: ${bad.joinToString { it.path }}")
                if (!present(p)) set(id, PackState.Failed(PackState.Reason.BROKEN, p.bytes - left(p), p.bytes))
            }
            bad.size
        }
    }

    /** One line about each pack, for the technical record. */
    fun summary(): String = catalog.packs.joinToString("; ") { p -> "${p.id} ${states.value[p.id]?.javaClass?.simpleName?.lowercase()} ${p.files.first().sha256.take(8)}" }

    /** One pack after the other. Whoever asks while another one is coming waits for their turn, and is seen to wait. */
    suspend fun download(ids: List<String>, allowMobileData: Boolean) {
        val asked = ids.map { catalog[it] }.filter { left(it) > 0 }
        val waiting = asked.filter { p -> !present(p) && states.value[p.id].let { it !is PackState.Downloading && it !is PackState.Checking } }.onEach { set(it.id, PackState.Downloading(it.bytes - remaining(it), it.bytes)) }.map { it.id }.toMutableSet()
        try {
            busy.withLock {
                withContext(Dispatchers.IO) {
                    for (p in asked) {
                        waiting -= p.id
                        if (left(p) > 0) fetch(p, allowMobileData)
                    }
                }
            }
        } finally {
            waiting.forEach { set(it, PackState.Missing) }
        }
    }

    private suspend fun fetch(p: ModelPack, allowMobileData: Boolean) {
        val total = p.bytes
        fun done() = p.files.sumOf { f -> file(f.path).length().takeIf { it == f.bytes } ?: part(f).length() }
        // While only something extra is missing the pack is ready, and stays so whatever becomes of the download.
        var working = present(p)
        fun tell(s: PackState) {
            if (!working) set(p.id, s)
        }
        fun fail(r: PackState.Reason) {
            BlackBox.note("download de ${p.id} parou: $r em ${done() shr 20} de ${total shr 20} MB")
            tell(PackState.Failed(r, done(), total))
        }
        val net = context.getSystemService(ConnectivityManager::class.java)
        try {
            if (net.activeNetwork == null) return fail(PackState.Reason.NO_NETWORK)
            if (net.isActiveNetworkMetered && !allowMobileData) return fail(PackState.Reason.NEEDS_WIFI)
            if (space < total - done() + SPARE) return fail(PackState.Reason.NO_SPACE)
            for (f in p.files.sortedBy { it.extra }) {
                if (!working && present(p)) {
                    set(p.id, PackState.Ready)
                    working = true
                }
                if (here(f)) continue
                var before = done() - part(f).length()
                get(f) { tell(PackState.Downloading(before + it, total)) }
                before = done()
                if (hash(part(f)) { tell(PackState.Checking(before - f.bytes + it, total)) } != f.sha256) {
                    part(f).delete()
                    return fail(PackState.Reason.DAMAGED)
                }
                check(part(f).renameTo(file(f.path))) { "cannot store ${f.path}" }
            }
            set(p.id, PackState.Ready)
            BlackBox.note("baixado: ${p.id}")
        } catch (e: CancellationException) {
            tell(PackState.Missing)
            throw e
        } catch (_: IOException) {
            // The server is not to blame when somebody has turned the internet off, or when the phone has filled up meanwhile.
            fail(if (net.activeNetwork == null) PackState.Reason.NO_NETWORK else if (space < total - done()) PackState.Reason.NO_SPACE else PackState.Reason.SERVER)
        }
    }

    private suspend fun get(f: ModelFile, progress: (Long) -> Unit) {
        val part = part(f).apply { parentFile?.mkdirs() }
        if (part.length() > f.bytes) part.delete()
        var failures = 0
        while (part.length() < f.bytes) {
            coroutineContext.ensureActive()
            val from = part.length()
            try {
                val c = URL(f.url).openConnection() as HttpURLConnection
                c.connectTimeout = 20_000
                c.readTimeout = 30_000
                c.setRequestProperty("User-Agent", "Mozilla/5.0 (Android)")
                if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
                try {
                    val resumed = c.responseCode == HttpURLConnection.HTTP_PARTIAL
                    if (!resumed && c.responseCode != HttpURLConnection.HTTP_OK) throw IOException("HTTP ${c.responseCode}")
                    RandomAccessFile(part, "rw").use { out ->
                        var at = if (resumed) from else 0L
                        out.setLength(at)
                        out.seek(at)
                        val buffer = ByteArray(1 shl 17)
                        var shown = 0L
                        c.inputStream.use { input ->
                            while (true) {
                                coroutineContext.ensureActive()
                                val n = input.read(buffer)
                                if (n < 0) break
                                if (at + n > f.bytes) throw IOException("longer than expected")
                                out.write(buffer, 0, n)
                                at += n
                                if (at - shown > 1 shl 19) {
                                    shown = at
                                    progress(at)
                                }
                            }
                        }
                    }
                } finally {
                    c.disconnect()
                }
                if (part.length() > from) failures = 0
            } catch (e: IOException) {
                if (++failures >= 4) throw e
                kotlinx.coroutines.delay(pause * failures)
            }
        }
        progress(f.bytes)
    }

    private suspend fun hash(file: File, progress: (Long) -> Unit): String {
        val d = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(1 shl 20)
        var at = 0L
        file.inputStream().use { input ->
            while (true) {
                coroutineContext.ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                d.update(buffer, 0, n)
                at += n
                if (at and 0x1ffffff < n) progress(at)
            }
        }
        return d.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** What has to stay free on the phone after a download. */
        const val SPARE = 300L shl 20
    }
}
