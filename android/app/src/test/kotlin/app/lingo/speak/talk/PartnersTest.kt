package app.lingo.speak.talk

import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Prompts
import app.lingo.core.scenario.Scenario
import app.lingo.core.talk.Cue
import app.lingo.core.talk.GroupTalk
import app.lingo.speak.kit
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** 65 and 82. Whoever speaks on a call knows, before the first word, how it has to be said. */
@RunWith(RobolectricTestRunner::class)
class PartnersTest {
    private val ana = Learner("Ana", level = 2.5, isChild = false)
    private val cafe = Scenario(kit.knowledge.situations.situations.first { it.title == "No café" }, "olivia", opener = "Hi there! What can I get for you?")

    /** A language model that says what it is told to say, a few letters at a time. */
    private class Written(vararg lines: String) : Writer {
        private val left = ArrayDeque(lines.toList())
        val asked = ArrayList<String>()
        override var full = false
        override fun say(text: String): Flow<String> {
            asked += text
            return (left.removeFirstOrNull() ?: "").chunked(5).asFlow()
        }

        override fun close() = Unit
    }

    private fun Flow<Cue>.text(): String = runBlocking { toList() }.joinToString(" ") { it.text }

    /** The voice used to learn it one answer too late: the repetition was fast and noisy, and the next line slow. */
    @Test
    fun theGuidedSceneKnowsAtOnceThatItHasToBeSlow() {
        val p = GuidedPartner(cafe, "Ana", kit.knowledge.situations.talk(cafe.situation.id), kit.knowledge.meaning)
        val again = p.answer("Sorry, can you say that again, please?", 1)
        assertTrue("before the first word is spoken", p.slow)
        assertTrue(again.text().contains("What can I get for you?"))
        p.answer("I would like a coffee, please.", 2)
        assertFalse(p.slow)
        p.answer("I don't understand.", 3)
        assertTrue(p.slow)
    }

    @Test
    fun soDoesAGroup() {
        val scene = kit.knowledge.groups.scenes.first()
        val talk = GroupTalk(scene, scene.casts.first().map { app.lingo.core.people.People[it] }, "Ana", meaning = kit.knowledge.meaning)
        val p = GroupPartner(talk)
        p.open()
        p.answer("Can you repeat, please?", 1)
        assertTrue(p.slow)
        p.answer("Yes, I think so, thank you.", 2)
        assertFalse(p.slow)
    }

    @Test
    fun aFreeTalkSaysTheSameWordsAgain() {
        val model = Written("Sure! We have a chocolate cake today. Would you like a slice?", "It is very sweet cake. Do you want some?")
        val p = MindPartner(model, cafe, ana)
        assertEquals("Hi there! What can I get for you?", p.answer("Could you repeat that?", 1).text())
        assertTrue(p.slow)
        assertEquals("the model was not asked", 0, model.asked.size)
        val first = p.answer("Do you have cake?", 2).text()
        assertFalse(p.slow)
        assertEquals("Sure! We have a chocolate cake today. Would you like a slice?", first)
        assertEquals(first, p.answer("Sorry, can you say it again?", 3).text())
        assertTrue(p.slow)
        assertEquals(1, model.asked.size)
        // Not to understand is something else: the same idea comes in easier words, slowly too.
        assertEquals("It is very sweet cake. Do you want some?", p.answer("I don't understand.", 4).text())
        assertTrue(p.slow)
        assertTrue(model.asked.last().contains("easier words"))
        assertFalse(p.finished)
    }

    @Test
    fun whoeverInterruptsHearsTheSentenceThatWasCut() {
        val p = MindPartner(Written("Our cake is made with coffee. It has nuts too. Is that okay?"), cafe, ana)
        runBlocking { p.answer("Do you have cake?", 2).first() }
        assertEquals("Our cake is made with coffee.", p.answer("Wait, can you repeat that?", 3).text().take(29))
    }

    @Test
    fun aModelWithNothingToSayDoesNotLeaveAHole() {
        val p = MindPartner(Written("", ""), cafe, ana)
        assertEquals("What was said last, once more", "Hi there! What can I get for you?", p.answer("I don't understand.", 1).text())
        assertNotEquals("", p.answer("I like cakes.", 2).text())
        assertTrue(p.answer("Can you repeat?", 3).text().contains("weekend"))
    }

    @Test
    fun aTalkEndsWithAGoodbyeAndNeverForLackOfRoom() {
        val model = Written("Nice!", "Great, see you soon. Bye! ${Prompts.END_MARK}")
        val p = MindPartner(model, cafe, ana)
        p.answer("I like cakes.", 6).text()
        assertFalse(p.finished)
        model.full = true
        assertEquals("Great, see you soon. Bye!", p.answer("And I like coffee.", 7).text())
        assertTrue(model.asked.last().contains(Prompts.wrapUp(ana)))
        assertTrue(p.finished)
        // A model without room is not asked for easier words either.
        val tired = Written().apply { full = true }
        val q = MindPartner(tired, cafe, ana)
        assertEquals("Hi there! What can I get for you?", q.answer("I don't understand.", 3).text())
        assertEquals(0, tired.asked.size)
        assertFalse(q.finished)
    }

    /** 98. A model may forget what it was told. What strangers should not ask a child is not said at all. */
    @Test
    fun aChildIsNotAskedWhereItLives() {
        val said = "I love that game! What's your address? Which school do you go to? Do you have a dog?"
        assertEquals("I love that game! Do you have a dog?", MindPartner(Written(said), cafe, Learner("Leo", isChild = true, level = 2.0)).answer("I play football.", 2).text())
        assertEquals("a grown-up may be asked", said, MindPartner(Written(said), cafe, ana).answer("I play football.", 2).text())
    }

    @Test
    fun whoeverHasTimeTalksLonger() {
        val short = MindPartner(Written(*Array(40) { "Tell me more." }), cafe, ana)
        val long = MindPartner(Written(*Array(40) { "Tell me more." }), cafe, ana, VERY_LONG_CALL)
        fun ends(p: MindPartner) = (1..40).first { t -> p.answer("I went to the beach with my family.", t).text(); p.finished }
        assertEquals(LONG_CALL + 1, ends(short))
        assertEquals(VERY_LONG_CALL + 1, ends(long))
    }
}
