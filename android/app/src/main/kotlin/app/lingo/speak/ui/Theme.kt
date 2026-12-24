package app.lingo.speak.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.lingo.speak.R
import app.lingo.speak.data.ThemeChoice

/**
 * Colours of a night-time phone call: deep blue ink, one cobalt accent, and three colours that only
 * ever talk about speech. Those three are always paired with a shape or a word, never alone.
 */
@Immutable
data class Palette(
    val dark: Boolean, val bg: Color, val surface: Color, val raised: Color, val ink: Color, val soft: Color, val line: Color, val accent: Color, val onAccent: Color, val accentSoft: Color,
    val good: Color, val goodSoft: Color, val close: Color, val closeSoft: Color, val miss: Color, val missSoft: Color,
)

private val Day = Palette(
    false, bg = Color(0xFFF5F6FB), surface = Color(0xFFFFFFFF), raised = Color(0xFFECEEF7), ink = Color(0xFF11162A), soft = Color(0xFF565E78), line = Color(0xFFDDE1EE), accent = Color(0xFF2443E0),
    onAccent = Color(0xFFFFFFFF), accentSoft = Color(0xFFE3E8FF), good = Color(0xFF0B7A54), goodSoft = Color(0xFFDDF5EB), close = Color(0xFF9A5B00), closeSoft = Color(0xFFFFF0D6),
    miss = Color(0xFFBE3227), missSoft = Color(0xFFFFE6E2),
)
private val Night = Palette(
    true, bg = Color(0xFF0C1020), surface = Color(0xFF161B31), raised = Color(0xFF202744), ink = Color(0xFFF0F2FC), soft = Color(0xFFA6AECB), line = Color(0xFF2C3454), accent = Color(0xFF93A7FF),
    onAccent = Color(0xFF0B1440), accentSoft = Color(0xFF253066), good = Color(0xFF5ADBAA), goodSoft = Color(0xFF123B30), close = Color(0xFFFFC56B), closeSoft = Color(0xFF43320F),
    miss = Color(0xFFFF9486), missSoft = Color(0xFF4A211D),
)

val LocalPalette = staticCompositionLocalOf { Day }

/** Short names, used on every screen. */
object L {
    val c: Palette @Composable get() = LocalPalette.current
}

@OptIn(ExperimentalTextApi::class)
private fun variable(id: Int, vararg weights: Int) = FontFamily(weights.map { Font(id, FontWeight(it), variationSettings = FontVariation.Settings(FontVariation.weight(it))) })

private val Display = variable(R.font.gabarito, 500, 600, 700)
private val Reading = variable(R.font.atkinson, 400, 500, 600, 700)

/** Andika draws phonetic symbols the way people learn to write them. */
val Phonetic = FontFamily(Font(R.font.andika))

object T {
    val hero = TextStyle(fontFamily = Display, fontWeight = FontWeight(600), fontSize = 32.sp, lineHeight = 36.sp, letterSpacing = (-0.01).em)
    val title = TextStyle(fontFamily = Display, fontWeight = FontWeight(600), fontSize = 23.sp, lineHeight = 28.sp)
    val heading = TextStyle(fontFamily = Display, fontWeight = FontWeight(600), fontSize = 18.sp, lineHeight = 23.sp)
    val number = TextStyle(fontFamily = Display, fontWeight = FontWeight(700), fontSize = 40.sp, lineHeight = 42.sp)
    val speech = TextStyle(fontFamily = Reading, fontWeight = FontWeight(500), fontSize = 22.sp, lineHeight = 31.sp)
    val body = TextStyle(fontFamily = Reading, fontWeight = FontWeight(400), fontSize = 16.sp, lineHeight = 23.sp)
    val strong = TextStyle(fontFamily = Reading, fontWeight = FontWeight(700), fontSize = 16.sp, lineHeight = 22.sp)
    val label = TextStyle(fontFamily = Reading, fontWeight = FontWeight(600), fontSize = 14.sp, lineHeight = 19.sp)
    val small = TextStyle(fontFamily = Reading, fontWeight = FontWeight(500), fontSize = 13.sp, lineHeight = 18.sp)
    val ipa = TextStyle(fontFamily = Phonetic, fontSize = 20.sp, lineHeight = 30.sp)
}

@Composable
fun LingoTheme(choice: ThemeChoice = ThemeChoice.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (choice) {
        ThemeChoice.SYSTEM -> isSystemInDarkTheme()
        ThemeChoice.DARK -> true
        ThemeChoice.LIGHT -> false
    }
    val p = if (dark) Night else Day
    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.accent, onPrimary = p.onAccent, primaryContainer = p.accentSoft, onPrimaryContainer = p.ink, secondaryContainer = p.accentSoft, onSecondaryContainer = p.ink, background = p.bg, onBackground = p.ink,
        surface = p.bg, onSurface = p.ink, surfaceVariant = p.raised, onSurfaceVariant = p.soft, surfaceContainer = p.surface, surfaceContainerHigh = p.surface, surfaceContainerHighest = p.raised, surfaceContainerLow = p.surface,
        outline = p.line, outlineVariant = p.line, error = p.miss, onError = p.surface,
    )
    CompositionLocalProvider(LocalPalette provides p) {
        MaterialTheme(
            colorScheme = scheme, shapes = Shapes(small = RoundedCornerShape(12.dp), medium = RoundedCornerShape(18.dp), large = RoundedCornerShape(26.dp)),
            typography = Typography(bodyLarge = T.body, bodyMedium = T.body, bodySmall = T.small, labelLarge = T.label, labelMedium = T.small, labelSmall = T.small, titleLarge = T.title, titleMedium = T.heading, headlineMedium = T.hero),
            content = content,
        )
    }
}

/** The sky where the other person is, by their local hour (0..24): the app's map of the world. */
fun sky(hour: Float): List<Color> {
    val stops = listOf(
        0f to (Color(0xFF070B1E) to Color(0xFF1B2658)), 5f to (Color(0xFF131A45) to Color(0xFF5A4B86)), 6.5f to (Color(0xFF3B4C9B) to Color(0xFFF2A07B)), 9f to (Color(0xFF3F7BD9) to Color(0xFFA9D4F5)),
        15f to (Color(0xFF2F6BD0) to Color(0xFF9CCBF0)), 17.5f to (Color(0xFF3D55AE) to Color(0xFFF6B27A)), 19f to (Color(0xFF2A2E72) to Color(0xFFD9738A)), 21f to (Color(0xFF10163A) to Color(0xFF3A3F86)), 24f to (Color(0xFF070B1E) to Color(0xFF1B2658)),
    )
    val i = stops.indexOfLast { it.first <= hour }.coerceIn(0, stops.size - 2)
    val (a, b) = stops[i] to stops[i + 1]
    val t = ((hour - a.first) / (b.first - a.first)).coerceIn(0f, 1f)
    return listOf(lerp(a.second.first, b.second.first, t), lerp(a.second.second, b.second.second, t))
}
