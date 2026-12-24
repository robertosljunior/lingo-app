package app.lingo.speak

import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import androidx.navigation.compose.rememberNavController
import app.lingo.core.people.People
import app.lingo.speak.data.Profile
import app.lingo.speak.data.ReviewKind
import app.lingo.speak.data.ReviewRow
import app.lingo.speak.ui.ReviewScreen
import app.lingo.speak.ui.WordSheet
import app.lingo.speak.ui.examples
import app.lingo.speak.ui.touchable
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Words are explained inside sentences, and remembered before they are read. */
@RunWith(RobolectricTestRunner::class)
class WordsTest {
    @get:Rule val ui = createAndroidComposeRule<ComponentActivity>()
    private lateinit var ana: Profile

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    private fun seen(text: String) = ui.onAllNodes(hasText(text, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = ui.waitUntil(20_000) { seen(text) }

    @Test
    fun everyWordCanBeTouched() {
        val got = ArrayList<String>()
        val t = touchable("Don't worry, it's a quiet room!", got::add)
        assertEquals("Don't worry, it's a quiet room!", t.text)
        val links = t.getLinkAnnotations(0, t.length)
        assertEquals(listOf("Don't", "worry", "it's", "a", "quiet", "room"), links.map { t.text.substring(it.start, it.end) })
    }

    /** On the emulator the captions came out in dark blue on black, underlined word by word: the style of a link. */
    @Test
    fun aCaptionIsWhiteOnTheDark() {
        val dark = androidx.compose.ui.graphics.Color(0xFF070B1E)
        ui.show {
            androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.background(dark).padding(20.dp)) {
                androidx.compose.material3.Text(touchable("Come in, have a seat. You said you wanted to talk about something?") { }, color = androidx.compose.ui.graphics.Color.White)
            }
        }
        val picture = ui.onRoot().captureToImage().toPixelMap()
        var bright = 0
        for (x in 0 until picture.width) for (y in 0 until picture.height) picture[x, y].let { c ->
            if (c.red > 0.9f && c.blue > 0.9f) bright++
            assertTrue("a coloured letter at $x $y: $c", c.blue - c.red < 0.25f)
        }
        assertTrue("$bright bright points", bright > 500)
    }

    @Test
    fun wordsComeInSentences() {
        val bank = kit.knowledge.sentences
        for (w in listOf("rent", "Booked", "luggage", "neighbours", "leaking")) {
            val e = bank.examples(w, 2.5, child = false)
            assertTrue(w, e.isNotEmpty() && e.size <= 3 && e.all { it.words in 3..11 && it.portuguese.isNotBlank() })
        }
        assertTrue("nothing unfit for a child", bank.examples("beer", 2.0, child = true).all { it.kidSafe })
        assertTrue(bank.examples("zzyzx", 2.0, child = false).isEmpty())
        ui.show { WordSheet("rent", "rent = aluguel", ana, People["olivia"], "Voltar à ligação") { } }
        wait("rent = aluguel")
        wait("Toque numa frase para ouvir.")
        ui.shot("palavra-tocada")
        assertEquals(emptyList<String>(), ui.brokenWords())
    }

    /** The Portuguese first; the English when it was said, or when the learner gives up. */
    @Test
    fun aReviewIsNotReadFromTheScreen() {
        // A word that lives in one sentence of ours only, so that it is known which one comes back.
        val bank = kit.knowledge.sentences
        val (word, sentence) = bank.sentences.asSequence().filter { it.words in 5..8 }.flatMap { s -> s.english.lowercase().split(' ', '.', ',', '?', '!').filter { it.length > 4 }.map { it to s } }.first { (w, _) -> bank.using(w).size == 1 }
        kit.senses = PretendSenses(kit, Said(sentence.english, 95))
        runBlocking { kit.dao.insertReviews(listOf(ReviewRow(profileId = ana.id, kind = ReviewKind.USE, text = word, stability = 3.7, difficulty = 5.0, last = 1000, due = 2000, reviews = 1))) }
        val before = runBlocking { kit.dao.allReviews(ana.id).single() }
        ui.show { ReviewScreen(ana, rememberNavController()) }
        wait("Como se diz?")
        wait("Use “$word”")
        assertTrue(seen(sentence.portuguese) && !seen(sentence.english))
        ui.shot("revisao-sem-cola")
        assertFalse("the answer is not on the screen", seen("Diga a frase"))
        ui.onNodeWithText("Mostrar a frase").performScrollTo().performClick()
        wait("Diga a frase")
        ui.waitForIdle()
        ui.onNodeWithContentDescription("Falar").performClick()
        wait("Quer tentar de novo?")
        ui.onNodeWithText("Seguir").performClick()
        ui.waitUntil(20_000) { runBlocking { kit.dao.allReviews(ana.id).single().reviews == 2 } }
        // Read and then said very well: it comes back sooner than something that was remembered.
        val after = runBlocking { kit.dao.allReviews(ana.id).single() }
        assertTrue("${before.difficulty} -> ${after.difficulty}", after.difficulty > before.difficulty)
    }
}
