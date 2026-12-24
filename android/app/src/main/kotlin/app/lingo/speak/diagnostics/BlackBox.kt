package app.lingo.speak.diagnostics

import android.app.Activity
import android.app.ActivityManager
import android.app.Application
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import android.os.Bundle
import android.os.Debug
import android.util.Log
import androidx.annotation.RequiresApi
import app.lingo.speak.BuildConfig
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/** One time the app closed without being asked to. */
class Failure(val at: Long, val kind: Kind, val file: File) {
    enum class Kind(val title: String, /** What it means, for whoever is holding the phone. */ val plain: String, /** What that person can do. */ val advice: String) {
        ERROR("Erro no app", "Uma parte do Lingo falhou e ele fechou.", "Se acontecer de novo no mesmo lugar, envie o registro."),
        NATIVE("Falha interna", "Um dos motores de voz ou de conversa falhou e levou o app junto.", "Toque em “Conferir os arquivos”, logo abaixo. Se acontecer de novo, envie o registro."),
        MEMORY("Faltou memória", "O Lingo precisou de mais memória do que o celular podia dar, e o Android o fechou.", "Feche outros apps antes de ligar. Se continuar, apague a “Conversa livre” em Opções: as ligações com roteiro pedem bem menos memória."),
        FROZEN("O app travou", "O Lingo parou de responder e o Android o fechou.", "Se acontecer de novo, envie o registro."),
        KILLED("Fechado pelo sistema", "O Android encerrou o Lingo sem ele pedir.", "Alguns celulares fecham apps grandes para poupar bateria. Nos ajustes do Android, em Apps, Lingo, Bateria, escolha “Sem restrições”."),
    }

    companion object {
        /** Where the notes of that run begin, and where the warnings of the system do. */
        const val NOTES = "--- últimas anotações dessa vez"
        const val SYSTEM = "Avisos do sistema:"
    }
}

/**
 * Writes down what the app is doing, as it happens, so that there is something to read on the day it
 * closes by itself. Only technical notes: which part was working, for how long, how much memory was
 * left. Never what somebody said, wrote or is called. It stays on the phone until the owner sends it.
 */
object BlackBox {
    private const val LONGEST = 300_000L
    private const val SESSIONS = 4
    private const val KEPT = 12
    /** ApplicationExitInfo.REASON_MEMORY_LIMITER, from Android 17 QPR2 on. */
    private const val MEMORY_LIMITER = 17
    private const val ON_SCREEN = ActivityManager.RunningAppProcessInfo.IMPORTANCE_FOREGROUND_SERVICE
    private val clock = SimpleDateFormat("HH:mm:ss.SSS", Locale.ROOT)
    private val day = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.ROOT)

    private var app: Application? = null
    private var dir: File? = null
    private var out: FileOutputStream? = null
    private val found = MutableStateFlow<List<Failure>>(emptyList())

    /** Newest first. */
    val failures: StateFlow<List<Failure>> = found
    private val news = MutableStateFlow(false)

    /** The app closed by itself and nobody has been told yet. */
    val unseen: StateFlow<Boolean> = news

    /** Ways of ending that have to do with memory. Phones that cannot tell just say "signal". */
    val starved = setOf("falta de memória", "limite de memória", "encerrado por sinal")

    /** Ways of ending that say nothing bad about the app. */
    val harmless = setOf("fechado por alguém", "saiu sozinho", "permissão mudou", "app atualizado", "usuário parado")

    /** How the last run of the app ended, when the system knows. Null while unknown or on old phones. */
    @Volatile var lastEnd: String? = null
        private set

    /** The last run was closed while the app waited behind others. Phones do that all day long, to the largest apps first. */
    @Volatile var endedUnseen = false
        private set

    private fun notes(i: Int) = File(dir, if (i == 0) "notes.txt" else "notes-$i.txt")

    /** Called once, before anything else of the app exists. */
    fun open(application: Application) {
        app = application
        runCatching {
            val d = File(application.filesDir, "blackbox").apply { mkdirs() }
            dir = d
            for (i in SESSIONS - 1 downTo 1) notes(i - 1).takeIf { it.exists() }?.renameTo(notes(i))
            out = FileOutputStream(notes(0), true)
        }
        note("=== Lingo ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE}${if (BuildConfig.DEBUG) ", teste" else ""}), ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}), ${Build.SUPPORTED_ABIS.firstOrNull()}, ${Runtime.getRuntime().availableProcessors()} núcleos, ${day.format(Date())}")
        note(memory() + runCatching { share(info().totalMem shr 20) }.getOrNull()?.let { ", o Android 17 permite até $it MB por app" }.orEmpty())
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching { crashed(t, e) }
            before?.uncaughtException(t, e)
        }
        application.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
            override fun onActivityStarted(a: Activity) = note("na tela")
            override fun onActivityStopped(a: Activity) = note("fora da tela")
            override fun onActivityCreated(a: Activity, s: Bundle?) = Unit
            override fun onActivityResumed(a: Activity) = Unit
            override fun onActivityPaused(a: Activity) = Unit
            override fun onActivitySaveInstanceState(a: Activity, s: Bundle) = Unit
            override fun onActivityDestroyed(a: Activity) = Unit
        })
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) runCatching { askTheSystem(application) }.onFailure { note("motivos de saída", it) }
        list()
    }

    /** One line, written to disk at once: the next instant may not come. */
    fun note(text: String) {
        Log.d("Lingo", text)
        synchronized(this) {
            runCatching {
                val f = notes(0)
                if (f.length() > LONGEST) {
                    // The beginning tells which phone and version this is; the end tells what happened.
                    val all = f.readText()
                    out?.close()
                    f.writeText(all.take(4_000) + "\n[...]\n" + all.takeLast((LONGEST / 3).toInt()))
                    out = FileOutputStream(f, true)
                }
                out?.write("${clock.format(Date())} $text\n".toByteArray())
            }
        }
    }

    fun note(what: String, e: Throwable) {
        note("! $what: ${trace(e).lines().take(14).joinToString("\n    ")}")
    }

    /** A message about text that could not be read quotes the text, which may be the learner's. */
    private fun trace(e: Throwable) = quoted.replace(e.stackTraceToString(), "JSON input: [...]")
    private val quoted = Regex("JSON input:.*?(?=\\n\\s+at |\\nCaused by|$)", RegexOption.DOT_MATCHES_ALL)

    private fun info() = ActivityManager.MemoryInfo().also { app!!.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }

    /** What this app takes, in megabytes: now, at most since it started, and the part nobody else can use. */
    private class Own(val now: Long, val most: Long, val held: Long)
    private fun own(): Own {
        val s = File("/proc/self/status").readLines().associate { it.substringBefore(':') to it.substringAfter(':').filter(Char::isDigit) }
        fun mb(k: String) = (s[k]?.toLongOrNull() ?: 0L) shr 10
        return Own(mb("VmRSS"), mb("VmHWM"), mb("RssAnon") + mb("VmSwap"))
    }

    /**
     * From Android 17 on, an app on the screen that takes more than its share is closed. The share, in
     * megabytes, follows the memory of the phone (source.android.com/docs/core/perf/memory-limiter).
     */
    private fun share(total: Long): Long? = if (Build.VERSION.SDK_INT < 37) null else when {
        total >= 18_432 -> null
        total >= 14_336 -> 10_240
        total >= 9_216 -> 8_192
        total >= 6_800 -> 5_120
        total >= 4_800 -> 4_096
        total >= 3_200 -> 2_048
        else -> null
    }

    /** Megabytes that only this app uses and that cannot simply be forgotten. */
    fun held(): Long = own().held

    /** The phone, or the share of it this app may take, is nearly used up. */
    fun gasping(): Boolean = runCatching {
        val m = info()
        m.lowMemory || m.availMem < m.threshold + 250_000_000L || share(m.totalMem shr 20)?.let { own().held > it * 0.8 } == true
    }.getOrDefault(false)

    /** What is left for everybody, and what this app takes. */
    fun memory(): String = runCatching {
        val m = info()
        val o = own()
        val java = Runtime.getRuntime().let { it.totalMemory() - it.freeMemory() }
        "memória: livre ${m.availMem shr 20} de ${m.totalMem shr 20} MB${if (m.lowMemory) " (POUCA)" else ""}, Lingo usa ${o.now} MB (nativo ${Debug.getNativeHeapAllocatedSize() shr 20}, java ${java shr 20}, só dele ${o.held}, pico ${o.most})"
    }.getOrDefault("memória: ?")

    // -- failures -------------------------------------------------------------------------------------

    private fun crashed(t: Thread, e: Throwable) {
        note("!!! o app vai fechar por um erro na linha ${t.name}")
        save(System.currentTimeMillis(), Failure.Kind.ERROR, "${memory()}\n\n${trace(e)}", notes(0))
    }

    private fun save(at: Long, kind: Failure.Kind, details: String, session: File) {
        val d = dir ?: return
        val tail = runCatching { session.readText().takeLast(24_000) }.getOrDefault("")
        File(d, "failure-$at-${kind.name}.txt").writeText("${kind.title}, ${day.format(Date(at))}\n$details\n\n${Failure.NOTES}\n$tail\n")
        File(d, "unseen").writeText("1")
    }

    /**
     * Native failures and lack of memory end the process on the spot: nothing of ours can run. The
     * system remembers why, even for runs of an older version of the app.
     */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun askTheSystem(c: Context) {
        val exits = c.getSystemService(ActivityManager::class.java).getHistoricalProcessExitReasons(null, 0, 12)
        val memo = File(dir, "last-exit")
        val known = runCatching { memo.readText().trim().toLong() }.getOrDefault(0L)
        lastEnd = exits.firstOrNull()?.let(::name)
        endedUnseen = exits.firstOrNull()?.let { it.importance > ON_SCREEN && name(it) in starved } == true
        val caught = dir!!.listFiles().orEmpty().filter { it.name.startsWith("failure-") }.mapNotNull { it.name.split('-').getOrNull(1)?.toLongOrNull() }
        for ((i, x) in exits.withIndex()) {
            if (x.timestamp <= known) continue
            note("antes: ${name(x)} em ${day.format(Date(x.timestamp))}, ${x.description.orEmpty()}, importância ${x.importance}, ${x.rss shr 10} MB")
            val kind = if (limited(x)) Failure.Kind.MEMORY else when (x.reason) {
                ApplicationExitInfo.REASON_CRASH -> Failure.Kind.ERROR
                ApplicationExitInfo.REASON_CRASH_NATIVE -> Failure.Kind.NATIVE
                ApplicationExitInfo.REASON_LOW_MEMORY -> if (x.importance <= ON_SCREEN) Failure.Kind.MEMORY else continue
                ApplicationExitInfo.REASON_ANR -> Failure.Kind.FROZEN
                // Being closed while waiting in the background is normal; on the screen it is not.
                ApplicationExitInfo.REASON_SIGNALED, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE, ApplicationExitInfo.REASON_INITIALIZATION_FAILURE, ApplicationExitInfo.REASON_OTHER ->
                    if (x.importance <= ON_SCREEN) Failure.Kind.KILLED else continue
                else -> continue
            }
            if (kind == Failure.Kind.ERROR && caught.any { abs(it - x.timestamp) < 15_000 }) continue
            val trace = runCatching {
                x.traceInputStream?.use { s ->
                    if (kind == Failure.Kind.NATIVE) Tombstone.read(s.readBytes()) else frozen(s.bufferedReader().readText())
                }
            }.getOrNull()
            val what = "Motivo: ${name(x)}. ${x.description.orEmpty()}\nEstado ${x.status}, importância ${x.importance}, memória ${x.rss shr 10} MB residentes, ${x.pss shr 10} MB proporcionais"
            save(x.timestamp, kind, what + trace?.let { "\n\n$it" }.orEmpty(), notes(i + 1))
        }
        exits.maxOfOrNull { it.timestamp }?.let { memo.writeText("$it") }
    }

    /** Of the long list of threads, the main one and those that were running code of ours. */
    private fun frozen(trace: String): String {
        val blocks = trace.split("\n\n").filter { it.trimStart().startsWith('"') }
        return (blocks.filter { it.trimStart().startsWith("\"main\"") } + blocks.filter { "app.lingo" in it && !it.trimStart().startsWith("\"main\"") }.take(8)).joinToString("\n\n") { b -> b.lines().take(40).joinToString("\n") }
    }

    /** The first versions of Android 17 only say it in the description. */
    @RequiresApi(Build.VERSION_CODES.R)
    private fun limited(x: ApplicationExitInfo) = x.reason == MEMORY_LIMITER || "MemoryLimiter" in x.description.orEmpty()

    @RequiresApi(Build.VERSION_CODES.R)
    private fun name(x: ApplicationExitInfo) = if (limited(x)) "limite de memória" else when (x.reason) {
        ApplicationExitInfo.REASON_CRASH -> "erro no app"
        ApplicationExitInfo.REASON_CRASH_NATIVE -> "falha nativa"
        ApplicationExitInfo.REASON_LOW_MEMORY -> "falta de memória"
        ApplicationExitInfo.REASON_ANR -> "app travado"
        ApplicationExitInfo.REASON_USER_REQUESTED -> "fechado por alguém"
        ApplicationExitInfo.REASON_PERMISSION_CHANGE -> "permissão mudou"
        ApplicationExitInfo.REASON_FREEZER -> "congelado em segundo plano"
        ApplicationExitInfo.REASON_PACKAGE_STATE_CHANGE, ApplicationExitInfo.REASON_PACKAGE_UPDATED -> "app atualizado"
        ApplicationExitInfo.REASON_USER_STOPPED -> "usuário parado"
        ApplicationExitInfo.REASON_SIGNALED -> "encerrado por sinal"
        ApplicationExitInfo.REASON_EXIT_SELF -> "saiu sozinho"
        ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> "uso excessivo"
        ApplicationExitInfo.REASON_INITIALIZATION_FAILURE -> "falha ao iniciar"
        else -> "motivo ${x.reason}"
    }

    private fun list() {
        val all = dir?.listFiles().orEmpty().filter { it.name.startsWith("failure-") }.mapNotNull { f ->
            val p = f.name.removeSuffix(".txt").split('-')
            val at = p.getOrNull(1)?.toLongOrNull() ?: return@mapNotNull null
            Failure(at, Failure.Kind.entries.firstOrNull { it.name == p.getOrNull(2) } ?: return@mapNotNull null, f)
        }.sortedByDescending { it.at }
        all.drop(KEPT).forEach { it.file.delete() }
        found.value = all.take(KEPT)
        news.value = File(dir, "unseen").exists() && all.isNotEmpty()
    }

    fun seen() {
        File(dir, "unseen").delete()
        news.value = false
    }

    fun clear() {
        found.value.forEach { it.file.delete() }
        seen()
        list()
    }

    /** The notes of the run that fell last, if nobody has been told about it yet. */
    fun lastFall(): String? = failures.value.firstOrNull()?.takeIf { unseen.value && it.kind != Failure.Kind.ERROR }?.let { runCatching { it.file.readText().substringAfter(Failure.NOTES, "") }.getOrNull() }

    /**
     * Everything in one text file, ready to be sent by whoever owns the phone.
     *
     * @param state what the parts of the app say about themselves right now
     */
    fun report(c: Context, state: String): File {
        val f = File(c.cacheDir, "share").apply { mkdirs() }.let { d ->
            d.listFiles().orEmpty().forEach(File::delete)
            File(d, "lingo-registro-${SimpleDateFormat("yyyyMMdd-HHmm", Locale.ROOT).format(Date())}.txt")
        }
        f.bufferedWriter().use { w ->
            w.appendLine("Registro técnico do Lingo. Não contém nada do que foi dito ou escrito nas conversas.")
            w.appendLine("Lingo ${BuildConfig.VERSION_NAME}, ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.RELEASE}, ${memory()}, espaço livre ${c.filesDir.usableSpace shr 20} MB")
            w.appendLine(state)
            w.appendLine("Falhas registradas: ${found.value.size}")
            found.value.take(6).forEach { x -> w.appendLine("\n==================== ${runCatching { x.file.readText() }.getOrDefault("?")}") }
            for (i in 0 until SESSIONS) notes(i).takeIf { it.exists() }?.let { w.appendLine("\n#################### ${if (i == 0) "agora" else "$i antes"}\n${it.readText().takeLast(60_000)}") }
        }
        return f
    }
}

/**
 * The few lines that matter of the report Android keeps about a native crash: the signal, the
 * message, and where the thread was. The format is the public one of the system (tombstone.proto).
 */
internal object Tombstone {
    private class Reader(private val b: ByteArray, private var i: Int, private val end: Int) {
        fun more() = i < end
        fun varint(): Long {
            var r = 0L
            var s = 0
            while (i < end) {
                val x = b[i++].toInt()
                r = r or ((x and 0x7f).toLong() shl s)
                if (x and 0x80 == 0) break
                s += 7
            }
            return r
        }

        /** Calls back with the field number, its number value or its bytes. */
        inline fun fields(on: (Int, Long, Reader?) -> Unit) {
            while (more()) {
                val key = varint().toInt()
                when (key and 7) {
                    0 -> on(key ushr 3, varint(), null)
                    1 -> { i += 8; on(key ushr 3, 0, null) }
                    5 -> { i += 4; on(key ushr 3, 0, null) }
                    2 -> {
                        val n = varint().toInt()
                        if (n < 0 || i + n > end) return
                        on(key ushr 3, 0, Reader(b, i, i + n))
                        i += n
                    }
                    else -> return
                }
            }
        }

        fun text() = String(b, i, end - i)
    }

    fun read(bytes: ByteArray): String {
        val out = StringBuilder()
        val threads = HashMap<Long, String>()
        val logs = ArrayList<String>()
        var tid = 0L
        Reader(bytes, 0, bytes.size).fields { f, n, r ->
            when (f) {
                6 -> tid = n
                10 -> r?.let { out.append("Sinal: ") ; it.fields { g, v, s -> if (g == 2 || g == 4) out.append(s?.text()).append(' ') else if (g == 1) out.append("$v ") }; out.append('\n') }
                14 -> r?.let { out.append("Mensagem: ${it.text()}\n") }
                15 -> r?.fields { g, _, s -> if (g == 1) out.append("Causa: ${s?.text()}\n") }
                16 -> r?.let { thread(it)?.let { (id, t) -> threads[id] = t } }
                18 -> r?.fields { g, _, s -> if (g == 2 && s != null) log(s)?.let { logs += it } }
            }
        }
        (threads[tid] ?: threads.values.firstOrNull())?.let { out.append(it) }
        // Warnings and errors only: ordinary messages of other people's libraries may quote a conversation.
        if (logs.isNotEmpty()) out.append("\n${Failure.SYSTEM}\n").append(logs.takeLast(40).joinToString("\n"))
        return out.toString()
    }

    private fun thread(r: Reader): Pair<Long, String>? {
        var id = 0L
        var name = ""
        val frames = ArrayList<String>()
        r.fields { k, v, t ->
            if (k == 1) id = v
            if (k == 2) t?.fields { g, n, s ->
                when (g) {
                    1 -> id = n
                    2 -> name = s?.text().orEmpty()
                    4 -> s?.let { frames += frame(it) }
                }
            }
        }
        return if (id == 0L) null else id to "Linha $name ($id):\n" + frames.take(40).mapIndexed { i, x -> "  #%02d %s".format(i, x) }.joinToString("\n") + "\n"
    }

    private fun frame(r: Reader): String {
        var at = 0L
        var function = ""
        var file = ""
        r.fields { g, n, s ->
            when (g) {
                1 -> at = n
                4 -> function = s?.text().orEmpty()
                6 -> file = s?.text().orEmpty().substringAfterLast('/')
            }
        }
        return "%s+0x%x %s".format(file, at, function)
    }

    private fun log(r: Reader): String? {
        var priority = 0L
        var tag = ""
        var text = ""
        var time = ""
        r.fields { g, n, s ->
            when (g) {
                1 -> time = s?.text().orEmpty()
                4 -> priority = n
                5 -> tag = s?.text().orEmpty()
                6 -> text = s?.text().orEmpty()
            }
        }
        return if (priority >= 5 || tag == "Lingo") "$time $tag: ${text.take(240)}" else null
    }
}
