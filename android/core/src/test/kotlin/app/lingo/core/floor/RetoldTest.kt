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
    /** On a virtual phone: "We said no to it. Is that still right for you, Ana?" "Yes, that is still right." "All right, the lake!" */
    @Test
    fun anOldNoThatStillHoldsIsANo() {
        val scene = TestData.groups.scenes.first { it.situation.title == "Quatro dias livres" }
        for (directed in listOf(true, false)) for (seed in 1..8) {
            val ideas = Ledger()
            val people = listOf("tom", "dorothy").map { People[it] }
            val g = GroupTalk(scene, people, "Ana", Random(seed), TestData.meaning, ideas, directed)
            val opening = g.again(Agreement(scene.situation.id, scene.situation.title, listOf(Agreement.Settled("cabin", "take a cabin by the lake", "tom", yes = false))))
            assertTrue(opening[0].text, "We decided not to take a cabin by the lake." in opening[0].text)
            val heard = "Yes, that is still right for me."
            // What the floor does with it, before the scene goes on.
            if (directed) opening[1].question!!.read(heard).forEach { ideas.take(it, LEARNER, 1) }
            val said = g.answer(heard).cues.joinToString("\n") { it.text }
            assertFalse("the plan is still off: $said", ideas["cabin"]!!.yes)
            assertTrue(said, "no trip then" in said && "All right, the lake" !in said)
        }
    }

    /** What was decided is not asked for as if nobody had said it; and one thing may change while the rest holds. */
    @Test
    fun stillOnFriday() {
        val scene = TestData.groups.scenes.first { it.situation.title == "Quatro dias livres" }
        fun talk(): Pair<GroupTalk, Ledger> {
            val l = Ledger()
            val g = GroupTalk(scene, listOf("tom", "dorothy").map { People[it] }, "Ana", Random(4), TestData.meaning, l)
            val opening = g.again(Agreement(scene.situation.id, scene.situation.title, listOf(Agreement.Settled("cabin", "take a cabin by the lake", "tom", true, mapOf("place" to "the lake", "day" to "on Friday")))))
            assertTrue(opening[0].text, "We said the lake, on Friday." in opening[0].text)
            assertEquals("Still on Friday, Ana?", g.answer("Yes, it is.").cues.last().text)
            return g to l
        }
        val (yes, held) = talk()
        assertTrue(yes.answer("Yes, Friday is fine.").cues.any { "So we leave on Friday" in it.text })
        assertEquals("on Friday", held["cabin"]!!.details["day"]!!.value)
        val (other, moved) = talk()
        assertTrue(other.answer("No, on Saturday.").cues.any { "So we leave on Saturday" in it.text })
        assertEquals("on Saturday", moved["cabin"]!!.details["day"]!!.value)
        val (no, open) = talk()
        assertEquals("Okay. Which day can you leave, Ana?", no.answer("No, sorry.").cues.single().text)
        assertTrue("only the day is open", open["cabin"]!!.yes && open["cabin"]!!.details.keys == setOf("place"))
        assertTrue(no.answer("On Sunday.").cues.any { "So we leave on Sunday" in it.text })
    }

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

    /** A plan has a name for the talk about it, and is proposed in words of its own: "go away for four days" is a cabin by the lake there. */
    @Test
    fun aPlanInTheWordsOfItsScene() {
        val lake = "We could take a cabin by the lake. It's small, it's made of wood, and there's a boat."
        fun heard(line: String, what: String, text: String) = Retold(listOf(Cue(marcus, line, claims = listOf(Proposes("x", what))))).of(Cue(elena, text)).claims.isNotEmpty()
        assertTrue(heard(lake, "go away for four days", "How about a small cabin by the lake, with a boat?"))
        assertFalse(heard(lake, "go away for four days", "I don't want a small cabin by a lake with a boat."))
        assertFalse(heard(lake, "go away for four days", "There's a lake near my house."))
        // Where the line names the plan, half of the rest is not enough.
        val hotel = "Then we find a hotel, or we go home and try tomorrow."
        assertTrue(heard(hotel, "find a hotel if they cancel it", "Let's find a hotel then."))
        assertFalse(heard(hotel, "find a hotel if they cancel it", "We could go home and try tomorrow."))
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
