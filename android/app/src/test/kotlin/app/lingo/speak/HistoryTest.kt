package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.navigation.compose.rememberNavController
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import app.lingo.core.grammar.GrammarIssue
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.learning.Attempt
import app.lingo.core.learning.Evidence
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Listening
import app.lingo.core.learning.Setting
import app.lingo.core.learning.Skills
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.people.People
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.speak.data.Backup
import app.lingo.speak.data.BadgeRow
import app.lingo.speak.data.CaptionMode
import app.lingo.speak.data.EvidenceRow
import app.lingo.speak.data.FactRow
import app.lingo.speak.data.LessonDraft
import app.lingo.speak.data.LingoDao
import app.lingo.speak.data.LingoDb
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.data.ReviewTask
import app.lingo.speak.data.SessionKind
import app.lingo.speak.data.Study
import app.lingo.speak.data.Study.Companion.notes
import app.lingo.speak.data.Study.Companion.scenario
import app.lingo.speak.diagnostics.BlackBox
import app.lingo.speak.ui.LessonScreen
import app.lingo.speak.ui.NEWS
import app.lingo.speak.ui.newsSince
import app.lingo.speak.ui.HomeScreen
import app.lingo.speak.ui.ProgressScreen
import app.lingo.speak.ui.Report
import app.lingo.speak.ui.ReportScreen
import app.lingo.speak.ui.TalkScreen
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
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

/** What each learner did stays whole, stays theirs, and survives a phone that is switched off at the wrong moment. */
@RunWith(RobolectricTestRunner::class)
class HistoryTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitFor(text)

    private fun lesson(vararg steps: Step, id: String = "snd.th-1") = LearningModule(id, "snd.th", "Som", "teste", emptyList(), steps.toList(), 2, 1)
    private fun evidence(outcome: Double = 1.0) = listOf(Evidence("snd.th", outcome, 0.5, Setting.READING, 5L, said = "think"))
    private suspend fun keep(m: LearningModule, dao: LingoDao = kit.dao, p: Profile = ana) = dao.upsert(ModuleRow(m.id, p.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1))

    /** 22. A lesson that cannot be written completely leaves nothing behind. */
    @Test
    fun aLessonIsWrittenWholeOrNotAtAll() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LingoDb::class.java).allowMainThreadQueries().build()
        try {
            val p = Profile(name = "Ana", isChild = false, createdAt = 1).let { it.copy(id = db.dao().insert(it)) }
            // The phone gives up at the very last thing that is written.
            val breaking = object : LingoDao by db.dao() {
                override suspend fun insertBadges(b: List<BadgeRow>) = error("no room left")
            }
            val study = Study(breaking, kit.settings, kit.knowledge, kit.recordings, { work -> db.withTransaction { work() } })
            val m = lesson(Step(StepKind.SHADOW, "I think about it.", sentenceId = 9))
            keep(m, db.dao(), p)
            assertTrue(runCatching { study.finishLesson(p, m, evidence(), listOf(90), 4000, setOf(9), 77) }.isFailure)
            assertTrue(db.dao().allEvidence(p.id).isEmpty() && db.dao().daysNow(p.id).isEmpty() && db.dao().seen(p.id).isEmpty() && db.dao().allSessions(p.id).isEmpty())
            assertEquals(0L, db.dao().module(m.id)!!.doneAt)
            assertTrue(runCatching { study.finishReviews(p, study.beginReviews(p), 3, 4000) }.isFailure)
            assertTrue(db.dao().daysNow(p.id).isEmpty())
        } finally {
            db.close()
        }
    }

    @Test
    fun oneSittingIsCountedOnce() = runBlocking {
        val m = lesson(Step(StepKind.SHADOW, "I think about it.", sentenceId = 9))
        keep(m)
        val xp = kit.study.finishLesson(ana, m, evidence(), listOf(90), 4000, setOf(9), 77)
        assertEquals(xp, kit.study.finishLesson(ana, m, evidence(), listOf(90), 4000, setOf(9), 77))
        val day = kit.dao.daysNow(ana.id).single()
        assertEquals(xp, day.xp)
        assertEquals(1, day.lessons)
        val s = kit.dao.allSessions(ana.id).single()
        assertEquals("the lesson began when it began, not when it was made", 77L, s.startedAt)
        assertEquals("what was learned knows where", s.id, kit.dao.allEvidence(ana.id).single().sessionId)
        // Another day the same lesson may be done again.
        kit.study.finishLesson(ana, m, evidence(), listOf(95), 4000, setOf(9), 99_000)
        assertEquals(2, kit.dao.daysNow(ana.id).single().lessons)

        val sitting = kit.study.beginReviews(ana)
        val points = kit.study.finishReviews(ana, sitting, 2, 1000)
        val before = kit.dao.daysNow(ana.id).single().xp
        assertEquals(points, kit.study.finishReviews(ana, sitting, 2, 1000))
        assertEquals(before, kit.dao.daysNow(ana.id).single().xp)
    }

    /** 23. Leaving in the middle keeps what was done, and the lesson goes on from there. */
    @Test
    fun aLessonGoesOnWhereItStopped() {
        kit.senses = PretendSenses(kit, Said("I think about it", 92), Said("They walk home together", 60), Said("They walk home together", 70))
        val m = lesson(
            Step(StepKind.SHADOW, "I think about it.", sentenceId = 9), Step(StepKind.SHADOW, "They walk home together.", sentenceId = 10), Step(StepKind.SHADOW, "Three thin thieves.", sentenceId = 11), id = "snd.th-23",
        )
        runBlocking { keep(m) }
        val open = androidx.compose.runtime.mutableStateOf(true)
        ui.show { if (open.value) LessonScreen(ana, m.id, rememberNavController()) }
        wait("Imite a melodia")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("Quer tentar de novo?")
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { seen("home") }
        ui.runOnIdle { open.value = false }
        ui.waitForIdle()
        ui.waitUntil(20_000) { runBlocking { kit.dao.module(m.id)!!.nextStep == 1 } }
        runBlocking {
            assertTrue("what was said counts already", kit.dao.allEvidence(ana.id).isNotEmpty())
            assertEquals(listOf(9), kit.dao.seen(ana.id))
            assertEquals("no points for half a lesson", 0, kit.dao.daysNow(ana.id).sumOf { it.xp + it.lessons })
            assertEquals(1, kit.study.lessonAt(ana, m.id)!!.second)
        }
        ui.runOnIdle { open.value = true }
        ui.waitForIdle()
        ui.waitUntil(20_000) { seen("home") }
        assertFalse("the first sentence is not asked again", seen("think"))
    }

    /** 24. Two calls were cut off: both get their report, and one that began a moment ago is no exception. */
    @Test
    fun everyInterruptedCallIsOffered() = runBlocking {
        suspend fun cut(vararg said: String): Long {
            val id = kit.study.startCall(ana, kit.study.call(ana, kit.knowledge.situations["culture-clube-do-livro"]!!, "isla"))
            said.forEachIndexed { i, t -> kit.study.addTurn(id, i, true, t) }
            return id
        }
        val a = cut("I read a book about the moon")
        val empty = cut()
        val b = cut("I liked it")
        val now = cut("I am talking right now")
        assertEquals(setOf(a, b), kit.study.interrupted(ana, setOf(now)).map { it.id }.toSet())
        assertNull("nothing was said in this one", kit.dao.session(empty))
        assertTrue(kit.dao.session(now) != null)
        assertEquals("the same turn is written once", 0L, kit.study.addTurn(a, 0, true, "I read a book about the moon"))
        assertEquals(1, kit.dao.turns(a).size)
    }

    /** 26, 27. A copy put back next to the learner it came from belongs to nobody else, down to the names inside. */
    @Test
    fun aCopyHasItsOwnNames() = runBlocking {
        val scene = Prompts.situation(Prompts.SceneDraft("Dragão", "Falar com ele.", "a cave", "a visitor", "a dragon", listOf("a", "b", "c"), listOf("fire"), "Who is there?"), 2.0, "custom-7")
        kit.study.saveScene(ana, scene)
        val m = lesson(Step(StepKind.SHADOW, "I think about it."), id = "snd.th-26")
        keep(m)
        val call = kit.study.startCall(ana, kit.study.call(ana, scene, "olivia"))
        kit.study.addTurn(call, 0, true, "It is me", FloatArray(1600))
        kit.study.finishCall(ana, call, listOf(true, false, false))
        kit.dao.session(call)!!.let { kit.dao.update(it.copy(notesJson = Study.json.encodeToString(app.lingo.speak.data.CallNotes.serializer(), it.notes().copy(newModules = listOf(m.id))))) }
        // This one is not finished: it is not copied, and neither is what was said in it.
        val open = kit.study.startCall(ana, kit.study.call(ana, scene, "olivia"))
        kit.study.addTurn(open, 0, true, "secret of today")

        val file = kit.backup.save(ana)
        assertFalse("secret of today" in java.util.zip.GZIPInputStream(file.inputStream()).readBytes().decodeToString())
        val ids = listOf(kit.backup.restore(file), kit.backup.restore(file))
        for (id in ids) {
            val module = kit.dao.allModules(id).single()
            assertNotEquals(m.id, module.id)
            assertEquals("the lesson knows its new name", module.id, kit.study.decode(module).id)
            val own = kit.dao.allScenes(id).single()
            assertEquals(own.id, kit.study.scene(own).id)
            assertNotEquals("custom-7", own.id)
            val s = kit.dao.allSessions(id).single()
            assertEquals(own.id, s.situationId)
            assertEquals(own.id, s.scenario()!!.situation.id)
            assertEquals("the report opens the lesson of the copy", listOf(module.id), s.notes().newModules)
            assertEquals(listOf("It is me"), kit.dao.turns(s.id).map { it.text })
        }
        assertEquals("the original is as it was", m.id, kit.study.decode(kit.dao.module(m.id)!!).id)
    }

    @Test
    fun aCopyThatCannotBeReadLeavesNobodyBehind() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), LingoDb::class.java).allowMainThreadQueries().build()
        try {
            val breaking = object : LingoDao by db.dao() {
                override suspend fun insertSeen(s: List<app.lingo.speak.data.SeenRow>) = error("no room left")
            }
            val file = kit.backup.save(ana)
            assertTrue(runCatching { Backup(breaking) { work -> db.withTransaction { work() } }.restore(file) }.isFailure)
            assertEquals(emptyList<Profile>(), db.dao().profiles().first())
        } finally {
            db.close()
        }
    }

    /** 28. Each learner decides about their own voice, and is asked where it matters. */
    @Test
    fun recordingsAreAChoiceOfEachLearner() {
        val leo = runBlocking { newProfile("Leo", child = true) }
        val id = runBlocking { pretendCall(ana, "culture-clube-do-livro", "isla", "What's it about?" to Said("It is about a man on the moon", 85)) }
        val other = runBlocking { pretendCall(leo, "culture-clube-do-livro", "isla", "What's it about?" to Said("It is about a dog", 85)) }
        fun files(s: Long) = kit.recordings.listFiles().orEmpty().filter { it.name.startsWith("$s-") }
        assertEquals(listOf(1, 1), listOf(files(id).size, files(other).size))
        ui.show { ReportScreen(ana, Report(id, fresh = true), rememberNavController()) }
        wait("Guardar as suas gravações?")
        ui.onNodeWithText("Não guardar").performScrollTo().performClick()
        ui.waitUntil(20_000) { files(id).isEmpty() && !seen("Guardar as suas gravações?") }
        runBlocking {
            assertFalse(kit.settings.keepRecordings(ana.id).first())
            assertTrue("nobody asked Leo yet", kit.settings.keepRecordings(leo.id).first() && !kit.settings.askedToKeep(leo.id).first())
            assertEquals(1, files(other).size)
        }
    }

    /** Recordings leave the phone by themselves after thirty days. What was learned from them stays. */
    @Test
    fun recordingsLeaveAfterThirtyDays() {
        val id = runBlocking { pretendCall(ana, "culture-clube-do-livro", "isla", "What's it about?" to Said("It is about a man on the moon", 85)) }
        val began = runBlocking { kit.dao.session(id)!!.startedAt }
        fun files() = kit.recordings.listFiles().orEmpty().filter { it.name.startsWith("$id-") }
        fun after(days: Double) = runBlocking { Study(kit.dao, kit.settings, kit.knowledge, kit.recordings, { it() }) { began + (days * 86_400_000).toLong() }.tidy() }
        val before = runBlocking { kit.dao.turns(id) to kit.dao.evidenceOf(id).size }
        after(29.9)
        assertEquals(1, files().size)
        after(30.1)
        assertEquals("the sound is gone", 0, files().size)
        val now = runBlocking { kit.dao.turns(id) to kit.dao.evidenceOf(id).size }
        assertTrue(now.first.all { it.audio == null })
        assertEquals("the words and their marks stay", before.first.map { it.text to it.assessmentJson }, now.first.map { it.text to it.assessmentJson })
        assertEquals(before.second, now.second)
    }

    /** 29. Tom knows what Tom was told, and what friends heard together they all know. */
    @Test
    fun peopleKnowWhatTheyWereTold() = runBlocking {
        kit.dao.insertFacts(listOf(FactRow(profileId = ana.id, personId = "tom", text = "has a dog called Max", atMillis = 1), FactRow(profileId = ana.id, personId = "olivia+marcus", text = "works at night", atMillis = 2)))
        assertEquals(listOf("has a dog called Max"), kit.study.known(ana, listOf(People["tom"])))
        assertEquals(listOf("works at night"), kit.study.known(ana, listOf(People["marcus"])))
        assertEquals(emptyList<String>(), kit.study.known(ana, listOf(People["grace"])))
        assertEquals(2, kit.study.known(ana, listOf(People["olivia"], People["tom"])).size)
        val scene = kit.study.ownCall(ana, kit.knowledge.situations["culture-clube-do-livro"]!!, 2)
        val id = kit.study.startCall(ana, scene)
        kit.study.addTurn(id, 1, true, "I read about a man who plays the guitar, and I play the guitar too.")
        // The model may write down what nobody said: that is not remembered.
        kit.study.addReview(ana, id, Prompts.CallReview(memories = listOf("plays the guitar", "has three children")))
        assertEquals(scene.cast.map { it.id }, kit.dao.allFacts(ana.id).single { it.text == "plays the guitar" }.heardBy)
        assertTrue(kit.dao.allFacts(ana.id).none { "children" in it.text })
    }

    /** 30. What is written down for repairs never says what somebody said or is called. */
    @Test
    fun theRecordOfTheAppKeepsSecrets() = runBlocking {
        val said = "My neighbour Zuleica painted her submarine purple"
        val bia = newProfile("Xantipa")
        kit.senses = PretendSenses(kit, Said(said, 80))
        val s = kit.study.call(bia, kit.knowledge.situations["culture-clube-do-livro"]!!, "isla")
        val id = kit.study.startCall(bia, s)
        kit.study.addTurn(id, 0, false, "And your neighbour?")
        kit.study.addTurn(id, 1, true, said, FloatArray(16_000))
        // Judges that fail quote what they were given.
        kit.senses = object : app.lingo.speak.talk.Senses by kit.senses {
            override suspend fun check(sentence: String): GrammarResult = Json.decodeFromString(GrammarResult.serializer(), "{\"original\": \"$sentence\", oops")
            override suspend fun judge(text: String, pcm: FloatArray, who: Profile) = Json.decodeFromString(app.lingo.core.speech.SpeechAssessment.serializer(), "{\"text\": \"$text\", oops")
        }
        kit.desk.take(bia, id, listOf(true, false, false)).join()
        val written = BlackBox.report(kit.app, "Arquivos: ears ready").readText()
        assertTrue("the failure itself is there", "gramática" in written)
        for (secret in listOf("Zuleica", "submarine", "purple", "Xantipa", "And your neighbour")) assertFalse(secret, secret in written)
    }

    /** 142. Sentences that 0.2.1 corrected only in part are read again, once. */
    @Test
    fun oldReviewsAreReadAgain() = runBlocking {
        fun review(text: String, kind: ReviewKind = ReviewKind.FIX) = ReviewRow(profileId = ana.id, kind = kind, text = text, said = "x", due = 1)
        kit.dao.insertReviews(listOf(review("She work here since two years."), review("I went home early."), review("work", ReviewKind.USE)))
        var asked = 0
        suspend fun mend() = kit.study.mendOldFixes(ana) { t ->
            asked++
            if ("since" in t) GrammarResult(t, "She has worked here for two years.", listOf(GrammarIssue("grm.perfect", "work", "has worked", 1, 2))) else GrammarResult(t, t, emptyList())
        }
        mend()
        assertEquals(setOf("She has worked here for two years.", "I went home early.", "work"), kit.dao.allReviews(ana.id).map { it.text }.toSet())
        assertEquals(2, asked)
        mend()
        assertEquals("once is enough", 2, asked)
    }

    /** Reviews left in the middle leave no empty line in the history. */
    @Test
    fun reviewsBelongToTheirSitting() = runBlocking {
        kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.FIX, text = "I went home early.", said = "I go home early", skillId = "grm.past", due = 1)))
        val task = ReviewTask(kit.dao.allReviews(ana.id).single(), "I went home early.", null, null)
        val left = kit.study.beginReviews(ana)
        val sitting = kit.study.beginReviews(ana)
        assertNull(kit.dao.session(left))
        kit.study.reviewed(ana, task, Attempt.Scored(88), assessed(kit, "I went home early"), sitting)
        assertTrue(kit.dao.allEvidence(ana.id).isNotEmpty() && kit.dao.allEvidence(ana.id).all { it.sessionId == sitting })
        assertEquals("not in the history until it is finished", 0, kit.dao.sessions(ana.id, 10).first().size)
        kit.study.finishReviews(ana, sitting, 1, 1000)
        assertEquals(SessionKind.REVIEW, kit.dao.sessions(ana.id, 10).first().single().kind)
        assertTrue(Skills["grm.past"] != null)
    }

    /** 90. The week is told from what was really said, and what came back can be trained from there. */
    @Test
    fun theWeekTellsWhatGotBetterAndWhatCameBack() {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        fun row(skill: String, ago: Int, outcome: Double, said: String, better: String? = null, sentence: String? = null) = EvidenceRow(profileId = ana.id, sessionId = null, skillId = skill, outcome = outcome, weight = 0.9, setting = Setting.CONVERSATION, atMillis = now - ago * day - 5_000, said = said, better = better, sentence = sentence)
        runBlocking {
            kit.dao.insertEvidence(List(8) { row("snd.th", 12, 0.0, "think") } + List(4) { row("snd.th", 1, 1.0, "think", sentence = "I think it is late.") } + List(4) { row("snd.th", 3, 1.0, "think") })
            kit.dao.insertEvidence(List(2) { row("grm.article", 1, 0.0, "I am teacher", "I am a teacher") } + List(2) { row("grm.article", 4, 0.0, "I have car", "I have a car") })
        }
        ui.show { ProgressScreen(ana, rememberNavController()) }
        wait("Melhorou: ${Skills["snd.th"]!!.title}")
        assertTrue(seen("de cada 10 vezes") && seen("I think it is late."))
        assertTrue(seen("Voltou: ${Skills["grm.article"]!!.title}") && seen("I am a teacher") && seen("Treinar agora"))
        ui.onNodeWithText("Treinar agora").performScrollTo()
        ui.shot("semana")
    }

    /** 86 and 87. From the report the same scene goes on: with the roles turned around, or with a surprise. */
    @Test
    fun theSceneGoesOnFromTheReport() {
        val cafe = kit.knowledge.situations.situations.first { it.title == "No café" }
        val id = runBlocking {
            val id = kit.study.startCall(ana, Scenario(cafe, "olivia", opener = "Hi!"))
            kit.study.addTurn(id, 0, false, "Hi! What can I get for you?")
            kit.study.addTurn(id, 1, true, "I would like a coffee, please.")
            kit.study.finishCall(ana, id, listOf(true, false, false))
            id
        }
        ui.show { ReportScreen(ana, Report(id), rememberNavController()) }
        wait("Trocar os papéis: Você é o barista")
        wait("De novo, com uma surpresa")
        ui.onNodeWithText("De novo, com uma surpresa").performScrollTo()
        ui.shot("cena-de-outro-jeito")
        // Between friends there is no counter to stand behind, but there is always something unexpected.
        assertNull(kit.study.otherSide(ana, Scenario(kit.knowledge.situations.situations.first { it.title == "Colocando o papo em dia" }, "olivia", opener = "Hi!")))
    }

    /** 78. The next suggestions know where the difficulty showed up. */
    @Test
    fun theNextCallsKnowWhereItWentWrong() = runBlocking {
        val cafe = kit.knowledge.situations.situations.first { it.title == "No café" }
        assertTrue(kit.study.player(ana).slippedIn.isEmpty())
        val cut = "I think that the third thing on the menu is the best one for me and for my brother, who thinks about cake all day long."
        repeat(2) { pretendCall(ana, cafe.id, "olivia", "What can I get for you?" to Said(cut, 80, cut = setOf("think", "third", "thing", "thinks"))) }
        val p = kit.study.player(ana)
        assertEquals(kit.study.needs(ana).first().skill.id, p.weakSkills.first())
        assertEquals(setOf(cafe.domain), p.slippedIn)
    }

    /** 82. The report tells how the ear did, and offers one small change that whoever studies may take or leave. */
    @Test
    fun theEarIsTrainedOneStepAtATime() {
        val cafe = kit.knowledge.situations.situations.first { it.title == "No café" }
        suspend fun call(again: Int): Long {
            val id = kit.study.startCall(ana, Scenario(cafe, "olivia", opener = "Hi!"))
            kit.study.addTurn(id, 0, false, "Hi! What can I get for you?")
            kit.study.addTurn(id, 1, true, "I would like a coffee, please.", FloatArray(16_000))
            kit.study.hungUp(id, listOf(true, false, false), null, Listening(Listening.Captions.LIVE, Noise.SOFT, 1f, 8, again, again))
            kit.study.finishCall(ana, id, listOf(true, false, false))
            return id
        }
        val first = runBlocking { call(0) }
        assertNull("one good call may be luck", runBlocking { kit.study.earTraining(ana, first) })
        val second = runBlocking { call(0) }
        assertNull("yesterday's report does not decide about tomorrow", runBlocking { kit.study.earTraining(ana, first) })
        ui.show { ReportScreen(ana, Report(second), rememberNavController()) }
        wait("Você acompanhou 8 falas sem pedir para repetir.")
        wait("tente ouvir primeiro")
        ui.onNodeWithText("Quero tentar").performScrollTo()
        ui.shot("seu-ouvido")
        ui.onNodeWithText("Quero tentar").performClick()
        wait("Combinado")
        ui.waitUntil(20_000) { runBlocking { kit.settings.captions(ana.id).first() } == CaptionMode.AFTER }
        // A hard call: what helped is told, and the next one may be easier.
        val third = runBlocking { call(4) }
        assertFalse(runBlocking { kit.study.earTraining(ana, third) }!!.harder)
    }

    /** 70. Without the language model a wish in Portuguese still finds something to play. */
    @Test
    fun aWishFindsAScene() {
        ui.show { TalkScreen(ana, rememberNavController()) }
        wait("Em grupo")
        // Each part of the page is there once, in whatever order they came in.
        val parts = listOf("Quem você quer ouvir?", "Crie a sua cena", "Situações")
        val seen = (0..5).map { i ->
            ui.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToIndex(i)
            ui.waitForIdle()
            parts.map { ui.onAllNodes(hasText(it)).fetchSemanticsNodes().size }
        }
        assertEquals("$seen", listOf(1, 1, 1), parts.indices.map { k -> seen.maxOf { it[k] } })
        ui.onNode(androidx.compose.ui.test.hasScrollToNodeAction()).performScrollToNode(hasText("Crie a sua cena"))
        ui.onNode(androidx.compose.ui.test.hasSetTextAction()).performScrollTo()
        ui.onNode(androidx.compose.ui.test.hasSetTextAction()).performTextInput("reunião sobre uma entrega atrasada")
        ui.waitUntil(20_000) { seen("O projeto atrasado") || seen("O relatório parou no tempo") }
        ui.shot("cenas-parecidas")
    }

    /** Somebody who talked here before the update hears once what is new. Whoever has just arrived does not. */
    @Test
    fun whatIsNewIsToldOnce() {
        runBlocking { kit.dao.addToDay(ana.id, kit.study.today() - 1, 10, 60_000, 1, 0) }
        ui.show { HomeScreen(ana, rememberNavController()) }
        wait("Novo no Lingo")
        assertFalse("as much as they want", seen("toque numa palavra"))
        ui.onNodeWithText("Ver").performScrollTo().performClick()
        wait("toque numa palavra")
        ui.shot("novidades")
        ui.onNodeWithText("Entendi").performScrollTo().performClick()
        ui.waitUntil(20_000) { !seen("Novo no Lingo") }
        assertEquals(NEWS, runBlocking { kit.settings.news(ana.id).first() })
    }

    /** Whoever read the news of the version before is only told what came after it. */
    @Test
    fun nobodyIsToldTheSameTwice() {
        runBlocking { kit.dao.addToDay(ana.id, kit.study.today() - 1, 10, 60_000, 1, 0); kit.settings.setNews(ana.id, 1) }
        ui.show { HomeScreen(ana, rememberNavController()) }
        wait("Novo no Lingo")
        ui.onNodeWithText("Ver").performScrollTo().performClick()
        wait("emenda as palavras")
        assertFalse(seen("toque numa palavra"))
        assertTrue(newsSince(NEWS, false).isEmpty() && newsSince(0, true).size == 9)
        assertTrue("a child is not sent to the options", newsSince(2, true).none { "Opções" in it } && newsSince(2, false).size == 4)
    }

    @Test
    fun whoIsNewIsNotToldWhatIsNew() {
        ui.show { HomeScreen(ana, rememberNavController()) }
        wait("min falando hoje")
        ui.waitForIdle()
        assertFalse(seen("Novo no Lingo"))
    }

    /** What a lesson promised to bring back is there on the next day, in Portuguese first, and once. */
    @Test
    fun whatALessonPromisedComesBack() = runBlocking {
        val sentence = kit.knowledge.sentences.sentences.first { it.words in 5..7 }
        val m = lesson(Step(StepKind.RECALL, sentence.english, translation = sentence.portuguese, sentenceId = sentence.id))
        keep(m)
        // Left in the middle once, and finished the next time: it was promised twice and comes back once.
        kit.study.keepLesson(ana, m, 70, LessonDraft(0, evidence(), listOf(60), 4000, setOf(sentence.id), setOf(sentence.english), kit.clock()))
        kit.study.leaveLesson(ana, m, 70)
        kit.study.finishLesson(ana, m, evidence(), listOf(60), 4000, setOf(sentence.id), 77, setOf(sentence.english))
        val r = kit.dao.allReviews(ana.id).single()
        assertEquals(ReviewKind.SENTENCE to sentence.english, r.kind to r.text)
        val hours = (r.due - System.currentTimeMillis()) / 3_600_000.0
        assertTrue("not today, and not in a week: in $hours hours", hours > 0 && hours <= 24)
        assertTrue(kit.study.reviews(ana).isEmpty())
        kit.dao.update(r.copy(due = 1))
        val t = kit.study.reviews(ana).single()
        assertEquals(sentence.english to sentence.portuguese, t.sentence to t.translation)
    }

    /** 45. The same sentence with less and less to read. */
    @Test
    fun aSentenceWithLessToRead() {
        val m = lesson(Step(StepKind.SAY_SENTENCE, "I have to work tomorrow, but I can come on Sunday.", translation = "Tenho que trabalhar amanhã, mas posso ir no domingo.", veil = 1))
        runBlocking { keep(m) }
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Com menos texto")
        assertTrue(seen("____") && !seen("I have to work tomorrow"))
        ui.shot("frase-sumindo")
    }
}
