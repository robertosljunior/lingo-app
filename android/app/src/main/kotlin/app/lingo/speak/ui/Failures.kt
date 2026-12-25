package app.lingo.speak.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lingo.speak.diagnostics.BlackBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val moment = DateTimeFormatter.ofPattern("dd/MM 'às' HH:mm")

/** What happened when the app closed by itself, in plain words, and a way to send the technical part. */
@Composable
fun FailuresScreen(onBack: () -> Unit) {
    val kit = LocalKit.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list by BlackBox.failures.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<Long?>(null) }
    var done by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }
    var falls by remember { mutableStateOf(kit.engines.guard.falls) }
    val second by remember { kit.settings.secondJudge }.collectAsStateWithLifecycle(false)
    LaunchedEffect(Unit) { BlackBox.seen() }

    Column(Modifier.fillMaxSize().background(L.c.bg).statusBarsPadding().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp, vertical = 12.dp), Arrangement.spacedBy(12.dp)) {
        RoundButton(Icons.Back, "Voltar", onClick = onBack)
        Text("Registro de falhas", style = T.hero, color = L.c.ink)
        Text("O Lingo anota o que estava fazendo: que parte trabalhava, quanto tempo levou, quanta memória sobrava. Nunca o que alguém falou ou escreveu. Fica só neste celular até você enviar.", style = T.body, color = L.c.soft)
        BigButton("Enviar o registro", Modifier.fillMaxWidth(), Icons.Send) {
            scope.launch { runCatching { share(context, kit.summary()) }.onFailure { done = "Não consegui abrir a lista de apps para enviar." } }
        }
        if (falls > 0) Panel(color = L.c.closeSoft) {
            Text("Conversa livre", style = T.strong)
            Text(
                when {
                    falls >= 3 -> "Fechou o app três vezes neste celular e está em repouso. As ligações continuam, com roteiro."
                    falls == 2 -> "Fechou o app duas vezes. Agora usa o processador, que é mais lento e mais seguro."
                    else -> "Fechou o app uma vez. Refiz os arquivos temporários dela, que podem ter ficado pela metade."
                },
                style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 12.dp),
            )
            QuietButton("Tentar de novo do começo") { kit.engines.guard.tryAgain(); falls = 0 }
        }
        if (list.isEmpty()) Panel { Text("Nenhuma falha registrada.", style = T.strong) }
        list.forEach { x ->
            Panel(onClick = { open = if (open == x.at) null else x.at }) {
                Text(x.kind.title, style = T.heading)
                Text(moment.format(Instant.ofEpochMilli(x.at).atZone(ZoneId.systemDefault())), style = T.small, color = L.c.soft)
                Text(x.kind.plain, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
                Text(x.kind.advice, style = T.label, color = L.c.ink, modifier = Modifier.padding(top = 6.dp))
                if (open == x.at) Text(
                    remember(x.at) { runCatching { x.file.readText().take(9_000) }.getOrDefault("") }, style = T.small.copy(fontFamily = FontFamily.Monospace, fontSize = 11.sp, lineHeight = 15.sp), color = L.c.ink, softWrap = false,
                    modifier = Modifier.padding(top = 12.dp).horizontalScroll(rememberScrollState()),
                )
            }
        }
        QuietButton(if (checking) "Conferindo…" else "Conferir os arquivos", Modifier.fillMaxWidth()) {
            if (checking) return@QuietButton
            checking = true
            done = null
            scope.launch {
                val packs = kit.store.catalog.packs
                val here = packs.filter { kit.store.ready(it.id) }
                val bad = here.sumOf { kit.store.verify(it.id) }
                val gone = (packs.filter { it.required } + here).distinct().filter { !kit.store.ready(it.id) }
                val extra = bad > 0 && packs.any { kit.store.ready(it.id) && kit.store.left(it) > 0 }
                done = listOfNotNull(
                    when {
                        here.isEmpty() -> null
                        bad == 0 -> if (gone.isEmpty()) "Conferi cada byte: os arquivos estão perfeitos." else "Conferi cada byte do que já está aqui, e está certo."
                        bad == 1 -> "Um arquivo estava estragado e foi apagado."
                        else -> "$bad arquivos estavam estragados e foram apagados."
                    },
                    gone.takeIf { it.isNotEmpty() }?.let { g -> "Ainda falta baixar: ${g.joinToString { it.title }}. É em Opções, e só vem o que falta." },
                    "O app continua funcionando sem ele, e ele volta sozinho pelo Wi-Fi.".takeIf { extra && gone.isEmpty() },
                ).joinToString(" ")
                checking = false
                if (extra) kit.scope.launch { kit.store.fetchExtras() }
            }
        }
        if (list.isNotEmpty()) QuietButton("Apagar os registros", Modifier.fillMaxWidth()) { BlackBox.clear() }
        QuietButton("Limpar arquivos temporários", Modifier.fillMaxWidth()) {
            scope.launch {
                withContext(Dispatchers.IO) {
                    kit.engines.rest()
                    context.cacheDir.listFiles().orEmpty().filter { it.name != "share" && !it.name.endsWith(".lck") }.forEach { it.deleteRecursively() }
                }
                done = "Pronto. Suas conversas, notas e os downloads continuam aqui."
            }
        }
        done?.let { Text(it, style = T.label, color = L.c.ink) }
        // An experiment for whoever reads the record. It is here, and not among the options, because nobody who learns has anything of it.
        Panel {
            Toggle("Comparar dois juízes dos sons", "Depois que as notas saem, um segundo juiz ouve a mesma frase, e o app conta em quantos sons os dois concordam. Não muda nota, aula nem revisão. A conta vai no registro, sem nada do que foi dito.", second) { on ->
                scope.launch { kit.settings.setSecondJudge(on) }
            }
        }
    }
}

private suspend fun share(context: Context, state: String) {
    val file = withContext(Dispatchers.IO) { BlackBox.report(context, state) }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.share", file)
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_STREAM, uri).putExtra(Intent.EXTRA_SUBJECT, file.name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    send.clipData = android.content.ClipData.newRawUri(file.name, uri)
    context.startActivity(Intent.createChooser(send, "Enviar o registro"))
}
