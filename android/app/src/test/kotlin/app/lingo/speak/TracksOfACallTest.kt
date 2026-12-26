package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.PlanItem
import app.lingo.core.learning.Setting
import app.lingo.core.learning.Skills
import app.lingo.core.learning.SoundDiagnosis
import app.lingo.core.speech.Phone
import app.lingo.core.speech.ReadAsWritten
import app.lingo.core.speech.SoundVerdict
import app.lingo.core.speech.SpeechAssessment
import app.lingo.core.speech.Touch
import app.lingo.core.speech.WordResult
import app.lingo.speak.data.EvidenceRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Study
import app.lingo.speak.talk.Booth
import app.lingo.speak.ui.Report
import app.lingo.speak.ui.ReportScreen
import app.lingo.speak.ui.WordDetail
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What stays of a whole call or a lesson (P1-05): an "um", a stop, and words that nobody was sure of leave no debt, nothing to review and no lesson. */
@RunWith(RobolectricTestRunner::class)
class TracksOfACallTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile
    private val four = listOf("I bought a red cup at the market yesterday morning.", "My friend found a small cat in the old garden.", "She kept the gift at home for her little sister.", "We slept a lot last night because it was cold.")
    private val cut = setOf("cup", "found", "kept", "gift", "slept", "last")

    @Before
    fun someone() {
        ana = runBlocking { newProfile() }
    }

    private fun call(vararg said: Said): Long = runBlocking { pretendCall(ana, kit.knowledge.situations.situations.first().id, "olivia", *said.map { "And then?" to it }.toTypedArray()) }
    private fun evidence(call: Long): List<EvidenceRow> = runBlocking { kit.dao.evidenceOf(call) }
    private fun waiting() = runBlocking { kit.dao.openModulesNow(ana.id).map { it.skillId } }

    /** Its marks stand in the report and are counted nowhere: that is said, until the learner has put the words right. */
    @Test
    fun theReportSaysWhatDoesNotCount() {
        val id = call(Said(four[0], 90, sure = .55f), Said(four[1], 90, sure = .93f))
        fun note() = ui.onAllNodes(hasText("Não entendi bem esta fala", substring = true)).fetchSemanticsNodes().size
        ui.show { ReportScreen(ana, Report(id), rememberNavController()) }
        ui.waitFor("Não entendi bem esta fala")
        assertEquals("of two only the one that was not clear", 1, note())
        ui.onNode(hasText("Não entendi bem esta fala", substring = true)).performScrollTo()
        ui.shot("relatorio-fala-que-nao-conta")
        runBlocking { kit.study.putRight(id, 1, four[0]) }
        ui.waitUntil(20_000) { note() == 0 }
    }

    /** Of the sounds that seem wrong in a sentence the ears were not sure of, two in three belong to words that nobody said (P1-01). */
    @Test
    fun wordsThatNobodyWasSureOfTeachNothing() {
        fun said(sure: Float) = four.map { Said(it, 40, cut, sure = sure) }.toTypedArray()
        val doubtful = call(*said(.55f))
        assertEquals("nothing is learned about her", emptyList<EvidenceRow>(), evidence(doubtful))
        assertEquals("nothing comes back tomorrow", 0, runBlocking { kit.dao.allReviews(ana.id).size })
        assertEquals("no lesson was made of it", emptyList<String>(), waiting())
        runBlocking { kit.dao.session(doubtful)!! }.let { assertNull("and no mark", it.pronunciation) }

        // The very same sounds, when the words were clear.
        val clear = call(*said(.93f))
        assertTrue(evidence(clear).any { it.skillId == "snd.final_cons" && it.outcome < .5 })
        assertNotNull(runBlocking { kit.dao.session(clear)!!.pronunciation })

        // She says which words they were: now they are hers, and count.
        runBlocking {
            kit.study.putRight(doubtful, 1, four[0])
            kit.study.saveJudgement(doubtful, 1, assessed(kit, four[0], 40, cut), GrammarResult(four[0], four[0], emptyList()))
            kit.study.recount(ana, doubtful)
        }
        assertTrue(evidence(doubtful).any { it.outcome < .5 })
    }

    @Test
    fun anOwnSentenceComesBackWithoutItsUm() {
        val meant = "My friend found a small cat."
        val id = call(Said("Um, my friend, my friend found a small cat.", 90, setOf("found"), grammar = GrammarResult(meant, meant, emptyList()), alone = emptySet()))
        val sentences = evidence(id).mapNotNull { it.sentence }.toSet()
        assertEquals(setOf(meant), sentences)
    }

    /** Eight calls in which somebody stops: to look for a word, or before a new idea. The joining is not what is missing there, nor is she slow. */
    @Test
    fun whoeverStopsToThinkOwesNothing() {
        fun talk(stops: Map<Int, Int>) = runBlocking {
            val s = kit.study.call(ana, kit.knowledge.situations.situations.first(), "olivia")
            val id = kit.study.startCall(ana, s)
            four.forEachIndexed { i, text ->
                val a = assessed(kit, text)
                val heard = a.copy(words = a.words.mapIndexed { k, w -> w.copy(pauseBeforeMs = stops[k] ?: 0, touch = if (k == 0) null else if (k in stops) Touch.APART else Touch.JOINED) })
                kit.study.addTurn(id, 2 * i, false, "And then?")
                kit.study.addTurn(id, 2 * i + 1, true, text, FloatArray(16_000), sure = .95)
                kit.study.saveJudgement(id, 2 * i + 1, heard, GrammarResult(text, text, emptyList()))
            }
            kit.study.finishCall(ana, id, s.situation.goals.map { false })
            id
        }
        repeat(8) { talk(mapOf(4 to 700)) }
        val owed = runBlocking { kit.dao.allEvidence(ana.id) }.filter { it.outcome < 1 }
        assertEquals(emptyList<String>(), owed.map { "${it.skillId}: ${it.sentence}" })
        assertEquals(emptyList<String>(), waiting())
        // Whoever stops after every word does not join them: that is still seen.
        val id = talk((1..12).associateWith { 400 })
        assertTrue(evidence(id).any { it.skillId == "mel.link" && it.outcome < .5 })
    }

    /** "Have" and "with" lose their last sound in the mouth of everybody who talks. Neither the report nor the evidence hears of it; read aloud in a lesson they do. */
    @Test
    fun littleWordsOfATalkAreJudgedOnlyWhereTheJudgeIsSure() = runBlocking {
        val text = "We have a small dog with us."
        val blurred = assessed(kit, text, 60, setOf("have", "with", "dog")).let { a -> a.copy(words = a.words.map { w -> w.copy(sounds = w.sounds.map { it.copy(certain = false) }) }) }
        fun told(a: SpeechAssessment?) = (a as SpeechAssessment.Assessed).words.filter { SoundDiagnosis.issues(it).isNotEmpty() }.map { it.word.lowercase() }
        assertEquals(listOf("have", "dog", "with"), told(blurred))
        val s = kit.study.call(ana, kit.knowledge.situations.situations.first(), "olivia")
        val id = kit.study.startCall(ana, s)
        kit.study.addTurn(id, 0, false, "And then?")
        kit.study.addTurn(id, 1, true, text, FloatArray(16_000), sure = .95)
        kit.study.saveJudgement(id, 1, blurred, GrammarResult(text, text, emptyList()))
        assertEquals(listOf("dog"), told(Study.run { kit.dao.turns(id).single { it.position == 1 }.speech() }))
        kit.study.finishCall(ana, id, s.situation.goals.map { false })
        assertEquals("only of the dog", 1, evidence(id).count { it.outcome < .5 && it.skillId.startsWith("snd.") })
        assertEquals("an answer in their own words is talk", listOf("dog"), told(kit.knowledge.inTalk(blurred)))
    }

    /** Whoever taps on "have" in the report reads that it was not judged, and not that the app does not know the word. */
    @Test
    fun aWordThatWasNotJudgedIsNotUnknown() {
        val a = kit.knowledge.inTalk(assessed(kit, "We have a zorb.", 60, setOf("have")).let { a -> a.copy(words = a.words.map { w -> w.copy(sounds = w.sounds.map { it.copy(certain = false) }) }) }) as SpeechAssessment.Assessed
        fun word(w: String) = a.words.single { it.word.lowercase() == w }
        assertNull(word("have").score)
        var shown by mutableStateOf(word("have"))
        ui.show { WordDetail(shown) }
        ui.onNodeWithText("Nesta palavra eu não avaliei o som.").assertExists()
        shown = word("zorb").copy(score = null, sounds = emptyList())
        ui.onNodeWithText("Não conheço essa palavra", substring = true).assertExists()
    }

    /** "Three" with a T is another word, and that is told first; "think" with one is an accent, and is called that (docs/android-next/pos-0.5/erros-de-brasileiros.md). */
    @Test
    fun whatIsHeardInsteadIsToldWithTheWord() {
        fun with(w: String, sound: Phone, heard: Phone): WordResult = (assessed(kit, "We $w about it.", 60)).words.single { it.word == w }
            .let { x -> x.copy(sounds = x.sounds.map { if (it.phone == sound) it.copy(verdict = SoundVerdict.WRONG, certain = true, heardAs = heard) else it }) }
        var shown by mutableStateOf(with("three", Phone.TH, Phone.T))
        ui.show { WordDetail(shown, another = { kit.knowledge.another.of(shown, it) }) }
        ui.onNodeWithText("Quem ouve entende “tree”.").assertExists()
        shown = with("think", Phone.TH, Phone.T)
        ui.onNodeWithText("É sotaque: quem ouve entende.").assertExists()
        ui.onNodeWithText("Quem ouve entende “", substring = true).assertDoesNotExist()
        shown = with("red", Phone.R, Phone.HH)
        ui.onNodeWithText("Quem ouve entende “head”.").assertExists()
        shown = with("really", Phone.R, Phone.HH)
        assertEquals("no other word, and no accent either", 0, ui.onAllNodes(hasText("Quem ouve", substring = true)).fetchSemanticsNodes().size + ui.onAllNodes(hasText("É sotaque", substring = true)).fetchSemanticsNodes().size)
    }

    /** "Walk" with its L: every sound of it may be good, and the word did not come out well. */
    @Test
    fun aWordThatWasReadLetterByLetterSaysSo() {
        val walk = assessed(kit, "We walk to work.", 70).words.single { it.word == "walk" }
        var shown by mutableStateOf(walk.copy(readAs = ReadAsWritten("l", Phone.L, true)))
        ui.show { WordDetail(shown) }
        ui.onNodeWithText("“walk” saiu como se escreve.").assertExists()
        ui.onNodeWithText("O L de “walk” não se fala.").assertExists()
        ui.onNodeWithText("Saiu bem.").assertDoesNotExist()
        shown = walk.copy(readAs = ReadAsWritten("l", Phone.L, false))
        ui.onNodeWithText("“walk” pode ter saído como se escreve.").assertExists()
        shown = walk.copy(readWell = true)
        ui.onNodeWithText("Saiu bem.").assertExists()
    }

    /** Neither the strong syllable nor a letter that is only on paper is judged, so no slip asks for them: their lessons are in the plan all the same, in turns. */
    @Test
    fun theStrongSyllableIsOfferedThoughNobodyHearsIt() = runBlocking {
        fun planned() = runBlocking { kit.study.plan(ana) }.filterIsInstance<PlanItem.Lesson>().map { it.skill.id }
        assertEquals("the first call comes first", emptyList<String>(), planned())
        call(Said(four[0], 95), Said(four[1], 95))
        assertEquals(listOf("mel.stress"), planned())
        val m = kit.study.lesson(ana, Skills["mel.stress"]!!)
        assertTrue(m.reason, "O app não avalia a sua" in m.reason)
        fun done(id: String) = runBlocking { kit.dao.upsert(kit.dao.module(id)!!.copy(doneAt = System.currentTimeMillis())) }
        done(m.id)
        assertEquals("it was done, and the other one is due", listOf("snd.letters"), planned())
        done(kit.study.lesson(ana, Skills["snd.letters"]!!).id)
        assertEquals("both were done this week", emptyList<String>(), planned())
    }

    /** The same in a lesson, where somebody answers in their own words. */
    @Test
    fun aFreeAnswerThatNobodyUnderstoodTeachesNothing() {
        fun answer(sure: Float): List<Evidence> = runBlocking {
            kit.senses = PretendSenses(kit, Said(four[0], 40, cut, sure = sure))
            val booth = Booth(kit, ana)
            try {
                val t = booth.take(null)!!
                assertTrue("it is still shown", t.assessed is SpeechAssessment.Assessed && t.heard == four[0])
                booth.evidence(t, Setting.CONVERSATION)
            } finally {
                booth.close()
            }
        }
        assertEquals(emptyList<Evidence>(), answer(.5f))
        assertTrue(answer(.95f).any { it.outcome < .5 })
    }
}
