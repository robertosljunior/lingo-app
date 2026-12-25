package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import app.lingo.core.content.BankSentence
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Ending
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Line
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.data.Study
import app.lingo.speak.speech.Engines
import app.lingo.speak.talk.Senses
import app.lingo.speak.ui.LessonScreen
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters

/**
 * What a lesson brings back, with the clock and every answer fixed, with the voices of always and with the new ones (P2-02). A mistake
 * that counts is one row of the review for the next morning; a right answer, noise, another sentence or silence are none; and the last
 * page says exactly what was written down.
 */
@RunWith(ParameterizedRobolectricTestRunner::class)
class PromisesTest(private val newVoices: Boolean) {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile
    private val usual = TimeZone.getDefault()
    private val home = ZoneId.of("America/Sao_Paulo")

    /** A Wednesday evening. */
    private var now = LocalDateTime.of(2027, 3, 10, 21, 30)

    companion object {
        @JvmStatic
        @Parameters(name = "new voices: {0}")
        fun voices() = listOf(false, true)
    }

    @Before
    fun someone() {
        TimeZone.setDefault(TimeZone.getTimeZone(home))
        kit.clock = { now.atZone(home).toInstant().toEpochMilli() }
        allowMicrophone()
        ana = runBlocking { newProfile() }
        if (newVoices) {
            everythingIsHere(Engines.NEW_VOICES)
            runBlocking { kit.settings.setNewVoices(true) }
        }
    }

    @After
    fun back() {
        kit.clock = System::currentTimeMillis
        TimeZone.setDefault(usual)
    }

    /** Four words: too short to be cut in pieces, so what comes after a mistake does not depend on chance. */
    private val short: BankSentence = kit.knowledge.sentences.sentences.first { it.words == 4 && ',' !in it.english }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun rows(): List<ReviewRow> = runBlocking { kit.dao.allReviews(ana.id) }
    private fun due(at: LocalDateTime) = runBlocking { kit.dao.due(ana.id, at.atZone(home).toInstant().toEpochMilli(), 10) }.map { it.text }

    /** A whole lesson of one step, from the first to the last page. Without an answer the step is skipped. */
    private fun lesson(step: Step, vararg answers: Said) {
        val m = LearningModule("snd.th-1", "snd.th", "Som", "teste", emptyList(), listOf(step), 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
        val ears = PretendSenses(kit, *answers)
        kit.senses = if (!newVoices) ears else object : Senses by ears {
            override suspend fun say(line: Line, onChunk: (Chunk) -> Boolean) = app.lingo.core.voice.Said(Engine.PHONON, Engine.PHONON, null, "pretend", false, Ending.Whole, 40, 600, 2f)
        }
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        ui.waitUntil(20_000) { seen("Pular") }
        for (a in answers) {
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Falar").performClick()
            ui.waitUntil(20_000) { seen("Seguir") }
            ui.waitForIdle()
            ui.onNodeWithText("Seguir").performClick()
            ui.waitUntil(20_000) { seen("Pular") || seen("Fechar") }
        }
        if (answers.isEmpty()) {
            ui.waitForIdle()
            ui.onNodeWithText("Pular").performClick()
        }
        ui.waitUntil(20_000) { seen("Fechar") }
        assertEquals("every answer was asked for", false, seen("Pular"))
    }

    private fun read(kind: StepKind = StepKind.SHADOW) = Step(kind, short.english, translation = short.portuguese, sentenceId = short.id)
    private fun nothingIsPromised() {
        assertEquals(emptyList<ReviewRow>(), rows())
        assertTrue(seen("Nada desta aula ficou para a revisão."))
        assertFalse(seen("volta") && seen("amanhã"))
    }

    private fun itComesBackTomorrow(text: String = short.english) {
        val r = rows().single()
        assertEquals(ReviewKind.SENTENCE to text, r.kind to r.text)
        assertEquals("the first minute of the next day, where the learner is", LocalDateTime.of(2027, 3, 11, 0, 0).atZone(home).toInstant().toEpochMilli(), r.due)
        assertEquals("nobody has reviewed it yet", 0 to 0, r.reviews to r.lapses)
        assertTrue(due(LocalDateTime.of(2027, 3, 10, 23, 59, 59)).isEmpty())
        assertEquals(listOf(text), due(LocalDateTime.of(2027, 3, 11, 0, 0)))
        assertTrue("the page says which one", seen("Esta frase volta amanhã, na revisão:") && seen("“$text”"))
    }

    @Test
    fun aSentenceThatDidNotComeOutTwice() {
        lesson(read(), Said(short.english, 40), Said(short.english, 45))
        ui.shot("aula-fim-volta-amanha")
        itComesBackTomorrow()
        // And it is there the next morning, in Portuguese first.
        now = LocalDateTime.of(2027, 3, 11, 7, 0)
        runBlocking { kit.study.reviews(ana).single().let { assertEquals(short.english to short.portuguese, it.sentence to it.translation) } }
    }

    @Test
    fun aSentenceThatWasForgotten() {
        lesson(read(StepKind.RECALL), Said("I really have no idea at all", 20))
        itComesBackTomorrow()
    }

    /** "She work here", twice: the app says that this one comes back, and so it has to. */
    @Test
    fun aFormThatWasMissedTwice() {
        val gap = Step(StepKind.GAP, "She works here every single day.", hint = "(work)", options = listOf("She ____ here every single day."), answer = "works", sentenceId = 7)
        val wrong = Said("She work here every single day", 95, cut = setOf("works"))
        lesson(gap, wrong, wrong)
        itComesBackTomorrow(gap.text)
    }

    @Test
    fun aRightAnswer() {
        lesson(read(), Said(short.english, 95))
        nothingIsPromised()
        assertFalse(seen("sem avaliação"))
    }

    /** What slipped and was mended in the lesson itself is not homework. */
    @Test
    fun aMistakeThatWasMended() {
        lesson(read(), Said(short.english, 40), Said(short.english, 95))
        nothingIsPromised()
    }

    @Test
    fun noise() {
        lesson(read(), Said(short.english, why = NotAssessedReason.NOISY), Said(short.english, why = NotAssessedReason.NOISY))
        nothingIsPromised()
        assertTrue(seen("Uma frase ficou sem avaliação. Não conta como erro"))
        assertTrue("it is still new", runBlocking { kit.dao.seen(ana.id) }.isEmpty())
        assertTrue("and nothing is known about the learner", runBlocking { kit.dao.allEvidence(ana.id) }.isEmpty())
    }

    /** Run 51718605651: "Parece que saiu outra frase", and at the end "o que ainda escapou volta outro dia". Nothing had been written down. */
    @Test
    fun anotherSentence() {
        lesson(read(), Said("I really have no idea at all"), Said("I really have no idea at all"))
        ui.shot("aula-fim-sem-avaliacao")
        nothingIsPromised()
        assertTrue(seen("Uma frase ficou sem avaliação. Não conta como erro"))
        assertFalse(seen("O que ainda escapou"))
    }

    @Test
    fun aSentenceThatWasSkipped() {
        lesson(read())
        nothingIsPromised()
        assertFalse(seen("sem avaliação"))
    }

    /** Midnight, and a clock that goes forward: tomorrow is the next day of the calendar, not 24 hours. */
    @Test
    fun tomorrowIsADayOfTheCalendar() = runBlocking {
        fun at(zone: String, t: LocalDateTime): Pair<Study, ZoneId> = ZoneId.of(zone).let { z -> Study(kit.dao, kit.settings, kit.knowledge, kit.recordings, { it() }) { t.atZone(z).toInstant().toEpochMilli() } to z }
        val m = LearningModule("snd.th-1", "snd.th", "Som", "teste", emptyList(), listOf(read()), 2, 1)
        for ((zone, t, next) in listOf(
            Triple("America/Sao_Paulo", LocalDateTime.of(2027, 3, 10, 0, 0, 1), LocalDateTime.of(2027, 3, 11, 0, 0)),
            Triple("America/Sao_Paulo", LocalDateTime.of(2027, 3, 10, 23, 59, 59), LocalDateTime.of(2027, 3, 11, 0, 0)),
            Triple("Europe/Lisbon", LocalDateTime.of(2027, 3, 27, 22, 0), LocalDateTime.of(2027, 3, 28, 0, 0)),
            Triple("Europe/Lisbon", LocalDateTime.of(2027, 3, 28, 22, 0), LocalDateTime.of(2027, 3, 29, 0, 0)),
            Triple("Asia/Tokyo", LocalDateTime.of(2027, 12, 31, 20, 0), LocalDateTime.of(2028, 1, 1, 0, 0)),
        )) {
            TimeZone.setDefault(TimeZone.getTimeZone(zone))
            val (study, z) = at(zone, t)
            rows().forEach { kit.dao.deleteReview(it.id) }
            study.finishLesson(ana, m, emptyList(), listOf(40), 1000, emptySet(), t.atZone(z).toInstant().toEpochMilli(), setOf(short.english))
            assertEquals("$zone, $t", next.atZone(z).toInstant().toEpochMilli(), rows().single().due)
        }
    }
}
