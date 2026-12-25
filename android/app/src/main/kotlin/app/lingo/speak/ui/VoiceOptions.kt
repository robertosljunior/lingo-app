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
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lingo.core.people.People
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Line
import app.lingo.core.voice.Timbre
import app.lingo.speak.data.Profile
import app.lingo.speak.models.PackState
import app.lingo.speak.speech.Engines.Companion.NEW_VOICES
import app.lingo.speak.speech.Voices
import app.lingo.speak.talk.Booth
import java.util.Locale
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Long enough to hear how somebody breathes and asks, short enough to hear it four times. */
private const val SAMPLE = "Hi! It's good to see you. So, what would you like to talk about today?"

/**
 * Other voices for the same people: whether they are on the phone, how they sound next to the ones of today, and the switch. It
 * says who really speaks, and why, when that is not what was asked for.
 */
@Composable
internal fun NewVoices(p: Profile, onDownload: () -> Unit) {
    val kit = LocalKit.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val pack = remember { kit.store.catalog.packs.firstOrNull { it.id == NEW_VOICES } } ?: return
    val states by kit.store.state.collectAsStateWithLifecycle()
    val on by remember { kit.settings.newVoices }.collectAsStateWithLifecycle(false)
    val state = states[pack.id] ?: PackState.Missing
    Section("Vozes")
    Panel {
        Text(pack.title, style = T.strong)
        Text("14 das 20 pessoas ganham outra voz, que respira entre as frases e começa a falar mais cedo. Olivia, Rohan, Aoife, Isla, Arjun e Dorothy ficam com a de hoje, que combina mais com eles.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
        if (state != PackState.Ready) {
            val size = Formatter.formatShortFileSize(context, kit.store.left(pack))
            when (state) {
                is PackState.Downloading, is PackState.Checking -> Text("Baixando. Pode continuar usando o Lingo.", style = T.label, color = L.c.soft, modifier = Modifier.padding(top = 12.dp))
                else -> {
                    // Why it stopped, as on the page of the downloads: the button alone looks as if nobody had ever asked for them.
                    if (state is PackState.Failed) Text(state.reason.message, style = T.label, color = L.c.miss, modifier = Modifier.padding(top = 12.dp))
                    QuietButton("Baixar para comparar ($size)", Modifier.padding(top = 12.dp), Icons.Download, onClick = onDownload)
                }
            }
            if (on) Text("Ligadas, mas ainda falta baixar. Até lá fala a voz de hoje.", style = T.small, color = L.c.miss, modifier = Modifier.padding(top = 8.dp))
            return@Panel
        }
        Compare(p, Engine.PHONON)
        val said = remember(on, state) { if (on) kit.engines.desk.choose(Line(Timbre.CAST.keys.first(), "Hello.", owner = p.id)).because else null }
        Toggle("Usar as vozes novas", "Nas ligações, nas aulas e nas revisões, para todos os perfis. Dá para voltar quando quiser." + (said?.let { " Agora fala a voz de hoje. ${it.text}" } ?: ""), on) { v -> scope.launch { kit.settings.setNewVoices(v) } }
        QuietButton("Apagar do celular", Modifier.padding(top = 10.dp)) {
            kit.scope.launch {
                kit.settings.setNewVoices(false)
                kit.engines.desk.forget(Engine.PHONON) { kit.store.delete(pack.id) }
            }
        }
    }
}

/** The same person, the same sentence, one voice and the other; and how long this phone needed to begin. */
@Composable
private fun Compare(p: Profile, other: Engine) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val booth = remember(p.id) { Booth(kit, p) }
    DisposableEffect(booth) { onDispose(booth::close) }
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { booth.hush() }
    val people = remember(p.isChild) { People.cast.filter { it.id in Timbre.CAST && (p.isChild || !it.child) } }
    var at by rememberSaveable { mutableIntStateOf(0) }
    val who = people[at % people.size]
    var note by remember(at) { mutableStateOf<String?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    fun hear(e: Engine) {
        job?.cancel()
        job = scope.launch {
            note = null
            val said = booth.preview(who, SAMPLE, e)
            note = if (said != null && !said.kept) "Aqui ela começou a falar em ${String.format(Locale.GERMANY, "%.1f", said.firstMs / 1000f)} s." else if (booth.problem.value != null) "Não consegui tocar essa voz agora." else null
        }
    }
    Column(Modifier.padding(top = 14.dp)) {
        Text("Compare a voz de ${who.name}", style = T.label)
        Buttons(Modifier.padding(top = 8.dp)) {
            QuietButton("A de hoje", icon = Icons.Sound) { hear(Voices.ability(who.id).engine) }
            QuietButton("A nova", icon = Icons.Sound) { hear(other) }
            QuietButton("Outra pessoa") { booth.hush(); at++ }
        }
        note?.let { Text(it, style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 8.dp)) }
    }
}
