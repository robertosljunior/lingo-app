package app.lingo.speak.ui

import androidx.compose.ui.text.font.FontWeight
import app.lingo.core.speech.Touch
import app.lingo.core.speech.ConnectedSpeech
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.foundation.layout.widthIn
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.lingo.core.learning.SoundDiagnosis
import app.lingo.core.speech.Hesitation
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.StressTip
import app.lingo.core.speech.WordResult

/**
 * Where a keyboard is, seen on any colour: a light ring in a dark one. A finger never sees it.
 *
 * @param source the same one that the button itself was given
 */
@Composable
fun Modifier.ringed(source: InteractionSource, shape: Shape): Modifier {
    val here by source.collectIsFocusedAsState()
    return if (here) border(4.dp, Color(0xFF070B1E), shape).border(2.dp, Color.White, shape) else this
}

/** Something that lies over a page: a keyboard comes into it by itself and stays in it until it is closed. */
@Composable
fun Modifier.alone(): Modifier {
    val here = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { here.requestFocus() } }
    return focusRequester(here).focusProperties { onExit = { cancelFocusChange() } }.focusGroup()
}

/** The one important thing to do on a screen. */
@Composable
fun BigButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(20.dp)
    Surface(onClick = onClick, enabled = enabled, shape = shape, color = if (enabled) L.c.accent else L.c.raised, contentColor = if (enabled) L.c.onAccent else L.c.soft, interactionSource = source, modifier = modifier.defaultMinSize(minHeight = 58.dp).ringed(source, shape)) {
        Row(Modifier.padding(horizontal = 22.dp, vertical = 16.dp), Arrangement.Center, Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(22.dp))
                Spacer(Modifier.width(10.dp))
            }
            Text(text, style = T.heading, textAlign = TextAlign.Center)
        }
    }
}

@Composable
fun QuietButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, oneLine: Boolean = false, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(18.dp)
    Surface(onClick = onClick, shape = shape, color = L.c.accentSoft, contentColor = if (L.c.dark) L.c.ink else L.c.accent, interactionSource = source, modifier = modifier.defaultMinSize(minHeight = 50.dp).ringed(source, shape)) {
        Row(Modifier.padding(horizontal = 18.dp, vertical = 12.dp), Arrangement.Center, Alignment.CenterVertically) {
            if (icon != null) {
                Icon(icon, null, Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
            }
            // One word next to something that needs its room: it gives up a little of its size, and is never cut in two.
            if (oneLine) Text(text, style = T.label, maxLines = 1, softWrap = false, autoSize = TextAutoSize.StepBased(12.sp, T.label.fontSize))
            else Text(text, style = T.label, textAlign = TextAlign.Center)
        }
    }
}

/** Large letters or a small screen: what usually stands side by side goes one under the other. */
@Composable
fun tight(): Boolean = LocalConfiguration.current.screenWidthDp / LocalDensity.current.fontScale < 240

/** Buttons side by side while they fit; with large letters or a small screen they go to the next line instead of being squeezed. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun Buttons(modifier: Modifier = Modifier, content: @Composable () -> Unit) =
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) { content() }

@Composable
fun RoundButton(icon: ImageVector, label: String, modifier: Modifier = Modifier, size: Dp = 52.dp, color: Color = L.c.raised, tint: Color = L.c.ink, onClick: () -> Unit) {
    val source = remember { MutableInteractionSource() }
    Surface(onClick = onClick, shape = CircleShape, color = color, contentColor = tint, interactionSource = source, modifier = modifier.size(size).ringed(source, CircleShape).semantics { contentDescription = label }) {
        Box(contentAlignment = Alignment.Center) { Icon(icon, null, Modifier.size(size * 0.46f)) }
    }
}

@Composable
fun Panel(modifier: Modifier = Modifier, onClick: (() -> Unit)? = null, color: Color = L.c.surface, pad: Dp = 18.dp, content: @Composable ColumnScope.() -> Unit) {
    val m = modifier.fillMaxWidth()
    val shape = RoundedCornerShape(22.dp)
    val edge = BorderStroke(1.dp, L.c.line)
    if (onClick == null) {
        Surface(m, shape, color, L.c.ink, border = edge) { Column(Modifier.padding(pad), content = content) }
    } else {
        val source = remember { MutableInteractionSource() }
        Surface(onClick, m.ringed(source, shape), shape = shape, color = color, contentColor = L.c.ink, border = edge, interactionSource = source) { Column(Modifier.padding(pad), content = content) }
    }
}

@Composable
fun Choice(text: String, selected: Boolean, modifier: Modifier = Modifier, icon: ImageVector? = null, onClick: () -> Unit) {
    val c = L.c
    val source = remember { MutableInteractionSource() }
    val shape = RoundedCornerShape(16.dp)
    Surface(
        onClick = onClick, modifier = modifier.defaultMinSize(minHeight = 48.dp).ringed(source, shape), shape = shape, color = if (selected) c.accent else c.surface, contentColor = if (selected) c.onAccent else c.ink,
        border = BorderStroke(1.dp, if (selected) c.accent else c.line), interactionSource = source,
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), Arrangement.Center, Alignment.CenterVertically) {
            if (selected || icon != null) {
                Icon(if (selected) Icons.Check else icon!!, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
            }
            Text(text, style = T.label)
        }
    }
}

@Composable
fun Section(title: String, modifier: Modifier = Modifier, action: String? = null, onAction: () -> Unit = {}) {
    Row(modifier.fillMaxWidth().padding(top = 26.dp, bottom = 10.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        Text(title, style = T.title, color = L.c.ink)
        if (action != null) Text(action, style = T.label, color = L.c.accent, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClick = onAction).padding(10.dp))
    }
}

@Composable
fun Meter(progress: Float, modifier: Modifier = Modifier, color: Color = L.c.accent, height: Dp = 8.dp) {
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), tween(500), label = "meter")
    val back = L.c.raised
    Canvas(modifier.fillMaxWidth().height(height)) {
        val r = size.height / 2
        drawLine(back, Offset(r, r), Offset(size.width - r, r), size.height, StrokeCap.Round)
        if (p > 0) drawLine(color, Offset(r, r), Offset(r + (size.width - 2 * r) * p, r), size.height, StrokeCap.Round)
    }
}

/** How a mark is told apart without colour: a word next to it. */
fun verdict(score: Int): String = when {
    score >= 90 -> "excelente"
    score >= 80 -> "muito bom"
    score >= 65 -> "quase lá"
    score >= 45 -> "a melhorar"
    else -> "vamos treinar"
}

/** Whether marks are written as numbers for whoever is studying now. The one who looks after a child may turn them off. */
val LocalNumbers = compositionLocalOf { true }

/** A mark the way this learner reads it: "82", or "muito bom". */
@Composable
fun mark(score: Int): String = if (LocalNumbers.current) "$score" else verdict(score)

@Composable
fun scoreColor(score: Int?): Color = when {
    score == null -> L.c.soft
    score >= 80 -> L.c.good
    score >= 60 -> L.c.close
    else -> L.c.miss
}

@Composable
fun ScoreRing(score: Int?, modifier: Modifier = Modifier, size: Dp = 132.dp, caption: String? = null) {
    val p by animateFloatAsState((score ?: 0) / 100f, tween(900), label = "ring")
    val color = scoreColor(score)
    val back = L.c.raised
    val numbers = LocalNumbers.current
    Box(modifier.size(size).semantics { contentDescription = if (score == null) "sem nota" else if (numbers) "$score de 100, ${verdict(score)}" else verdict(score) }, Alignment.Center) {
        Canvas(Modifier.size(size)) {
            val w = this.size.width * 0.09f
            val s = Size(this.size.width - w, this.size.height - w)
            drawArc(back, 140f, 260f, false, Offset(w / 2, w / 2), s, style = Stroke(w, cap = StrokeCap.Round))
            if (score != null) drawArc(color, 140f, 260f * p, false, Offset(w / 2, w / 2), s, style = Stroke(w, cap = StrokeCap.Round))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            if (numbers || score == null) Text(score?.toString() ?: "–", style = T.number, color = L.c.ink)
            else Text(verdict(score), style = T.heading, color = L.c.ink, textAlign = TextAlign.Center, modifier = Modifier.padding(horizontal = size * 0.16f))
            (caption ?: score?.let(::verdict)?.takeIf { numbers } ?: "sem nota".takeIf { score == null })?.let { Text(it, style = T.small, color = L.c.soft, textAlign = TextAlign.Center) }
        }
    }
}

/**
 * A sentence with every word marked by how it sounded. Good words are plain; a dashed line means
 * almost, a wavy line means try again, a dotted grey word could not be judged.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SpokenLine(words: List<WordResult>, text: String, modifier: Modifier = Modifier, selected: Int? = null, links: Map<Int, Touch> = emptyMap(), onWord: (Int) -> Unit) {
    FlowRow(modifier, horizontalArrangement = Arrangement.spacedBy(2.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        words.forEachIndexed { i, w ->
            // "7:30" was judged as two words but is written once.
            if (i > 0 && words[i - 1].at == w.at && w.at > 0) return@forEachIndexed
            val after = (w.at + w.written.length).let { e -> if (e in 1 until text.length) text.substring(e).takeWhile { !it.isWhitespace() && !it.isLetterOrDigit() } else "" }
            val c = L.c
            val troubled = w.sounds.any { it.verdict == SoundVerdict.WRONG || it.verdict == SoundVerdict.MISSING || it.extraVowel != null }
            val s = w.score
            val heard = if (s == null) "não avaliada" else if (LocalNumbers.current) "$s de 100" else verdict(s)
            val color = when {
                s == null -> c.soft
                s < 60 -> c.miss
                troubled || s < 80 -> c.close
                else -> c.ink
            }
            val back = when {
                i == selected -> c.accentSoft
                else -> Color.Transparent
            }
            // The mark stays with the word before it, also at the end of a line: an arc where the next word was reached in one breath, a bar where it stood alone.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    w.written + after, style = T.speech, color = color,
                    modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(back).clickable(role = Role.Button) { onWord(i) }
                        .semantics { contentDescription = w.written + ", " + heard }
                        .padding(horizontal = 4.dp, vertical = 5.dp)
                        .drawBehind {
                            val y = size.height - 1.dp.toPx()
                            val line = 2.2f.dp.toPx()
                            when {
                                s == null -> drawLine(color, Offset(0f, y), Offset(size.width, y), line * 0.7f, pathEffect = PathEffect.dashPathEffect(floatArrayOf(2f, 7f)))
                                s < 60 -> {
                                    val step = 4.dp.toPx()
                                    val wave = Path().apply {
                                        moveTo(0f, y)
                                        var x = 0f
                                        var up = true
                                        while (x < size.width) {
                                            quadraticTo(x + step / 2, y + if (up) -step * 0.7f else step * 0.7f, x + step, y)
                                            x += step
                                            up = !up
                                        }
                                    }
                                    drawPath(wave, color, style = Stroke(line))
                                }
                                troubled || s < 80 -> drawLine(color, Offset(0f, y), Offset(size.width, y), line, pathEffect = PathEffect.dashPathEffect(floatArrayOf(12f, 8f)))
                            }
                        },
                )
                links[i + 1]?.let { t ->
                    val joined = t == Touch.JOINED
                    Text(
                        if (joined) ConnectedSpeech.JOIN.toString() else "|", style = T.speech, fontWeight = FontWeight.Bold, color = if (joined) c.good else c.close, textAlign = TextAlign.Center,
                        modifier = Modifier.widthIn(min = 14.dp).semantics { contentDescription = if (joined) "juntou" else "separou" },
                    )
                }
            }
        }
    }
}

/**
 * What happened inside one word: its sounds, and in plain words what to change.
 *
 * @param tip where its strong syllable belongs, for the eye and the ear. It is no mark: nobody has shown yet that the app hears where a learner puts it
 * @param onHearIn plays the sentence it belongs to, @param onSlow the same slowly
 * @param another the word that whoever listens hears instead, by the sound that went wrong, see [app.lingo.core.speech.AnotherWord]: that comes first
 */
@Composable
fun WordDetail(word: WordResult, modifier: Modifier = Modifier, onHear: (() -> Unit)? = null, onHearMe: (() -> Unit)? = null, tip: StressTip? = null, onHearIn: (() -> Unit)? = null, onSlow: (() -> Unit)? = null, another: (Int) -> String? = { null }) {
    val c = L.c
    Panel(modifier) {
        Row(Modifier.fillMaxWidth(), Arrangement.SpaceBetween, Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (tip != null) Syllables(tip) else Text(word.written, style = T.title)
                Text(
                    buildAnnotatedString {
                        append("/")
                        for (s in word.sounds) {
                            val bad = s.verdict != SoundVerdict.GOOD || s.extraVowel != null
                            withStyle(SpanStyle(color = if (!bad) c.soft else if (s.verdict == SoundVerdict.ACCENTED) c.close else c.miss, textDecoration = if (bad) androidx.compose.ui.text.style.TextDecoration.Underline else null)) { append(s.symbol) }
                        }
                        append("/")
                    },
                    style = T.ipa, color = c.soft,
                )
            }
            if (word.score != null) Text(mark(word.score!!), style = if (LocalNumbers.current) T.number.copy(fontSize = T.hero.fontSize) else T.strong, color = scoreColor(word.score))
        }
        val issues = remember(word) { word.sounds.indices.mapNotNull { k -> SoundDiagnosis.issue(word, k)?.let { it to another(k) } }.sortedByDescending { it.second != null } }
        if (word.score == null) {
            // An "um", a "we" in passing, or a difficulty that is not told (P1-05, P1-08): the app knows the word very well, and only says nothing about it.
            Text(if (word.sounds.isNotEmpty() || Hesitation.isOne(word.word)) "Nesta palavra eu não avaliei o som." else "Não conheço essa palavra bem o bastante para avaliar o som.", style = T.body, color = c.soft, modifier = Modifier.padding(top = 8.dp))
        } else if (issues.isEmpty() && word.readAs == null) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Check, null, Modifier.size(20.dp), c.good)
                Text("Saiu bem.", style = T.body, modifier = Modifier.padding(start = 8.dp))
            }
        } else {
            word.readAs?.let {
                Text(it.message(word.written), style = T.strong, modifier = Modifier.padding(top = 12.dp))
                it.tip(if (word.written.any(Char::isDigit)) word.word else word.written)?.let { t -> Text(t, style = T.body, color = c.soft, modifier = Modifier.padding(top = 3.dp)) }
            }
            issues.take(if (word.readAs == null) 3 else 2).forEach { (i, other) ->
                Text(i.message, style = T.strong, modifier = Modifier.padding(top = 12.dp))
                if (other != null) Text("Quem ouve entende “$other”.", style = T.body, modifier = Modifier.padding(top = 3.dp))
                else if (i.skill.isAccent) Text("É sotaque: quem ouve entende.", style = T.body, modifier = Modifier.padding(top = 3.dp))
                Text(i.skill.howTo, style = T.body, color = c.soft, modifier = Modifier.padding(top = 3.dp))
            }
        }
        if (tip != null) {
            Text(tip.where, style = T.body, modifier = Modifier.padding(top = 12.dp))
            // One thing at a time: what is different in Portuguese waits until the sounds are right.
            if (issues.isEmpty()) Text(tip.unlike, style = T.body, color = c.soft, modifier = Modifier.padding(top = 3.dp))
        }
        if (onHear != null || onHearMe != null || onHearIn != null) {
            Buttons(Modifier.padding(top = 14.dp)) {
                if (onHear != null) QuietButton("Ouvir o certo", icon = Icons.Sound, onClick = onHear)
                if (onHearIn != null) QuietButton("Na frase", icon = Icons.Sound, onClick = onHearIn)
                if (onSlow != null) QuietButton("Mais devagar", onClick = onSlow)
                if (onHearMe != null) QuietButton("Ouvir minha voz", icon = Icons.Play, onClick = onHearMe)
            }
        }
    }
}

@Composable
fun Tag(text: String, color: Color = L.c.raised, ink: Color = L.c.soft, icon: ImageVector? = null) {
    Row(Modifier.clip(RoundedCornerShape(10.dp)).background(color).padding(horizontal = 10.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) Icon(icon, null, Modifier.padding(end = 5.dp).size(15.dp), ink)
        Text(text, style = T.small, color = ink)
    }
}

/** Profile pictures: a letter on a sky, so nobody has to upload a photo of a child. */
@Composable
fun Picture(name: String, picture: Int, size: Dp, modifier: Modifier = Modifier) {
    val hours = listOf(7f, 12f, 18.2f, 20f, 5.6f, 23f)
    val colors = sky(hours[picture.mod(hours.size)])
    Box(modifier.size(size).clip(CircleShape).background(androidx.compose.ui.graphics.Brush.verticalGradient(colors)).border(1.dp, L.c.line, CircleShape), Alignment.Center) {
        Text(name.trim().take(1).uppercase(), style = T.title.copy(fontSize = T.title.fontSize * (size.value / 52f)), color = Color.White)
    }
}
