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

    /** The learner cut in before anybody had proposed or asked anything: "yes" is a yes to what they have heard, and the rest is said now. Once. */
    @Test
    fun whoeverCutsInHasNotHeardTheRest() {
        for (heard in listOf("Yes, I can hear you.", "Yes!", "No, not very well.", null)) for (seed in 1..4) {
            val ideas = Ledger()
            val p = written(ideas, seed)
            val open = p.open().filter { it.text.isNotEmpty() }
            assertTrue("Ana, can you hear us?" in open[0].text)
            p.begins(open[0])
            p.cut()
            val rest = (if (heard == null) p.silence(1)!! else p.answer(heard, 1)).all()
            assertEquals("$heard: the others say what they were about to say", open.drop(1).map { it.text }, rest.map { it.text })
            assertTrue("nobody has decided anything", ideas["pilot"]!!.let { it.stands == app.lingo.core.floor.Idea.Stands.OPEN && it.details.isEmpty() })
            assertFalse(p.slow)
            // Cut in once more before the question: then they go on, and still nobody has said yes.
            val again = written(ideas, seed + 10)
            val first = again.open().filter { it.text.isNotEmpty() }
            again.begins(first[0])
            again.cut()
            again.answer("Yes, I can hear you.", 1).all()
            again.cut()
            assertTrue("they go on", "So, one store. Tell us why, Ana." in again.answer("Yes, yes.", 2).all().text())
            assertTrue(ideas["pilot"]!!.stands == app.lingo.core.floor.Idea.Stands.OPEN)
            // And whoever has heard all of it has answered it.
            rest.forEach(p::begins)
            p.cut()
            assertTrue(p.answer("The small one, please.", 2).all().text(), "the small one" == ideas["pilot"]!!.details["store"]!!.value)
        }
        // Cut in only behind the question, or not at all: nothing is said twice.
        val q = written()
        q.open().forEach(q::begins)
        q.cut()
        assertTrue("So, the small one." in q.answer("The small one.", 1).all().text())
        val r = written()
        r.open()
        assertTrue("nobody cut in", "So, the small one." in r.answer("The small one.", 1).all().text())
        // Somebody who already says which one does not have to hear the question.
        val s = written()
        s.begins(s.open()[0])
        s.cut()
        assertTrue("So, the big one downtown." in s.answer("I like the big one.", 1).all().text())
    }

    /** A yes to what they had not heard is no yes, also where a yes would be the answer: "Do we go ahead or not?" */
    @Test
    fun aYesBeforeTheQuestionIsNoYes() {
        val five = kit.knowledge.groups.scenes.first { it.situation.title == "Cinco minutos para decidir" }
        val two = five.casts.first().map { People[it] }
        for (seed in 1..4) {
            val ideas = Ledger()
            val talk = GroupTalk(five, two, "Ana", Random(seed), kit.knowledge.meaning, ideas, directed = true)
            val d = Director(two, "Ana", Floor(five.casts.first(), five.mode, child = false, agreed = true, can = Can(overlap = false), ideas = ideas), Repartee(two, "Ana", five.matters, random = Random(seed)), Random(seed), Can(overlap = false))
            val p = DirectedPartner(GroupPartner(talk), d, Scenario(five.situation, five.casts.first()[0], opener = "", others = five.casts.first().drop(1)), talk::alone)
            val open = p.open().filter { it.text.isNotEmpty() }
            p.begins(open[0])
            p.cut()
            val rest = p.answer("Yes, yes, I'm listening.", 1).all()
            assertEquals(open.drop(1).map { it.text }, rest.map { it.text })
            assertFalse(ideas["launch"]!!.stands == app.lingo.core.floor.Idea.Stands.AGREED)
            rest.forEach(p::begins)
            assertTrue("Good. A clear answer." in p.answer("Yes, let's go ahead.", 2).all().text())
        }
    }

    /** "Wait a moment, please." "Sorry?" Whoever cuts in with that still hears what they were about to say. */
    @Test
    fun whoeverCutsInAndNeedsAMomentHearsTheRestLater() {
        for (seed in 1..4) {
            val ideas = Ledger()
            val p = written(ideas, seed)
            val open = p.open().filter { it.text.isNotEmpty() }
            p.begins(open[0])
            p.cut()
            val time = p.answer("Wait a moment, please.", 1).all()
            assertEquals(Act.GIVE_TIME, time.single().act)
            time.forEach(p::begins)
            assertEquals("and then they go on where they were", open.drop(1).map { it.text }, p.answer("Okay, I'm back.", 2).all().map { it.text })
            assertTrue(ideas["pilot"]!!.stands == app.lingo.core.floor.Idea.Stands.OPEN)

            val q = written(Ledger(), seed)
            val first = q.open().filter { it.text.isNotEmpty() }
            first.take(2).forEach(q::begins)
            q.cut()
            val again = q.answer("Sorry, can you repeat that?", 1).all()
            assertTrue("slowly, as somebody asked for it", q.slow)
            assertEquals(listOf("Of course. ${first[1].text}") + first.drop(2).map { it.text }, again.map { it.text })
            again.forEach(q::begins)
            assertTrue("So, the small one." in q.answer("The small one.", 2).all().text())
            assertFalse(q.slow)
        }
    }

    /** The learner said nothing, and the others went on: that is part of the call as well when the line is cut afterwards. */
    @Test
    fun silencesBeforeTheLineWasCut() {
        for (seed in 1..4) for (directs in listOf(true, false)) {
            fun make(l: Ledger): Partner = if (directs) written(l, seed) else GroupPartner(GroupTalk(scene, people, "Ana", Random(seed), kit.knowledge.meaning, l))
            val ideas = Ledger()
            val whole = make(ideas)
            val before = arrayListOf(Turn(false, whole.open().text()))
            fun quiet(times: Int) = whole.silence(times)!!.all().also { before += Turn(false, it.text()) }
            quiet(1)
            quiet(2)
            before += Turn(true, "The big one downtown.")
            before += Turn(false, whole.answer("The big one downtown.", 1).all().text())
            quiet(1)
            quiet(2)
            val next = whole.answer("Next Monday.", 2).all()
            val same = Ledger()
            val again = make(same)
            assertNull(again.caughtUp(before))
            // How somebody finds the answer is left to chance; what the scene goes on with is not.
            fun asked(c: List<Cue>) = c.last { "?" in it.text }.let { it.who?.id to it.text }
            assertEquals("$seed, $directs", asked(next), asked(again.answer("Next Monday.", 2).all()))
            assertEquals(ideas["pilot"]?.details?.mapValues { it.value.value }, same["pilot"]?.details?.mapValues { it.value.value })
        }
    }

    /** The learner cut in, they said the rest, and then the line was cut: the words that moved nothing on then move nothing on now. */
    @Test
    fun cutInAndThenCutOff() {
        for (seed in 1..4) {
            val ideas = Ledger()
            val whole = written(ideas, seed)
            val open = whole.open().filter { it.text.isNotEmpty() }
            whole.begins(open[0])
            whole.cut()
            val before = arrayListOf(Turn(false, open.take(1).text()), Turn(true, "Yes, I can hear you."), Turn(false, whole.answer("Yes, I can hear you.", 1).all().text()))
            before += Turn(true, "The big one downtown.")
            before += Turn(false, whole.answer("The big one downtown.", 2).all().text())
            before += Turn(true, "Can you repeat that, please?")
            before += Turn(false, whole.answer("Can you repeat that, please?", 3).all().text())
            before += Turn(true, "No, I said the small one.")
            before += Turn(false, whole.answer("No, I said the small one.", 4).all().text())
            fun asked(c: List<Cue>) = c.last { "?" in it.text }.let { it.who?.id to it.text }
            val next = asked(whole.answer("More people go there every day.", 5).all())
            val same = Ledger()
            val again = written(same, seed)
            assertNull(again.caughtUp(before))
            assertEquals("what was put right is right", "the small one", same["pilot"]!!.details["store"]!!.value)
            assertEquals("$seed", next, asked(again.answer("More people go there every day.", 5).all()))
        }
    }

    /** What the director says by itself is said at the usual pace, and explains no word a second time. */
    @Test
    fun timeIsNotGivenSlowly() {
        val p = written()
        p.open()
        p.answer("Can you repeat that, please?", 1).all()
        assertTrue(p.slow)
        assertEquals(Act.GIVE_TIME, p.answer("Give me a second.", 2).all().single().act)
        assertFalse(p.slow)
        p.answer("What does pilot mean?", 3).all()
        val note = p.note
        assertEquals(Act.GIVE_TIME, p.answer("Hold on, let me think.", 4).all().single().act)
        assertNull("the word was $note", p.note)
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

    /** A line may wait for the next one while the model still writes. Pausing or going back to the plain talk takes nothing away. */
    @Test
    fun nothingIsLostWhileTheModelWrites() {
        for (leaves in listOf(true, false)) for (seed in 1..6) {
            val ideas = Ledger()
            val talk = GroupTalk(scene, people, "Ana", Random(3), kit.knowledge.meaning, ideas, directed = true)
            val opening = talk.open()
            var stopped: () -> Unit = {}
            val said = listOf("Marcus: Good. ", "Elena: The corner store is small, but it is close to the office. ", "Marcus: The mornings are busy there, and the evenings are quiet. ", "Elena: What do you think, Ana?")
            val model = object : Writer {
                override fun say(text: String): Flow<String> = kotlinx.coroutines.flow.flow {
                    said.forEachIndexed { i, s ->
                        if (i == 3) stopped()
                        emit(s)
                    }
                }
                override fun close() = Unit
            }
            val eager = Director(people, "Ana", Floor(cast, scene.mode, child = false, agreed = false, can = Can(), ideas = ideas), Repartee(people, "Ana", scene.matters, random = Random(seed)) { app.lingo.core.floor.Temper(eager = 0f) }, Random(seed), Can())
            val p = DirectedPartner(GroupMindPartner(model, scenario, Learner("Ana", false, 3.0), opening, talk, freeTurns = 1, ideas = ideas), eager, scenario, talk::alone)
            p.open()
            stopped = { if (leaves) p.leave() else p.stop(app.lingo.core.floor.Stopped.What.PAUSE) }
            val all = p.answer("I like the small one.", 1).all().text()
            for (x in said) assertTrue("$leaves, $seed: $all", x.substringAfter(": ").trim() in all)
        }
    }

    /** The line was cut, and a language model goes on: what was decided before still holds, for the scene and for the model. */
    @Test
    fun theModelGoesOnWithWhatWasDecided() {
        class Nothing : Writer {
            val asked = ArrayList<String>()
            override fun say(text: String): Flow<String> {
                asked += text
                return listOf("Marcus: Okay. What do you think, Ana?").asFlow()
            }
            override fun close() = Unit
        }
        for (directs in listOf(true, false)) {
            val ideas = Ledger()
            val talk = GroupTalk(scene, people, "Ana", Random(3), kit.knowledge.meaning, ideas, directed = directs)
            val opening = talk.open()
            val model = Nothing()
            val inner = GroupMindPartner(model, scenario, Learner("Ana", false, 3.0), opening, talk, freeTurns = 1, ideas = ideas)
            val p = if (directs) DirectedPartner(inner, director(ideas), scenario, talk::alone) else inner
            val before = listOf(
                Turn(false, opening.text()), Turn(true, "The small one, please."), Turn(false, "Marcus: Great. Why, Ana?"), Turn(true, "Can you repeat that, please?"), Turn(false, "Marcus: Why the small one?"),
                Turn(true, "Because it is cheaper."), Turn(false, "Elena: Good. Is it too much, Ana?"), Turn(true, "No, that is fine."),
            )
            p.caughtUp(before)!!.all()
            assertEquals("the small one", ideas["pilot"]!!.details["store"]!!.value)
            assertTrue(model.asked.single(), "It is decided: start with one store (the small one)." in model.asked.single())
            assertTrue("one moment for each answer, and none for whoever wants to hear it again: ${model.asked.single()}", "we only need one person to look after it" in model.asked.single())
        }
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
        // It is taken back, and nobody comes back to it the next time.
        val changed = call(ana, listOf("No, I want to change it."))
        assertTrue(changed.joinToString("\n"), changed.any { "let's look at it again" in it })
        assertNull("what does not hold any more", runBlocking { kit.study.agreement(ana, near.map { People[it] }, scene.situation.id) })
        // And decided once more, it is there again.
        assertTrue(call(ana, said).none { "Is that still right for you" in it })
        assertNotNull(runBlocking { kit.study.agreement(ana, near.map { People[it] }, scene.situation.id) })
        // With others, and for whoever wants to forget it, nothing is there.
        assertNull(runBlocking { kit.study.agreement(ana, people, scene.situation.id) })
        runBlocking { kit.dao.allFacts(ana.id).filter { Agreement.isOne(it.text) }.forEach { kit.dao.deleteFact(it.id) } }
        assertNull(runBlocking { kit.study.agreement(ana, near.map { People[it] }, scene.situation.id) })
    }

    /** "Can we go back to normal?" is enough: nobody presses any more, and the screen says so as well. */
    @Test
    fun outOfThePressureByVoice() {
        allowMicrophone()
        val ana = runBlocking { newProfile() }
        runBlocking { for (l in listOf(Lively.LIVELY, Lively.PRESSURE)) kit.settings.setLively(ana.id, l, true) }
        val five = kit.knowledge.groups.scenes.first { it.situation.title == "Cinco minutos para decidir" }
        World.enter()
        val c = RealCall(ana, Scenario(five.situation, "priya", opener = "", others = listOf("marcus")))
        c.session.start()
        try {
            assertTrue("${c.view} ${World.notes()}", c.until(CallPhase.LISTENING, 60))
            assertEquals(app.lingo.core.floor.Mode.PRESSURE, c.view.lively)
            World.say("Can we go back to normal?", inMs = 250)
            assertTrue("${c.view}", c.until(40) { it.turns == 1 && it.lively == app.lingo.core.floor.Mode.MEETING })
            c.session.plain()
            assertTrue("${c.view}", c.until(60) { it.lively == null && it.phase == CallPhase.LISTENING })
            World.say("Yes, let's go ahead.", inMs = 250)
            assertTrue("${c.view}", c.until(40) { it.turns == 2 })
            assertTrue("switched off is switched off", c.until(60) { it.phase == CallPhase.LISTENING } && c.view.lively == null)
        } finally {
            c.leave()
        }
    }

    /** One switch is above the others: whatever is still ticked below it does nothing by itself. */
    @Test
    fun withoutTheFirstChoiceTheOthersDoNothing() {
        allowMicrophone()
        val ana = runBlocking { newProfile() }
        runBlocking { for (l in listOf(Lively.SIGNS, Lively.OVERLAP, Lively.ACTING, Lively.REMEMBER, Lively.PRESSURE)) kit.settings.setLively(ana.id, l, true) }
        val turns = call(ana, listOf("I would take the small one.")) { assertNull(it.view.lively) }
        assertEquals(1, turns.count { it.startsWith("me: ") })
        assertTrue("nothing is kept", runBlocking { kit.dao.allFacts(ana.id) }.none { Agreement.isOne(it.text) })
        assertFalse(World.notes(), "conversa viva" in World.notes())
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
