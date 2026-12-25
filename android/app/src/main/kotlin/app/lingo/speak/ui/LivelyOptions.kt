package app.lingo.speak.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.lingo.core.floor.Agreement
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Settings.Lively
import kotlinx.coroutines.launch

/** How the people of a group call treat each other: each choice of its own, and all of it off until somebody turns it on. */
@Composable
internal fun LivelyOptions(p: Profile) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val on by remember(p.id) { kit.settings.lively(p.id) }.collectAsStateWithLifecycle(emptySet())
    val agreed by remember(p.id) { kit.dao.factsFlow(p.id) }.collectAsStateWithLifecycle(emptyList())
    LivelyPanel(p.isChild, on, agreed.mapNotNull { f -> Agreement.read(f.text)?.let { f.id to it } }, onForget = { id -> scope.launch { kit.dao.deleteFact(id) } }) { what, v -> scope.launch { kit.settings.setLively(p.id, what, v) } }
}

@Composable
internal fun LivelyPanel(child: Boolean, on: Set<Lively>, agreed: List<Pair<Long, Agreement>> = emptyList(), onForget: (Long) -> Unit = {}, onChange: (Lively, Boolean) -> Unit) {
    val lively = Lively.LIVELY in on
    @Composable
    fun choice(what: Lively, title: String, text: String) = Toggle(title, text, what in on, enabled = lively || what == Lively.LIVELY) { onChange(what, it) }
    Section("Ligação em grupo")
    Panel {
        choice(Lively.LIVELY, "Conversam entre si (teste)", "Retomam a ideia um do outro, discordam, pedem para terminar, passam a palavra e lembram do que você decidiu. Desligado, seguem o texto de sempre.")
        if (lively) {
            choice(Lively.SIGNS, "Sons de quem escuta", "“Mm-hmm”, “right”, uma risadinha, baixinho e nas pausas. Sem isso, só acenam com a cabeça. Ainda não foi conferido por pessoas.")
            choice(Lively.OVERLAP, "Entrar antes da hora", "De vez em quando alguém começa a falar cedo demais, e o outro pede para terminar. Nunca por cima de você.")
            choice(Lively.ACTING, "Voz com emoção", "Quem já tem gravações assim fala mais alegre, mais sério ou mais baixo, conforme a cena. Ainda não foi conferido por pessoas.")
            if (!child) choice(Lively.REMEMBER, "Continuar de onde pararam", "Numa cena que você já fez com as mesmas pessoas, perguntam se o que você decidiu ainda vale. Fica só neste celular.")
            if (!child) choice(Lively.PRESSURE, "Reunião sob pressão", "Só na cena “Cinco minutos para decidir”: se você der voltas, pedem uma resposta direta, uma vez e com respeito. Pedir ajuda ou mais tempo vem sempre antes. “Modo normal”, na ligação, sai na hora.")
            Text("As respostas do grupo não mudam as suas notas.", style = T.small, color = L.c.soft)
        }
        // What they remember can be seen and forgotten, also when everything else is off.
        agreed.forEach { (id, a) ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).padding(end = 12.dp)) {
                    Text(a.title, style = T.label, color = L.c.ink)
                    Text(a.told, style = T.small, color = L.c.soft)
                }
                QuietButton("Esquecer") { onForget(id) }
            }
        }
    }
}
