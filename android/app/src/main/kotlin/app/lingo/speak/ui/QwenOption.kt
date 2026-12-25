package app.lingo.speak.ui

import android.text.format.Formatter
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lingo.core.people.People
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Fit
import app.lingo.core.voice.Line
import app.lingo.core.voice.Purpose
import app.lingo.core.voice.Said
import app.lingo.speak.data.Profile
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.models.DownloadService
import app.lingo.speak.models.ModelPack
import app.lingo.speak.models.ModelStore
import app.lingo.speak.models.PackState
import app.lingo.speak.speech.Engines.Companion.QWEN
import app.lingo.speak.speech.QwenMemo
import app.lingo.speak.speech.Qwens
import app.lingo.speak.speech.Voices
import app.lingo.speak.talk.Booth
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Everything the panel of the experiment shows; see [QwenPanel]. */
internal class QwenLook(
    val state: PackState, val on: Boolean = false, val known: QwenMemo.State = QwenMemo.State(false, null),
    /** This phone has too little memory, and nothing is offered. */
    val small: Boolean = false,
    /** What is still to come, and how much room there is for it. */
    val size: String = "812 MB", val left: String = size, val begun: Boolean = false, val room: String = "", val needs: String = "",
    val licence: String = "", val source: String = "", val byWifi: Boolean = true,
    /** Whose voice is compared, what is going on, and what was heard. */
    val who: String = "Grace", val note: String? = null, val line: Int? = null,
    /** Why the usual voice speaks, although it is turned on. */
    val because: String? = null,
)

/** What somebody can do there. */
internal interface QwenDeeds {
    fun fetch()
    fun stop()
    fun today()
    fun theOther()
    fun somebodyElse()
    fun measure()
    fun turn(on: Boolean)
    fun forgive()
    fun remove()
}

/**
 * The experiment, from "not on this phone" to "speaks in calls". It never says that it is on before this very phone has shown that it
 * can, asks before it fetches anything, and tells whose voice is really heard.
 */
@Composable
internal fun QwenPanel(x: QwenLook, act: QwenDeeds) {
    var sure by rememberSaveable { mutableStateOf(false) }
    var going by rememberSaveable { mutableStateOf(false) }
    Panel(Modifier.padding(top = 12.dp)) {
        Text("Voz Qwen (beta)", style = T.strong)
        Text(
            "Um experimento: uma voz maior, que também fala dentro do celular e sem internet. Só para Grace, Marcus, Mei, Sofia, Leila e Elena. Ela não muda de humor nem de velocidade, e na maioria dos celulares é lenta demais para uma ligação.",
            style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp),
        )
        if (x.small && x.state != PackState.Ready) return@Panel Text("Este celular não tem memória para ela: são precisos 6 GB.", style = T.label, color = L.c.soft, modifier = Modifier.padding(top = 12.dp))
        when (val s = x.state) {
            PackState.Missing, is PackState.Failed -> {
                if (s is PackState.Failed) Text(s.reason.message, style = T.label, color = L.c.miss, modifier = Modifier.padding(top = 10.dp))
                if (!sure) QuietButton(if (x.begun) "Continuar a baixar (faltam ${x.left})" else "Baixar para comparar (${x.size})", Modifier.padding(top = 12.dp), Icons.Download) { sure = true }
                else {
                    Text(
                        "São ${x.left}${if (x.byWifi) " pelo Wi-Fi" else ""}. O celular precisa de ${x.needs} livres, e tem ${x.room}. Baixar não liga a voz.\n${x.source}. Licença ${x.licence}.",
                        style = T.body, modifier = Modifier.padding(top = 12.dp),
                    )
                    Buttons(Modifier.padding(top = 10.dp)) {
                        QuietButton("Baixar agora", icon = Icons.Download) { sure = false; act.fetch() }
                        QuietButton("Agora não") { sure = false }
                    }
                }
            }
            is PackState.Downloading, is PackState.Checking -> {
                val (done, total) = if (s is PackState.Downloading) s.done to s.total else (s as PackState.Checking).let { it.done to it.total }
                Text(if (s is PackState.Checking) "Conferindo o que chegou: ${done * 100 / total}%" else "Baixando: ${done * 100 / total}%. Pode continuar usando o Lingo.", style = T.label, color = L.c.soft, modifier = Modifier.padding(top = 12.dp))
                Meter(done / total.toFloat(), Modifier.padding(top = 8.dp))
                QuietButton("Parar", Modifier.padding(top = 12.dp), onClick = act::stop)
            }
            PackState.Ready -> {
                if (x.known.resting) {
                    Text("Na última vez, o app fechou enquanto ela trabalhava. Por isso ela está parada, e fala a voz de hoje.", style = T.label, color = L.c.miss, modifier = Modifier.padding(top = 12.dp))
                    QuietButton("Tentar de novo", Modifier.padding(top = 10.dp), onClick = act::forgive)
                } else {
                    Text("Compare a voz de ${x.who}", style = T.label, modifier = Modifier.padding(top = 14.dp))
                    Buttons(Modifier.padding(top = 8.dp)) {
                        QuietButton("A de hoje", icon = Icons.Sound, onClick = act::today)
                        QuietButton("A do Qwen", icon = Icons.Sound, onClick = act::theOther)
                        QuietButton("Outra pessoa", onClick = act::somebodyElse)
                    }
                    x.note?.let { Text(it, style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 8.dp).semantics { liveRegion = LiveRegionMode.Polite }) }
                    val m = x.known.measured
                    Text(verdict(m), style = T.body, modifier = Modifier.padding(top = 14.dp).semantics { liveRegion = LiveRegionMode.Polite })
                    if (x.line != null) Text("Medindo: frase ${x.line + 1} de ${TRIAL.size}…", style = T.label, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
                    else QuietButton(if (m == null) "Medir neste celular" else "Medir de novo", Modifier.padding(top = 10.dp), onClick = act::measure)
                }
                val fits = x.known.measured?.fit == Fit.CALLS && !x.known.resting
                Toggle(
                    "Usar voz Qwen (beta)",
                    if (x.on && x.because != null) "Ligada, mas agora fala a voz de hoje. ${x.because}"
                    else if (x.on) "Ligada para este perfil, nas ligações, aulas e revisões."
                    else if (fits) "Só para este perfil, nas ligações, aulas e revisões. Uma palavra sozinha continua com a voz de hoje."
                    else "Só dá para ligar depois que a medida mostrar que este celular dá conta.",
                    x.on, enabled = x.on || fits, onChange = act::turn,
                )
                if (!going) QuietButton("Apagar do celular", Modifier.padding(top = 10.dp)) { going = true }
                else {
                    Text("Ela sai de todos os perfis deste celular e libera ${x.size}. Quem a usava volta para a voz de hoje.", style = T.body, modifier = Modifier.padding(top = 12.dp))
                    Buttons(Modifier.padding(top = 10.dp)) {
                        QuietButton("Apagar") { going = false; act.remove() }
                        QuietButton("Agora não") { going = false }
                    }
                }
            }
        }
    }
}

private fun seconds(ms: Long) = String.format(Locale.GERMANY, "%.1f s", ms / 1000f)

private fun verdict(m: QwenMemo.Measured?): String {
    if (m == null) return "Ainda não se sabe se este celular dá conta dela. Para medir, ela diz até quatro frases, e para assim que a resposta for clara."
    val work = String.format(Locale.GERMANY, "%.1f s", m.ratio)
    return when (m.fit) {
        Fit.CALLS -> "Este celular dá conta: ela começa em ${seconds(m.firstMs)} e leva $work para fazer cada segundo de fala."
        Fit.PREVIEW -> "Neste celular ela serve só para comparar. Leva $work para fazer cada segundo de fala, e numa ligação a voz falharia."
        Fit.NOWHERE -> "Neste celular ela não serve: demora demais, ou não sai som."
    }
}

/** Said while this phone is measured: the first one wakes it up, and the others are of different lengths. */
private val TRIAL = listOf(
    "Hi there! It's so nice to hear your voice again.", "So, what did you do after work yesterday?", "I was going to call you earlier, but the train was late and my phone was nearly dead.", "That sounds great. Tell me more about it, and don't leave anything out!",
)
/** Nobody waits longer than this for one sentence, in milliseconds. */
private const val PATIENCE = 90_000L
private const val SAMPLE = "Hi! It's good to see you. So, what would you like to talk about today?"

/** The experiment as this phone has it at the moment, for [p]. */
@Composable
internal fun QwenOption(p: Profile) {
    val kit = LocalKit.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pack = remember { kit.store.catalog.packs.firstOrNull { it.id == QWEN } } ?: return
    val studio = kit.engines.qwen
    val states by kit.store.state.collectAsStateWithLifecycle()
    val on by remember(p.id) { kit.settings.qwen(p.id) }.collectAsStateWithLifecycle(false)
    val mobile by remember { kit.settings.mobileData }.collectAsStateWithLifecycle(false)
    val known by studio.memo.state.collectAsStateWithLifecycle()
    val booth = remember(p.id) { Booth(kit, p) }
    var job by remember { mutableStateOf<Job?>(null) }
    DisposableEffect(booth) {
        onDispose {
            booth.close()
            // It takes most of the memory of a phone: nobody keeps it open for a comparison that is over.
            kit.scope.launch { if (!kit.engines.busy) studio.free() }
        }
    }
    // Nobody hears a sentence out of a pocket that was asked for a minute ago.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { job?.cancel(); booth.hush() }
    val people = remember { People.cast.filter { it.id in Qwens.CAST } }
    var at by rememberSaveable { mutableIntStateOf(0) }
    val who = people[at % people.size]
    var note by remember(at) { mutableStateOf<String?>(null) }
    var line by remember { mutableStateOf<Int?>(null) }

    /** One thing at a time: whatever begins ends the one before, also in the middle of a word. */
    fun begin(work: suspend () -> Unit) {
        job?.cancel()
        booth.hush()
        line = null
        note = null
        job = scope.launch {
            try {
                work()
            } finally {
                line = null
            }
        }
    }

    /** Gives it room and opens it, so that what is measured later is only speaking. */
    suspend fun room(): Boolean {
        note = "Preparando a voz. Pode levar um pouco."
        kit.engines.roomForQwen(Line(who.id, SAMPLE, purpose = Purpose.PREVIEW, owner = p.id))?.let {
            note = it.text
            return false
        }
        return try {
            studio.wake()
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            BlackBox.note("a voz Qwen não abriu", e)
            note = "Não consegui abrir essa voz. Se faltar um arquivo, o botão de baixar volta a aparecer aqui."
            false
        }
    }

    /** One line in that voice, for as long as anybody would wait; null when it had not finished by then, or could not say it. */
    suspend fun hear(text: String, reading: Int = 0): Said? {
        val patience = if (kit.lab) 15 * 60_000L else PATIENCE
        var over = false
        val said = withTimeoutOrNull(patience) { booth.preview(who, text, Engine.QWEN, reading).also { over = true } }
        if (!over) {
            studio.hopeless(patience)
            note = "Parei de esperar: em ${patience / 1000} segundos ela não tinha terminado a frase."
        }
        return said
    }
    fun tell(s: Said?) = if (s == null) "Não consegui tocar essa voz agora." else "Falou o ${s.spoke.title}." + if (s.kept) "" else " Começou em ${seconds(s.firstMs)} e ficou pronta em ${seconds(s.wholeMs)}."

    fun size(b: Long) = Formatter.formatShortFileSize(context, b)
    val state = states[pack.id] ?: PackState.Missing
    val left = remember(state) { kit.store.remaining(pack) }
    val because = remember(on, state, known) { if (on && state == PackState.Ready) kit.engines.desk.choose(Line(people.first().id, "Hello there.", owner = p.id)).because?.text else null }
    QwenPanel(
        QwenLook(
            state, on, known, studio.small, size(pack.bytes), size(left), begun = left < pack.bytes, room = size(kit.store.space), needs = size(left + ModelStore.SPARE), licence = pack.licence, source = pack.source, byWifi = !mobile,
            who = who.name, note = note, line = line, because = because,
        ),
        object : QwenDeeds {
            override fun fetch() = DownloadService.start(context, listOf(pack.id), mobile)
            override fun stop() = DownloadService.stop(context, listOf(pack.id))
            override fun today() = begin { note = tell(booth.preview(who, SAMPLE, Voices.ability(who.id).engine)) }
            override fun theOther() = begin {
                if (!room()) return@begin
                val said = hear(SAMPLE)
                if (said != null || booth.problem.value != null) note = tell(said)
            }

            override fun somebodyElse() {
                job?.cancel()
                booth.hush()
                at++
            }

            override fun measure() = begin {
                if (!room()) return@begin
                val heard = ArrayList<Said>()
                // Another reading each time: what was kept from before would say nothing about this phone.
                val reading = (System.currentTimeMillis() / 1000).toInt()
                for ((i, text) in TRIAL.withIndex()) {
                    line = i
                    note = null
                    heard += hear(text, reading) ?: return@begin
                    // One bad line settles it: nobody has to wait for the others.
                    if (studio.judge(heard) != null) return@begin
                }
            }

            override fun turn(on: Boolean) {
                scope.launch { kit.settings.setQwen(p.id, on) }
            }

            override fun forgive() = studio.guard.forgive()
            override fun remove() = remove(pack)

            private fun remove(pack: ModelPack) {
                job?.cancel()
                booth.hush()
                kit.scope.launch {
                    kit.settings.forgetQwen()
                    kit.engines.desk.forget(Engine.QWEN) { kit.store.delete(pack.id) }
                    studio.memo.clear()
                }
            }
        },
    )
}
