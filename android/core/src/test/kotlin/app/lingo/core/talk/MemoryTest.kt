package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.remindedLines
import app.lingo.core.scenario.Reaction
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.SceneTalk
import java.io.File
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Whoever ordered the soup is asked how the soup is, and nobody asks for what was told already. */
class MemoryTest {
    private val book = TestData.book
    private val hole = Regex("\\{([A-Za-z]+)\\}")

    /** @param calm without the surprise that comes now and then */
    private fun talk(title: String, calm: Boolean = true, name: String = "Ana"): GuidedTalk {
        val s = book.situations.first { it.title == title }
        val t = book.talk(s.id)!!
        val scene = SceneTalk(t.goals, t.easier, t.reactions, t.facts, t.words, t.surprise.takeIf { !calm }, t.reminded, t.asksAgain)
        return GuidedTalk(Scenario(s, "olivia", opener = s.lines.first(), again = !calm), name, Random(1), scene, meaning = TestData.meaning)
    }

    private fun GuidedTalk.said(vararg answers: String): List<String> = answers.map { answer(it).text }

    /** Everything a scene can say with something in mind, for a person to read; and nothing is used that was not told before. */
    @Test
    fun whatIsKeptInMindWasToldBefore() {
        val all = ArrayList<String>()
        for (s in book.situations) {
            val t = book.talk(s.id)!!
            assertEquals(s.id, s.lines.size, t.reminded.size)
            t.asksAgain?.let { n -> assertTrue("${s.id}: $n", t.reactions.flatten().any { n in it.names }) }
            t.reminded.forEachIndexed { i, ways ->
                for (w in ways) {
                    assertTrue("${s.id}: ${w.text}", hole.findAll(w.text).all { it.groupValues[1].lowercase() in w.names })
                    for (n in w.names) assertTrue("${s.id}: nobody told the $n before line ${i + 1}", n == "name" || t.reactions.take(i).flatten().any { n in it.names })
                }
            }
            for ((i, text) in t.remindedLines()) {
                assertFalse(text, "{" in text)
                all += "${s.title} $i: $text"
            }
        }
        assertTrue("${all.size}", all.size > 100)
        File("build/reminded.txt").writeText(all.joinToString("\n"))
    }

    @Test
    fun theDishIsNotForgotten() {
        val t = talk("Pedindo no restaurante")
        val said = t.said("Water, please.", "I'd like the fish.", "Rice, please.", "It is very good, thank you.", "No, thank you.")
        assertTrue(said[1], "rice or potatoes with your fish" in said[1])
        assertTrue(said[2], "how is the fish?" in said[2])
        // Nothing that the scene knows: the line that fits everything.
        val other = talk("Pedindo no restaurante").said("Water, please.", "I'd like the lasagna.", "Rice, please.")
        assertTrue(other[1], "rice or potatoes with that" in other[1])
        assertTrue(other[2], "How is everything?" in other[2])
    }

    /** "Water and the soup, please": then nobody asks "are you ready to order?". */
    @Test
    fun whatWasToldIsNotAskedAgain() {
        val waiter = talk("Pedindo no restaurante").said("I'd like water and the soup, please.")
        assertTrue(waiter[0], "rice or potatoes with your soup" in waiter[0] && "ready to order" !in waiter[0])
        val barista = talk("No café").said("Can I have a large coffee, please?", "No, thank you.")
        assertTrue(barista[0], "Small, medium or large" !in barista[0] && "something to eat with your coffee" in barista[0])
        val shop = talk("Loja de brinquedos").said("I want a present for my brother.")
        assertTrue(shop[0], "What does your brother like to play with?" in shop[0])
        val asked = talk("Pedindo no restaurante").said("Do you have fish today?")
        assertTrue("a question is no order: ${asked[0]}", "with your fish" !in asked[0])
    }

    @Test
    fun aCupWithEverythingOnIt() {
        val t = talk("No café")
        val said = t.said("A tea, please.", "Small, please.", "No, thank you.", "To go, please.", "My name is Ana.")
        assertTrue(said.last(), "One small tea for Ana, here you go!" in said.last())
        // The ears have never seen how the name is written; and whoever plays somebody else is not given their own name back.
        val anna = talk("Primeiro dia de aula").said("Hello! I'm Anna.")
        assertTrue(anna[0], "Cool, Ana!" in anna[0])
        val other = talk("Primeiro dia de aula", name = "Roberto").said("My name is Carlos.")
        assertTrue(other[0], "Roberto" !in other[0] && "How old are you?" in other[0])
    }

    /** There is no more of the fish: what is ordered instead counts, and without an answer nothing is claimed. */
    @Test
    fun theSurpriseTakesTheDishAway() {
        val soup = talk("Pedindo no restaurante", calm = false).said("Water, please.", "I'd like the fish.", "Rice, please.", "Then I'll take the soup.")
        assertTrue(soup[2], "no more of that today" in soup[2])
        assertTrue(soup[3], "how is the soup?" in soup[3])
        val open = talk("Pedindo no restaurante", calm = false).said("Water, please.", "I'd like the fish.", "Rice, please.", "Hmm, let me think about it for a moment.")
        assertTrue(open[3], "fish" !in open[3] && "How is everything?" in open[3])
    }

    @Test
    fun changingOnesMindCounts() {
        val t = talk("Pedindo no restaurante").said("Water, please.", "The fish, please. No, wait, the chicken.", "Rice, please.")
        assertTrue(t[2], "how is the chicken?" in t[2])
        // "Wait" asks for a minute only where nothing else is said.
        assertTrue(talk("Pedindo no restaurante").said("Water, please.", "Wait, please.")[1].startsWith("Take your time"))
        assertTrue("Take your time" !in talk("Pedindo no restaurante").said("Water, please.", "The fish, please. No, wait, the lasagna.")[1])
        assertTrue("Shh!" in talk("Guarda dos dinossauros").said("It is a dinosaur.", "No, it is friendly.", "It eats leaves.", "Yes, slowly.", "Wait, be careful!").last())
        val no = talk("Pedindo no restaurante").said("Water, please.", "I don't want fish. The pasta, please.", "Rice, please.")
        assertTrue(no[2], "how is the pasta?" in no[2])
    }

    @Test
    fun theWaysToWriteIt() {
        val r = Reaction.parse("?room(the garden room) garden|quiet => A good choice.")
        assertEquals(listOf("room"), r.names)
        assertEquals("the garden room", r.told("The quiet one, please."))
        assertNull(r.told("Not the quiet one."))
        assertFalse(r.early)
        assertEquals("Friday", Reaction.parse("?day+ Monday|Friday").told("On friday, please."))
        assertTrue(Reaction.parse("?day+ Monday|Friday").let { it.early && it.text.isEmpty() })
        assertEquals(listOf("thing", "phone"), Reaction.parse("?thing,phone phone => Oh no.").names)
        assertTrue(Reaction.parse("? minute|wait => (wait) Take your time.").let { it.waits && it.names.isEmpty() && it.text == "Take your time." })
        for (bad in listOf("? soup|fish", "?Dish soup => x", "?dish(soup => x")) assertTrue(bad, runCatching { Reaction.parse(bad) }.isFailure)
    }
}
