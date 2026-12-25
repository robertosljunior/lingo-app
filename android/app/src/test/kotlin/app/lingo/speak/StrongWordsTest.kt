package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasStateDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.Skills
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.people.People
import app.lingo.core.speech.FocusPair
import app.lingo.core.speech.VoiceBlocks
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Timbre
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.speech.Saying
import app.lingo.speak.speech.Voices
import app.lingo.speak.ui.FocusCard
import app.lingo.speak.ui.LessonScreen
import app.lingo.speak.ui.LocalPalette
import app.lingo.speak.ui.ReviewScreen
import app.lingo.speak.ui.Sentence
import app.lingo.speak.ui.WordSheet
import app.lingo.speak.ui.marked
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** The strong syllable on the screen: explained where the word was met, never before it was asked for, and never guessed (V05-18). */
@RunWith(RobolectricTestRunner::class)
class StrongWordsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile
    private lateinit var voices: PretendSenses

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
        voices = PretendSenses(kit)
        kit.senses = voices
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun told(text: String) = ui.onAllNodes(hasContentDescription(text, substring = true, ignoreCase = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }
    private fun tap(text: String) = ui.onNodeWithText(text).performScrollTo().performClick()

    @Test
    fun aWordIsExplainedWhereItWasMet() {
        ui.show { WordSheet("hotel", null, ana, People["olivia"], "Voltar à ligação", "The hotel is open.") { } }
        wait("A força cai no final, em “TEL”. É uma oxítona.")
        assertTrue("whoever listens to the screen is told as well", told("hotel. A sílaba forte é a segunda de duas: tel."))
        assertTrue(seen("É o mesmo lugar do português: “hoTEL”."))
        assertTrue("it is read line by line, and no line closes the sheet", ui.onAllNodes(hasText("A força cai", substring = true) and hasClickAction()).fetchSemanticsNodes().isEmpty())
        tap("Na frase")
        ui.waitUntil(5_000) { voices.spoken.lastOrNull() == "The hotel is open." }
        tap("Só a palavra")
        ui.waitUntil(5_000) { voices.spoken.lastOrNull() == "hotel" }
        assertTrue(ui.onAllNodes(hasStateDescription("desligado")).fetchSemanticsNodes().size == 1)
        tap("Mais devagar")
        ui.waitUntil(5_000) { ui.onAllNodes(hasStateDescription("ligado")).fetchSemanticsNodes().size == 1 }
        assertFalse("there is no recording of the learner here", seen("Minha tentativa"))
        ui.shot("silaba-forte-hotel")
    }

    /** A finger on a line is somebody who reads; a finger beside the sheet is somebody who leaves. */
    @Test
    fun theSheetIsClosedBesideItAndNotOnIt() {
        var closed = 0
        ui.show { WordSheet("hotel", null, ana, People["olivia"], "Voltar à ligação", "The hotel is open.") { closed++ } }
        wait("A força cai")
        ui.onNodeWithText("A força cai no final", substring = true).performTouchInput { click() }
        ui.waitForIdle()
        assertEquals(0, closed)
        ui.onRoot().performTouchInput { click(Offset(centerX, 12f)) }
        ui.waitForIdle()
        assertEquals(1, closed)
    }

    /** "Record" is two words. The sentence tells which one, and by itself both are shown with what they mean. */
    @Test
    fun aWordThatMovesFollowsItsSentence() {
        ui.show { WordSheet("record", null, ana, People["grace"], "Voltar à ligação", "Please record the call.") { } }
        ui.waitUntil(20_000) { told("record. A sílaba forte é a segunda de duas: cord.") }
        assertFalse("alone it may be the other one", seen("Só a palavra"))
        assertFalse(seen("A força muda com o sentido."))
    }

    @Test
    fun aloneItIsShownInBothWays() {
        ui.show { WordSheet("record", null, ana, People["grace"], "Voltar à ligação") { } }
        wait("A força muda com o sentido.")
        assertTrue(told("record. A sílaba forte é a primeira de duas: rec.") || told("record. A sílaba forte é a primeira de duas: re."))
        assertTrue(told("record. A sílaba forte é a segunda de duas: cord."))
        assertTrue(seen("gravar (verbo)") && seen("Please record the call.") && seen("I kept a record of the call."))
        ui.shot("silaba-forte-record")
    }

    @Test
    fun whatIsNotCertainIsNotShown() {
        ui.show { WordSheet("Zelquorin", null, ana, People["grace"], "Voltar à ligação", "Zelquorin") { } }
        wait("Ainda não tenho uma frase com esta palavra.")
        assertFalse(told("sílaba forte") || seen("A força"))
    }

    /** A word somebody wants to see again is no mistake: it goes into the queue, and nothing else is written down. */
    @Test
    fun aWordComesBackWhenAskedFor() {
        ui.show { WordSheet("animal", null, ana, People["olivia"], "Voltar à ligação", "Which animal did you see?") { } }
        wait("Rever outro dia")
        tap("Rever outro dia")
        wait("ela volta amanhã na revisão")
        runBlocking {
            assertEquals(listOf(ReviewKind.USE to "animal"), kit.dao.allReviews(ana.id).map { it.kind to it.text })
            assertTrue(kit.dao.allEvidence(ana.id).isEmpty())
            // It was well known, and to come back in a month. Whoever asks for it has it tomorrow, and what is due sooner stays so.
            val row = kit.dao.allReviews(ana.id).single()
            val tomorrow = row.due
            kit.dao.update(row.copy(due = tomorrow + 30 * 86_400_000L, stability = 40.0))
            assertTrue(kit.study.again(ana, "Animal"))
            kit.dao.allReviews(ana.id).single().let { assertEquals(tomorrow, it.due); assertEquals("what is known about it stays", 40.0, it.stability, 0.0) }
            kit.dao.update(row.copy(due = 5))
            kit.study.again(ana, "animal")
            assertEquals(5, kit.dao.allReviews(ana.id).single().due)
        }
    }

    /** What has to be remembered is not given away by explaining it; after the answer the word can be looked at closely. */
    @Test
    fun nothingIsToldBeforeTheAnswer() {
        val bank = kit.knowledge.sentences
        val (word, sentence) = bank.sentences.asSequence().filter { it.words in 5..8 && it.english.count { c -> c == ',' } == 0 }.flatMap { s -> s.english.lowercase().split(' ', '.', '?', '!').filter { it.length > 6 }.map { it to s } }
            .first { (w, _) -> bank.using(w).size == 1 && (kit.saying.stress.of(w) as? app.lingo.core.speech.StressReading.Known)?.let { app.lingo.core.speech.StressTip.of(it.stress) } != null }
        voices = PretendSenses(kit, Said(sentence.english, 95))
        kit.senses = voices
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.USE, text = word, stability = 3.7, difficulty = 5.0, last = 1000, due = 2000, reviews = 1))) }
        ui.show { ReviewScreen(ana, rememberNavController()) }
        wait("Como se diz?")
        assertFalse("neither where it is strong nor the sentence", told("sílaba forte") || seen("A força cai") || seen(sentence.english))
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("Quer tentar de novo?")
        ui.onNode(hasContentDescription("$word, ", substring = true, ignoreCase = true)).performScrollTo().performClick()
        wait("A força cai")
        assertTrue(told("sílaba forte") && seen("Ouvir minha voz") && seen("Na frase"))
        assertTrue("looking at it is no evidence", runBlocking { kit.dao.allEvidence(ana.id) }.none { it.skillId == "mel.stress" })
        ui.shot("silaba-forte-depois-da-resposta")
    }

    /** The lesson that was always there, now about one place at a time and in sentences. */
    @Test
    fun aLessonShowsTheWordInItsSentence() {
        val m = runBlocking { kit.study.lesson(ana, Skills["mel.stress"]!!) }
        val learn = m.steps.first { it.kind == StepKind.LEARN }
        val only = m.copy(id = "mel.stress-1", steps = listOf(learn, Step(StepKind.SAY_SENTENCE, learn.text, words = learn.words)))
        runBlocking { kit.dao.upsert(ModuleRow(only.id, ana.id, only.skillId, Json.encodeToString(LearningModule.serializer(), only), 1)) }
        ui.show { LessonScreen(ana, only.id, rememberNavController()) }
        wait("Nas palavras de hoje")
        assertTrue("${learn.words}", told("${learn.words.first()}. A sílaba forte é"))
        tap("Na frase")
        ui.waitUntil(5_000) { voices.spoken.isNotEmpty() }
        ui.shot("aula-silaba-forte")
        assertEquals(emptyList<String>(), ui.brokenWords())
    }

    /** A voice that says a word wrongly gives way to another one for it, and to nobody when none says it right (V05-20). */
    @Test
    fun aVoiceIsNoExampleForItsFaults() {
        val lines = kit.app.assets.open("voice-blocks.txt").bufferedReader().readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") }.map { l -> l.split('|').map { it.trim() } }
        for (p in People.cast) for (e in listOf(Voices.ability(p.id).engine, Engine.PHONON)) {
            val mine = Saying.names(p, e)!!
            val saying = Saying(kit.app, kit.knowledge, { setOf(e) })
            for ((voice, what) in lines.filter { it[0] in mine && !it[1].startsWith("=") }.shuffled(kotlin.random.Random(3)).take(8)) {
                // "progress:verb" is a fault only where it is the verb: alone the word is taken for the noun, and that one is right.
                val text = if (':' in what && !what.startsWith('"')) kit.knowledge.homographs.readings(what.substringBefore(':')).first { r -> r.roles.any { it.name.equals(what.substringAfter(':'), true) } }.example else what.trim('"')
                assertNotEquals("$voice and $what", p.id, saying.example(p, text, true)?.id)
            }
        }
        assertEquals("a word nobody has trouble with", "olivia", kit.saying.example(People["olivia"], "The book is here.", false)?.id)
    }

    /** What the new voice of somebody cannot say is no fault of them while they speak with the usual one, and the other way round. */
    @Test
    fun onlyTheVoicesThatMayBeHeardCount() {
        val new = "phonon ${Timbre.CAST.getValue("grace").voice}"
        var heard = setOf(Engine.POCKET)
        val saying = Saying(kit.app, kit.knowledge, { if (it == "grace") heard else setOf(Voices.ability(it).engine) }, VoiceBlocks.parse("$new | hotel | in another place\npocket 0 | \"I can't go.\" | not understood"))
        val grace = People["grace"]
        fun who(text: String) = saying.example(grace, text, false)?.id
        assertEquals("grace", who("The hotel is open."))
        assertNotEquals("grace", who("I can’t go."))
        heard = setOf(Engine.POCKET, Engine.PHONON)
        assertNotEquals("it may be the new one that speaks", "grace", who("The hotel is open."))
        assertNotEquals("and the usual one that helps out", "grace", who("I can’t go."))
        heard = setOf(Engine.POCKET, Engine.QWEN)
        assertEquals("nobody has examined that one: it says what can be said in one way", "grace", who("The hotel is open."))
        assertNotEquals("grace", who("Please record the call."))
        val nobody = Saying(kit.app, kit.knowledge, { setOf(Engine.QWEN) })
        assertNull("better read than heard wrongly", nobody.example(grace, "Please record the call.", false))
    }

    /** Whoever gives somebody another voice has to examine it, or the same voice when it sounds in another way: tools/lab/voice_check.py (P0-04). */
    @Test
    fun everyVoiceOfTheCastWasExaminedAsItSoundsToday() {
        val blocks = kit.saying.blocks
        val names = HashSet<String>()
        for (p in People.cast) for (e in listOfNotNull(Voices.ability(p.id).engine, Engine.PHONON.takeIf { p.id in Timbre.CAST })) {
            val (voice, lists) = Saying.names(p, e)!!.let { it.first() to it.drop(1) }
            assertTrue("${p.name} speaks with $voice as ${Saying.sound(p, e)}, and nobody has examined that", blocks.examined(voice, Saying.sound(p, e)!!))
            names += lists + voice
        }
        val pinned = Json.parseToJsonElement(kit.app.assets.open("models.json").bufferedReader().readText()).jsonObject.getValue("packs").jsonArray.flatMap { it.jsonObject.getValue("files").jsonArray }.associate { it.jsonObject.getValue("path").jsonPrimitive.content to it.jsonObject.getValue("sha256").jsonPrimitive.content }
        for (w in listOf("british", "american")) assertTrue("the $w list is another one than the one that was compared", blocks.examined("words $w", pinned.getValue("voices/$w/lexicon.txt").take(12)))
        assertEquals("nobody on the list whom nobody hears", emptySet<String>(), blocks.voices - names)
    }

    /** What was found in the old sound of a voice says nothing about the new one: it is no example of what can be said in two ways. */
    @Test
    fun aVoiceThatSoundsAnotherWayHasToBeExaminedAgain() {
        val grace = People["grace"]
        fun who(sound: String, text: String) = Saying(kit.app, kit.knowledge, { setOf(Voices.ability(it).engine) }, VoiceBlocks.parse("pocket 0 | = $sound | today\npocket 0 | hotel | in another place")).example(grace, text, false)?.id
        assertEquals("grace", who(Voices.ability("grace").version, "Please record the call."))
        assertNotEquals("grace", who("pocket-1-0", "Please record the call."))
        assertNotEquals("a known fault counts", "grace", who(Voices.ability("grace").version, "The hotel is open."))
        assertEquals("grace", who("pocket-1-0", "The book is here."))
    }

    /** "Used", "live" and "close" sound in two ways with one syllable: by themselves they are no example, and the sheet shows the sounds they have there. */
    @Test
    fun aShortWordWithTwoReadingsNeedsItsSentence() {
        val s = kit.saying
        for (w in listOf("live", "used", "close", "read", "record", "Use")) assertFalse(w, s.oneWay(w))
        for (w in listOf("hotel", "adult", "book", "Zelquorin")) assertTrue(w, s.oneWay(w))
        fun ipa(w: String, t: String?) = s.sounds(w, t)?.ipa
        assertTrue("${ipa("live", "Where do you live?")} and ${ipa("live", "There is live music tonight.")}", ipa("live", "Where do you live?")!!.contains("ɪ") && ipa("live", "There is live music tonight.")!!.contains("aɪ"))
        assertNull("nothing tells", ipa("live", null))
        assertNull(ipa("live", "I live for live music."))
        assertEquals(ipa("hotel", null), ipa("hotel", "The hotel is open."))
        assertNull("no dictionary has it", ipa("Zelquorin", null))
    }

    /** All voices that read letters and were examined say some verbs as nouns. One without a single fault on the list was not examined, and is not the best of all. */
    @Test
    fun whoWasNeverExaminedIsNotTheBest() {
        val saying = Saying(kit.app, kit.knowledge, { setOf(Engine.PHONON) }, VoiceBlocks.parse(People.cast.filter { it.id in Timbre.CAST && it.id != "priya" }.joinToString("\n") { "phonon ${Timbre.CAST.getValue(it.id).voice} | export:verb | the noun" }))
        assertNull("nobody who was examined says it right", saying.example(People["olivia"], "They export coffee.", false)?.id)
        assertEquals("what can only be said in one way she may say", "priya", saying.example(People["priya"], "The hotel is open.", false)?.id)
    }

    /** A turn grows while somebody talks: what is explained is the sentence with the word, and not all of it. */
    @Test
    fun theSentenceOfAWordInALongCaption() {
        assertEquals("The hotel is open.", kit.saying.sentence("hotel", "Good morning, Mr. Hall! The hotel is open. How can I help?"))
        assertEquals("Please record the call.", kit.saying.sentence("record", "Hi there! Please record the call."))
        assertNull("two words that are written the same", kit.saying.sentence("record", "I kept a record of the call. Please record the next one."))
        assertEquals("twice, and the same word", "The hotel is open.", kit.saying.sentence("hotel", "The hotel is open. It's a nice hotel."))
        assertNull(kit.saying.sentence("train", "The hotel is open."))
    }

    /** What the eye sees of the rhythm of a sentence: weak words step back, one stands out, and nothing depends on colour alone. */
    @Test
    fun theRhythmOfASentenceCanBeSeen() {
        val plan = kit.saying.planner.of("Can you send it to me?")
        ui.show {
            val t = marked("Can you send it to me?", emptyList(), kit.saying.stress, LocalPalette.current, plan)
            assertEquals("the words stay as they are written", "Can you send it to me?", t.text)
            val send = t.spanStyles.filter { it.start == 8 && it.end == 12 }
            assertTrue("bold and underlined", send.any { it.item.fontWeight == FontWeight.Bold && it.item.textDecoration == TextDecoration.Underline })
            assertTrue("smaller", t.spanStyles.any { it.start == 0 && it.end == 3 && it.item.fontSize.value < 1f })
            Column(Modifier.padding(20.dp)) { Sentence(kit, Step(StepKind.SHADOW, "Can you send it to me?"), ana.id) { it.hint } }
        }
        wait("Chegue logo em “send”.")
        assertTrue(told("A palavra mais forte é “send”."))
    }
}

/** With large letters and on a narrow phone no syllable and no button is cut in pieces. */
@RunWith(ParameterizedRobolectricTestRunner::class)
class StrongWordsInLargeLettersTest(private val scale: Float, private val width: Int) {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    companion object {
        @JvmStatic
        @Parameters(name = "letters {0}, {1} dp")
        fun sizes() = listOf(arrayOf<Any>(1f, 360), arrayOf<Any>(1.35f, 360), arrayOf<Any>(1.7f, 360), arrayOf<Any>(1.35f, 320))
    }

    private fun look(name: String, until: String, content: @androidx.compose.runtime.Composable () -> Unit) {
        RuntimeEnvironment.setQualifiers("+w${width}dp")
        RuntimeEnvironment.setFontScale(scale)
        ui.show(content = content)
        ui.waitUntil(20_000) { ui.onAllNodes(hasText(until, substring = true)).fetchSemanticsNodes().isNotEmpty() }
        if (width == 360) ui.shot("$name-letra-$scale")
        assertEquals(name, emptyList<String>(), ui.brokenWords())
    }

    @Test
    fun aLongWord() {
        val ana = runBlocking { newProfile() }
        look("silaba-forte", "A força cai") { WordSheet("communication", null, ana, People["olivia"], "Voltar à ligação", "Good communication is important.") { } }
    }

    @Test
    fun oneSentenceAndTwoMeanings() = look("mesma-frase", "A mesma frase") { Column(Modifier.padding(20.dp)) { FocusCard(FocusPair.all.first()) } }
}
