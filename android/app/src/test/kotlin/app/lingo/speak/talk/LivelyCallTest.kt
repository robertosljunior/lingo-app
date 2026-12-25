package app.lingo.speak.talk

import app.lingo.core.floor.Act
import app.lingo.core.floor.Agreement
import app.lingo.core.floor.Can
import app.lingo.core.floor.Decides
import app.lingo.core.floor.Director
import app.lingo.core.floor.Floor
import app.lingo.core.floor.LEARNER
import app.lingo.core.floor.Ledger
import app.lingo.core.floor.Proposes
import app.lingo.core.floor.Repartee
import app.lingo.core.floor.Settles
import app.lingo.core.people.People
import app.lingo.core.scenario.GroupScene
import app.lingo.core.scenario.Learner
import app.lingo.core.scenario.Scenario
import app.lingo.core.scenario.Turn
import app.lingo.core.talk.Cue
import app.lingo.core.talk.GroupTalk
import app.lingo.speak.PretendAmbience
import app.lingo.speak.PretendEars
import app.lingo.speak.PretendMind
import app.lingo.speak.PretendSpeaker
import app.lingo.speak.PretendTalk
import app.lingo.speak.PretendVoice
import app.lingo.speak.RealCall
import app.lingo.speak.World
import app.lingo.speak.allowMicrophone
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Settings.Lively
import app.lingo.speak.kit
import app.lingo.speak.newProfile
import kotlin.random.Random
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A group in which people answer each other: whoever wrote the lines, and in a whole call. */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class LivelyCallTest {
    private val scene: GroupScene get() = kit.knowledge.groups.scenes.first { it.situation.title == "Uma loja primeiro" }
    private val cast = listOf("marcus", "elena")
    private val people = cast.map { People[it] }
    private val scenario get() = Scenario(scene.situation, cast[0], opener = "", others = cast.drop(1))

    private fun director(ideas: Ledger, seed: Int = 1, can: Can = Can(overlap = false)) = Director(people, "Ana", Floor(cast, scene.mode, child = false, agreed = false, can = can, ideas = ideas), Repartee(people, "Ana", scene.matters, random = Random(seed)), Random(seed), can)
    private fun written(ideas: Ledger = Ledger(), seed: Int = 1): DirectedPartner = GroupTalk(scene, people, "Ana", Random(seed), kit.knowledge.meaning, ideas, directed = true).let { DirectedPartner(GroupPartner(it), director(ideas, seed), scenario, it::alone) }
    private fun Flow<Cue>.all(): List<Cue> = runBlocking { toList() }
    private fun List<Cue>.text() = filter { it.text.isNotEmpty() }.joinToString(" | ") { "${it.who?.name}: ${it.text}" }

    @Test
    fun whoeverIsSilentIsHelpedOnceAndWhoeverNeedsTimeGetsIt() {
        val p = written()
        p.open()
        val help = p.silence(1)!!.all()
        assertEquals(Act.GIVE_TIME, help.single().act)
        val more = p.silence(1)!!.all()
        assertTrue("not the same offer again, and no new question: ${more.text()}", more.size == 1 && more.none { it.act == Act.GIVE_TIME })
        val q = written(seed = 2)
        q.open()
        assertEquals(Act.GIVE_TIME, q.answer("Hold on, let me think.", 1).all().single().act)
        assertTrue("and then the answer counts", "the small one" in q.answer("The small one on the corner.", 2).all().text())
        assertFalse(q.finished)
    }

    /** Cut after any answer, everybody says and remembers the same afterwards as if nothing had happened. */
    @Test
    fun whoeverIsCutOffFindsThemAsTheyWere() {
        val answers = listOf("I would take the small one.", "Because it is cheaper.", "Hold on, let me think.", "No, that is fine.", "My sister could help.", "Next Monday.")
        fun words(c: List<Cue>) = c.map { listOf(it.who?.id, it.text, it.act, it.join, it.murmur?.who?.id) }
        for (cutAt in 1..5) for (seed in 1..3) {
            val ideas = Ledger()
            val whole = written(ideas, seed)
            val before = arrayListOf(Turn(false, whole.open().text()))
            for (i in 0 until cutAt) {
                before += Turn(true, answers[i])
                before += Turn(false, whole.answer(answers[i], i + 1).all().text())
            }
            val next = words(whole.answer(answers[cutAt], cutAt + 1).all())
            val same = Ledger()
            val again = written(same, seed)
            assertNull(again.caughtUp(before))
            assertEquals("cut after $cutAt, $seed", next, words(again.answer(answers[cutAt], cutAt + 1).all()))
            assertEquals(ideas["pilot"]?.details, same["pilot"]?.details)
            val waiting = written(Ledger(), seed).caughtUp(before + Turn(true, answers[cutAt]))
            assertEquals("cut before an answer, $cutAt, $seed", next, words(waiting!!.all()))
        }
    }

    /** In the middle of a call, without ending it: what was planned is gone, and the scene goes on as it was written. */
    @Test
    fun backToThePlainTalk() {
        val ideas = Ledger()
        val p = written(ideas)
        p.open()
        p.answer("The small one, please.", 1).all()
        p.leave()
        val rest = (2..12).map { t -> if (p.finished) emptyList() else p.answer(listOf("Because it is cheaper.", "Next Monday.", "Okay, that's fine for me.")[t % 3], t).all() }.flatten()
        assertTrue(rest.text(), rest.isNotEmpty() && rest.none { it.act != null || it.murmur != null } && p.finished)
        assertTrue("what was decided is not forgotten: ${rest.text()}", "So it's the small one first" in rest.text())
    }

    /** The language model says things in its own words: what holds is told to it, and only what it really said counts. */
    @Test
    fun theModelKnowsWhatWasDecided() {
        class Written(vararg lines: String) : Writer {
            private val left = ArrayDeque(lines.toList())
            val asked = ArrayList<String>()
            override fun say(text: String): Flow<String> {
                asked += text
                return (left.removeFirstOrNull() ?: "Marcus: Okay. What do you think, Ana?").chunked(7).asFlow()
            }
            override fun close() = Unit
        }
        val ideas = Ledger()
        val talk = GroupTalk(scene, people, "Ana", Random(3), kit.knowledge.meaning, ideas, directed = true)
        val opening = talk.open()
        val model = Written("Marcus: The small one, great.\nElena: I love that little shop. Why that one, Ana?")
        val p = DirectedPartner(GroupMindPartner(model, scenario, Learner("Ana", false, 3.0), opening, talk, freeTurns = 1, ideas = ideas), director(ideas), scenario, talk::alone)
        p.open()
        assertNotNull("proposed in the written beginning", ideas["pilot"])
        p.answer("I would take the small one.", 1).all()
        assertTrue(model.asked[0], "It is decided: start with one store (the small one). Nobody asks about that again." in model.asked[0])
        p.answer("It's cheaper.", 2).all()
        assertFalse("told once, not every time", "It is decided" in model.asked[1])
        p.answer("I don't like it any more.", 3).all()
        assertEquals("the small one", ideas["pilot"]!!.details["store"]!!.value)
    }

    /** Two people of the same scene whose voices need nothing that has to be fetched first. */
    private val near = listOf("tom", "priya")

    private fun call(who: Profile, answers: List<String>, during: (RealCall) -> Unit = {}): List<String> {
        World.enter()
        val c = RealCall(who, Scenario(scene.situation, near[0], opener = "", others = near.drop(1)))
        c.session.start()
        try {
            val began = c.until(CallPhase.LISTENING, 40)
            assertTrue("${c.view} ${World.notes()}", began)
            for ((i, a) in answers.withIndex()) {
                World.say(a, inMs = 250)
                assertTrue("$a: ${c.view}", c.until(40) { it.turns > i && it.phase != CallPhase.LISTENING })
                if (i == 1) during(c)
                assertTrue("after $a: ${c.view}", c.until(60) { it.phase == CallPhase.LISTENING || it.phase == CallPhase.DONE })
            }
            c.session.end()
            assertTrue("${c.view}", c.until(CallPhase.DONE, 40))
            return c.turns()
        } finally {
            c.leave()
        }
    }

    /** Everything on, and what the learner said is still only what the learner said. */
    @Test
    fun aWholeCallWithPeopleWhoListen() {
        allowMicrophone()
        val ana = runBlocking { newProfile() }
        runBlocking { for (l in listOf(Lively.LIVELY, Lively.SIGNS, Lively.OVERLAP, Lively.REMEMBER)) kit.settings.setLively(ana.id, l, true) }
        val said = listOf("I would take the small one.", "Because it is cheaper.", "Next Monday is fine.")
        val turns = call(ana, said)
        assertEquals(said, turns.filter { it.startsWith("me: ") }.map { it.removePrefix("me: ") })
        assertTrue(turns.joinToString("\n"), turns.any { "So, the small one." in it })
        val kept = runBlocking { kit.study.agreement(ana, near.map { People[it] }, scene.situation.id) }
        assertEquals("the small one", kept!!.ideas.single { it.id == "pilot" }.details["store"])
        assertTrue("nobody is told that it is true of them", runBlocking { kit.study.known(ana, near.map { People[it] }) }.none(Agreement::isOne))
        // Another day they ask before they go on.
        val again = call(ana, listOf("Yes, it is."))
        assertTrue(again.joinToString("\n"), again.any { "Is that still right for you, ${ana.name}?" in it } && again.any { "So, the small one." in it })
        // With others, and for whoever wants to forget it, nothing is there.
        assertNull(runBlocking { kit.study.agreement(ana, people, scene.situation.id) })
        runBlocking { kit.dao.allFacts(ana.id).filter { Agreement.isOne(it.text) }.forEach { kit.dao.deleteFact(it.id) } }
        assertNull(runBlocking { kit.study.agreement(ana, near.map { People[it] }, scene.situation.id) })
    }

    @Test
    fun switchedOffInTheMiddleTheCallGoesOn() {
        allowMicrophone()
        val ana = runBlocking { newProfile() }
        runBlocking { kit.settings.setLively(ana.id, Lively.LIVELY, true) }
        val turns = call(ana, listOf("I would take the small one.", "Because it is cheaper.", "Next Monday is fine.")) { it.session.plain() }
        assertEquals(3, turns.count { it.startsWith("me: ") })
        assertTrue("nothing is kept by whoever did not ask for it", runBlocking { kit.dao.allFacts(ana.id) }.none { Agreement.isOne(it.text) })
    }

    /** Two people on one phone, and a copy that comes back on another: what was decided stays with whoever decided it (C23). */
    @Test
    fun whatWasDecidedStaysWithWhoeverDecidedIt() = runBlocking {
        val ana = newProfile()
        val bia = newProfile("Bia")
        fun small(store: String) = Ledger().apply { take(Proposes("pilot", "start with one store"), "marcus", 1); take(Decides("pilot", true), LEARNER, 2); take(Settles("pilot", "store", store), LEARNER, 2) }.let { Agreement.of(scene.situation.id, scene.situation.title, it)!! }
        kit.study.agree(ana, people, small("the small one"))
        assertNull("another person of the house", kit.study.agreement(bia, people, scene.situation.id))
        kit.study.agree(bia, people, small("the new one"))
        assertEquals("the small one", kit.study.agreement(ana, people, scene.situation.id)!!.ideas.single().details["store"])
        // Decided anew: only the last word on a scene is kept.
        kit.study.agree(ana, people, small("the big one downtown"))
        assertEquals(1, kit.dao.allFacts(ana.id).count { Agreement.isOne(it.text) })
        val back = kit.backup.restore(kit.backup.save(ana))
        val same = kit.dao.profileNow(back)!!
        assertEquals("the big one downtown", kit.study.agreement(same, people, scene.situation.id)!!.ideas.single().details["store"])
        assertEquals("the new one", kit.study.agreement(bia, people, scene.situation.id)!!.ideas.single().details["store"])
    }

    @Test
    fun aChildsScenesAreForgotten() = runBlocking {
        val leo = newProfile(child = true)
        val l = Ledger().apply { take(Proposes("pilot", "start with one store"), "marcus", 1); take(Decides("pilot", true), LEARNER, 2) }
        kit.study.agree(leo, people, Agreement.of(scene.situation.id, scene.situation.title, l)!!)
        assertTrue(kit.dao.allFacts(leo.id).isEmpty())
        kit.settings.setLively(leo.id, Lively.PRESSURE, true)
        assertFalse("a child is never pressed, whatever a screen says", Floor(cast, app.lingo.core.floor.Mode.PRESSURE, child = true, agreed = true).mode == app.lingo.core.floor.Mode.PRESSURE)
    }
}
