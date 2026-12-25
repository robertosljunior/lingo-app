package app.lingo.speak

import android.Manifest
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.AndroidComposeTestRule
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.text.TextLayoutResult
import androidx.test.core.app.ApplicationProvider
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.speech.FluencyResult
import app.lingo.core.speech.Heard
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.speech.SentenceScores
import app.lingo.core.speech.SoundResult
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.SpokenText
import app.lingo.core.speech.Strictness
import app.lingo.core.speech.Touch
import app.lingo.core.speech.WordResult
import app.lingo.core.talk.TurnDetector
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Ending
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Line
import app.lingo.core.voice.Purpose
import app.lingo.speak.audio.Hearing
import app.lingo.speak.audio.Pause
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ThemeChoice
import app.lingo.speak.models.ModelStore
import app.lingo.speak.models.PackState
import app.lingo.speak.talk.Senses
import app.lingo.speak.ui.LingoTheme
import app.lingo.speak.ui.LocalKit
import java.io.File
import java.io.FileOutputStream
import kotlinx.coroutines.flow.MutableStateFlow
import org.robolectric.Shadows.shadowOf

/** What a pretended learner says, and what the ears of the app make of it. */
class Said(
    val heard: String, val marks: Int = 90,
    /** Words that came out without their last sound. */
    val cut: Set<String> = emptySet(),
    /** Set when nobody can judge it. */
    val why: NotAssessedReason? = null,
    val grammar: GrammarResult? = null,
    /** Words that did not touch the one before them; null when the app cannot tell about any. */
    val alone: Set<String>? = null,
    /** How sure the ears are of the words; null when they do not say. */
    val sure: Float? = null,
)

/** Ears, voices and a microphone made of answers prepared by a test. */
class PretendSenses(private val kit: Kit, vararg answers: Said) : Senses {
    private val left = ArrayDeque(answers.toList())
    private var now: Said? = null

    /** How many answers were heard and judged to the end. */
    @Volatile var judged = 0
        private set

    /** Everything the voices were asked to say. */
    val spoken = ArrayList<String>()

    override suspend fun listen(turn: TurnDetector, giveUpMs: Int, finishNow: () -> Boolean, onPause: (Pause) -> Unit, onHear: (Hearing) -> Unit): FloatArray? {
        now = left.removeFirstOrNull()
        return now?.let { FloatArray(16_000) }
    }

    override suspend fun transcribe(pcm: FloatArray) = now!!.heard
    override suspend fun hear(pcm: FloatArray) = now!!.let { n -> Heard(n.heard, n.sure?.let { s -> SpokenText.words(n.heard).map { s } }.orEmpty()) }
    override suspend fun check(sentence: String) = now!!.grammar ?: GrammarResult(sentence, sentence, emptyList())
    override suspend fun judge(text: String, pcm: FloatArray, who: Profile): SpeechAssessment = now!!.let { n -> n.why?.let { SpeechAssessment.NotAssessed(it) } ?: assessed(kit, text, n.marks, n.cut, n.alone) }.also { judged++ }
    override suspend fun say(line: Line, onChunk: (Chunk) -> Boolean) = preview(Engine.PIPER, line, onChunk)

    /** Which voices were asked for, one by one, by somebody who compares. */
    val compared = ArrayList<Engine>()

    override suspend fun preview(engine: Engine, line: Line, onChunk: (Chunk) -> Boolean): app.lingo.core.voice.Said {
        spoken += line.said
        if (line.purpose == Purpose.PREVIEW) compared += engine
        return app.lingo.core.voice.Said(engine, engine, null, "pretend", false, Ending.Whole, 300, 900, 2f)
    }
}

fun assessed(kit: Kit, text: String, marks: Int = 90, cut: Set<String> = emptySet(), alone: Set<String>? = null): SpeechAssessment.Assessed {
    var from = 0
    val words = SpokenText.tokens(text).flatMap { t -> t.words.map { t to it } }.map { (t, w) ->
        val sounds = kit.knowledge.lexicon.find(w)?.pronunciations?.first()?.sounds.orEmpty()
        val at = from
        from += 60 * sounds.size
        WordResult(
            t.written, w, if (w in cut) 40 else marks,
            sounds.mapIndexed { i, s -> (w in cut && i == sounds.lastIndex).let { gone -> SoundResult(s.phone, s.symbol, s.stress, if (gone) 15 else 95, if (gone) SoundVerdict.MISSING else SoundVerdict.GOOD, gone, startMs = at + 60 * i, endMs = at + 60 * i + 50) } },
            "", at, from, at = t.start, touch = alone?.let { if (at == 0) null else if (w.lowercase() in it) Touch.APART else Touch.JOINED },
        )
    }
    return SpeechAssessment.Assessed(text, Strictness.NORMAL, words, SentenceScores(marks, marks, marks, marks), FluencyResult(4.0, 120, 0, 0, 0.0, FluencyResult.Pace.NATURAL), null, 1.0, "pretend")
}

val kit: Kit get() = ApplicationProvider.getApplicationContext<LingoApp>().kit

suspend fun newProfile(name: String = "Ana", child: Boolean = false, level: Double = 2.5): Profile =
    Profile(name = name, isChild = child, level = level, createdAt = 1).let { p -> p.copy(id = kit.dao.insert(p)) }.also { kit.settings.setCurrentProfile(it.id) }

/** As on a phone where everything was fetched, and the packs [more] too: the files are not here, and nobody opens them. */
fun everythingIsHere(vararg more: String) {
    packs.value = kit.store.catalog.packs.associate { it.id to if (it.required || it.id in more) PackState.Ready else PackState.Missing }
}

/** What has become of the download of one pack. */
fun packIs(id: String, state: PackState) {
    packs.value += id to state
}

@Suppress("UNCHECKED_CAST")
private val packs get() = ModelStore::class.java.getDeclaredField("states").apply { isAccessible = true }.get(kit.store) as MutableStateFlow<Map<String, PackState>>

fun allowMicrophone() = shadowOf(ApplicationProvider.getApplicationContext<LingoApp>()).grantPermissions(Manifest.permission.RECORD_AUDIO)

/** Shows a screen of the app as the phone would. */
fun AndroidComposeTestRule<*, out ComponentActivity>.show(theme: ThemeChoice = ThemeChoice.LIGHT, content: @Composable () -> Unit) = setContent {
    CompositionLocalProvider(LocalKit provides kit) { LingoTheme(theme, content) }
}

/** Every text on the screen, for whoever waits in vain. */
fun AndroidComposeTestRule<*, out ComponentActivity>.texts(): List<String> = onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].joinToString(" ") { it.text }.take(60) }

/** Until [text] is somewhere on the screen. In vain it says what is there instead. */
fun AndroidComposeTestRule<*, out ComponentActivity>.waitFor(text: String, seconds: Int = 20) = try {
    waitUntil(seconds * 1000L) { onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty() }
} catch (e: ComposeTimeoutException) {
    throw AssertionError("“$text” does not come. The screen says ${texts()}", e)
}

/** Keeps a picture of the screen for people to look at; tests never compare them. */
fun AndroidComposeTestRule<*, out ComponentActivity>.shot(name: String) {
    val dir = System.getProperty("lingo.shots")?.let(::File) ?: return
    dir.mkdirs()
    FileOutputStream(File(dir, "$name.png")).use { onRoot().captureToImage().asAndroidBitmap().compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }
}

/** A call that already happened, turn by turn: what the learner said and what the ears made of it. */
suspend fun pretendCall(who: Profile, situation: String, person: String, vararg turns: Pair<String, Said>): Long {
    val s = kit.study.call(who, kit.knowledge.situations[situation]!!, person)
    val id = kit.study.startCall(who, s)
    turns.forEachIndexed { i, (question, said) ->
        kit.study.addTurn(id, 2 * i, false, question)
        kit.study.addTurn(id, 2 * i + 1, true, said.heard, FloatArray(16_000), sure = said.sure?.toDouble())
        kit.study.saveJudgement(id, 2 * i + 1, said.why?.let { SpeechAssessment.NotAssessed(it) } ?: assessed(kit, said.heard, said.marks, said.cut, said.alone), said.grammar ?: GrammarResult(said.heard, said.heard, emptyList()))
    }
    kit.study.finishCall(who, id, s.situation.goals.map { false })
    return id
}

/**
 * Words cut in the middle, which is how a button looks when it was squeezed: "T-r-ê-s". Returns the texts
 * where it happened.
 */
fun AndroidComposeTestRule<*, out ComponentActivity>.brokenWords(): List<String> {
    val out = ArrayList<String>()
    fun look(n: SemanticsNode) {
        n.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.let { ask ->
            val found = ArrayList<TextLayoutResult>()
            ask(found)
            for (t in found) for (l in 0 until t.lineCount - 1) {
                val text = t.layoutInput.text.text
                val end = t.getLineEnd(l)
                if (end in 1 until text.length && text[end - 1].isLetter() && text[end].isLetter()) out += text.take(60)
            }
        }
        n.children.forEach(::look)
    }
    runOnIdle { }
    look(onRoot(useUnmergedTree = true).fetchSemanticsNode())
    return out.distinct()
}
