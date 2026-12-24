package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.navigation.compose.rememberNavController
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.speech.SpeechAssessment
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Study.Companion.notes
import app.lingo.speak.talk.Senses
import app.lingo.speak.ui.Report
import app.lingo.speak.ui.ReportScreen
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** After hanging up: the report opens at once, the marks come in one by one, and nothing is counted twice. */
@RunWith(RobolectricTestRunner::class)
class DeskTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile
    private val talk = listOf(
        "I read a book about a man who lives alone on the moon and talks to his plants every day",
        "I liked the man because he never gave up and he made me laugh a lot of times",
        "I think everybody in this room should read it at least once in their life",
    )

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    /** Judges that wait at [stop] until they are told to go on. */
    private class Judges(private val stop: String? = null, private val fail: String? = null) : Senses by PretendSenses(kit) {
        val go = CompletableDeferred<Unit>()
        override suspend fun check(sentence: String) = GrammarResult(sentence, sentence, emptyList())
        override suspend fun judge(text: String, pcm: FloatArray, who: Profile): SpeechAssessment {
            if (text == stop) go.await()
            check(text != fail) { "nobody could judge this one" }
            return assessed(kit, text, 84)
        }
    }

    /** What a call leaves behind when somebody hangs up. */
    private suspend fun hungUp(): Long {
        val s = kit.study.call(ana, kit.knowledge.situations["culture-clube-do-livro"]!!, "isla")
        val id = kit.study.startCall(ana, s)
        talk.forEachIndexed { i, t ->
            kit.study.addTurn(id, 2 * i, false, "And what else?")
            kit.study.addTurn(id, 2 * i + 1, true, t, FloatArray(16_000 * 6))
        }
        return id
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }
    private fun files(id: Long) = kit.recordings.listFiles().orEmpty().filter { it.name.startsWith("$id-") }

    @Test
    fun theReportOpensBeforeTheMarks() {
        val judges = Judges(stop = talk[1])
        kit.senses = judges
        val id = runBlocking { hungUp() }
        val work = kit.desk.take(ana, id, listOf(true, false, true))
        ui.show { ReportScreen(ana, Report(id, fresh = true), rememberNavController()) }

        // One sentence was judged; the others can be read already, and so can the goals.
        wait("1 de 3 falas avaliadas")
        assertTrue(seen("moon") && seen("he never gave up") && seen("3 falas suas em 18 s"))
        assertEquals(2, ui.onAllNodes(hasContentDescription("feito")).fetchSemanticsNodes().size)
        assertTrue("no marks yet", !seen("Pronúncia") && !seen("pontos"))
        assertEquals("nobody offers to rescue a call that is being judged", null, runBlocking { kit.study.interrupted(ana, kit.desk.open.value) })
        ui.shot("relatorio-chegando")

        judges.go.complete(Unit)
        wait("Pronúncia")
        runBlocking { work.join() }
        assertTrue(!seen("falas avaliadas"))
        assertEquals(emptySet<Long>(), kit.desk.open.value)
        assertEquals("the recordings stay", 3, files(id).size)
    }

    @Test
    fun aCallIsClosedOnce() = runBlocking {
        kit.senses = Judges()
        val id = hungUp()
        kit.desk.take(ana, id, listOf(true, true, true)).join()
        val points = kit.dao.daysNow(ana.id).single()
        val evidence = kit.dao.allEvidence(ana.id).size
        assertTrue(points.xp > 0 && evidence > 0)
        // The first screen, the report and a second hanging up may all ask for it.
        kit.desk.take(ana, id).join()
        kit.study.finishCall(ana, id, listOf(true, true, true))
        assertEquals(points, kit.dao.daysNow(ana.id).single())
        assertEquals(evidence, kit.dao.allEvidence(ana.id).size)
    }

    @Test
    fun aCallCutOffIsFinishedFromItsFiles() = runBlocking {
        kit.senses = Judges(fail = talk[2])
        val id = hungUp()
        // Nobody followed the goals to the end: the sentences are read again.
        kit.desk.take(ana, id).join()
        val s = kit.dao.session(id)!!
        assertTrue(s.endedAt > 0 && s.overall != null)
        assertEquals(3, s.notes().goals.size)
        val marks = kit.dao.turns(id).filter { it.byLearner }
        assertEquals("one that fails does not take the others with it", 2, marks.count { it.assessmentJson != null })
        assertNull(marks.last().assessmentJson)
    }

    /** The profile is deleted, or somebody else picks up the phone, while the marks are coming. */
    @Test
    fun nobodyIsLeftToGetTheMarks() = runBlocking {
        val judges = Judges(stop = talk[1])
        kit.senses = judges
        val id = hungUp()
        val leo = newProfile("Leo")
        val work = kit.desk.take(ana, id, listOf(true, false, false))
        kit.dao.deleteProfile(ana.id)
        judges.go.complete(Unit)
        work.join()
        assertNull(kit.dao.session(id))
        assertEquals(emptySet<Long>(), kit.desk.open.value)
        assertTrue("nothing of it lands on somebody else", kit.dao.allEvidence(leo.id).isEmpty() && kit.dao.daysNow(leo.id).isEmpty())
    }

    @Test
    fun aCallThatEndedForLackOfMemorySaysSo() {
        kit.senses = Judges()
        val id = runBlocking { hungUp() }
        runBlocking { kit.desk.take(ana, id, listOf(true, false, false), ended = "O celular ficou sem memória livre.").join() }
        ui.show { ReportScreen(ana, Report(id, fresh = true), rememberNavController()) }
        wait("ficou sem memória livre")
        assertTrue(seen("Pronúncia"))
    }

    @Test
    fun whoKeepsNoRecordingsIsJudgedAllTheSame() = runBlocking {
        kit.settings.setKeepRecordings(false)
        try {
            kit.senses = Judges()
            val id = hungUp()
            assertEquals("needed until they are judged", 3, files(id).size)
            kit.desk.take(ana, id, listOf(false, false, false)).join()
            assertTrue(kit.dao.session(id)!!.overall != null)
            assertEquals(emptyList<File>(), files(id))
            assertTrue(kit.dao.turns(id).all { it.audio == null })
        } finally {
            kit.settings.setKeepRecordings(true)
            assertTrue(kit.settings.keepRecordings.first())
        }
    }
}
