package app.lingo.speak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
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
import app.lingo.core.speech.StressReading
import app.lingo.core.speech.StressTip
import app.lingo.speak.Kit
import app.lingo.speak.data.Profile
import app.lingo.speak.talk.Booth
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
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

/** A word as it was met: how it is said there, and sentences in which it means the same, each with somebody who says it right. */
private class Met(val reading: StressReading, val ipa: String?, val examples: List<Pair<BankSentence, Person?>>)

private fun met(kit: Kit, word: String, sentence: String?, p: Profile, voice: Person): Met {
    val reading = kit.saying.reading(word, sentence)
    val known = (reading as? StressReading.Known)?.stress
    val moves = kit.saying.stress.of(word) is StressReading.Several
    val same = kit.knowledge.sentences.examples(word, p.level, p.isChild, 12).filter { s -> !moves || (kit.saying.reading(word, s.english) as? StressReading.Known)?.stress?.strong == known?.strong }
    // The ones that can be heard come first.
    val examples = same.map { it to kit.saying.example(voice, it.english, p.isChild) }.sortedBy { it.second == null }.take(3)
    val ipa = if (reading is StressReading.Several) null else known?.said?.ipa ?: kit.knowledge.lexicon.find(word)?.pronunciations?.first()?.ipa
    return Met(reading, ipa, examples)
}

/**
 * What a word means, shown where it lives. The call waits while this is open.
 *
 * @param sentence where the word was touched: it tells "I kept a REcord" from "please reCORD it"
 */
@Composable
fun WordSheet(word: String, note: String?, p: Profile, voice: Person, close: String, sentence: String? = null, onClose: () -> Unit) {
    val kit = LocalKit.current
    val scope = rememberCoroutineScope()
    val booth = remember { Booth(kit, p) }
    DisposableEffect(Unit) { onDispose { booth.close() } }
    val found by produceState<Met?>(null, word, sentence) { value = withContext(Dispatchers.Default) { met(kit, word, sentence, p, voice) } }
    var kept by remember(word) { mutableStateOf<Boolean?>(null) }
    val leave by rememberUpdatedState(onClose)
    fun say(who: Person, text: String, slow: Boolean = false) {
        scope.launch { booth.say(who, text, slow) }
    }
    Box(Modifier.fillMaxSize(), Alignment.Center) {
        // Touching beside the sheet closes it, and touching a line of it does not. For who listens to the screen this is no button:
        // as one it would swallow the whole sheet, and all of it would be read in one go. There is a real one at the end.
        Box(Modifier.matchParentSize().background(Color(0xB3070B1E)).pointerInput(Unit) { detectTapGestures { leave() } })
        Panel(Modifier.padding(24.dp).pointerInput(Unit) { detectTapGestures { } }.semantics { paneTitle = "Sobre a palavra “$word”" }) {
            Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                val m = found
                val told = m != null && (m.reading as? StressReading.Known)?.let { StressTip.of(it.stress) } != null
                if (!told) {
                    Text(word, style = T.title)
                    if (m?.ipa != null) Text("/${m.ipa}/", style = T.ipa, color = L.c.soft, modifier = Modifier.clearAndSetSemantics { })
                }
                if (m != null) StrongCard(m.reading, voice, p.isChild, Modifier.padding(top = if (told) 0.dp else 10.dp), sentence, m.ipa, onSay = ::say)
                if (note != null) Text(note, style = T.strong, modifier = Modifier.padding(top = 8.dp))
                when {
                    m == null || m.reading is StressReading.Several -> Unit
                    m.examples.isEmpty() -> Text("Ainda não tenho uma frase com esta palavra. Dá para perguntar na conversa: “What does $word mean?”", style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 10.dp))
                    else -> Column(Modifier.padding(top = 14.dp), Arrangement.spacedBy(10.dp)) {
                        m.examples.forEach { (s, who) ->
                            Panel(onClick = who?.let { v -> { say(v, s.english) } }, color = L.c.raised, pad = 14.dp) {
                                Text(s.english, style = T.strong)
                                Text(s.portuguese, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 2.dp))
                            }
                        }
                        if (m.examples.any { it.second != null }) Text("Toque numa frase para ouvir.", style = T.small, color = L.c.soft)
                        when (kept) {
                            // Whoever asks for a word is given it back in another sentence, and nothing is marked as wrong.
                            // It is kept even if the sheet is closed at this very moment.
                            null -> QuietButton("Rever outro dia") { scope.launch { kept = kit.scope.async { kit.study.again(p, word) }.await() } }
                            true -> Text("Combinado: ela volta amanhã na revisão, em outra frase.", style = T.label, color = L.c.soft)
                            false -> Text("Ainda não tenho frases bastantes com ela para a revisão.", style = T.label, color = L.c.soft)
                        }
                    }
                }
            }
            BigButton(close, Modifier.fillMaxWidth().padding(top = 16.dp), onClick = onClose)
        }
    }
}
