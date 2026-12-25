package app.lingo.speak

import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import androidx.test.core.app.ApplicationProvider
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.people.People
import app.lingo.core.speech.NotAssessedReason
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.talk.Ahead
import app.lingo.speak.talk.Booth
import app.lingo.speak.ui.FailuresScreen
import app.lingo.speak.ui.LessonScreen
import app.lingo.speak.ui.ReviewScreen
import app.lingo.speak.ui.WordSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf

/** What the second independent review found in the app. */
@RunWith(RobolectricTestRunner::class)
class SecondReviewedTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile
    private val app get() = ApplicationProvider.getApplicationContext<LingoApp>()
    private val audio get() = shadowOf(app.getSystemService(AudioManager::class.java))

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }
    private fun unplug() {
        app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        shadowOf(Looper.getMainLooper()).idle()
    }

    /** A word of the caption is looked up and heard in a sentence: when the sheet goes away the call still owns the sound. */
    @Test
    fun theCallKeepsTheSoundAfterAWordWasLookedUp() {
        val senses = PretendSenses(kit)
        kit.senses = senses
        var pauses = 0
        // CallSession.start() and CallSession.resume() do exactly this.
        kit.quiet.ask { pauses++ }
        var word by mutableStateOf<String?>("rent")
        ui.show { word?.let { w -> WordSheet(w, null, ana, People["olivia"], "Voltar à ligação") { word = null; kit.quiet.ask { pauses++ } } } }
        wait("Toque numa frase para ouvir.")
        ui.onAllNodes(hasText("rent", substring = true)).let { all -> all[all.fetchSemanticsNodes().size - 1] }.performClick()
        ui.waitUntil(20_000) { senses.spoken.isNotEmpty() }
        ui.waitForIdle()
        ui.onNodeWithText("Voltar à ligação").performClick()
        ui.waitForIdle()
        assertFalse(seen("Voltar à ligação"))
        unplug()
        assertEquals("the headphones were pulled out and the call has to pause", 1, pauses)
        assertNotSame("the sound of the call was given away", audio.lastAudioFocusRequest!!.audioFocusRequest, audio.lastAbandonedAudioFocusRequest)
    }

    /** The headphones are pulled out in a lesson and the lesson is closed: the music of the phone may come back. */
    @Test
    fun aLessonGivesTheSoundBackAlsoAfterTheHeadphonesWerePulledOut() {
        kit.senses = PretendSenses(kit)
        val booth = Booth(kit, ana)
        runBlocking { booth.say(People["olivia"], "I pay the rent.") }
        unplug()
        booth.close()
        assertSame(audio.lastAudioFocusRequest!!.audioFocusRequest, audio.lastAbandonedAudioFocusRequest)
    }

    /** One [Ahead] serves the whole call. "I'm done" is tapped before any silence was long enough to look for the words. */
    @Test
    fun theWordsOfTheLastAnswerAreNotTakenForThisOne() = runBlocking {
        val ahead = Ahead(CoroutineScope(SupervisorJob() + Dispatchers.Default)) { pcm -> if (pcm[0] > 0) "I would like two nights" else "No, thank you" }
        val first = FloatArray(512 * 40) { 1f }
        ahead.begin(first)
        assertEquals("I would like two nights", ahead.of(first))
        assertEquals("No, thank you", ahead.of(FloatArray(512 * 40)))
    }

    /** After the first try the sentence is on the screen: what is read from there was not remembered. */
    @Test
    fun whatIsReadAfterTheFirstTryWasNotRemembered() {
        val bank = kit.knowledge.sentences
        val (word, sentence) = bank.sentences.asSequence().filter { it.words in 5..8 }.flatMap { s -> s.english.lowercase().split(' ', '.', ',', '?', '!').filter { it.length > 4 }.map { it to s } }.first { (w, _) -> bank.using(w).size == 1 }
        kit.senses = PretendSenses(kit, Said("I really have no idea at all", 20), Said(sentence.english, 95))
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.USE, text = word, stability = 3.7, difficulty = 5.0, last = 1000, due = 2000, reviews = 1))) }
        ui.show { ReviewScreen(ana, rememberNavController()) }
        wait("Como se diz?")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("Parece que saiu outra frase")
        // The title of a sentence that is there to be read; the strong syllables are in capitals, so the text itself is not looked for.
        assertTrue("now it can be read", seen("Diga a frase") && !seen("Como se diz?"))
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("excelente")
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.allReviews(ana.id).single().reviews == 2 } }
        val after = runBlocking { kit.dao.allReviews(ana.id).single() }
        assertTrue("it was not remembered, and is taken for easy: difficulty 5.0 -> ${after.difficulty}, back in ${(after.due - after.last) / 86_400_000} days", after.difficulty > 5.0)
    }

    /** The same holds for a sentence that was said wrong one day: "como fica certo?" is asked once, and then the answer is on the screen. */
    @Test
    fun aCorrectionThatIsReadWasNotRememberedEither() {
        kit.senses = PretendSenses(kit, Said("I really have no idea at all", 20), Said("Yesterday I went to the beach.", 95))
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.FIX, text = "Yesterday I went to the beach.", said = "Yesterday I go to the beach.", skillId = "grm.past", stability = 3.7, difficulty = 5.0, last = 1000, due = 2000, reviews = 1))) }
        ui.show { ReviewScreen(ana, rememberNavController()) }
        wait("Como fica certo?")
        ui.shot("revisao-de-uma-correcao")
        assertFalse("the answer is not there yet", seen("Ouvir"))
        say()
        wait("Parece que saiu outra frase")
        assertTrue(seen("Yesterday I went to the beach.") && seen("Ouvir"))
        say()
        wait("excelente")
        next()
        assertTrue(runBlocking { kit.dao.allReviews(ana.id).single() }.difficulty > 5.0)
    }

    /** A bus that passes says nothing about memory: the sentence stays hidden, and the next try is still one from memory. */
    @Test
    fun noiseDoesNotShowTheAnswer() {
        val sentence = kit.knowledge.sentences.sentences.first { it.words in 5..7 }
        kit.senses = PretendSenses(kit, Said(sentence.english, why = NotAssessedReason.NOISY), Said(sentence.english, 95))
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = sentence.english, stability = 3.7, difficulty = 5.0, last = 1000, due = 2000, reviews = 1))) }
        ui.show { ReviewScreen(ana, rememberNavController()) }
        wait("Como se diz?")
        assertTrue(seen("Comece com “${sentence.english.substringBefore(' ')}…”"))
        say()
        wait("Tinha barulho demais em volta.")
        ui.shot("revisao-com-barulho")
        assertTrue("still to be remembered", seen("Como se diz?") && seen("Mostrar a frase"))
        say()
        wait("excelente")
        assertFalse("what became of it stands where the question stood", seen("Como se diz?"))
        next()
        assertTrue(runBlocking { kit.dao.allReviews(ana.id).single() }.difficulty < 5.0)
    }

    /** In a lesson too: forgotten, shown, read, and promised for another day. */
    @Test
    fun aLessonBringsBackWhatWasForgotten() {
        val sentence = kit.knowledge.sentences.sentences.first { it.words in 5..7 }
        val m = LearningModule("snd.th-9", "snd.th", "Som", "teste", emptyList(), listOf(Step(StepKind.RECALL, sentence.english, translation = sentence.portuguese, hint = "Comece com…", sentenceId = sentence.id)), 2, 1)
        runBlocking { kit.dao.upsert(ModuleRow(m.id, ana.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
        kit.senses = PretendSenses(kit, Said("I really have no idea at all", 20), Said(sentence.english, 95))
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Mostrar a frase")
        ui.shot("aula-de-cabeca")
        assertFalse(seen("Ouvir"))
        say()
        wait("Parece que saiu outra frase")
        assertTrue(seen(sentence.english))
        say()
        wait("excelente")
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.allReviews(ana.id).isNotEmpty() } }
        assertEquals(sentence.english, runBlocking { kit.dao.allReviews(ana.id).single() }.text)
    }

    private fun say() {
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
    }

    private fun next() {
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.allReviews(ana.id).single().reviews == 2 } }
    }

    /** Nothing was downloaded, or a damaged file has just been deleted: the files are anything but perfect. */
    @Test
    fun filesThatAreNotThereAreNotPerfect() {
        assertFalse(kit.store.essentialsReady)
        ui.show { FailuresScreen { } }
        wait("Conferir os arquivos")
        ui.onNodeWithText("Conferir os arquivos").performScrollTo().performClick()
        ui.waitUntil(20_000) { seen("Conferi cada byte") || seen("estragad") || seen("falta") }
        assertFalse(seen("os arquivos estão perfeitos"))
    }

    /** Control: with nobody else around, pulling the headphones out does reach the call. */
    @Test
    fun controlTheHeadphonesReachTheCall() {
        var pauses = 0
        val ticket = kit.quiet.ask { pauses++ }
        unplug()
        assertEquals(1, pauses)
        assertNotSame(audio.lastAudioFocusRequest!!.audioFocusRequest, audio.lastAbandonedAudioFocusRequest)
        kit.quiet.leave(ticket)
        assertSame(audio.lastAudioFocusRequest!!.audioFocusRequest, audio.lastAbandonedAudioFocusRequest)
    }
}
