package app.lingo.speak.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import app.lingo.core.speech.ShipAndSheep
import app.lingo.core.speech.ShipAndSheep.Verdict

/** The words of somebody's calls as two rows of points: where the rows part, there are two vowels, where they do not, there is one. */
@Composable
fun TwoVowels(v: ShipAndSheep, modifier: Modifier = Modifier, onTrain: (() -> Unit)? = null) {
    if (v.verdict == Verdict.UNKNOWN) return
    val alike = v.verdict == Verdict.ALIKE
    Panel(modifier, color = if (alike) L.c.surface else L.c.goodSoft) {
        Text(if (alike) "“Ship” e “sheep” ainda se misturam" else "Você separa “ship” de “sheep”", style = T.heading)
        Text(
            "O português tem um “i” só, e o inglês tem dois. Cada ponto é uma palavra das suas ligações." + if (alike) " Quando as duas linhas se afastarem, cada som tem o seu lugar." else "",
            style = T.body, color = L.c.soft, modifier = Modifier.padding(top = 4.dp),
        )
        fun like(words: List<ShipAndSheep.Said>) = words.count { it.lean > 0 }
        val told = "De ${v.ship.size} palavras como ship, ${like(v.ship)} soaram como sheep. De ${v.sheep.size} palavras como sheep, ${like(v.sheep)} soaram como sheep."
        Column(Modifier.padding(top = 14.dp).clearAndSetSemantics { contentDescription = told }) {
            Points("Palavras como “ship”: ${examples(v.ship)}", v.ship, L.c.accent)
            Points("Palavras como “sheep”: ${examples(v.sheep)}", v.sheep, L.c.accent, Modifier.padding(top = 12.dp))
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), Arrangement.SpaceBetween) {
                Text("soou como “ship”", style = T.small, color = L.c.soft, modifier = Modifier.weight(1f))
                Text("soou como “sheep”", style = T.small, color = L.c.soft, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
            }
        }
        if (alike && onTrain != null) QuietButton("Treinar agora", Modifier.padding(top = 14.dp), Icons.School, onClick = onTrain)
    }
}

/** The most recent different words, enough to know what is meant. */
private fun examples(words: List<ShipAndSheep.Said>) = words.map { it.word }.distinct().take(3).joinToString(", ")

@Composable
private fun Points(title: String, words: List<ShipAndSheep.Said>, color: Color, modifier: Modifier = Modifier) {
    val line = L.c.line
    Column(modifier) {
        Text(title, style = T.small)
        Canvas(Modifier.fillMaxWidth().padding(top = 6.dp).height(18.dp)) {
            val r = 5.dp.toPx()
            drawRoundRect(line, Offset(0f, size.height / 2 - 1.5.dp.toPx()), size.copy(height = 3.dp.toPx()), CornerRadius(3.dp.toPx()))
            words.forEach { drawCircle(color.copy(alpha = 0.45f), r, Offset(r + (size.width - 2 * r) * ((it.lean + FAR) / (2 * FAR)).toFloat().coerceIn(0f, 1f), size.height / 2)) }
        }
    }
}

/** As far as the second ear ever leans. */
private const val FAR = 5.3
