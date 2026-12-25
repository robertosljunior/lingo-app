package app.lingo.core.floor

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.GroupScene
import app.lingo.core.scenario.Join
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Cue
import app.lingo.core.talk.GroupTalk
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The scenes of the app, played by people who listen to each other. */
class DirectorTest {
    private val stores = TestData.groups.scenes.first { it.situation.title == "Uma loja primeiro" }
    private val answers = listOf(
        "Yes, I think so.", "No, I don't like it.", "I'd pick the small one, because it's cheaper.", "The big one downtown.", "What do you think?", "Let's start next Monday.", "It's a good idea.", "I don't understand.", "Can you repeat, please?",
        "Give me a second.", "Can we skip this one?", "My brother is very funny and we always play together after school.", "I am sad today.", "I love it!", "We should wait.", "Twelve thousand is too much.",
    )

    private class Call(val scene: GroupScene, cast: List<String>, seed: Int, can: Can = Can(), sounds: Boolean = true, temper: Temper? = null, mode: Mode = scene.mode, child: Boolean = false) {
        val people = cast.map { People[it] }
        val ideas = Ledger()
        val talk = GroupTalk(scene, people, "Caio", Random(seed), TestData.meaning, ideas, directed = true)
        val floor = Floor(cast, mode, child, agreed = true, can = can, ideas = ideas)
        private val some = if (sounds) cast.flatMap { p -> listOf(Sound(p, Act.LISTEN, "$p-mm", 320), Sound(p, Act.LISTEN, "$p-yeah", 280), Sound(p, Act.LAUGH, "$p-ha", 400)) } else emptyList()
        val director = Director(people, "Caio", floor, Repartee(people, "Caio", scene.matters, some, Random(seed + 1)) { temper ?: Temper.of(it) }, Random(seed + 2), can, scene.situation.words)
        var over = false

        fun open(): List<Cue> = director.begin().let { talk.open().flatMap(director::add) + director.end() }

        fun hears(text: String): List<Cue> {
            val lost = talk.lost(text)
            val r = Understood.of(text, 0.95, director.question ?: talk.settles, lost = lost, people = people, answers = talk.timeIsTheAnswer(text))
            val first = director.heard(r)
            if (lost || r.wants == Reply.Wants.HELP) return directed(talk.answer(text))
            if (!first.goesOn) return first.cues
            return first.cues + directed(if (first.skips) talk.goOn() else talk.answer(text), begun = true)
        }

        private fun directed(a: GroupTalk.Answer, begun: Boolean = false): List<Cue> {
            over = a.ends
            if (!begun) director.begin()
            return a.cues.flatMap(director::add) + if (a.ends) director.rest() else director.end()
        }
    }

    private fun List<Cue>.words() = filter { it.who != null && it.text.isNotEmpty() }.joinToString("\n") { "${it.who!!.name}: ${it.text}" }

    /** "Good idea, Beto. If we start with one store…" comes from what Beto has said, and is gone when Beto takes it back. */
    @Test
    fun theSceneOfThePlan() {
        val kind = Temper(eager = 0f, doubting = 0f, merry = 0.5f, detail = 0.5f, warm = 1f)
        val doubter = kind.copy(doubting = 1f)
        val said = (1..20).map { Call(stores, listOf("marcus", "elena"), it, temper = kind).open().words() }
        assertTrue(said[0], said.all { "Let's start with one store" in it && it.trimEnd().endsWith("Which store would you pick, Caio?") })
        assertTrue(said.joinToString("\n\n"), said.all { Regex("Elena: (Good idea, Marcus\\. If we start with one store, we can compare costs|Good call, Marcus\\. We could try the smallest|I like that\\. One store means one team)").containsMatchIn(it) })
        val against = (1..20).map { Call(stores, listOf("marcus", "elena"), it, temper = doubter, mode = Mode.CASUAL).open().words() }
        assertTrue(against.joinToString("\n\n"), against.count { Regex("Elena: (I see your point, Marcus|Maybe, Marcus|I'm not so sure)").containsMatchIn(it) } >= 12)
        assertTrue("the same talk every time", said.toSet().size >= 3)

        // Beto withdraws it: nobody praises a plan that is off, and somebody asks what else there is.
        val c = Call(stores, listOf("marcus", "elena"), 3, temper = kind)
        c.director.begin()
        val marcus = People["marcus"]
        val lines = listOf(Cue(marcus, "Let's start with one store.", claims = listOf(Proposes("pilot", "start with one store"))), Cue(marcus, "No, forget it. Let's not do that this year.", claims = listOf(Proposes("pilot", "start with one store", yes = false))))
        val off = (lines.flatMap(c.director::add) + c.director.end()).words()
        assertFalse(off, Regex("Good idea|Good call|I like that").containsMatchIn(off))
        assertTrue(off, "instead" in off || "What else" in off)
    }

    /** What the learner decides is remembered to the end of the call. */
    @Test
    fun whatWasDecidedStays() {
        for (seed in 1..12) {
            val c = Call(stores, listOf("tom", "priya"), seed)
            c.open()
            val all = StringBuilder()
            for (a in listOf("I'd pick the small one on the corner.", "Because it's cheaper if something goes wrong.", "No, that's okay for a test.", "My friend could help on Saturdays, she is free.", "Let's start on Monday.", "No, that was everything."))
                all.append(c.hears(a).words()).append('\n')
            val end = all.toString()
            assertTrue(end, "So, the small one. Tell us why, Caio." in end)
            assertTrue(end, "So it's the small one first, and we start on Monday." in end)
            assertFalse(end, "the big one downtown first" in end || "No test for now" in end)
        }
        val c = Call(stores, listOf("tom", "priya"), 4)
        c.open()
        val no = listOf("No, I think we should wait.", "I'm worried about the price.", "Yes, that is too much.", "Nobody can help on Saturday.", "Next month.", "No, thank you.").joinToString("\n") { c.hears(it).words() }
        assertTrue(no, "Okay, no test for now. What worries you about it, Caio?" in no && "No test for now, and we talk about it again next month." in no)
        assertFalse(no, "So it's" in no)
    }

    /** The same with nobody directing: the scene remembers by itself, and plays as it is written. */
    @Test
    fun aSceneRemembersByItself() {
        val people = listOf("tom", "priya").map { People[it] }
        val t = GroupTalk(stores, people, "Caio", Random(2), TestData.meaning)
        val open = t.open()
        assertTrue("the written line", open.any { it.text == "Good idea, Tom. If we start with one store, we can compare costs before we expand." })
        assertTrue(open.none { it.murmur != null || it.act != null })
        assertTrue(t.answer("The big one downtown, I think.").cues.any { it.text == "So, the big one downtown. Tell us why, Caio." })
    }

    @Test
    fun whoComesInTooEarlyGetsTheFloorBack() {
        var seen = 0
        for (g in TestData.groups.scenes) for (cast in g.casts) for (seed in 1..4) {
            val c = Call(g, cast, seed, temper = Temper(eager = 1f, warm = 1f))
            val r = Random(seed)
            var cues = c.open()
            repeat(12) {
                val i = cues.indexOfFirst { it.act == Act.HOLD }
                if (i > 0) {
                    seen++
                    val cut = cues[i - 1]
                    val hold = cues[i]
                    val w = "${g.situation.title}:\n${cues.words()}"
                    assertTrue(w, cut.act == Act.YIELD && cut.join == Join.OVER && cut.text.endsWith("—") && cut.who != hold.who)
                    assertTrue(w, SpokenText.words(cut.text).size <= 4)
                    val over = cues.drop(i).indexOfFirst { it.act == Act.HAND_OVER } + i
                    assertTrue("nobody was given the floor: $w", over > i && cues[over].who == hold.who)
                    assertTrue("what the other finished: $w", cues.subList(i + 1, over).any { it.who == hold.who && it.act == null })
                    val then = cues.drop(over + 1).first { it.text.isNotEmpty() }
                    assertTrue("they say what they wanted to say, once: $w", then.who == cut.who && then.text.startsWith(cut.text.removeSuffix("—").trim()))
                    assertEquals("one dispute at a time: $w", 1, cues.count { it.act == Act.HOLD })
                }
                if (c.over) return@repeat
                cues = c.hears(answers.random(r))
            }
        }
        assertTrue("$seen times somebody came in too early", seen > 60)
    }

    /** Every scene, everybody who plays it, and a learner who says anything at all. */
    @Test
    fun everyCallHoldsTogether() {
        var murmurs = 0
        var calls = 0
        for (g in TestData.groups.scenes) for (cast in g.casts) for (seed in 1..3) {
            val c = Call(g, cast, seed)
            val r = Random(seed * 31 + cast.hashCode())
            calls++
            var cues = c.open()
            var turns = 0
            var heard = ""
            while (true) {
                val w = "${g.situation.title}, $cast, $seed, turn $turns:\n${cues.words()}"
                val said = cues.filter { it.text.isNotEmpty() && it.who != null }
                assertTrue("nothing was said, $w", said.isNotEmpty())
                assertTrue("a hole, $w", said.none { '{' in it.text || '[' in it.text || "  " in it.text })
                // Asked to say it again, somebody says the end of it again, whatever that is.
                if (!c.over && "repeat" !in heard && "understand" !in heard) assertTrue("nobody asks the learner anything, $w", said.takeLast(4).any { '?' in it.text || "Caio" in it.text || "Go on" in it.text || "Tell us" in it.text })
                assertTrue("two murmurs in a turn, $w", cues.count { it.murmur != null } <= 1 + cues.map { it.who }.distinct().size)
                for (q in cues) q.murmur?.let { m ->
                    murmurs++
                    val pieces = Clauses.of(q.text)
                    assertTrue(w, m.who != q.who && m.after in 1 until pieces.size)
                    assertFalse("a murmur over ${pieces[m.after - 1].next}, $w", Clauses.danger(pieces[m.after - 1].next, setOf("caio") + cast.map { People[it].name.lowercase() }))
                }
                assertTrue("nobody presses in ${g.mode}, $w", cues.none { it.act == Act.PRESS } || g.mode == Mode.PRESSURE)
                if (c.over || turns++ > 40) break
                heard = answers.random(r)
                cues = c.hears(heard)
            }
            assertTrue("a call that never ends: ${g.situation.title}", c.over)
        }
        assertTrue("$murmurs murmurs in $calls calls", murmurs > calls)
    }

    /** What sounded wrong when the scenes were read aloud. */
    @Test
    fun asPeopleTalk() {
        val names = Regex("Caio[^.!?]*[.!?][^.!?]*Caio")
        var doubts = 0
        for (g in TestData.groups.scenes) for (cast in g.casts) for (seed in 1..4) {
            val c = Call(g, cast, seed, temper = Temper(eager = 0.7f, doubting = 1f, warm = 0.8f))
            val r = Random(seed)
            var cues = c.open()
            repeat(10) {
                val w = "${g.situation.title}:\n${cues.words()}"
                for ((i, q) in cues.withIndex()) {
                    q.murmur?.let { m ->
                        val pieces = Clauses.of(q.text)
                        assertTrue("nothing to nod at yet: ${q.text}, $w", pieces.take(m.after).sumOf { SpokenText.words(it.text).size } >= 5)
                        assertFalse("over what the learner is asked: ${q.text}, $w", pieces[m.after].text.let { "Caio" in it || it.endsWith("?") } || "Caio" in pieces[m.after - 1].text)
                    }
                    // Nobody answers what they have not heard yet.
                    if (q.act == Act.HOLD) assertFalse("before it was said, $w", "bed" in cues[i + 1].text && "bed" in cues.drop(i + 2).firstOrNull { it.act == null }?.text.orEmpty())
                    if (q.act == Act.HOLD) assertFalse("the learner was called and nobody asked them anything, $w", "Caio" in cues[i - 1].text)
                    if (q.act == Act.CLARIFY || q.act == Act.PRESS) assertFalse("twice the same name: ${q.text}", names.containsMatchIn(q.text))
                    assertFalse("a sentence begins small: ${q.text}, $w", Regex("[a-z][.!?] [a-z]").containsMatchIn(q.text))
                    // A doubt about somebody's plan is answered by them, and with something that fits it.
                    val idea = q.takeIf { it.act == Act.OBJECT }?.let { g.matters.firstOrNull { m -> m.doubts.any { d -> d.substringBefore("{") .trim().let { x -> x.isNotEmpty() && q.text.startsWith(x) } } } }
                    if (idea != null) {
                        doubts++
                        val next = cues.drop(i + 1).firstOrNull { it.text.isNotEmpty() }
                        assertTrue("a doubt in the air: ${q.text}, $w", next != null && next.who != q.who)
                        if (next!!.act == Act.ANSWER) assertTrue("${q.text} ${next.text}", next.text in idea.replies.values || next.text in idea.answers)
                    }
                }
                val told = cues.indexOfLast { it.text.endsWith("Tell us why, Caio.") || it.text.startsWith("Caio, guess") }
                if (told >= 0) assertTrue("asked twice, $w", cues.drop(told + 1).none { it.act == Act.INVITE })
                if (c.over) return@repeat
                cues = c.hears(answers.random(r))
            }
        }
        assertTrue("$doubts doubts", doubts > 30)
    }

    /** Whoever sees to it that people listen to each other never makes the learner wait for it: the first words go straight through. */
    @Test
    fun theFirstWordsWaitForNobody() {
        var held = 0
        var turns = 0
        var took = 0L
        for (g in TestData.groups.scenes) for (cast in g.casts) for (seed in 1..3) {
            val c = Call(g, cast, seed, temper = Temper(eager = 1f, warm = 1f))
            var written = c.talk.open()
            repeat(8) {
                val lines = written.filter { it.who != null }
                c.director.begin()
                val from = System.nanoTime()
                lines.forEachIndexed { i, l -> if (c.director.add(l).isEmpty() && l.react == null) if (i == 0) assertTrue("${g.situation.title}: ${l.text}", false) else held++ }
                c.director.end()
                took += System.nanoTime() - from
                turns++
                written = c.talk.moment().ifEmpty { return@repeat }
            }
        }
        println("DIRECTOR: $turns turns, ${took / turns / 1000} µs each, $held lines held back until the next one was written")
        assertTrue("$held", held > 0)
        assertTrue("${took / turns} ns for a turn", took / turns < 3_000_000)
    }

    /** The learner has said no: the scene goes another way, with the director and without, and nobody packs for a trip that is off. */
    @Test
    fun afterANoNobodyGoesOnAsIfItWereAYes() {
        val held = mapOf(
            "Quatro dias livres" to Regex("(?<!no )\\b(lake|cabin|train)\\b|we leave", RegexOption.IGNORE_CASE), "Uma loja primeiro" to Regex("one store first|small one first|look after it\\. The|When should we start", RegexOption.IGNORE_CASE),
            "Cinco minutos para decidir" to Regex("we launch|before we start|in May", RegexOption.IGNORE_CASE),
        )
        val no = listOf("No, I'd rather say no to that. Let's not do it.", "I'm tired.", "Nobody that I know.", "I don't know yet.", "Maybe next month.", "I like that.", "Thank you.")
        for ((title, wrong) in held) for (directed in listOf(true, false)) for (seed in 1..4) {
            val g = TestData.groups.scenes.first { it.situation.title == title }
            val said = StringBuilder()
            if (directed) {
                val c = Call(g, g.casts.first(), seed)
                c.open()
                for (a in no) if (!c.over) said.append(c.hears(a).words()).append('\n')
            } else {
                val t = GroupTalk(g, g.casts.first().map { People[it] }, "Caio", Random(seed), TestData.meaning)
                t.open()
                for (a in no) said.append(t.answer(a).cues.words()).append('\n')
            }
            assertFalse("$title, ${if (directed) "directed" else "as written"}:\n$said", wrong.containsMatchIn(said))
            assertFalse("a hole: $said", '{' in said || "[if" in said)
        }
        // "Nobody" after "what can you bring?" is an answer, and no veto.
        val c = Call(TestData.groups.scenes.first { it.situation.title == "Festa surpresa" }, listOf("grace", "leila"), 2)
        c.open()
        c.hears("At my house.")
        c.hears("Nothing, I'm sorry.")
        assertTrue("the party is still on", c.ideas["party"]!!.yes)
        assertEquals("at your house", c.ideas["party"]!!.details["place"]!!.value)
    }

    /** One no does not call off what the story needs: they ask once more, and nobody says "all right" to it first. */
    @Test
    fun aSurprisePartyIsNotCalledOffByTheFirstNo() {
        for ((title, id) in listOf("Festa surpresa" to "party", "O mundo de blocos" to "house")) for (seed in 1..6) {
            val g = TestData.groups.scenes.first { it.situation.title == title }
            val c = Call(g, g.casts.first(), seed)
            c.open()
            val said = c.hears("No, I don't want to do that. Let's not do it.")
            assertTrue("$title: ${said.words()}", said.first().text in g.matters.first().pleas.map { it.replace("{name}", "Caio") })
            assertEquals("whoever had the idea", c.ideas[id]!!.by, said.first().who!!.id)
            assertTrue("and it stands", c.ideas[id]!!.yes)
            assertTrue("the story goes on", said.size > 2)
        }
    }

    /** The film has been watched and the plane is there: nobody begins again with what was open an hour ago. A learner who says little is asked for more, and that is all. */
    @Test
    fun nobodyDigsUpWhatIsOver() {
        for (title in listOf("Que filme vamos ver?", "Voo atrasado")) for (seed in 1..8) {
            val g = TestData.groups.scenes.first { it.situation.title == title }
            val c = Call(g, g.casts.first(), seed)
            c.open()
            val turns = ArrayList<List<Cue>>()
            for (a in listOf("Something funny.", "I don't know yet.", "I'm tired today.", "I like that.", "Maybe next month.", "That's fine.", "Thank you.")) if (!c.over) turns += c.hears(a)
            val end = turns.drop(5).flatten().filter { it.who != null }
            assertTrue("$title, $seed: ${end.words()}", end.none { it.act?.says == true || it.act == Act.INVITE })
        }
    }

    /** "What do you need from us to finish it?" "I need more time." Heard in the laboratory: "No hurry, Caio. We can wait." */
    @Test
    fun moreTimeMayBeTheAnswer() {
        val g = TestData.groups.scenes.first { it.situation.title == "O projeto atrasado" }
        for (seed in 1..6) {
            val c = Call(g, g.casts.first(), seed)
            c.open()
            c.hears("The design changed three times.")
            c.hears("The payments page.")
            val said = c.hears("I need more time.").words()
            assertTrue(said, "Yes! Thank you, Caio!" in said && "Friday" in said)
        }
        // Where nobody has asked about it, it is what it always was.
        val c = Call(stores, listOf("marcus", "elena"), 1)
        c.open()
        assertFalse("somebody waits", c.hears("I need more time.").words().contains("three thousand"))
    }

    @Test
    fun whoeverDoesNotKnowIsNotCalledInteresting() {
        val g = TestData.groups.scenes.first { it.situation.title == "O projeto atrasado" }
        for (seed in 1..12) for (a in listOf("I don't know yet.", "Hmm, I'm not sure.", "I have no idea.")) {
            val t = GroupTalk(g, g.casts.first().map { People[it] }, "Caio", Random(seed), TestData.meaning)
            t.open()
            val first = t.answer(a).cues.first().text
            assertFalse(first, listOf("interesting", "Good answer", "Right, got it", "agree", "nice", "the same", "All right!").any { it in first })
        }
    }

    /** Every scene in which something is decided, with a learner who refuses it: in build/refused.txt, for whoever wants to read it. */
    @Test
    fun aRefusalInEveryScene() {
        val out = StringBuilder()
        for (g in TestData.groups.scenes.filter { it.matters.isNotEmpty() }) {
            val c = Call(g, g.casts.first(), 1)
            out.append("\n## ${g.situation.title}  ${g.matters.joinToString { it.id + " = " + it.what }}\n").append(c.open().words()).append('\n')
            for (a in listOf("No, I don't want to do that. Let's not do it.", "I don't know yet.", "I'm tired today.", "I like that.", "Maybe next month.", "That's fine.", "Thank you.")) {
                if (c.over) break
                val said = c.hears(a).words()
                out.append("  CAIO: $a   [${c.ideas.all.joinToString { it.id + if (it.yes) "+" else "-" }}]\n$said\n")
            }
        }
        java.io.File("build/refused.txt").apply { parentFile.mkdirs() }.writeText(out.toString())
        assertFalse("a hole", '{' in out || "[if" in out)
    }

    /** "And then?" is what one says to somebody who tells a story: they go on, and nobody finds it a good question. */
    @Test
    fun whoeverTellsAStoryGoesOn() {
        val cake = TestData.groups.scenes.first { it.situation.title == "O bolo na festa errada" }
        for (seed in 1..6) for (a in listOf("Oh no! What happened then?", "And then?", "Really?", "No way!", "Tell me more!")) {
            val c = Call(cake, cake.casts.first(), seed)
            c.open()
            val said = c.hears(a).filter { it.text.isNotEmpty() }
            assertTrue("$a: ${said.words()}", said.first().text in listOf("Wait, there's more.", "Listen to this.", "I'm getting there!", "It gets better.") && said[1].who == said[0].who && "Happy Birthday" in said[1].text)
        }
    }

    @Test
    fun askingForTimeOrToGoOn() {
        val c = Call(stores, listOf("marcus", "elena"), 5)
        c.open()
        val time = c.hears("Give me a second, please.")
        assertTrue(time.words(), time.single().act == Act.GIVE_TIME)
        assertNotNull("the question still stands", c.talk.settles)
        val on = c.hears("The small one.").words()
        assertTrue(on, "So, the small one." in on)
        val skipped = c.hears("Can we skip this one?").words()
        assertTrue(skipped, Regex("(come back to|for later)").containsMatchIn(skipped.lines().first()) && "Who pays for it" in skipped)
    }

    @Test
    fun pressureOnlyWhereItWasAskedFor() {
        val five = TestData.groups.scenes.first { it.situation.title == "Cinco minutos para decidir" }
        assertEquals(Mode.PRESSURE, five.mode)
        val c = Call(five, listOf("leila", "elena"), 2)
        c.open()
        val beside = "Well, there are many things to think about in this company."
        val first = c.hears(beside)
        assertTrue("first a kind question: ${first.words()}", first.single().act == Act.CLARIFY && first.single().text.endsWith("Do we go ahead or not, Leila?".replace("Leila", "Caio")))
        val second = c.hears(beside)
        assertTrue("then a straight one: ${second.words()}", second.single().act == Act.PRESS && "Do we go ahead or not, Caio?" in second.single().text)
        val third = c.hears(beside)
        assertTrue("and then they go on: ${third.words()}", third.none { it.act == Act.PRESS || it.act == Act.CLARIFY } && third.size > 1)
        // Whoever answers, asks for help or needs time is never pressed.
        val kind = Call(five, listOf("leila", "elena"), 3)
        kind.open()
        assertTrue(listOf("Give me a second.", "I don't understand.", "Yes, let's go ahead.").flatMap(kind::hears).none { it.act == Act.PRESS || it.act == Act.CLARIFY })
        val meeting = Call(five, listOf("leila", "elena"), 2, mode = Mode.MEETING)
        meeting.open()
        assertTrue((1..5).flatMap { meeting.hears(beside) }.none { it.act == Act.PRESS })
    }

    @Test
    fun withoutSoundsPeopleNod() {
        val g = stores
        val cues = (1..20).flatMap { Call(g, g.casts.first(), it, sounds = false).open() }
        assertTrue(cues.mapNotNull { it.murmur }.let { m -> m.isNotEmpty() && m.all { it.clip == null } })
        val alone = (1..20).flatMap { Call(g, g.casts.first(), it, can = Can(signs = false, sounds = false, overlap = false)).open() }
        assertTrue("switched off, nobody makes a sign or cuts in", alone.none { it.murmur != null || it.act?.sign == true || it.act in listOf(Act.HOLD, Act.YIELD, Act.HAND_OVER) })
        assertNull(alone.firstOrNull { it.clip != null })
    }
}
