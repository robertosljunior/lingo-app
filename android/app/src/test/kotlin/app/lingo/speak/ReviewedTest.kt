package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Skills
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.speak.data.EvidenceRow
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.speech.Slot
import app.lingo.speak.talk.spent
import app.lingo.speak.ui.LessonScreen
import app.lingo.speak.ui.Shell
import java.io.Closeable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the review of 2026-12-24 found in the screens and in the engines (evolucao.md, items 119 on). */
@RunWith(RobolectricTestRunner::class)
class ReviewedTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    @Before
    fun microphone() = allowMicrophone()

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }

    /** "Seguir" and "Pular" are in the same place, one after the other. */
    @Test
    fun aDoubleTapDoesNotSkipTheNextSentence() {
        val ana = runBlocking { newProfile() }
        kit.senses = PretendSenses(kit, Said("I think about it", 92))
        val steps = listOf(Step(StepKind.SHADOW, "I think about it.", sentenceId = 9), Step(StepKind.SHADOW, "They walk home together.", sentenceId = 10))
        val m = LearningModule("snd.th-1", "snd.th", "Som", "teste", emptyList(), steps, 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Imite a melodia")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("Quer tentar de novo?")

        ui.mainClock.autoAdvance = false
        fun pass(ms: Long) = repeat(3) {
            ui.waitForIdle()
            ui.mainClock.advanceTimeBy(ms / 3)
        }
        ui.onNodeWithText("Seguir").performClick()
        // The next sentence comes in when this answer is written down, and the second tap falls on it in that very moment.
        var pictures = 0
        while (ui.onAllNodes(hasText("Pular")).fetchSemanticsNodes().isEmpty()) {
            assertTrue("the next sentence comes", pictures++ < 400)
            ui.mainClock.advanceTimeByFrame()
            Thread.sleep(5)
        }
        ui.onAllNodes(hasText("Pular")).onFirst().performClick()
        pass(100)
        ui.mainClock.autoAdvance = true
        ui.waitForIdle()
        assertTrue("the second sentence is waiting", seen("home") && seen("Pular"))
        assertEquals(0L, runBlocking { kit.dao.module(m.id)!!.doneAt })

        // A tap that was meant still skips.
        ui.onNodeWithText("Pular").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.module(m.id)!!.doneAt > 0 } }
    }

    /** What the sound says about the words that could touch: on the sentence, in one tip, and in the next step. */
    @Test
    fun wordsThatStandAloneAreJoined() {
        val ana = runBlocking { newProfile("Dora") }
        val text = "Could you pick it up at eight?"
        kit.senses = PretendSenses(kit, Said(text, 92, alone = setOf("it", "up")), Said("you pick it up", 95, alone = emptySet()), Said(text, 95, alone = emptySet()))
        val m = LearningModule("mel.link-1", "mel.link", "Ligar as palavras", "teste", emptyList(), listOf(Step(StepKind.LINKED, text, spoken = kit.knowledge.connected.of(text).marked, sentenceId = 12)), 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
        fun say(next: String) {
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Falar").performClick()
            wait(next)
        }
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Agora emendando")
        say("“pick” e “it” saíram separadas")
        ui.shot("ligacoes-separadas")
        assertTrue(ui.onAllNodes(androidx.compose.ui.test.hasContentDescription("separou")).fetchSemanticsNodes().size >= 2)
        ui.onNodeWithText("Seguir").performClick()
        wait("Primeiro só este pedaço")
        wait("Só este pedaço")
        say("ligações saíram juntas")
        ui.onNodeWithText("Seguir").performClick()
        wait("Agora emendando")
        say("ligações saíram juntas")
        ui.shot("ligacoes-juntas")
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.module(m.id)!!.doneAt > 0 } }
        val e = runBlocking { kit.dao.allEvidence(ana.id) }.filter { it.skillId == "mel.link" }
        assertTrue("first apart, then together: ${e.map { it.outcome }}", e.first().outcome < 0.7 && e.last().outcome == 1.0)
    }

    @Test
    fun theReportCountsTheWordsThatTouched() {
        val ana = runBlocking { newProfile("Eva") }
        val id = runBlocking {
            pretendCall(
                ana, "culture-clube-do-livro", "isla",
                "What's it about?" to Said("It is about a man on an island", 85, alone = setOf("is", "about", "on", "an", "island")), "And then?" to Said("He looks at a map and eats an apple", 85, alone = emptySet()),
            )
        }
        ui.show { app.lingo.speak.ui.ReportScreen(ana, app.lingo.speak.ui.Report(id, fresh = true), rememberNavController()) }
        wait("Palavras juntas:")
        ui.shot("relatorio-ligacoes")
        val e = runBlocking { kit.dao.allEvidence(ana.id) }.filter { it.skillId == "mel.link" }
        assertEquals("one sentence in a row, one in a breath", 2, e.size)
        assertEquals("It is about a man on an island", e.single { it.outcome < 0.5 }.said)
    }

    /** The screen that asks goes away together with the profile, and used to take the rest of the work with it. */
    @Test
    fun theOnlyProfileIsDeletedToTheEnd() {
        val ana = runBlocking { newProfile("Bia") }
        runBlocking { pretendCall(ana, "travel-check-in-no-hotel", "olivia", "Do you have a booking?" to Said("Yes, I have a booking", 85)) }
        val sound = java.io.File(kit.recordings, runBlocking { kit.dao.allTurns(ana.id) }.firstNotNullOf { it.audio })
        assertTrue(sound.exists())
        ui.show { Shell() }
        wait("Bia")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Perfil e opções").performClick()
        wait("Apagar o perfil de Bia")
        ui.onNodeWithText("Apagar o perfil de Bia").performScrollTo().performClick()
        wait("Apagar tudo de Bia?")
        ui.onNodeWithText("Apagar tudo").performScrollTo().performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.profileNow(ana.id) == null && kit.settings.currentProfileNow() == 0L && !sound.exists() } }
        // Not a blank app: the way to begin again is there.
        ui.waitUntil(20_000) { ui.onAllNodes(hasText("Continuar")).fetchSemanticsNodes().isNotEmpty() }
    }

    private class Model(private val fails: Boolean = false) : Closeable {
        @Volatile var closed = false
        override fun close() {
            Thread.sleep(300)
            closed = true
            check(!fails) { "it did not want to go" }
        }
    }

    @Test
    fun aModelClosedHalfwayIsNotUsedAgain() = runBlocking {
        val slot = Slot("teste") { Model() }
        slot.use { }
        val leaving = launch { slot.free() }
        delay(100)
        leaving.cancelAndJoin()
        assertFalse(slot.use { it.closed })
        assertTrue(slot.loaded)
    }

    @Test
    fun aModelThatFailsToCloseIsForgottenToo() = runBlocking {
        val slot = Slot("teste") { Model(fails = true) }
        slot.use { }
        slot.free()
        assertFalse(slot.loaded)
        assertFalse(slot.use { it.closed })
    }

    /** Somebody may cut in when nothing more will be handed to the voice; a closed channel does not call itself empty. */
    @Test
    fun aClosedChannelHasNothingLeft() {
        assertTrue(Channel<Int>(Channel.UNLIMITED).apply { close() }.spent)
        assertTrue(Channel<Int>(Channel.UNLIMITED).spent)
        assertFalse(Channel<Int>(Channel.UNLIMITED).apply { trySend(1); close() }.spent)
    }

    /** The versions before did not say whether a correction had read the whole sentence. */
    @Test
    fun oldCorrectionsAreNoModel() = runBlocking {
        val ana = newProfile("Caio")
        val from = kit.settings.wholeSince(System.currentTimeMillis())
        fun slip(at: Long, said: String, better: String) = EvidenceRow(profileId = ana.id, sessionId = null, skillId = "grm.past", outcome = 0.0, weight = 1.0, setting = app.lingo.core.learning.Setting.CONVERSATION, atMillis = at, said = said, better = better)
        kit.dao.insertEvidence(listOf(slip(from - 1000, "I go yesterday in the beach", "I went yesterday in the beach"), slip(from + 1000, "She buy it last week", "She bought it last week")))
        val examples = kit.study.lesson(ana, Skills["grm.past"]!!).examples.associate { it.said to it.better }
        assertNull(examples["I go yesterday in the beach"])
        assertEquals("She bought it last week", examples["She buy it last week"])
    }
}
