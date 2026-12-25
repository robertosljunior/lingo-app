package app.lingo.speak.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import app.lingo.core.people.Person
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.FocusPair
import app.lingo.core.speech.MovingTip
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.StressReading
import app.lingo.core.speech.StressTip

/**
 * A word in its syllables. The strong one is in capitals, larger and under a thick bar, so that nobody has to tell two colours
 * apart; whoever listens to the screen hears which one it is and out of how many.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Syllables(tip: StressTip, modifier: Modifier = Modifier, style: TextStyle = T.title) {
    val c = L.c
    FlowRow(modifier.clearAndSetSemantics { contentDescription = tip.aloud }, Arrangement.spacedBy(4.dp), Arrangement.spacedBy(6.dp)) {
        for (p in tip.pieces) Column(Modifier.width(IntrinsicSize.Max).align(Alignment.Bottom), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(p.text, style = if (p.strong) style.copy(fontWeight = FontWeight.Bold, fontSize = style.fontSize * 1.15f, lineHeight = style.lineHeight * 1.12f) else style, color = if (p.strong) c.ink else c.soft, softWrap = false)
            Box(Modifier.fillMaxWidth().height(if (p.strong) 6.dp else 2.dp).clip(RoundedCornerShape(3.dp)).background(if (p.strong) c.accent else c.line))
        }
    }
}

/**
 * All about the strong syllable of a word: where it is, what is different in Portuguese, and how it sounds, in a sentence before
 * alone. For what is not certain nothing is shown.
 *
 * @param sentence where the word was met; it is what one should listen to first. @param ipa its sounds, for who reads them
 * @param voice who says it. Somebody else does, when this voice was caught saying it wrongly, and nobody when all were
 * @param onSay says a text as that person, slowly if wanted; @param onMine plays what the learner said there, when there is a recording
 */
@Composable
fun StrongCard(reading: StressReading, voice: Person, child: Boolean, modifier: Modifier = Modifier, sentence: String? = null, ipa: String? = null, onMine: (() -> Unit)? = null, onSay: (Person, String, Boolean) -> Unit) {
    val saying = LocalKit.current.saying
    var slow by remember { mutableStateOf(false) }
    @Composable
    fun Slowly() = Choice("Mais devagar", slow, Modifier.semantics { stateDescription = if (slow) "ligado" else "desligado" }) { slow = !slow }
    when (reading) {
        is StressReading.Known -> {
            val tip = remember(reading, child) { StressTip.of(reading.stress, simple = child) } ?: return
            // By itself "record" has no strong syllable of its own: there only the sentence can be the example.
            val alone = remember(reading) { if (saying.oneWay(reading.stress.word)) saying.example(voice, reading.stress.word, child) else null }
            val whole = remember(reading, sentence) { sentence?.let { saying.example(voice, it, child) } }
            Column(modifier) {
                Syllables(tip)
                // Signs for the eye: read aloud they are noise, and the syllables were just said.
                if (ipa != null) Text("/$ipa/", style = T.ipa, color = L.c.soft, modifier = Modifier.padding(top = 4.dp).clearAndSetSemantics { })
                Text(tip.where, style = T.strong, modifier = Modifier.padding(top = 10.dp))
                Text(tip.unlike, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 3.dp))
                if (alone != null || whole != null || onMine != null) Buttons(Modifier.padding(top = 12.dp)) {
                    if (whole != null) QuietButton("Na frase", icon = Icons.Sound) { onSay(whole, sentence!!, slow) }
                    if (alone != null) QuietButton("Só a palavra", icon = Icons.Sound) { onSay(alone, reading.stress.word, slow) }
                    if (onMine != null) QuietButton("Minha tentativa", icon = Icons.Play, onClick = onMine)
                    if (alone != null || whole != null) Slowly()
                }
            }
        }
        is StressReading.Several -> {
            val moving = remember(reading, child) { MovingTip.of(reading, simple = child) } ?: return
            Column(modifier, Arrangement.spacedBy(10.dp)) {
                Text(moving.where, style = T.strong)
                var heard = false
                for (w in moving.ways) {
                    val who = remember(w) { saying.example(voice, w.reading.example, child) }
                    heard = heard || who != null
                    Panel(onClick = who?.let { v -> { onSay(v, w.reading.example, slow) } }, color = L.c.raised, pad = 14.dp) {
                        Syllables(w.tip, style = T.heading)
                        Text(w.meaning, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp))
                        Text(w.reading.example, style = T.strong, modifier = Modifier.padding(top = 6.dp))
                    }
                }
                if (heard) Buttons { Slowly() }
            }
        }
        // One syllable has no place to compare, and what nobody is sure of is not taught.
        is StressReading.OneSyllable, is StressReading.Unsure -> Unit
    }
}

/**
 * One word of what was said, looked at closely: its sounds, its strong syllable as it belongs in that sentence, and next to each
 * other the voice and the learner.
 *
 * @param sentence what the voice may say as a whole; null when it is the learner's own and may be a wrong one
 */
@Composable
fun WordAgain(a: SpeechAssessment.Assessed, i: Int, sentence: String?, voice: Person, child: Boolean, modifier: Modifier = Modifier, onSay: (Person, String, Boolean) -> Unit, onMine: (() -> Unit)?) {
    val (saying, another) = LocalKit.current.let { it.saying to it.knowledge.another }
    val w = a.words[i]
    val readings = remember(a) { ConnectedSpeech.word.findAll(a.text).map { it.range.first to it.value }.toList().zip(saying.stress.inSentence(a.text)).associate { (at, r) -> at to r } }
    val tip = remember(a, i, child) { (readings[w.at to w.written] as? StressReading.Known)?.let { StressTip.of(it.stress, simple = child) } }
    // "Record" by itself is another word than in "please record it", and so is "used": then only the sentence can be the example.
    val alone = remember(a, i) { if (saying.oneWay(w.word)) saying.example(voice, w.word, child) else null }
    val whole = remember(a, sentence) { sentence?.let { saying.example(voice, it, child) } }
    WordDetail(
        w, modifier, onHear = alone?.let { v -> { onSay(v, w.word, false) } }, onHearMe = onMine, tip = tip,
        onHearIn = whole?.let { v -> { onSay(v, sentence!!, false) } }, onSlow = whole?.let { v -> { onSay(v, sentence!!, true) } }, another = { another.of(w, it) },
    )
}

/**
 * The same words twice, each time putting another mistake right. The voices of the app read both in the same way, and say so:
 * the difference is for the learner to make.
 */
@Composable
fun FocusCard(pair: FocusPair, modifier: Modifier = Modifier) {
    Panel(modifier) {
        Text("A mesma frase, dois sentidos", style = T.heading)
        Text(pair.translation, style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 2.dp))
        for (s in listOf(pair.first, pair.second)) {
            val at = remember(pair, s) { ConnectedSpeech.word.findAll(pair.text).elementAt(s.focus).range }
            Text(s.because, style = T.body, modifier = Modifier.padding(top = 14.dp))
            Text(
                buildAnnotatedString {
                    append(pair.text.substring(0, at.first))
                    withStyle(SpanStyle(color = L.c.accent, fontWeight = FontWeight.Bold, fontSize = 1.2.em, textDecoration = TextDecoration.Underline)) { append(pair.text.substring(at)) }
                    append(pair.text.substring(at.last + 1))
                },
                style = T.speech, modifier = Modifier.padding(top = 2.dp).semantics { contentDescription = "${pair.text} A força vai em “${pair.text.substring(at)}”." },
            )
        }
        Text("Diga as duas em voz alta. As vozes do Lingo ainda não fazem essa diferença: ela é sua.", style = T.small, color = L.c.soft, modifier = Modifier.padding(top = 14.dp))
    }
}
