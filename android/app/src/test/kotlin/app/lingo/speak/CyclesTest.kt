package app.lingo.speak

import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTouchInput
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Setting
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.speak.data.LessonDraft
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.data.Study
import app.lingo.speak.ui.Shell
import kotlin.random.Random
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** How often each way is gone. Ten times with every change, and a hundred when a lab asks for it: ./gradlew ... -Plingo.cycles=100 */
private val CYCLES = System.getProperty("lingo.cycles")?.toIntOrNull() ?: 10

/** A nervous finger taps twice, a tenth of a second apart, and the second tap lands on whatever is there by then. */
private class NervousFinger(private val ui: androidx.compose.ui.test.junit4.AndroidComposeTestRule<*, out ComponentActivity>) {
    /** Pictures from a tap until something had changed on the screen. */
    val pictures = ArrayList<Int>()

    private fun there(what: SemanticsMatcher) = ui.onAllNodes(what).fetchSemanticsNodes()
    fun wait(what: SemanticsMatcher) = try {
        ui.waitUntil(20_000) { there(what).isNotEmpty() }
    } catch (e: ComposeTimeoutException) {
        throw AssertionError("nowhere: ${what.description}. The screen says: ${ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.Text)).fetchSemanticsNodes().map { n -> n.config[SemanticsProperties.Text].joinToString(" ") { it.text }.take(50) }}", e)
    }

    private fun look() = there(hasClickAction()).map { it.id to it.positionInRoot }

    /** Into sight. The ready-made performScrollTo never ends where coroutines wait for the clock, and fills the memory meanwhile. */
    private fun bring(what: SemanticsMatcher) {
        repeat(20) {
            val n = ui.onAllNodes(what).onFirst().fetchSemanticsNode()
            if (n.boundsInRoot.height >= n.size.height - 1) return
            val page = ui.onAllNodes(SemanticsMatcher.keyIsDefined(SemanticsProperties.VerticalScrollAxisRange)).onFirst()
            val half = ui.onRoot().fetchSemanticsNode().size.height / 2f
            page.performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, n.positionInRoot.y - half) }
            ui.mainClock.advanceTimeBy(500)
            ui.waitForIdle()
        }
    }

    fun tapsTwice(what: SemanticsMatcher) {
        wait(what)
        ui.waitForIdle()
        bring(what)
        // What the database still brings may push it away: the finger waits until it stands still, as an eye does.
        var stands = 0
        var was = ui.onAllNodes(what).onFirst().fetchSemanticsNode().positionInRoot
        while (stands < 3) {
            Thread.sleep(15)
            ui.mainClock.advanceTimeByFrame()
            ui.waitForIdle()
            bring(what)
            val now = ui.onAllNodes(what).onFirst().fetchSemanticsNode().positionInRoot
            if (now == was) stands++ else stands = 0
            was = now
        }
        val at = ui.onAllNodes(what).onFirst().fetchSemanticsNode().boundsInRoot.center
        val before = look()
        ui.mainClock.autoAdvance = false
        ui.onRoot().performTouchInput { click(at) }
        var seen = 0
        repeat(6) { i ->
            ui.mainClock.advanceTimeByFrame()
            if (seen == 0 && look() != before) seen = i + 1
        }
        if (seen > 0) pictures += seen
        ui.onRoot().performTouchInput { click(at) }
        ui.mainClock.advanceTimeByFrame()
        ui.mainClock.autoAdvance = true
        ui.waitForIdle()
    }

    fun told(way: String, from: Long) = pictures.sorted().let { p ->
        println("CYCLES $way: $CYCLES times in ${(System.nanoTime() - from) / 1_000_000_000} s; ${p.size} taps moved something, half of them within ${p.getOrNull(p.size / 2)} pictures and 95% within ${p.getOrNull(p.size * 95 / 100)}; ${Runtime.getRuntime().let { it.gc(); (it.totalMemory() - it.freeMemory()) / 1_000_000 }} MB in use")
    }
}

private fun button(text: String) = (hasText(text) or hasContentDescription(text)) and hasClickAction()

/** Again and again: quick taps, back, and taken up again (P2-08). Nothing is counted twice, nothing is lost, and nobody gets what belongs to somebody else. */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class CyclesTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())
    private val finger by lazy { NervousFinger(ui) }
    private lateinit var ana: Profile
    private val bank by lazy { kit.knowledge.sentences.sentences.filter { it.words in 4..7 }.distinctBy { it.portuguese } }

    /** A minute goes by from one time to the next, so that every answer has a moment of its own. */
    private var now = 1_810_000_000_000L

    @Before
    fun someone() {
        allowMicrophone()
        World.enter()
        everythingIsHere()
        kit.clock = { now }
        ana = runBlocking { newProfile() }
    }

    @After
    fun back() {
        kit.clock = System::currentTimeMillis
    }

    private fun lesson(p: Profile, id: String, title: String, sentences: Int, next: Int = 0): LearningModule {
        val m = LearningModule(id, "snd.th", title, "teste", emptyList(), bank.take(sentences).map { Step(StepKind.SHADOW, it.english, translation = it.portuguese, sentenceId = it.id) }, 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, p.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), now, nextStep = next)) }
        return m
    }

    /** One sentence each time: opened, said, sent, closed, every tap twice. */
    @Test
    fun aLessonIsTakenUpAgain() {
        val m = lesson(ana, "snd.th-1", "O TH de “think”", CYCLES + 2, next = 1)
        kit.senses = PretendSenses(kit, *m.steps.drop(1).map { Said(it.text, 95) }.toTypedArray())
        val from = System.nanoTime()
        ui.show { Shell() }
        val each = ArrayList<Int>()
        repeat(CYCLES) { i ->
            now += 60_000
            finger.tapsTwice(button("Continuar a aula"))
            finger.wait(hasText(m.steps[i + 1].translation!!) and !hasClickAction())
            ui.waitForIdle()
            ui.mainClock.advanceTimeBy(500)
            ui.onAllNodes(button("Falar")).onFirst().performTouchInput { click() }
            finger.tapsTwice(button("Seguir"))
            finger.tapsTwice(button("Sair da aula"))
            ui.waitUntil(20_000) { runBlocking { kit.dao.openSittings().isEmpty() && kit.dao.module(m.id)!!.nextStep == i + 2 } }
            // What was learned from each answer, by its moment: nothing was added to those before this one.
            val found = runBlocking { kit.dao.allEvidence(ana.id) }.groupBy { it.atMillis }.toSortedMap().values.map { it.size }
            assertEquals("time ${i + 1}: every answer counts once", each, found.take(each.size))
            each += found.drop(each.size)
            assertTrue("time ${i + 1}: $each", each.size <= i + 1)
            assertEquals("time ${i + 1}", (i + 1) * 1000L, runBlocking { kit.dao.daysNow(ana.id) }.sumOf { it.speakingMs })
        }
        assertTrue("most sentences teach something: $each", each.size > CYCLES / 2)
        runBlocking {
            assertEquals("each sentence was met once", CYCLES, kit.dao.seen(ana.id).toSet().size)
            assertEquals("no points for half a lesson", 0, kit.dao.daysNow(ana.id).sumOf { it.xp + it.lessons })
            assertEquals("half a lesson is no line in the history", 0, kit.dao.allSessions(ana.id).size)
        }
        finger.told("a lesson", from)
    }

    @Test
    fun aReviewIsTakenUpAgain() {
        runBlocking { kit.dao.insertReviews(bank.take(CYCLES).mapIndexed { i, s -> ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = s.english, due = i + 1L) }) }
        kit.senses = PretendSenses(kit, *bank.take(CYCLES).map { Said(it.english, 95) }.toTypedArray())
        val from = System.nanoTime()
        ui.show { Shell() }
        repeat(CYCLES) { i ->
            finger.tapsTwice(button("Dizer de novo"))
            finger.wait(hasText(bank[i].portuguese))
            ui.waitForIdle()
            ui.mainClock.advanceTimeBy(500)
            ui.onAllNodes(button("Falar")).onFirst().performTouchInput { click() }
            finger.tapsTwice(button("Seguir"))
            finger.tapsTwice(if (ui.onAllNodes(button("Sair")).fetchSemanticsNodes().isNotEmpty()) button("Sair") else button("Fechar"))
            ui.waitUntil(20_000) { runBlocking { kit.dao.openSittings().isEmpty() && kit.dao.allSessions(ana.id).size == i + 1 } }
        }
        runBlocking {
            assertEquals("each was said once", List(CYCLES) { 1 }, kit.dao.allReviews(ana.id).map { it.reviews })
            assertEquals("three points for each, and no more", CYCLES * 3 to CYCLES * 1000L, kit.dao.daysNow(ana.id).let { d -> d.sumOf { it.xp } to d.sumOf { it.speakingMs } })
            assertTrue(kit.dao.allSessions(ana.id).all { it.turns == 1 && it.endedAt > 0 })
        }
        finger.told("a review", from)
    }

    @Test
    fun aReportIsOpenedAndClosed() {
        val id = runBlocking { pretendCall(ana, "culture-clube-do-livro", "isla", "What's it about?" to Said("It is about a man who lives on the moon", 85)) }
        val before = runBlocking { kit.dao.session(id) to kit.dao.allEvidence(ana.id) }
        val title = before.first!!.title
        val from = System.nanoTime()
        ui.show { Shell() }
        finger.tapsTwice(button("Progresso"))
        repeat(CYCLES) {
            finger.tapsTwice(hasText(title, substring = true) and hasClickAction())
            finger.wait(hasText("O que você disse"))
            finger.tapsTwice(button("Fechar"))
            finger.wait(button("Progresso"))
        }
        assertEquals("looking at it changes nothing", before, runBlocking { kit.dao.session(id) to kit.dao.allEvidence(ana.id) })
        // The way back is as short as it was: nothing lies below it.
        ui.waitForIdle()
        ui.runOnUiThread { ui.activity.onBackPressedDispatcher.onBackPressed() }
        finger.wait(hasText("falando hoje", substring = true))
        finger.told("a report", from)
    }

    /** Ana, Leo, Ana, Leo: each time the lesson that waits is their own, and what one of them says is theirs. */
    @Test
    fun whoeverStudiesFindsTheirOwn() {
        val leo = runBlocking { newProfile("Leo", child = true) }
        val a = lesson(ana, "snd.th-1", "A aula da Ana", CYCLES + 2, next = 1)
        val b = lesson(leo, "snd.th-2", "A aula do Leo", CYCLES + 2, next = 1)
        runBlocking { kit.settings.setCurrentProfile(ana.id) }
        val from = System.nanoTime()
        ui.show { Shell() }
        repeat(CYCLES) { i ->
            val (own, other, next) = if (i % 2 == 0) Triple("A aula da Ana", "A aula do Leo", "Leo") else Triple("A aula do Leo", "A aula da Ana", "Ana")
            finger.wait(hasText(own))
            assertEquals("time ${i + 1}", 0, ui.onAllNodes(hasText(other)).fetchSemanticsNodes().size)
            if (i % 5 == 0) {
                // Somebody skips a sentence and hands the phone over.
                finger.tapsTwice(button("Continuar a aula"))
                finger.tapsTwice(button("Pular"))
                finger.tapsTwice(button("Sair da aula"))
            }
            finger.tapsTwice(button("Perfil e opções"))
            finger.tapsTwice(hasText(next) and hasClickAction())
            finger.wait(hasText("Apagar o perfil de $next", substring = true))
            finger.tapsTwice(button("Voltar"))
        }
        runBlocking {
            ui.waitUntil(20_000) { runBlocking { kit.dao.openSittings().isEmpty() } }
            val skipped = (0 until CYCLES step 5).partition { it % 2 == 0 }.let { it.first.size to it.second.size }
            assertEquals(skipped, kit.dao.module(a.id)!!.nextStep - 1 to kit.dao.module(b.id)!!.nextStep - 1)
            assertEquals("nothing was said", 0, kit.dao.allEvidence(ana.id).size + kit.dao.allEvidence(leo.id).size)
        }
        finger.told("two learners", from)
    }

    /** Four questions, each answered with two taps on the same place: one learner, and no question that nobody saw. */
    @Test
    fun aLearnerIsMadeOnce() {
        ui.show { Shell() }
        finger.tapsTwice(button("Perfil e opções"))
        val times = maxOf(1, CYCLES / 10)
        repeat(times) { i ->
            finger.tapsTwice(hasText("Novo") and hasClickAction())
            finger.wait(hasSetTextAction())
            ui.onNode(hasSetTextAction()).performTextInput("Bia$i")
            finger.tapsTwice(button("Continuar"))
            finger.wait(hasText("você é…", substring = true))
            finger.tapsTwice(button("Continuar"))
            finger.wait(hasText("seu inglês", substring = true))
            finger.tapsTwice(button("Continuar"))
            finger.wait(hasText("gosta de falar", substring = true))
            // The options have looked at the files again, and there are none here.
            everythingIsHere()
            finger.tapsTwice(button("Pronto"))
            finger.wait(hasText("Bia$i"))
            val here = runBlocking { kit.dao.profiles().first() }
            assertEquals("time ${i + 1}", listOf("Ana", "Bia$i"), here.map { it.name })
            // And goes again, or the row of faces would leave the screen.
            runBlocking { kit.settings.setCurrentProfile(ana.id); kit.dao.deleteProfile(here.last().id) }
            finger.wait(hasText("Ana"))
            finger.tapsTwice(button("Perfil e opções"))
        }
        println("CYCLES a new learner: $times times, one each")
    }

    /** A phone that is busy hands over both taps before it draws the next picture: found on the virtual phone, which is slow. */
    @Test
    fun bothTapsBeforeTheNextPicture() {
        runBlocking { kit.dao.deleteProfile(ana.id); kit.settings.setCurrentProfile(0) }
        ui.show { Shell() }
        finger.wait(hasSetTextAction())
        ui.onNode(hasSetTextAction()).performTextInput("Bia")
        fun both(text: String) {
            ui.mainClock.advanceTimeBy(500)
            ui.waitForIdle()
            val tap = ui.onNode(button(text)).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
            ui.runOnUiThread { tap(); tap() }
            ui.waitForIdle()
        }
        for (next in listOf("você é…", "seu inglês", "gosta de falar")) {
            both("Continuar")
            finger.wait(hasText(next, substring = true))
        }
        both("Pronto")
        finger.wait(hasText("falando hoje", substring = true))
        assertEquals(listOf("Bia"), runBlocking { kit.dao.profiles().first() }.map { it.name })
    }

    /** The battery, the system or somebody in a hurry: at any moment of a lesson the app is gone, and another one begins. */
    @Test
    fun aPhoneThatDies() = runBlocking {
        val r = Random(8)
        // One after the other: what is finished makes room for the next.
        var m = lesson(ana, "snd.th-0", "O TH de “think”", 10)
        var said = 0
        var points = 0
        var lessons = 0
        fun answers(n: Int) = List(n) { Evidence("snd.th", 1.0, 0.5, Setting.READING, System.currentTimeMillis(), said = "word$it") }
        repeat(CYCLES) { i ->
            val began = 1000L + i
            val at = kit.study.lessonAt(ana, m.id)!!.second
            val written = r.nextInt(0, minOf(4, m.steps.size - at) + 1)
            for (n in 1..written) kit.study.keepLesson(ana, m, began, LessonDraft(at + n, answers(n), List(n) { 80 }, n * 1000L, atMillis = System.currentTimeMillis()))
            val another = Study(kit.dao, kit.settings, kit.knowledge, kit.recordings, { work -> work() })
            when (if (at + written == m.steps.size) 3 else r.nextInt(3)) {
                0 -> another.settleAll()
                1 -> kit.study.leaveLesson(ana, m, began)
                2 -> kit.scope.launch(start = CoroutineStart.UNDISPATCHED) { kit.study.leaveLesson(ana, m, began) }.also { another.lessonAt(ana, m.id); it.join() }
                else -> {
                    points += kit.study.finishLesson(ana, m, answers(written), List(written) { 80 }, written * 1000L, emptySet(), began)
                    lessons++
                    another.settleAll()
                }
            }
            said += written
            assertEquals("time ${i + 1}: every answer counts, and once", said, kit.dao.allEvidence(ana.id).size)
            assertEquals("time ${i + 1}: it goes on from there", (at + written) % m.steps.size, kit.dao.module(m.id)!!.nextStep)
            if (at + written == m.steps.size) m = lesson(ana, "snd.th-${i + 1}", "O TH de “think”", 10)
        }
        assertEquals(Triple(points, said * 1000L, lessons), kit.dao.daysNow(ana.id).let { d -> Triple(d.sumOf { it.xp }, d.sumOf { it.speakingMs }, d.sumOf { it.lessons }) })
        assertEquals(lessons, kit.dao.allSessions(ana.id).size)
        println("CYCLES a phone that dies: $CYCLES times, $said answers and $lessons lessons, each counted once")
    }

    @Test
    fun aCopyIsSavedAndRestored() = runBlocking {
        pretendCall(ana, "culture-clube-do-livro", "isla", "What's it about?" to Said("It is about a man who lives on the moon", 85))
        lesson(ana, "snd.th-1", "O TH de “think”", 6, next = 2)
        kit.dao.insertReviews(bank.take(5).map { ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = it.english, due = 1) })
        suspend fun all(p: Profile) = listOf(kit.dao.allEvidence(p.id).size, kit.dao.allReviews(p.id).size, kit.dao.allSessions(p.id).size, kit.dao.allModules(p.id).size, kit.dao.daysNow(p.id).sumOf { it.xp })
        val was = all(ana)
        repeat(CYCLES) { i ->
            val copy = kit.dao.profileNow(kit.backup.restore(kit.backup.save(ana)))!!
            assertEquals("time ${i + 1}", was, all(copy))
            assertEquals(kit.study.nextUp(ana, System.currentTimeMillis()).first().size, kit.study.nextUp(copy, System.currentTimeMillis()).first().size)
            kit.dao.deleteProfile(copy.id)
            assertEquals("the original stays as it is", was, all(ana))
        }
        println("CYCLES a copy: $CYCLES times saved, restored and deleted, $was each time")
    }
}

/** The same for a call: taken, and left while it still rings. */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class CallCyclesTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>(StandardTestDispatcher())

    @Test
    fun aCallIsTakenAndLeft() {
        allowMicrophone()
        World.enter()
        everythingIsHere()
        val ana = runBlocking { newProfile() }
        // A face that moves asks for the next picture for ever.
        Settings.Global.putFloat(ui.activity.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val finger = NervousFinger(ui)
        val from = System.nanoTime()
        ui.show { Shell() }
        repeat(CYCLES) { i ->
            try {
                finger.tapsTwice(button("Atender"))
                finger.wait(hasText("Chamando", substring = true))
                finger.tapsTwice(button("Desligar"))
                finger.wait(hasText("falando hoje", substring = true))
            } catch (e: AssertionError) {
                throw AssertionError("time ${i + 1}: ${e.message} ${World.notes()}", e)
            }
        }
        ui.waitUntil(30_000) { ui.waitForIdle(); kit.calling.value == 0L }
        runBlocking {
            assertEquals("a call that nobody took part in is nowhere", 0, kit.study.interrupted(ana).size)
            assertEquals(0, kit.dao.allSessions(ana.id).size)
            assertEquals(0, kit.dao.daysNow(ana.id).sumOf { it.xp + it.calls })
        }
        finger.told("a call", from)
    }
}
