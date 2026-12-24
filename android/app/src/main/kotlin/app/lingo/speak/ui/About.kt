package app.lingo.speak.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.lingo.speak.BuildConfig

private val texts = listOf(
    "Quem gravou cada som" to "sounds.txt",
    "Apache 2.0" to "apache-2.0.txt", "MIT (ONNX Runtime)" to "onnxruntime-MIT.txt", "MIT (Silero VAD)" to "silero-MIT.txt", "MIT (Model2Vec)" to "model2vec-MIT.txt", "BSD (CMU Dictionary)" to "cmudict.txt", "BSD (Smart Turn)" to "smart-turn-BSD.txt", "CMU ARCTIC" to "cmu-arctic.txt",
    "OFL (Gabarito)" to "gabarito-OFL.txt", "OFL (Atkinson Hyperlegible Next)" to "atkinson-OFL.txt", "OFL (Andika)" to "andika-OFL.txt",
)

/** The open work the app stands on, with the credit its licences ask for. */
@Composable
fun AboutScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    fun read(name: String) = context.assets.open("licences/$name").bufferedReader().use { it.readText() }
    val credits = remember { read("credits.tsv").lines().filter { it.isNotBlank() }.map { it.split('\t') } }
    var open by rememberSaveable { mutableStateOf<String?>(null) }
    LazyColumn(Modifier.fillMaxSize().statusBarsPadding().navigationBarsPadding(), contentPadding = PaddingValues(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            RoundButton(Icons.Back, "Voltar", onClick = onBack)
            Text("Fontes e licenças", style = T.hero, color = L.c.ink, modifier = Modifier.padding(top = 18.dp))
            Text("O Lingo é feito com trabalho que outras pessoas deixaram aberto.", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp, bottom = 8.dp))
        }
        items(credits) { (what, from, licence, link) ->
            Panel(Modifier.fillMaxWidth()) {
                Text(what, style = T.strong, color = L.c.ink)
                Text(from, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 2.dp))
                Text("$licence · ${link.substringAfter("://")}", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
            }
        }
        item {
            val kit = LocalKit.current
            Text("Lingo ${BuildConfig.VERSION_NAME}, régua ${kit.knowledge.assessor.version}, modelos versão ${kit.store.catalog.version}.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 6.dp))
        }
        item { Section("Textos completos") }
        items(texts) { (name, file) ->
            Panel(Modifier.fillMaxWidth(), onClick = { open = if (open == file) null else file }) {
                Column {
                    Text(name, style = T.strong, color = L.c.ink)
                    if (open == file) Text(remember(file) { read(file) }, style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 8.dp))
                }
            }
        }
    }
}
