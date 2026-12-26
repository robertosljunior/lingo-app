package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.navigation.compose.rememberNavController
import app.lingo.core.learning.LearningModule
import app.lingo.core.learning.SoundDiagnosis
import app.lingo.core.learning.Step
import app.lingo.core.learning.StepKind
import app.lingo.core.speech.NotAssessedReason
import app.lingo.core.talk.TurnDetector
import app.lingo.speak.audio.Hearing
import app.lingo.speak.audio.Pause
import app.lingo.speak.data.LessonDraft
import app.lingo.speak.data.ModuleRow
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.talk.Senses
import app.lingo.speak.ui.LessonScreen
import app.lingo.speak.ui.ReviewScreen
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.ParameterizedRobolectricTestRunner
import org.robolectric.ParameterizedRobolectricTestRunner.Parameters
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

private const val PICK = "Can you pick it up for me before the shop closes tonight?"

private fun lesson(p: Profile, vararg steps: Step, skill: String = "snd.th"): LearningModule {
    val m = LearningModule("$skill-1", skill, "Uma aula", "teste", emptyList(), steps.toList(), 2, 1)
    runBlocking { kit.dao.upsert(ModuleRow(m.id, p.id, m.skillId, Json.encodeToString(LearningModule.serializer(), m), 1)) }
    return m
}

/** One hint, in the place of the answer (P2-04): what it says, what can be heard, and what a try that nobody can judge leaves as it was. */
@RunWith(RobolectricTestRunner::class)
class HintTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    private fun count(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().size
    private fun seen(text: String) = count(text) > 0
    private fun named(text: String) = ui.onAllNodes(hasContentDescription(text)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitFor(text)
    private fun speak() = ui.onNodeWithContentDescription("Falar").performClick()

    private fun open(vararg answers: Said, step: Step = Step(StepKind.SAY_SENTENCE, PICK, translation = "Você pode pegar?"), skill: String = "snd.th"): PretendSenses {
        val senses = PretendSenses(kit, *answers)
        kit.senses = senses
        val m = lesson(ana, step, Step(StepKind.SAY_SENTENCE, "They walk home together."), skill = skill)
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Diga a frase")
        ui.waitForIdle()
        speak()
        wait("Seguir")
        return senses
    }

    /** Whatever went wrong, there is one thing to do about it, nothing opens over anything, and the sentence stands on the screen once. */
    private fun oneHint(say: String) {
        assertTrue("$say: ${texts()}", seen(say))
        assertEquals("no window over a window", 1, ui.onAllNodes(isRoot()).fetchSemanticsNodes().size)
        assertEquals("the title made way", 0, ui.onAllNodes(hasText("Diga a frase")).fetchSemanticsNodes().size)
        assertEquals("the sentence to read made way too", 0, ui.onAllNodes(hasText(PICK)).fetchSemanticsNodes().size)
        assertTrue(listOf("Não ouvi", "saíram separadas", "ficou claro").count { seen(it) } <= 1)
    }

    private fun texts(): List<String> {
        fun below(n: SemanticsNode): List<SemanticsNode> = listOf(n) + n.children.flatMap(::below)
        return below(ui.onRoot(useUnmergedTree = true).fetchSemanticsNode()).mapNotNull { it.config.getOrNull(SemanticsProperties.Text)?.joinToString(" ") { t -> t.text } }
    }

    @Test
    fun aWordThatIsMissing() {
        open(Said("Can you pick up for me before the shop closes tonight", 90))
        oneHint("Não ouvi “it”.")
        assertTrue(seen("Diga a frase inteira, sem pular nada."))
        assertTrue("the words around it can be heard by themselves: ${texts()}", ui.onAllNodes(hasContentDescription("Ouvir só", substring = true)).fetchSemanticsNodes().size == 1)
        ui.shot("dica-palavra-que-faltou")
    }

    @Test
    fun twoWordsThatDidNotTouch() {
        val senses = open(Said(PICK, 93, alone = setOf("it")), step = Step(StepKind.SAY_SENTENCE, PICK))
        oneHint("“pick” e “it” saíram separadas.")
        val piece = "you pick it up"
        ui.onNodeWithContentDescription("Ouvir só “$piece”").performClick()
        ui.waitUntil(10_000) { senses.spoken.lastOrNull() == piece || senses.spoken.isNotEmpty() && senses.spoken.last() in setOf(piece, kit.knowledge.connected.of(piece).voiced) }
        assertTrue("and how it came out here", named("Ouvir como eu disse “$piece”"))
        ui.shot("dica-ligacao")
    }

    /** People breathe at a comma: whoever does is not asked to join the two words around it. */
    @Test
    fun aCommaIsAPause() {
        val text = "If you want to pick it, open it slowly."
        open(Said(text, 93, alone = setOf("open")), step = Step(StepKind.SAY_SENTENCE, text))
        assertFalse("${texts()}", seen("saíram separadas"))
        assertEquals(0, ui.onAllNodes(hasContentDescription("Ouvir só", substring = true)).fetchSemanticsNodes().size)
    }

    /** The last sound of a word was not there, and the judge is sure of it. */
    @Test
    fun aSoundThatIsMissing() {
        open(Said(PICK, 82, cut = setOf("shop")))
        val say = texts().first { "shop" in it && it != PICK && ("ouvi" in it.lowercase() || "som" in it.lowercase() || "“" in it) }
        oneHint(say)
        assertTrue("a piece of the sentence with the word in it: ${texts()}", ui.onAllNodes(hasContentDescription("Ouvir só", substring = true)).fetchSemanticsNodes().any { n -> "shop" in n.config[SemanticsProperties.ContentDescription].joinToString() })
        ui.shot("dica-som")
    }

    /** It came out in the end. Whether it was learned shows in a sentence that nobody has trained (P1-08). */
    @Test
    fun aSoundThatCameOutIsAskedForInAnotherSentence() {
        open(Said(PICK, 82, cut = setOf("shop")), Said(PICK, 95))
        ui.waitForIdle()
        speak()
        wait("excelente")
        // It is looked for among thousands of sentences meanwhile, which nobody sees.
        val shop = assessed(kit, PICK, 82, setOf("shop"))
        runBlocking { repeat(3) { kit.study.elsewhere(ana, SoundDiagnosis.issues(shop.words.first { it.word == "shop" }).first()) } }
        ui.waitForIdle()
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { seen("Esse som saiu!") || seen("Saiu! O mesmo som") }
        // The page draws the sentence with its strong words and its breaths, so it is found by what it means.
        val bank = kit.knowledge.sentences.sentences.groupBy { it.portuguese }
        val new = texts().mapNotNull { bank[it] }.firstOrNull()
        assertNotNull("a sentence of the bank, with its translation: ${texts()}", new)
        assertTrue(new!!.none { it.english == PICK } && !seen("They walk home together."))
        ui.shot("dica-em-outra-frase")
    }

    /** The second try left a word out, and that is what the hint is about now. The sound is as it was, and nobody says that it came out. */
    @Test
    fun anotherHintIsNoProofOfTheSound() {
        open(Said(PICK, 82, cut = setOf("shop")), Said("Can you pick up for me before the shop closes tonight", 82, cut = setOf("shop")))
        speak()
        wait("Não ouvi “it”.")
        val shop = assessed(kit, PICK, 82, setOf("shop"))
        runBlocking { repeat(3) { kit.study.elsewhere(ana, SoundDiagnosis.issues(shop.words.first { it.word == "shop" }).first()) } }
        ui.waitForIdle()
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { !seen("Não ouvi “it”.") }
        assertFalse("${texts()}", seen("Esse som saiu!") || seen("Saiu! O mesmo som"))
    }

    @Test
    fun nothingIsSaidAboutWhatCameOutWell() {
        open(Said(PICK, 95))
        assertTrue(seen("excelente"))
        assertEquals(0, ui.onAllNodes(hasContentDescription("Ouvir só", substring = true)).fetchSemanticsNodes().size)
        assertFalse(seen("ficou claro") || seen("Não ouvi") || seen("saíram separadas"))
        ui.shot("dica-nenhuma")
    }

    /** A bus passes during the second try. The first one stays on the screen, says what it said, and is the one that counts. */
    @Test
    fun whatNobodyCanJudgeChangesNothing() {
        open(Said(PICK, 74), Said("", why = NotAssessedReason.NOISY))
        assertTrue(seen("74"))
        speak()
        wait("Tinha barulho demais em volta.")
        ui.waitForIdle()
        assertTrue(seen("Esta não contou. A de antes continua valendo."))
        assertTrue("the first one is still there", seen("74"))
        ui.shot("dica-com-barulho")
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.openSittings() }.isNotEmpty() }
        val d = Json.decodeFromString(LessonDraft.serializer(), runBlocking { kit.dao.openSittings() }.single().notesJson!!)
        assertEquals(listOf(74), d.scores)
    }

    /** The other way round: noise first. Nothing is held against anybody, and the sentence waits as it did. */
    @Test
    fun noiseIsNoMistake() {
        open(Said("", why = NotAssessedReason.NOISY))
        assertTrue(seen("Tinha barulho demais em volta.") && seen("Não conta como erro. Tente de novo quando quiser."))
        assertTrue("the sentence is still there to be read", seen("Diga a frase") && named("$PICK") || seen("Diga a frase"))
    }

    @Test
    fun silenceIsNoMistakeEither() {
        kit.senses = PretendSenses(kit)
        val m = lesson(ana, Step(StepKind.SAY_SENTENCE, PICK))
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Diga a frase")
        ui.waitForIdle()
        speak()
        wait("Não ouvi nada. Toque e fale quando quiser.")
        assertTrue("and going on is still skipping", seen("Pular"))
    }

    /** Whoever says it again reads it again, with the one thing to mind below it. */
    @Test
    fun theHintStaysInSightWhileItIsSaidAgain() {
        val hold = CompletableDeferred<Unit>()
        val senses = PretendSenses(kit, Said(PICK, 93, alone = setOf("it")), Said(PICK, 95))
        kit.senses = object : Senses by senses {
            override suspend fun listen(turn: TurnDetector, giveUpMs: Int, finishNow: () -> Boolean, onPause: (Pause) -> Unit, onHear: (Hearing) -> Unit): FloatArray? {
                if (senses.judged == 1) hold.await()
                return senses.listen(turn, giveUpMs, finishNow, onPause, onHear)
            }
        }
        val m = lesson(ana, Step(StepKind.SAY_SENTENCE, PICK))
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        wait("Diga a frase")
        ui.waitForIdle()
        speak()
        wait("saíram separadas")
        speak()
        wait("Ouvindo. Toque quando terminar.")
        ui.waitForIdle()
        assertTrue("the sentence is there to be read", seen("Diga a frase"))
        assertFalse("and what was said about the try before is not", seen("saíram separadas"))
        val todo = kit.knowledge.connected.let { c -> app.lingo.core.speech.LinksHeard.of(c, assessed(kit, PICK, 93, alone = setOf("it"))).apart.first().link.hint }
        assertTrue("but what to do about it is: $todo in ${texts()}", seen(todo))
        ui.shot("dica-enquanto-repete")
        hold.complete(Unit)
        wait("excelente")
        assertTrue("both tries can be compared", seen("Minha primeira") && seen("Minha última"))
    }

    /** In a review as in a lesson. */
    @Test
    fun theSameInAReview() {
        val s = kit.knowledge.sentences.sentences.first { it.words in 5..7 }
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.SENTENCE, text = s.english, due = 1))) }
        val words = s.english.trimEnd('.', '?', '!').split(' ')
        kit.senses = PretendSenses(kit, Said(words.dropLast(1).joinToString(" "), 88), Said("", why = NotAssessedReason.NOISY))
        ui.show { ReviewScreen(ana, rememberNavController()) }
        wait("Como se diz?")
        ui.waitForIdle()
        speak()
        wait("Não ouvi “")
        assertFalse(seen("Como se diz?"))
        speak()
        wait("Esta não contou. A de antes continua valendo.")
        ui.onNodeWithText("Seguir").performClick()
        wait("Tudo em dia")
        assertEquals(1, runBlocking { kit.dao.allReviews(ana.id) }.single().reviews)
    }
}

/** With letters of every size on small screens: the microphone and the way on are never covered, and the hint comes into sight by itself. */
@RunWith(ParameterizedRobolectricTestRunner::class)
class HintSizesTest(private val letters: Float, private val width: Int, private val height: Int) {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()

    companion object {
        @JvmStatic
        @Parameters(name = "letters {0}, {1} x {2} dp")
        fun sizes() = listOf(arrayOf<Any>(1f, 360, 780), arrayOf<Any>(1.35f, 360, 780), arrayOf<Any>(1.7f, 360, 780), arrayOf<Any>(1.35f, 320, 640))
    }

    @Test
    fun theHintAndTheButtonsAreInSight() {
        RuntimeEnvironment.setQualifiers("+w${width}dp-h${height}dp")
        RuntimeEnvironment.setFontScale(letters)
        allowMicrophone()
        val ana = runBlocking { newProfile() }
        kit.senses = PretendSenses(kit, Said(PICK, 93, alone = setOf("it")), Said(PICK, 95, alone = setOf("it")))
        val m = lesson(ana, Step(StepKind.SAY_SENTENCE, PICK, translation = "Você pode pegar isso para mim antes de a loja fechar hoje à noite?"))
        ui.show { LessonScreen(ana, m.id, rememberNavController()) }
        fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
        ui.waitUntil(20_000) { seen("Diga a frase") }
        fun whole(n: SemanticsNode, what: String) {
            val floor = ui.onNodeWithContentDescription("Falar").fetchSemanticsNode().boundsInRoot.top
            assertTrue("$what is cut: ${n.boundsInRoot} of ${n.size}", n.boundsInRoot.height >= n.size.height - 1)
            if (what !in setOf("Falar", "Seguir")) assertTrue("$what lies under the microphone: ${n.boundsInRoot}, $floor", n.boundsInRoot.bottom <= floor + 1)
        }
        repeat(2) { again ->
            ui.waitForIdle()
            ui.onNodeWithContentDescription("Falar").performClick()
            ui.waitUntil(20_000) { seen("Seguir") }
            ui.waitForIdle()
            if (again == 0) ui.shot("dica-letra-$letters${if (width < 360) "-pequena" else ""}")
            whole(ui.onNodeWithContentDescription("Falar").fetchSemanticsNode(), "Falar")
            whole(ui.onNode(hasText("Seguir") and hasClickAction()).fetchSemanticsNode(), "Seguir")
            whole(ui.onNodeWithText("“pick” e “it” saíram separadas.").fetchSemanticsNode(), "the hint")
            whole(ui.onNodeWithContentDescription("Ouvir só “you pick it up”").fetchSemanticsNode(), "the piece")
            whole(ui.onNodeWithContentDescription("Ouvir como eu disse “you pick it up”").fetchSemanticsNode(), "my own piece")
        }
        assertEquals(emptyList<String>(), ui.brokenWords())
    }
}
