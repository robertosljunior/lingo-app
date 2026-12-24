package app.lingo.speak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.withLink
import androidx.compose.ui.unit.dp
import app.lingo.core.content.BankSentence
import app.lingo.core.content.SentenceBank
import app.lingo.core.grammar.Verbs
import app.lingo.core.grammar.americanSpelling
import app.lingo.core.people.Person
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.speak.data.Profile
import app.lingo.speak.talk.Booth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Words that can be touched look like the words around them: the usual blue of a link cannot be read on the dark of a call. */
private val plainLink = TextLinkStyles(style = SpanStyle(), pressedStyle = SpanStyle(background = Color(0x40FFFFFF)))

/** [text] in which every word can be touched. */
fun touchable(text: String, onWord: (String) -> Unit): AnnotatedString = buildAnnotatedString {
    var at = 0
    for (m in ConnectedSpeech.word.findAll(text)) {
        append(text.substring(at, m.range.first))
        withLink(LinkAnnotation.Clickable(m.value, plainLink) { onWord(m.value) }) { append(m.value) }
        at = m.range.last + 1
    }
    append(text.substring(at))
}

/**
 * Short sentences of real people with this very word, the easiest first; with another form of it when there are none.
 * A word learned alone is soon lost, so it is never explained alone.
 */
fun SentenceBank.examples(word: String, level: Double, child: Boolean, count: Int = 3): List<BankSentence> {
    val w = americanSpelling(word.replace('’', '\''))
    val forms = listOf(w, Verbs.base(w), w.removeSuffix("'s"), w.removeSuffix("s"), w.removeSuffix("es"), w.removeSuffix("ing"), w + "s").distinct().filter { it.length > 1 || it == "i" || it == "a" }
    val fit = { s: BankSentence -> s.words in 3..11 && (!child || s.kidSafe) }
    return forms.firstNotNullOfOrNull { f -> using(f).filter(fit).takeIf { it.isNotEmpty() } }.orEmpty().sortedBy { kotlin.math.abs(it.level - level) * 3 + it.words }.take(count)
}

/** What a word means, shown where it lives. The call waits while this is open. */
@Composable
fun WordSheet(word: String, note: String?, p: Profile, voice: Person, close: String, onClose: () -> Unit) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val booth = remember { Booth(kit, p) }
    DisposableEffect(Unit) { onDispose { booth.close() } }
    val found by produceState<List<BankSentence>?>(null, word) { value = withContext(Dispatchers.Default) { kit.knowledge.sentences.examples(word, p.level, p.isChild) } }
    val ipa = remember(word) { kit.knowledge.lexicon.find(word)?.pronunciations?.first()?.ipa }
    Box(Modifier.fillMaxSize().background(Color(0xB3070B1E)).clickable(onClick = onClose), Alignment.Center) {
        Panel(Modifier.padding(24.dp)) {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                Text(strongly(word, kit.knowledge.lexicon), style = T.title)
                if (ipa != null) Text("/$ipa/", style = T.body, color = L.c.soft)
                if (note != null) Text(note, style = T.strong, modifier = Modifier.padding(top = 8.dp))
                when {
                    found == null -> Unit
                    found!!.isEmpty() -> Text("Ainda não tenho uma frase com esta palavra. Dá para perguntar na conversa: “What does $word mean?”", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp))
                    else -> Column(Modifier.padding(top = 12.dp), Arrangement.spacedBy(10.dp)) {
                        found!!.forEach { s ->
                            Panel(onClick = { scope.launch { booth.say(voice, s.english) } }, color = L.c.raised, pad = 14.dp) {
                                Text(s.english, style = T.strong)
                                Text(s.portuguese, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                        Text("Toque numa frase para ouvir.", style = T.small, color = L.c.soft)
                    }
                }
            }
            BigButton(close, Modifier.fillMaxWidth().padding(top = 16.dp), onClick = onClose)
        }
    }
}
