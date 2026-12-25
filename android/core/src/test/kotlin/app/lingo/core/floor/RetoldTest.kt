package app.lingo.core.floor

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Prompts
import app.lingo.core.talk.Cue
import app.lingo.core.talk.GroupTalk
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What is left of a written line when a language model has said it in its own words, and what a scene keeps from one call to the next. */
class RetoldTest {
    private val stores = TestData.groups.scenes.first { it.situation.title == "Uma loja primeiro" }
    private val marcus = People["marcus"]
    private val elena = People["elena"]
    private val which = stores.matters.first { it.id == "pilot" }.asks.first { it.about == "store" }
    private val written = listOf(Cue(marcus, "Let's start with one store and see what happens.", claims = listOf(Proposes("pilot", "start with one store"))), Cue(elena, "Which store would you pick, Caio?", question = which, asks = LEARNER))

    @Test
    fun onlyWhatWasSaidCounts() {
        fun marcus(text: String) = Retold(written).of(Cue(marcus, text)).claims
        for (t in listOf("How about we start with just one store first?", "I say we start with one store. Small steps!", "Okay, one store to start. That's my idea.")) assertEquals(t, listOf(Proposes("pilot", "start with one store")), marcus(t))
        for (t in listOf("We can't start with one store, that tells us nothing.", "These machines are really expensive.", "Let's not start with one store.", "I went to the store yesterday.")) assertTrue(t, marcus(t).isEmpty())
        // Taken back is something else than proposed.
        val off = Retold(listOf(Cue(marcus, "No, forget it. Let's not start with one store.", claims = listOf(Proposes("pilot", "start with one store", yes = false)))))
        assertTrue(off.of(Cue(marcus, "I like it. Let's start with one store!")).claims.isEmpty())
        assertEquals(1, off.of(Cue(marcus, "Okay, let's not start with one store then.")).claims.size)
    }

    @Test
    fun aQuestionInOtherWords() {
        val r = Retold(written)
        assertNull("nobody asked anything", r.of(Cue(elena, "The small store is lovely, Caio.")).question)
        assertNull("another question", Retold(written).of(Cue(elena, "Are you hungry, Caio?")).question)
        val c = r.of(Cue(elena, "Okay! So, Caio, which store should we try first?"))
        assertEquals(which, c.question)
        assertEquals(LEARNER, c.asks)
        assertNull("once is enough", r.of(Cue(marcus, "Yes, which store, Caio?")).question)
    }

    @Test
    fun theModelIsToldWhatHolds() {
        val l = Learner("Caio", false, 3.0)
        val cast = listOf(marcus, elena)
        val ideas = Ledger()
        assertEquals("", Prompts.standing(l, ideas, cast))
        ideas.take(Proposes("pilot", "start with one store"), "marcus", 1)
        assertEquals("Marcus would like to start with one store, and it is not decided yet.", Prompts.standing(l, ideas, cast))
        ideas.take(Decides("pilot", true), LEARNER, 2)
        ideas.take(Settles("pilot", "store", "the small one"), LEARNER, 2)
        assertEquals("It is decided: start with one store (the small one). Nobody asks about that again.", Prompts.standing(l, ideas, cast))
        ideas.take(Decides("pilot", false), LEARNER, 3)
        assertTrue(Prompts.standing(l, ideas, cast).startsWith("Nobody wants to start with one store any more"))
        ideas.take(Closes("pilot"), "elena", 4)
        assertEquals("", Prompts.standing(l, ideas, cast))
        assertEquals("Elena is the one who has a doubt, and says which. Marcus speaks up first.", Temper.told(cast))
    }

    /** What the learner decided waits for the next call, and counts only after somebody asked. */
    @Test
    fun theSameSceneAnotherDay() {
        val cast = listOf(marcus, elena)
        val first = Ledger()
        val t = GroupTalk(stores, cast, "Caio", Random(1), TestData.meaning, first)
        t.open()
        assertNull("they have only talked among themselves", Agreement.of(stores.situation.id, stores.situation.title, first))
        listOf("I'd pick the small one on the corner.", "Because it's cheaper.", "No, that's okay.", "My friend could help.", "Let's start on Monday.").forEach(t::answer)
        val kept = Agreement.read(Agreement.of(stores.situation.id, stores.situation.title, first)!!.written())!!
        assertEquals(stores.situation.id, kept.scene)
        assertTrue(kept.told, "the small one" in kept.told && "Monday" in kept.told)
        assertFalse("nothing about the learner is in there", "friend" in kept.written() || "Caio" in kept.written())
        assertNull(Agreement.read("has a dog called Max"))

        fun again(answer: String): Pair<List<Cue>, Ledger> {
            val l = Ledger()
            val g = GroupTalk(stores, cast, "Caio", Random(2), TestData.meaning, l)
            val opening = g.again(kept)
            assertTrue(opening.joinToString { it.text }, "small one" in opening[0].text && opening[1].text == "Is that still right for you, Caio?")
            assertTrue("they wait for whoever is lost", g.answer("Sorry, I don't understand.").cues.last().text == "Is that still right for you, Caio?" && g.recalling)
            return g.answer(answer).cues to l
        }
        val (yes, held) = again("Yes, it is.")
        assertEquals("the small one", held["pilot"]!!.details["store"]!!.value)
        assertTrue(yes.joinToString { it.text }, yes.any { it.text.startsWith("So, the small one.") })
        val (no, open) = again("No, I want to change it.")
        assertTrue(no.joinToString { it.text }, no.any { "look at it again" in it.text } && no.any { "one store" in it.text } && no.last { '?' in it.text }.text.contains("Which store"))
        assertTrue(open["pilot"]!!.stands == Idea.Stands.OPEN && open["pilot"]!!.details.isEmpty())
    }
}
