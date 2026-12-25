package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.performClick
import app.lingo.core.learning.Attempt
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.NextUp
import app.lingo.core.learning.Setting
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.speak.data.LessonDraft
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.data.SessionKind
import app.lingo.speak.data.Study
import app.lingo.speak.ui.Shell
import java.time.LocalDateTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Going on where one stopped (P2-03): whatever happens to the phone, the profile or the copy of it, the right thing of the right person
 * waits on the first screen, and nothing is lost or counted twice.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class GoOnTest {
    /** Whatever waits for the database goes on where the screen lives, as on a phone: only there may another screen be opened. */
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())
    private lateinit var ana: Profile
    private val home = ZoneId.systemDefault()
    private var now = LocalDateTime.of(2027, 3, 10, 20, 0)
    private fun millis(t: LocalDateTime = now) = t.atZone(home).toInstant().toEpochMilli()

    @Before
    fun someone() {
        kit.clock = { millis() }
        allowMicrophone()
        World.enter()
        everythingIsHere()
        ana = runBlocking { newProfile() }
    }

    @After
    fun back() {
        kit.clock = System::currentTimeMillis
    }

    private val bank by lazy { kit.knowledge.sentences.sentences.filter { it.words in 4..6 } }

    /** Four sentences to say and the invitation to call. */
    private fun lesson(p: Profile, id: String = "snd.th-1", title: String = "O TH de “think”", next: Int = 0, made: Long = millis()): LearningModule {
        val m = LearningModule(id, "snd.th", title, "teste", emptyList(), bank.take(4).map { Step(StepKind.SHADOW, it.english, translation = it.portuguese, sentenceId = it.id) } + Step(StepKind.MINI_CALL, "call"), 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, p.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), made, nextStep = next)) }
        return m
    }

    private fun evidence(n: Int) = List(n) { Evidence("snd.th", 1.0, 0.5, Setting.READING, millis(), said = "word$it") }
    private fun draft(next: Int, answers: Int) = LessonDraft(next, evidence(answers), List(answers) { 80 }, answers * 4000L, bank.take(answers).map { it.id }.toSet(), setOf(bank[0].english), millis())
    private fun waiting(p: Profile) = runBlocking { kit.study.nextUp(p, millis()).first() }

    /** As if the phone had been switched off: a new app reads what is on the disk. */
    private fun anotherDay(): Study = Study(kit.dao, kit.settings, kit.knowledge, kit.recordings, { work -> work() }) { millis() }

    /** Killed after the third answer was written down and before the fourth one: the lesson goes on with the fourth. */
    @Test
    fun aLessonSurvivesAPhoneThatDies() = runBlocking {
        val m = lesson(ana)
        for (k in 1..3) kit.study.keepLesson(ana, m, 500, draft(k, k))
        assertEquals("nothing counts yet", 0, kit.dao.allEvidence(ana.id).size)
        assertEquals("nor is it in the history", 0, kit.dao.sessions(ana.id, 10).first().size)
        val then = millis()
        now = now.plusDays(1).withHour(8)
        repeat(3) { anotherDay().settleAll() }
        assertEquals(3, kit.dao.module(m.id)!!.nextStep)
        assertEquals("each answer once", 3, kit.dao.allEvidence(ana.id).size)
        assertEquals("on the day on which they were given", 12_000L, kit.dao.daysNow(ana.id).single().also { assertEquals(app.lingo.core.learning.Streak.today(then, home), it.epochDay) }.speakingMs)
        assertEquals("what was promised for the day after that day is due now", listOf(bank[0].english), kit.dao.due(ana.id, millis(), 9).map { it.text })
        val g = waiting(ana).first() as NextUp.GoOn
        assertEquals("one sentence, and the call that asks for nothing", m.id to 1, g.what.id to g.what.left)
        assertEquals("nothing is open any more", 0, kit.dao.openSittings().size)
    }

    /** Leaving it, opening it again and beginning the app may all ask for what was left behind. The first one gets it. */
    @Test
    fun whatWasLeftBehindIsCountedOnce() = runBlocking {
        val m = lesson(ana)
        repeat(30) { k ->
            kit.dao.upsert(kit.dao.module(m.id)!!.copy(nextStep = 0))
            val began = 1000L + k
            kit.study.keepLesson(ana, m, began, draft(2, 2))
            val leaving = kit.scope.launch(start = CoroutineStart.UNDISPATCHED) { kit.study.leaveLesson(ana, m, began, 9000) }
            val starting = launch(Dispatchers.Default) { kit.study.settleAll() }
            assertEquals("whoever opens it again finds it where it was left", 2, kit.study.lessonAt(ana, m.id)!!.second)
            leaving.join()
            starting.join()
            assertEquals((k + 1) * 2, kit.dao.allEvidence(ana.id).size)
        }
        assertEquals(0, kit.dao.openSittings().size)
    }

    /** Somebody opens it once more after it was done, says two sentences and leaves: they count, and nothing waits on the first screen. */
    @Test
    fun aLessonThatIsDoneOnceMore() = runBlocking {
        val m = lesson(ana)
        kit.study.finishLesson(ana, m, evidence(4), List(4) { 80 }, 16_000, emptySet(), 500)
        assertEquals("from its beginning", 0, kit.study.lessonAt(ana, m.id)!!.second)
        kit.study.keepLesson(ana, m, 900, draft(2, 2))
        kit.study.leaveLesson(ana, m, 900)
        assertEquals(6, kit.dao.allEvidence(ana.id).size)
        assertEquals(24_000L, kit.dao.daysNow(ana.id).single().speakingMs)
        assertEquals(0, kit.study.lessonAt(ana, m.id)!!.second)
        assertTrue(waiting(ana).none { it is NextUp.GoOn })
    }

    @Test
    fun aFinishedLessonIsNotBegunAgain() = runBlocking {
        val m = lesson(ana)
        kit.study.keepLesson(ana, m, 500, draft(3, 3))
        val xp = kit.study.finishLesson(ana, m, evidence(4), List(4) { 80 }, 16_000, emptySet(), 500)
        // A write that comes late, and the app that begins again.
        kit.study.keepLesson(ana, m, 500, draft(3, 3))
        kit.study.leaveLesson(ana, m, 500)
        kit.study.settleAll()
        assertEquals(4, kit.dao.allEvidence(ana.id).size)
        assertEquals(xp, kit.dao.daysNow(ana.id).single().xp)
        assertEquals(1, kit.dao.allSessions(ana.id).size)
        assertTrue(kit.dao.module(m.id)!!.let { it.doneAt > 0 && it.nextStep == 0 })
        assertEquals(listOf(NextUp.New), waiting(ana).filter { it !is NextUp.Review })
    }

    /** Two of three sentences, and then the battery is empty: two count, on that day, and the third is still due. */
    @Test
    fun halfAReviewCountsForWhatWasSaid() = runBlocking {
        kit.dao.insertReviews(bank.take(3).map { ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = it.english, due = 1) })
        val tasks = kit.study.reviews(ana)
        val sitting = kit.study.beginReviews(ana)
        tasks.take(2).forEachIndexed { i, t -> kit.study.reviewed(ana, t, Attempt.Scored(90), null, sitting, 3000L * (i + 1)) }
        val that = kit.study.today()
        now = now.plusDays(1)
        repeat(2) { anotherDay().settleAll() }
        val day = kit.dao.daysNow(ana.id).single()
        assertEquals(Triple(that, 6, 6000L), Triple(day.epochDay, day.xp, day.speakingMs))
        assertEquals(listOf(tasks[2].row.text), kit.dao.due(ana.id, millis(), 9).map { it.text }.filter { it == tasks[2].row.text })
        assertEquals(SessionKind.REVIEW to 2, kit.dao.sessions(ana.id, 9).first().single().let { it.kind to it.turns })
        // The rest of them is another sitting, and together they are worth what they would have been in one.
        val again = kit.study.beginReviews(ana)
        kit.study.reviewed(ana, tasks[2], Attempt.Scored(90), null, again, 3000)
        kit.study.finishReviews(ana, again, 1, 3000)
        assertEquals(9, kit.dao.daysNow(ana.id).sumOf { it.xp })
    }

    @Test
    fun nobodyIsOfferedWhatBelongsToSomebodyElse() = runBlocking {
        val leo = newProfile("Leo", child = true)
        val a = lesson(ana, "snd.th-1", "O TH de “think”", next = 2)
        val b = lesson(leo, "snd.th-2", "O TH de “this”", next = 1)
        kit.dao.insertReviews(listOf(ReviewRow(profileId = leo.id, kind = ReviewKind.SENTENCE, text = bank[5].english, due = 1)))
        // A to B to A, and each finds their own.
        repeat(2) {
            assertEquals(listOf(a.id), waiting(ana).filterIsInstance<NextUp.GoOn>().map { it.what.id })
            assertFalse(waiting(ana).any { it is NextUp.Review })
            assertEquals(listOf(b.id), waiting(leo).filterIsInstance<NextUp.GoOn>().map { it.what.id })
        }
        assertNull("the lesson of somebody else does not open", kit.study.lessonAt(leo, a.id))
        kit.study.keepLesson(leo, a, 7, draft(3, 3))
        kit.study.settleAll()
        assertEquals("and cannot be moved", 2, kit.dao.module(a.id)!!.nextStep)
        assertEquals(0, kit.dao.allEvidence(leo.id).size + kit.dao.allEvidence(ana.id).size)
    }

    /** A copy put back next to the learner it came from has a lesson of its own, at the same place. */
    @Test
    fun aCopyGoesOnByItself() = runBlocking {
        val m = lesson(ana, next = 2)
        val copy = kit.dao.profileNow(kit.backup.restore(kit.backup.save(ana)))!!
        val own = (waiting(copy).first() as NextUp.GoOn).what
        assertNotEquals(m.id, own.id)
        assertEquals(2, own.left)
        val lesson = kit.study.lessonAt(copy, own.id)!!.first
        kit.study.finishLesson(copy, lesson, evidence(2), listOf(80, 80), 8000, emptySet(), 500)
        assertEquals("the original waits as before", m.id, (waiting(ana).first() as NextUp.GoOn).what.id)
        assertEquals(0, kit.dao.daysNow(ana.id).size)
        assertTrue(waiting(copy).none { it is NextUp.GoOn })
    }

    /** What was left last is offered first, whichever was made first. */
    @Test
    fun theLastOneLeftComesFirst() = runBlocking {
        val old = lesson(ana, "snd.th-1", next = 1, made = millis() - 5 * 86_400_000L)
        val young = lesson(ana, "snd.h-1", "O H", next = 1, made = millis() - 3600_000L)
        assertEquals(young.id, (waiting(ana).first() as NextUp.GoOn).what.id)
        kit.study.keepLesson(ana, old, 500, draft(2, 1))
        kit.study.leaveLesson(ana, old, 500)
        assertEquals(old.id, (waiting(ana).first() as NextUp.GoOn).what.id)
    }

    // -- with the fingers -------------------------------------------------------------------------

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }
    private fun tap(text: String) {
        ui.waitUntil(20_000) { ui.onAllNodes(hasText(text) and hasClickAction()).fetchSemanticsNodes().isNotEmpty() }
        ui.waitForIdle()
        ui.onAllNodes(hasText(text) and hasClickAction()).onFirst().performClick()
        ui.waitForIdle()
    }

    /** Lesson, then review, then something new: each time one big button, and what was done once is not offered again. */
    @Test
    fun oneThingAfterTheOther() {
        val m = lesson(ana, next = 3)
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = bank[6].english, due = 1))) }
        kit.senses = PretendSenses(kit, Said(m.steps[3].text, 95), Said(bank[6].english, 95))
        ui.show { Shell() }
        wait("Você parou no meio")
        assertTrue(seen("Falta uma resposta."))
        ui.shot("hoje-continuar")
        fun answer() {
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Falar").performClick()
            tap("Seguir")
        }
        tap("Continuar a aula")
        wait("Imite a melodia")
        answer()
        wait("Use de verdade")
        tap("Terminar por aqui")
        ui.waitUntil(20_000) { seen("Fechar  (+") }
        ui.onAllNodes(hasText("Fechar", substring = true) and hasClickAction()).onFirst().performClick()
        wait("Voltou hoje, como combinado")
        assertFalse("done once", seen("Você parou no meio"))
        ui.shot("hoje-revisao")
        tap("Dizer de novo")
        wait("Como se diz?")
        answer()
        tap("Fechar")
        wait("Atender")
        assertFalse(seen("Voltou hoje") || seen("Você parou no meio"))
        runBlocking {
            assertEquals(1, kit.dao.daysNow(ana.id).single().lessons)
            assertEquals(2, kit.dao.allSessions(ana.id).size)
        }
    }

    /** Whoever leaves on the page that only invites to a call has finished the lesson. */
    @Test
    fun theInvitationAtTheEndIsNoHomework() {
        val m = lesson(ana, next = 3)
        kit.senses = PretendSenses(kit, Said(m.steps[3].text, 95))
        ui.show { Shell() }
        tap("Continuar a aula")
        wait("Imite a melodia")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        tap("Seguir")
        wait("Use de verdade")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Sair da aula").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.module(m.id)!!.doneAt > 0 } }
        wait("Atender")
        assertFalse(seen("Você parou no meio"))
        assertEquals(1, runBlocking { kit.dao.daysNow(ana.id) }.single().lessons)
    }

    /** Ana, then Leo, then Ana again, through the options, as at home. */
    @Test
    fun changingWhoStudiesChangesWhatWaits() {
        val leo = runBlocking { newProfile("Leo", child = true) }
        lesson(ana, "snd.th-1", "O TH de “think”", next = 2)
        lesson(leo, "snd.h-1", "O H aspirado", next = 1)
        runBlocking { kit.settings.setCurrentProfile(ana.id) }
        ui.show { Shell() }
        wait("O TH de “think”")
        assertFalse(seen("O H aspirado"))
        fun change(to: String) {
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Perfil e opções").performClick()
            wait("Quem está falando?")
            ui.waitForIdle()
            ui.onAllNodes(hasText(to) and hasClickAction()).onFirst().performClick()
            wait("Apagar o perfil de $to")
            ui.onNodeWithContentDescription("Voltar").performClick()
        }
        change("Leo")
        wait("O H aspirado")
        assertFalse("not even for a moment", seen("O TH de “think”"))
        change("Ana")
        wait("O TH de “think”")
        assertFalse(seen("O H aspirado"))
        assertEquals(0, ui.onAllNodes(hasContentDescription("Leo")).fetchSemanticsNodes().size)
    }

    /** What was promised for tomorrow is there in the morning, although nobody has closed the app. */
    @Test
    fun midnightPassesWhileTheAppIsOpen() {
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = bank[6].english, due = millis(LocalDateTime.of(2027, 3, 11, 0, 0))))) }
        ui.show { Shell() }
        wait("Atender")
        assertFalse(seen("Voltou hoje"))
        now = LocalDateTime.of(2027, 3, 11, 7, 0)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.CREATED)
        ui.activityRule.scenario.moveToState(androidx.lifecycle.Lifecycle.State.RESUMED)
        wait("Voltou hoje, como combinado")
    }
}
