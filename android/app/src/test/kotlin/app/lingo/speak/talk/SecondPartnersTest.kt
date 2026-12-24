package app.lingo.speak.talk

import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Scenario
import app.lingo.core.talk.Cue
import app.lingo.speak.kit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** What the second independent review found in a free talk. */
@RunWith(RobolectricTestRunner::class)
class SecondPartnersTest {
    private class Model(private vararg val lines: String) : Writer {
        var asked = 0
        override fun say(text: String): Flow<String> = lines[asked++ % lines.size].chunked(5).asFlow()
        override fun close() = Unit
    }

    private fun Flow<Cue>.text(): String = runBlocking { toList() }.joinToString(" ") { it.text }

    /** At the help desk "again, please" is what the customer has to do, not what the learner did not hear. */
    @Test
    fun anInstructionReachesTheModel() {
        val desk = Scenario(kit.knowledge.situations.situations.first { it.title == "Você é o suporte técnico" }, "olivia", opener = "Hello? My computer hates me. What should I do first?")
        val model = Model("Okay, I did it. The light is green now. What next?")
        val p = MindPartner(model, desk, Learner("Ana", isChild = false, level = 3.0))
        val said = p.answer("Turn it off and on again, please.", 1).text()
        assertFalse(p.slow)
        assertEquals(1, model.asked)
        assertEquals("Okay, I did it. The light is green now. What next?", said)
    }

    /** In any free talk: these tell something, and nobody asked to hear anything again. */
    @Test
    fun anAnswerWithSlowlyInItIsAnAnswer() {
        val cafe = Scenario(kit.knowledge.situations.situations.first { it.title == "No café" }, "olivia", opener = "Hi there! What can I get for you?")
        val ignored = listOf("I eat more slowly than my sister.", "The bus is a bit slower, but it is cheaper.", "My father drives it slowly.").filter { said ->
            val model = Model("Ha, me too!")
            MindPartner(model, cafe, Learner("Ana", isChild = false, level = 3.0)).answer(said, 2).text()
            model.asked == 0
        }
        assertEquals(emptyList<String>(), ignored)
    }

    /** Control: a real request is still answered with the same words. */
    @Test
    fun controlARequestIsARequest() {
        val cafe = Scenario(kit.knowledge.situations.situations.first { it.title == "No café" }, "olivia", opener = "Hi there! What can I get for you?")
        val model = Model("Ha, me too!")
        assertEquals("Hi there! What can I get for you?", MindPartner(model, cafe, Learner("Ana", isChild = false, level = 3.0)).answer("Can you say that more slowly, please?", 2).text())
        assertEquals(0, model.asked)
    }
}
