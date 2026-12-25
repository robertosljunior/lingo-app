package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import app.lingo.core.grammar.GrammarIssue
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.Attempt
import app.lingo.core.learning.Setting
import app.lingo.core.learning.Skills
import app.lingo.core.learning.Streak
import app.lingo.speak.data.EvidenceRow
import app.lingo.speak.data.LingoDao
import app.lingo.speak.data.LingoDb
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.data.SessionRow
import app.lingo.speak.data.Study
import app.lingo.speak.ui.ProgressScreen
import app.lingo.speak.ui.Report
import app.lingo.speak.ui.ReportScreen
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The goal, the week and the reviews, told with what was really said; and what may never change them (P2-07). */
@RunWith(RobolectricTestRunner::class)
class WeekTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())
    private lateinit var ana: Profile
    private val home = TimeZone.getDefault()
    private var zone = ZoneId.of("America/Sao_Paulo")
    private var now = 0L
    private val day = 86_400_000L
    private val bank by lazy { kit.knowledge.sentences.sentences.filter { it.words in 4..6 } }

    /** The learner is somewhere, and so is their phone. */
    private fun live(where: String) {
        zone = ZoneId.of(where)
        TimeZone.setDefault(TimeZone.getTimeZone(where))
    }

    private fun at(t: LocalDateTime) = t.atZone(zone).toInstant().toEpochMilli()

    @Before
    fun someone() {
        live("America/Sao_Paulo")
        now = at(LocalDateTime.of(2027, 3, 10, 20, 0))
        kit.clock = { now }
        ana = runBlocking { newProfile() }
    }

    @After
    fun back() {
        kit.clock = System::currentTimeMillis
        TimeZone.setDefault(home)
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }
    private fun due(i: Int, at: Long = 1, last: Long = 0) = ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = bank[i].english, due = at, last = last, reviews = if (last > 0) 2 else 0, stability = if (last > 0) 6.0 else 0.0, difficulty = if (last > 0) 5.0 else 0.0)
    private fun past(ago: Int, outcome: Double, said: String, better: String? = null, sentence: String? = null, skill: String = "grm.past") =
        EvidenceRow(profileId = ana.id, sessionId = null, skillId = skill, outcome = outcome, weight = 0.9, setting = Setting.CONVERSATION, atMillis = now - ago * day, said = said, better = better, sentence = sentence)

    @Test
    fun theWeekIsToldWithWhatWasSaid() {
        runBlocking {
            kit.dao.insertEvidence(List(6) { past(10, 0.0, "I go there yesterday", "I went there yesterday") } + List(3) { past(1, 1.0, "went", sentence = "I went home early.") } + List(3) { past(3, 1.0, "went") })
            val today = kit.study.today()
            kit.dao.addToDay(ana.id, today - 1, 10, 240_000, 1, 0)
            kit.dao.addToDay(ana.id, today - 2, 10, 239_000, 1, 0)
            kit.dao.addToDay(ana.id, today - 7, 10, 900_000, 1, 0)
            kit.dao.insertReviews(listOf(due(0, last = now - 6 * day), due(1, at = at(LocalDateTime.of(2027, 3, 11, 0, 0)))))
            val t = kit.study.reviews(ana).single()
            val sitting = kit.study.beginReviews(ana)
            kit.study.reviewed(ana, t, Attempt.Scored(90), null, sitting, 3000)
            kit.study.finishReviews(ana, sitting, 1, 3000)
        }
        ui.show { ProgressScreen(ana, rememberNavController()) }
        wait("Sua meta: 10 minutos por dia, com uns 4 da sua voz.")
        // One second less is less, and a week ago is not this week.
        wait("Alcançada em 1 dos últimos 7 dias.")
        assertEquals("a sign, not only a height", 1, ui.onAllNodes(hasContentDescription("meta alcançada")).fetchSemanticsNodes().size)
        wait("Melhorou: ${Skills["grm.past"]!!.title}")
        assertTrue(seen("Antes escapou em “I go there yesterday”") && seen("Agora saiu bem: “I went home early.”"))
        assertTrue(seen("Você ainda lembrava") && seen("“${bank[0].english}”") && seen("De cabeça, 6 dias depois."))
        // The first of what comes back is told as it will be asked: in Portuguese.
        assertTrue(seen("O que vem agora") && seen("Amanhã volta uma frase: “${bank[1].portuguese}”"))
        assertFalse("nothing that gives the answer away", seen(bank[1].english))
        ui.onNodeWithText("O que vem agora").performScrollTo()
        ui.shot("semana-com-exemplos")
        assertEquals(emptyList<String>(), ui.brokenWords())
    }

    /** What went wrong once is no habit; the lesson that is offered next shows the sentence that it is about. */
    @Test
    fun theNextLessonSaysWhy() {
        val (said, right) = "I am teacher in a school" to "I am a teacher in a school"
        runBlocking { pretendCall(ana, "culture-clube-do-livro", "isla", "What do you do?" to Said(said, 92, grammar = GrammarResult(said, right, listOf(GrammarIssue("grm.article", said, right, 0, 1))))) }
        ui.show { ProgressScreen(ana, rememberNavController()) }
        wait("Uma aula curta: ${Skills["grm.article"]!!.title}")
        assertTrue(seen("Porque escapou: “$said” → “$right”"))
        ui.onNodeWithText("Treinar agora").performScrollTo().assertExists()
    }

    /** Finishing, and finishing again: from a screen that was drawn twice, or an app that began anew. */
    @Test
    fun pointsAreGivenOnce() = runBlocking {
        kit.dao.insertReviews(listOf(due(0), due(1)))
        val sitting = kit.study.beginReviews(ana)
        kit.study.reviews(ana).forEach { kit.study.reviewed(ana, it, Attempt.Scored(90), null, sitting, 4000) }
        val xp = kit.study.finishReviews(ana, sitting, 2, 8000)
        repeat(3) { kit.study.finishReviews(ana, sitting, 2, 8000); kit.study.settleAll() }
        assertEquals(xp to 8000L, kit.dao.daysNow(ana.id).single().let { it.xp to it.speakingMs })
        val call = pretendCall(ana, "culture-clube-do-livro", "isla", "What's it about?" to Said("It is about a man who lives on the moon", 85))
        val after = kit.dao.daysNow(ana.id).single()
        repeat(3) { kit.study.finishCall(ana, call, listOf(true, true, true)) }
        assertEquals(after, kit.dao.daysNow(ana.id).single())
        assertEquals(2, kit.dao.allSessions(ana.id).size)
    }

    /** In the evening a flight to the east: there it is tomorrow already. And back again. What was done stays on the day on which it was done. */
    @Test
    fun aFlightChangesTheDayAndNothingElse() = runBlocking {
        kit.dao.insertReviews(List(3) { due(it) })
        val first = kit.study.today()
        suspend fun one(): Long {
            val t = kit.study.reviews(ana).first()
            val sitting = kit.study.beginReviews(ana)
            kit.study.reviewed(ana, t, Attempt.Scored(90), null, sitting, 3000)
            kit.study.finishReviews(ana, sitting, 1, 3000)
            return sitting
        }
        suspend fun streak() = Streak.current(kit.dao.daysNow(ana.id).filter { it.xp > 0 }.map { it.epochDay }, kit.study.today())
        val sittings = arrayListOf(one())
        live("Asia/Tokyo")
        assertEquals("the same moment, and another day", first + 1, kit.study.today())
        assertEquals("a streak does not break on a plane", 1, streak())
        sittings += one()
        assertEquals(2, streak())
        live("America/Sao_Paulo")
        assertEquals(first, kit.study.today())
        assertEquals(1, streak())
        sittings += one()
        for (s in sittings) kit.study.finishReviews(ana, s, 1, 3000)
        assertEquals("each on its day, and none twice", mapOf(first to 6, first + 1 to 3), kit.dao.daysNow(ana.id).associate { it.epochDay to it.xp })
        assertEquals(3, kit.dao.allReviews(ana.id).count { it.reviews == 1 })
        now += day
        assertEquals("the next day counts what was done there", 2, streak())
        val told = kit.study.week(ana).remembered.map { it.text }
        assertTrue(told.isNotEmpty())
        // A copy tells the same.
        val copy = kit.dao.profileNow(kit.backup.restore(kit.backup.save(ana)))!!
        assertEquals(told, kit.study.week(copy).remembered.map { it.text })
    }

    /** The phone gives up while a review is written down: it is as if nobody had said it, and it counts when it is said again. */
    @Test
    fun aPhoneThatFailsTakesNothingAway() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LingoDb::class.java).allowMainThreadQueries().build()
        try {
            val leo = Profile(name = "Leo", isChild = true, createdAt = 1).let { it.copy(id = db.dao().insert(it)) }
            db.dao().insertReviews(listOf(due(0).copy(profileId = leo.id)))
            var broken = true
            val dao = object : LingoDao by db.dao() {
                override suspend fun update(s: SessionRow) = if (broken) error("no room left") else db.dao().update(s)
            }
            val study = Study(dao, kit.settings, kit.knowledge, kit.recordings, { work -> db.withTransaction { work() } }) { now }
            val t = study.reviews(leo).single()
            val sitting = study.beginReviews(leo)
            suspend fun say() = study.reviewed(leo, t, Attempt.Scored(90), assessed(kit, t.sentence), sitting, 3000)
            assertTrue(runCatching { say() }.isFailure)
            assertEquals("still due, as it was", t.row, db.dao().allReviews(leo.id).single())
            assertTrue(db.dao().allEvidence(leo.id).isEmpty() && db.dao().seen(leo.id).isEmpty())
            // Noise, or a model that is not there, is no failure of the learner either.
            study.reviewed(leo, t, Attempt.NotAssessed, null, sitting)
            study.reviewed(leo, t, Attempt.Skipped, null, sitting)
            assertEquals(t.row, db.dao().allReviews(leo.id).single())
            broken = false
            say()
            study.finishReviews(leo, sitting, 1, 3000)
            assertEquals(1, db.dao().allReviews(leo.id).single().reviews)
            assertEquals(3, db.dao().daysNow(leo.id).single().xp)
        } finally {
            db.close()
        }
    }

    /** Sad, angry or in love: what brings a sentence back is a mistake in it, and never what it feels like, nor whether the others play with feeling. */
    @Test
    fun aFeelingIsNoReasonToReview() = runBlocking {
        suspend fun rows(expressive: Boolean): List<Pair<ReviewKind, String>> {
            val p = newProfile("Ana, $expressive")
            kit.settings.setExpressive(p.id, expressive)
            pretendCall(p, "culture-clube-do-livro", "isla", "How was it?" to Said("I am so sad today", 92), "Oh no!" to Said("I hate this it is terrible", 88), "Really?" to Said("I love my family so much", 95))
            assertEquals("said well, whatever it says", emptyList<String>(), kit.dao.allReviews(p.id).map { it.text })
            val said = "She don't like me any more"
            pretendCall(p, "culture-clube-do-livro", "isla", "Are you angry?" to Said(said, 90, grammar = GrammarResult(said, "She doesn't like me any more", listOf(GrammarIssue("grm.other", said, "She doesn't like me any more", 0, 1)))))
            return kit.dao.allReviews(p.id).map { it.kind to it.text }
        }
        assertEquals(listOf(ReviewKind.FIX to "She doesn't like me any more"), rows(false))
        assertEquals(rows(false), rows(true))
    }

    /** One thing that was said, and a lesson with it in other sentences; and when nothing went wrong, no fault is invented. */
    @Test
    fun theReportLeadsToASmallPractice() {
        val said = "I go to the beach yesterday with my sister"
        val right = "I went to the beach yesterday with my sister"
        val wrong = runBlocking { pretendCall(ana, "culture-clube-do-livro", "isla", "What did you do?" to Said(said, 90, grammar = GrammarResult(said, right, listOf(GrammarIssue("grm.past", said, right, 0, 1))))) }
        val well = runBlocking { pretendCall(ana, "culture-clube-do-livro", "isla", "What did you do?" to Said("I went to the beach yesterday with my sister", 95)) }
        var shown by mutableLongStateOf(wrong)
        ui.show { key(shown) { ReportScreen(ana, Report(shown), rememberNavController()) } }
        wait("Para praticar agora")
        assertTrue(seen("“$said” → “$right”"))
        ui.onNode(hasText("Treinar em frases novas") and hasClickAction()).performScrollTo()
        ui.shot("relatorio-pratica-curta")
        ui.runOnIdle { shown = well }
        wait("Escolher uma aula")
        assertFalse(seen("Treinar em frases novas"))
        assertTrue(seen("Ainda sei pouco para indicar uma aula") || seen("Nada escapou nesta conversa"))
    }
}
