package app.lingo.speak.ui

import android.Manifest
import android.os.Build
import android.text.format.Formatter
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lingo.core.scenario.Domain
import app.lingo.speak.data.Profile
import app.lingo.speak.models.DownloadService
import app.lingo.speak.models.ModelPack
import app.lingo.speak.models.PackState
import kotlinx.coroutines.launch

/** Four short questions, one per page. No account, no e-mail. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NewProfileScreen(first: Boolean, onDone: () -> Unit, onBack: () -> Unit) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val keyboard = LocalFocusManager.current
    var page by rememberSaveable { mutableIntStateOf(0) }
    var name by rememberSaveable { mutableStateOf("") }
    var child by rememberSaveable { mutableStateOf(false) }
    var picture by rememberSaveable { mutableIntStateOf(0) }
    var level by rememberSaveable { mutableIntStateOf(1) }
    var minutes by rememberSaveable { mutableIntStateOf(10) }
    var domains by rememberSaveable { mutableStateOf("") }

    Column(Modifier.fillMaxSize().background(L.c.bg).statusBarsPadding().navigationBarsPadding().imePadding().padding(horizontal = 22.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 14.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
            if (page > 0 || !first) RoundButton(Icons.Back, "Voltar") { if (page > 0) page-- else onBack() }
            Meter((page + 1) / 4f, Modifier.weight(1f))
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(14.dp))
            when (page) {
                0 -> {
                    Text(if (first) "Oi! Quem vai\nfalar inglês aqui?" else "Quem está\nchegando?", style = T.hero, color = L.c.ink)
                    Text("Só para as pessoas do app saberem como te chamar.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp, bottom = 22.dp))
                    OutlinedTextField(
                        name, { name = it.take(20) }, Modifier.fillMaxWidth(), label = { Text("Nome") }, singleLine = true, textStyle = T.speech, shape = RoundedCornerShape(18.dp),
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Words, imeAction = ImeAction.Done),
                    )
                    Text("Sua cor", style = T.label, color = L.c.soft, modifier = Modifier.padding(top = 24.dp, bottom = 10.dp))
                    Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
                        repeat(6) { i ->
                            Box(Modifier.size(52.dp).border(if (i == picture) 3.dp else 0.dp, if (i == picture) L.c.accent else androidx.compose.ui.graphics.Color.Transparent, CircleShape).clip(CircleShape).clickable { picture = i }, Alignment.Center) {
                                Picture(name.ifBlank { "?" }, i, 42.dp)
                            }
                        }
                    }
                }
                1 -> {
                    Text("${name.trim()}, você é…", style = T.hero, color = L.c.ink)
                    Text("Muda os assuntos, o tamanho das frases e a paciência com os sons.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp, bottom = 22.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        BigChoice("Adulto", "Trabalho, viagem, vida real.", !child) { child = false }
                        BigChoice("Criança", "Aventuras, bichos, escola. Só assuntos seguros.", child) { child = true }
                    }
                }
                2 -> {
                    Text("Como está\no seu inglês?", style = T.hero, color = L.c.ink)
                    Text("Pode chutar. O Lingo ajusta sozinho depois das primeiras conversas.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp, bottom = 22.dp))
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        listOf("Começando do zero" to "Sei algumas palavras.", "Me viro no básico" to "Peço comida, me apresento.", "Converso, com tropeços" to "Entendo bem, falo devagar.", "Falo bem" to "Quero soar mais natural.").forEachIndexed { i, (t, d) ->
                            BigChoice(t, d, level == i + 1) { level = i + 1 }
                        }
                    }
                }
                else -> {
                    Text("Do que você\ngosta de falar?", style = T.hero, color = L.c.ink)
                    Text("Escolha quantos quiser.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp, bottom = 16.dp))
                    val chosen = domains.split(',').filter { it.isNotEmpty() }.toSet()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                        Domain.entries.filter { it != Domain.CUSTOM }.forEach { d -> Choice(d.title, d.id in chosen) { domains = (if (d.id in chosen) chosen - d.id else chosen + d.id).joinToString(",") } }
                    }
                    Text("Quanto tempo por dia?", style = T.heading, color = L.c.ink, modifier = Modifier.padding(top = 26.dp, bottom = 10.dp))
                    Buttons { listOf(5, 10, 20, 30).forEach { m -> Choice("$m min", minutes == m) { minutes = m } } }
                }
            }
            Spacer(Modifier.height(20.dp))
        }
        // The button stays where it is from one question to the next: a double tap answers one of them, and makes one learner. A busy
        // phone hands over both taps before it draws anything, so what was answered is remembered at once.
        val ready = settled(page)
        var answered by remember(page) { mutableStateOf(false) }
        BigButton(if (page < 3) "Continuar" else "Pronto", Modifier.fillMaxWidth().padding(bottom = 16.dp), enabled = name.isNotBlank()) {
            if (answered || !ready()) return@BigButton
            answered = true
            keyboard.clearFocus()
            if (page < 3) {
                page++
            } else {
                scope.launch {
                    val id = kit.dao.insert(Profile(name = name.trim(), isChild = child, picture = picture, level = level + 0.2, minutesPerDay = minutes, domains = domains, voiceSpeed = if (level == 1) 0.88f else 1f, createdAt = System.currentTimeMillis()))
                    kit.settings.setCurrentProfile(id)
                    onDone()
                }
            }
        }
    }
}

@Composable
private fun BigChoice(title: String, text: String, on: Boolean, onClick: () -> Unit) {
    Panel(Modifier.border(if (on) 2.dp else 0.dp, if (on) L.c.accent else L.c.line, RoundedCornerShape(22.dp)), onClick, color = if (on) L.c.accentSoft else L.c.surface) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = T.heading)
                Text(text, style = T.body, color = L.c.soft)
            }
            if (on) Icon(Icons.Check, "escolhido", Modifier.size(24.dp), L.c.accent)
        }
    }
}

/** The one-time download, explained by what each part does for the learner. */
@Composable
fun ModelsScreen(onDone: () -> Unit) {
    val kit = LocalKit.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val states by kit.store.state.collectAsStateWithLifecycle()
    val mobile by kit.settings.mobileData.collectAsStateWithLifecycle(false)
    val packs = kit.store.catalog.packs.filter { !it.manual }
    val required = packs.filter { it.required }
    val running = states.values.any { it is PackState.Downloading || it is PackState.Checking }
    val askNotice = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { }
    LaunchedEffect(Unit) { kit.store.refresh() }

    fun begin(list: List<ModelPack>) {
        if (Build.VERSION.SDK_INT >= 33) askNotice.launch(Manifest.permission.POST_NOTIFICATIONS)
        DownloadService.start(context, list.map { it.id }, mobile)
    }

    Column(Modifier.fillMaxSize().background(L.c.bg).statusBarsPadding().navigationBarsPadding().padding(horizontal = 22.dp)) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            Spacer(Modifier.height(30.dp))
            Text("Uma vez só", style = T.hero, color = L.c.ink)
            Text(
                "O Lingo escuta, fala e pensa dentro do seu celular. Ele baixa essas partes agora e depois funciona até no modo avião. Nada do que você fala sai daqui.",
                style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp, bottom = 18.dp),
            )
            packs.forEach { p ->
                PackRow(p, states[p.id] ?: PackState.Missing, Modifier.padding(bottom = 10.dp)) { begin(listOf(p)) }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Usar dados móveis", style = T.strong, color = L.c.ink)
                    Text("Desligado, o download espera o Wi-Fi.", style = T.small, color = L.c.soft)
                }
                Switch(mobile, { v -> scope.launch { kit.settings.setMobileData(v) } })
            }
        }
        val ready = required.all { states[it.id] == PackState.Ready }
        if (ready) {
            BigButton("Começar", Modifier.fillMaxWidth().padding(bottom = 16.dp), onClick = onDone)
        } else {
            val size = Formatter.formatShortFileSize(context, required.filter { states[it.id] != PackState.Ready }.sumOf(kit.store::left))
            BigButton(if (running) "Preparando…" else "Baixar o essencial ($size)", Modifier.fillMaxWidth().padding(bottom = 6.dp), Icons.Download, enabled = !running) { begin(required) }
            Text(if (running) "Pode sair do app: o download continua." else "", style = T.small, color = L.c.soft, modifier = Modifier.padding(bottom = 14.dp))
        }
    }
}

@Composable
fun PackRow(p: ModelPack, s: PackState, modifier: Modifier = Modifier, onGet: () -> Unit) {
    val context = LocalContext.current
    fun size(b: Long) = Formatter.formatShortFileSize(context, b)
    Panel(modifier, pad = 16.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Buttons {
                    Text(p.title, style = T.heading)
                    if (!p.required) Tag("opcional")
                }
                Text(p.about, style = T.body, color = L.c.soft)
            }
            when (s) {
                PackState.Ready -> Icon(Icons.Check, "pronto", Modifier.size(26.dp), L.c.good)
                PackState.Missing, is PackState.Failed -> if (p.required && s == PackState.Missing) Text(size(LocalKit.current.store.left(p)), style = T.label, color = L.c.soft) else RoundButton(Icons.Download, "Baixar ${p.title}", size = 48.dp, onClick = onGet)
                is PackState.Downloading -> Text("${s.done * 100 / s.total}%", style = T.heading)
                is PackState.Checking -> Text("conferindo", style = T.label, color = L.c.soft)
            }
        }
        when (s) {
            is PackState.Downloading -> Meter(s.done / s.total.toFloat(), Modifier.padding(top = 12.dp))
            is PackState.Checking -> Meter(s.done / s.total.toFloat(), Modifier.padding(top = 12.dp), L.c.good)
            is PackState.Failed -> Text(s.reason.message, style = T.label, color = L.c.miss, modifier = Modifier.padding(top = 8.dp))
            PackState.Missing -> if (!p.required) Text(size(p.bytes), style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
            PackState.Ready -> LocalKit.current.store.left(p).takeIf { it > 0 }?.let {
                Text("Um reforço novo (${size(it)}) chega sozinho quando houver Wi-Fi. Até lá funciona como antes.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
            }
        }
    }
}
