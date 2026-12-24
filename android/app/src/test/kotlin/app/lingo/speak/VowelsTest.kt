package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performScrollTo
import androidx.navigation.compose.rememberNavController
import app.lingo.core.grammar.GrammarResult
import app.lingo.core.speech.Habits
import app.lingo.core.speech.Phone
import app.lingo.core.speech.ShipAndSheep.Verdict
import app.lingo.speak.data.Profile
import app.lingo.speak.ui.ProgressScreen
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 113. One "i" or two: asked of the words of several calls together, and nothing is said before there are enough. */
@RunWith(RobolectricTestRunner::class)
class VowelsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile
    private val said = listOf("I need to leave the big city next week.", "My sister eats fish and cheese in the kitchen.", "He keeps his ticket in a green dish.", "Please bring six deep dishes to the beach.")

    @Before
    fun someone() {
        ana = runBlocking { newProfile() }
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()

    /** A call in which the second ear heard [sheep] in words like "leave" and [ship] in words like "live", give or take a little. */
    private suspend fun call(sheep: Double, ship: Double, width: Double, seed: Long, texts: List<String> = said): Long {
        val r = java.util.Random(seed)
        val s = kit.study.call(ana, kit.knowledge.situations["coffee"] ?: kit.knowledge.situations.situations.first(), "olivia")
        val id = kit.study.startCall(ana, s)
        texts.forEachIndexed { i, text ->
            val a = assessed(kit, text)
            val heard = a.copy(
                words = a.words.map { w ->
                    w.copy(sounds = w.sounds.map { x -> if ((x.phone == Phone.IY || x.phone == Phone.IH) && x.stress > 0 && !Habits.isLittle(w.word)) x.copy(lean = ((if (x.phone == Phone.IY) sheep else ship) + width * r.nextGaussian()).toFloat()) else x })
                },
            )
            kit.study.addTurn(id, 2 * i, false, "And then?")
            kit.study.addTurn(id, 2 * i + 1, true, text, FloatArray(16_000))
            kit.study.saveJudgement(id, 2 * i + 1, heard, GrammarResult(text, text, emptyList()))
        }
        kit.study.finishCall(ana, id, s.situation.goals.map { false })
        return id
    }

    private fun lessons() = runBlocking { kit.dao.openModulesNow(ana.id) }.filter { it.skillId == "snd.ih_iy" }

    @Test
    fun oneVowelWhereEnglishHasTwoIsShownAndTrained() {
        runBlocking { call(0.4, 0.2, 2.0, 1, said.take(2)) }
        assertEquals("two sentences are not enough to say anything", Verdict.UNKNOWN, runBlocking { kit.study.shipAndSheep(ana) }.verdict)
        assertTrue(lessons().isEmpty())
        runBlocking { call(0.4, 0.2, 2.0, 2); call(0.4, 0.2, 2.0, 3) }
        val v = runBlocking { kit.study.shipAndSheep(ana) }
        assertEquals("${v.apart} in ${v.words} words", Verdict.ALIKE, v.verdict)
        val lesson = runBlocking { kit.study.module(lessons().single().id)!! }
        assertEquals("Nas suas ligações, os dois “i” do inglês ainda saem parecidos.", lesson.reason)

        ui.show { ProgressScreen(ana, rememberNavController()) }
        ui.waitUntil(20_000) { seen("“Ship” e “sheep” ainda se misturam") }
        // Whoever cannot see the points hears what they show.
        assertEquals(1, ui.onAllNodes(hasContentDescription("palavras como ship", substring = true)).fetchSemanticsNodes().size)
        ui.onNodeWithText("Treinar agora").performScrollTo()
        ui.shot("dois-is-misturados")
    }

    @Test
    fun aLessonThatWasDoneGetsSomeDaysToShow() {
        runBlocking { repeat(3) { call(0.4, 0.2, 2.0, it.toLong()) } }
        val m = lessons().single()
        runBlocking { kit.study.finishLesson(ana, kit.study.module(m.id)!!, emptyList(), listOf(80), 4000, emptySet(), 77) }
        runBlocking { call(0.4, 0.2, 2.0, 9) }
        assertTrue("not the same lesson again on the same day", lessons().isEmpty())
    }

    @Test
    fun whoeverHasTwoIsToldSo() {
        runBlocking { repeat(3) { call(4.0, -4.0, 1.5, it.toLong()) } }
        assertEquals(Verdict.APART, runBlocking { kit.study.shipAndSheep(ana) }.verdict)
        assertTrue(lessons().isEmpty())
        ui.show { ProgressScreen(ana, rememberNavController()) }
        ui.waitUntil(20_000) { seen("Você separa “ship” de “sheep”") }
        assertFalse(seen("ainda se misturam"))
        ui.onNodeWithText("Você separa “ship” de “sheep”").performScrollTo()
        ui.shot("dois-is-separados")
    }
}
