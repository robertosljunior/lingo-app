package app.lingo.core.floor

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.Mark
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Cue
import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What people really answer, and what is made of it. Each sentence here was misread once: an independent review of the group calls found them. */
class AnswersInCallsTest {
    private fun scene(title: String) = LivelyCall.scene(title)

    /** The call at the place where somebody asks, with everything that was [said] before. */
    private fun at(title: String, vararg said: String, seed: Int = 4): LivelyCall = LivelyCall(scene(title), seed = seed).also { c ->
        c.open()
        said.forEach { c.hears(it) }
    }

    private class Row(val title: String, val before: List<String>, val heard: String, /** Whether the plan holds; null while nobody has decided. */ val plan: Boolean?, /** What was chosen, or null. */ val chosen: String? = null)

    private fun MutableList<String>.check(rows: List<Row>, seeds: IntRange = 1..5) {
        for (r in rows) for (seed in seeds) {
            val c = at(r.title, *r.before.toTypedArray(), seed = seed)
            val q = c.director.question ?: c.talk.settles
            if (q == null) {
                this += "${r.title}, $seed: nobody asks anything"
                continue
            }
            val said = c.hears(r.heard).words()
            val idea = c.ideas[q.matter]!!
            val stands = if (idea.stands == Idea.Stands.OPEN) null else idea.yes
            val now = idea.details[q.about]?.value
            // A plan that was agreed on before stays as it was when only a detail is asked for.
            if (stands != r.plan || now != r.chosen) this += "${r.title}, $seed: \"${q.text}\" \"${r.heard}\" -> plan $stands, $now; meant ${r.plan}, ${r.chosen}\n    ${said.replace("\n", "\n    ")}"
        }
    }

    private fun assertRead(vararg rows: Row) = assertTrue(ArrayList<String>().also { it.check(rows.toList()) }.joinToString("\n\n"), ArrayList<String>().also { it.check(rows.toList()) }.isEmpty())

    /** Friday is why, and Saturday is what they want. */
    @Test
    fun whatWasChosenAndNotWhatWasNamedFirst() {
        val lake = listOf("The lake, please.")
        val date = listOf("The small one.", "Because it's cheaper.", "No, it's fine.", "My friend can help.")
        assertRead(
            Row("Quatro dias livres", lake, "I can't leave before Saturday.", true, "on Saturday"),
            Row("Quatro dias livres", lake, "I don't think I can leave before Saturday.", true, "on Saturday"),
            Row("Quatro dias livres", lake, "I work on Friday, so Saturday is better.", true, "on Saturday"),
            Row("Quatro dias livres", lake, "We can go on Saturday.", true, "on Saturday"),
            Row("Quatro dias livres", lake, "Let's go on Saturday.", true, "on Saturday"),
            Row("Quatro dias livres", lake, "Can we go on Saturday?", true, "on Saturday"),
            Row("Quatro dias livres", lake, "Not on Friday. Saturday, please.", true, "on Saturday"),
            Row("Quatro dias livres", lake, "Friday or Saturday.", true, null),
            Row("Quatro dias livres", lake, "Why do we have to go on Friday?", true, null),
            Row("Quatro dias livres", lake, "Why so late? Let's go on Thursday.", true, "on Thursday"),
            Row("Uma loja primeiro", emptyList(), "I don't like the big one.", null, null),
            Row("Uma loja primeiro", emptyList(), "I don't think the small one is a good choice.", null, null),
            Row("Uma loja primeiro", emptyList(), "The small one is too small, so the big one.", true, "the big one downtown"),
            Row("Uma loja primeiro", emptyList(), "The big one is too big. I'd take the small one.", true, "the small one"),
            Row("Uma loja primeiro", emptyList(), "Yes, please.", null, null),
            Row("Uma loja primeiro", emptyList(), "Yes, I can hear you.", null, null),
            Row("Uma loja primeiro", emptyList(), "Yes, that's a good idea.", true, null),
            Row("Uma loja primeiro", emptyList(), "I think we should wait.", false, null),
            Row("Uma loja primeiro", date, "I don't think we can start on Monday.", true, null),
            Row("Uma loja primeiro", date, "Not on Monday.", true, null),
            Row("Uma loja primeiro", date, "Let's start next Monday.", true, "on Monday"),
            Row("Praia ou montanha?", emptyList(), "The mountains are cheaper than the beach.", null, "the mountains"),
            Row("Praia ou montanha?", emptyList(), "I hate the beach, so the mountains.", null, "the mountains"),
            Row("Praia ou montanha?", emptyList(), "The beach is more crowded in summer.", null, null),
            Row("Praia ou montanha?", emptyList(), "I'd rather go to the beach, because I love the sea.", true, "the beach"),
            Row("Uma pizza para todos", listOf("I like cheese.", "I eat everything."), "One big pizza for the three of us.", true, "one big pizza"),
            Row("Uma pizza para todos", listOf("I like cheese.", "I eat everything."), "One pizza and two juices.", true, "one big pizza"),
            Row("Uma pizza para todos", listOf("I like cheese.", "I eat everything."), "We'd like one big pizza and three juices, please.", true, "one big pizza"),
            Row("Uma pizza para todos", listOf("I like cheese.", "I eat everything."), "Two, please.", null, "two pizzas"),
            Row("Que filme vamos ver?", listOf("I like funny films."), "No, the one with dinosaurs, please.", false, "the one with dinosaurs"),
            Row("Que filme vamos ver?", listOf("I like funny films."), "I don't like scary films, because I can't sleep after.", null, null),
            Row("Que filme vamos ver?", listOf("I like funny films."), "Yes, the fridge!", true, "the one about the fridge"),
        )
    }

    /** "I'd like something else" is no answer yet, and no reason to stay at home: they ask what, once. */
    @Test
    fun somethingElseIsAskedFor() {
        for (heard in listOf("I would like something else.", "Something else, please.", "No, something else.", "No, I'd like something else.")) for (seed in 1..5) {
            val c = at("Quatro dias livres", seed = seed)
            val back = c.hears(heard)
            assertTrue("$heard: ${back.words()}", back.words().trimEnd().endsWith("?") && listOf("Where would you like to go", "What sounds better").any { it in back.words() })
            assertFalse("the trip stays", c.ideas["cabin"]!!.stands == Idea.Stands.REFUSED)
            val then = c.hears(if (seed % 2 == 0) "The mountains, please." else "To my grandmother's farm.").words()
            assertTrue(then, (if (seed % 2 == 0) "The mountains!" else "Somewhere else!") in then && "last train" in then)
        }
    }

    /** What sounds like a wish is an answer where they have asked for just that. */
    @Test
    fun wishesAndAnswers() {
        val shop = listOf("The small one.", "Because it's cheaper.")
        val late = listOf("It is late.", "The design is a problem.")
        val date = late + listOf("I need two people.", "The first page.")
        val rows = listOf(
            Triple("Uma loja primeiro" to shop, "It's too much.", "See? I'm not the only one."), Triple("Uma loja primeiro" to shop, "Yes, that's too much.", "See? I'm not the only one."),
            Triple("Uma loja primeiro" to shop, "Yes, it's too much money for a test.", "See? I'm not the only one."),
            Triple("O projeto atrasado" to date, "I need more time.", "two weeks more"), Triple("O projeto atrasado" to date, "It's too hard.", "two weeks more"),
            Triple("O projeto atrasado" to date, "That's too much for me.", "two weeks more"), Triple("O projeto atrasado" to date, "It's hard for me.", "two weeks more"),
            Triple("O projeto atrasado" to late, "More time!", "Yes! Thank you, Caio!"), Triple("O projeto atrasado" to late, "I need more time.", "Yes! Thank you, Caio!"), Triple("O projeto atrasado" to late, "More time, please.", "Yes! Thank you, Caio!"),
            Triple("A torre impossível" to listOf("Yes, I have.", "Left!"), "Wait a second!", "Okay, waiting"), Triple("A torre impossível" to listOf("Yes, I have.", "Left!"), "Wait, wait a moment!", "Okay, waiting"),
        )
        val wrong = ArrayList<String>()
        for ((where, heard, expected) in rows) for (seed in 1..5) {
            val c = at(where.first, *where.second.toTypedArray(), seed = seed)
            val wants = c.reads(heard).wants
            val said = c.hears(heard).words()
            if (wants != Reply.Wants.NOTHING || expected !in said) wrong += "${where.first}, $seed: \"$heard\" $wants\n    ${said.replace("\n", "\n    ")}"
        }
        assertTrue(wrong.joinToString("\n\n"), wrong.isEmpty())
        val road = at("Perdidos na estrada", "In the middle of nowhere.", "Left.", "Some rock, please.", "I sleep.")
        assertEquals(Reply.Wants.NOTHING, road.reads("Let's go on.").wants)
        val on = road.hears("Let's go on.").words()
        assertTrue(on, "Good. We'll be there before dark." in on)
        // And where nobody has asked for it, it is still a wish.
        val c = at("Uma loja primeiro")
        assertEquals(listOf(Reply.Wants.OUT, Reply.Wants.TIME, Reply.Wants.SKIP, Reply.Wants.SKIP, Reply.Wants.TIME), listOf("It's too much.", "I need more time.", "Let's go on.", "Can we go on, please?", "Wait a second!").map { c.reads(it).wants })
        assertEquals(Reply.Wants.TIME, at("Que filme vamos ver?").reads("Hold on, let me think.").wants)
    }

    /** "Let's launch in May" is as good as a yes, whatever words were expected. Only whoever goes around the question is pressed, and nobody who says goodbye. */
    @Test
    fun nobodyIsPressedForAnAnswerInOtherWords() {
        val five = "Cinco minutos para decidir"
        assertRead(
            Row(five, emptyList(), "Let's launch in May.", true, "yes"), Row(five, emptyList(), "I think we should launch in May.", true, "yes"), Row(five, emptyList(), "We are ready, so let's launch.", true, "yes"),
            Row(five, emptyList(), "I agree with Leila, May is good.", true, "yes"), Row(five, emptyList(), "I want to launch it now.", true, "yes"), Row(five, emptyList(), "My answer is positive.", true, "yes"),
            Row(five, emptyList(), "Of course we launch it.", true, "yes"), Row(five, emptyList(), "I say yes, but only with a smaller budget.", true, "yes"), Row(five, emptyList(), "I'm sorry, but I can't say yes.", false, "not yet"),
            Row(five, emptyList(), "It's not a good moment for this.", false, "not yet"), Row(five, emptyList(), "No, we should wait until May.", false, "not yet"), Row(five, emptyList(), "Not now, it's too risky.", false, "not yet"),
            Row(five, emptyList(), "Why do we have to launch in May?", null, null), Row(five, emptyList(), "I don't want to launch it now.", false, "not yet"),
        )
        fun pressed(c: LivelyCall, heard: String) = c.hears(heard).any { it.act == Act.CLARIFY || it.act == Act.PRESS }
        for (seed in 1..6) {
            assertFalse(pressed(at(five, seed = seed), "My team has worked hard for this."))
            assertTrue(pressed(at(five, seed = seed), "It depends on many things."))
            assertTrue(pressed(at(five, seed = seed), "Well, maybe, it's a complicated question."))
            for (bye in listOf("Sorry, I have to go. Bye!", "I really have to go now, bye!", "Bye bye, I have to leave now.")) {
                val c = at(five, "Yes, let's go ahead.", "The customers are asking for it.", "I need the numbers first.", seed = seed)
                val said = c.hears(bye)
                assertTrue("$bye: ${said.words()}", c.over && said.none { it.act == Act.CLARIFY || it.act == Act.PRESS } && "Bye" in said.words())
            }
        }
    }

    /** A sentence is asked for once more, once. Whoever is never heard well gets on all the same. */
    @Test
    fun whoeverIsNotHeardWellIsAskedOnce() {
        for (seed in 1..5) {
            val c = at("Uma loja primeiro", seed = seed)
            val said = (1..4).map { c.hears("The small one on the corner.", certainty = 0.5) }
            assertEquals("the first question: ${said.map { it.words() }}", Act.CHECK, said[0].single().act)
            assertTrue("and they go on", said[1].none { it.act == Act.CHECK } && "the small one" in said[1].words())
            assertTrue(said.count { t -> t.any { it.act == Act.CHECK } } <= 2)
        }
        // And nobody answers in the same breath what they have asked to hear again.
        val party = at("Festa surpresa", seed = 2).hears("No, I don't like it.", certainty = 0.4)
        assertEquals(party.words(), listOf(Act.CHECK), party.map { it.act })
    }

    /** They insist once, and then the wish of the learner counts for as much as the story allows. */
    @Test
    fun nobodyInsistsTwice() {
        for ((title, id) in listOf("Festa surpresa" to "party", "O mundo de blocos" to "house")) for (seed in 1..8) {
            val pleas = scene(title).matters.first { it.id == id }.pleas.map { it.replace("{name}", "Caio") }
            val c = at(title, seed = seed)
            val first = c.hears("No, I don't like it.").words()
            val second = c.hears("I don't like it, let's not do it.").words()
            assertTrue(first, pleas.any { it in first })
            assertFalse(second, pleas.any { it in second })
            assertTrue("the story goes on", c.ideas[id]!!.yes)
        }
    }

    /** Whoever cheers for something cheers for what was chosen: nobody says "Breakfast on the train!" to a Friday that is only the reason for Saturday. */
    @Test
    fun theyAnswerWhatWasChosen() {
        val lake = listOf("The lake, please.")
        val rows = listOf(
            Triple("Quatro dias livres" to lake, "I work on Friday, so Saturday is better.", "That's a short trip" to "Friday morning"), Triple("Quatro dias livres" to lake, "Friday, not Saturday.", "Friday morning" to "short trip"),
            Triple("Praia ou montanha?" to emptyList(), "The mountains are cheaper than the beach.", "Thank you! Fresh air" to "what I'm talking about"),
            Triple("Praia ou montanha?" to emptyList(), "I hate the beach, so the mountains.", "Thank you! Fresh air" to "what I'm talking about"),
            Triple("Uma loja primeiro" to emptyList(), "The small one is too small, so the big one.", "Downtown? Brave." to "Nobody gets angry there"), Triple("Uma loja primeiro" to emptyList(), "I don't like the big one.", "one store. Tell us why" to "Downtown? Brave."),
            Triple("Uma pizza para todos" to listOf("I like cheese."), "I don't eat meat.", "Me neither." to "Wonderful"), Triple("Uma pizza para todos" to listOf("I like cheese."), "No milk for me, it makes me sick.", "Me neither." to "Wonderful"),
            Triple("Uma pizza para todos" to listOf("I like cheese."), "No, I eat everything.", "Wonderful. The easy one." to "Me neither"),
            Triple("Cinco minutos para decidir" to emptyList(), "Let's launch in May.", "Good. A clear answer." to "Somebody had to say it"), Triple("Cinco minutos para decidir" to emptyList(), "It's not a good moment for this.", "Somebody had to say it" to "A clear answer"),
            Triple("O projeto atrasado" to listOf("It is late.", "The design is a problem.", "I need two people.", "The first page."), "I need more time.", "Thank you for being honest" to "Excellent"),
        )
        val wrong = ArrayList<String>()
        for ((where, heard, words) in rows) for (seed in 1..5) at(where.first, *where.second.toTypedArray(), seed = seed).hears(heard).words().let { said ->
            if (words.first !in said || words.second in said) wrong += "${where.first}, $seed: \"$heard\"\n    ${said.replace("\n", "\n    ")}"
        }
        assertTrue(wrong.joinToString("\n\n"), wrong.isEmpty())
    }

    /** Each written moment gives the learner something to say, also when nobody says their name or somebody makes a joke behind it: nobody asks "What do you think, Caio?" as well. */
    @Test
    fun oneQuestionAtATime() {
        var ends = 0
        val twice = ArrayList<String>()
        val answers = listOf("Yes, I think so.", "I don't know.", "I like it a lot.", "It was in the kitchen.", "My brother is very funny.")
        for (g in TestData.groups.scenes) for (cast in g.casts) for (seed in 1..2) {
            val c = LivelyCall(g, cast, seed)
            val r = Random(seed * 77 + cast.hashCode())
            var cues = c.open()
            var turn = 0
            while (!c.over && turn++ < 30) {
                if (c.written.any { it.asks == LEARNER }) {
                    ends++
                    if (cues.any { it.act == Act.INVITE }) twice += "${g.situation.title}: ${cues.words()}"
                }
                cues = c.hears(answers.random(r))
            }
        }
        assertTrue("${twice.size} of $ends:\n${twice.take(3).joinToString("\n\n")}", twice.isEmpty() && ends > 500)
    }

    /** "What do we do if it rains?" is asked by the scene itself: nobody asks it before as a doubt of their own. */
    @Test
    fun nobodyAsksWhatTheSceneIsGoingToAsk() {
        fun words(t: String) = SpokenText.words(t.replace(Regex("\\{[^}]*\\}"), "")).map { it.lowercase() }.toSet()
        val twice = ArrayList<String>()
        for (g in TestData.groups.scenes) for (m in g.matters) for (d in m.doubts) for (q in d.split(Regex("(?<=[.!?])\\s+")).filter { it.endsWith("?") }) {
            val own = g.beats.flatMap { it.lines }.filter { l -> l.marks.none { it.kind == Mark.Kind.REACTS } }.flatMap { it.text.split(Regex("(?<=[.!?])\\s+")) }.filter { it.endsWith("?") }
            own.filter { o -> words(o).let { x -> x.size > 2 && x.count { it in words(q) } >= x.size * 0.7 } }.forEach { twice += "${g.situation.title}: \"$q\" and \"$it\"" }
        }
        assertTrue(twice.joinToString("\n"), twice.isEmpty())
    }

    /** Heard on a virtual phone: "From which day are you free?" "From Friday, I think." "I didn't know that about you, Ana." */
    @Test
    fun aDayIsWrittenDownAndNotAdmired() {
        for (seed in 1..20) {
            val c = at("Quatro dias livres", "No, I would rather stay at home this time.", seed = seed)
            val said = c.hears("From Friday, I think.").words()
            assertTrue(said, "So we meet at my place on Friday." in said && listOf("about you", "so you", "interesting", "the same", "agree with", "like that", "did you hear").none { it in said })
        }
    }

    /** The app will misunderstand somebody again. Whoever says so is heard, and does not have to answer the wrong question first. */
    @Test
    fun whoeverIsMisunderstoodSaysSo() {
        for (heard in listOf("No, I said Saturday.", "No, Saturday!", "Sorry, I meant on Saturday.", "Hey, I said Saturday, not Friday.")) for (seed in 1..4) {
            val c = at("Quatro dias livres", "The lake, please.", "On Friday.", seed = seed)
            val said = c.hears(heard).words()
            assertTrue("$heard: $said", "Oh, on Saturday! Sorry, Caio. Caio, what can you bring?" in said && said.lines().size == 1)
            assertEquals("on Saturday", c.ideas["cabin"]!!.details["day"]!!.value)
            assertTrue("What do we do if it rains?" in c.hears("I can bring some games.").words())
        }
        val five = at("Cinco minutos para decidir", "Yes, let's go ahead.")
        val no = five.hears("No, I said no!").words()
        assertTrue(no, "Oh, so it's a no! Sorry, Caio." in no && !five.ideas["launch"]!!.yes)
        // An answer to what they are asking now is no correction, and neither is what holds already.
        for (heard in listOf("No, nothing.", "No, but on Saturday I can cook for everybody.", "No, I work on Saturday.", "Friday, I said Friday.", "I can bring the coffee.")) {
            val c = at("Quatro dias livres", "The lake, please.", "On Friday.")
            val said = c.hears(heard).words()
            assertFalse("$heard: $said", "Sorry" in said)
            assertEquals("on Friday", c.ideas["cabin"]!!.details["day"]!!.value)
        }
        // The plain talk hears it as well.
        val people = scene("Quatro dias livres").casts.first().map { People[it] }
        val t = app.lingo.core.talk.GroupTalk(scene("Quatro dias livres"), people, "Caio", Random(3), TestData.meaning)
        t.open()
        t.answer("The lake, please.")
        t.answer("On Friday.")
        assertTrue(t.answer("No, I said Saturday.").cues.single().text.startsWith("Oh, on Saturday! Sorry, Caio."))
        t.answer("Some food.")
        assertTrue(t.answer("I like reading.").cues.any { "The lake, on Saturday, and nobody forgets the coffee." in it.text })
    }

    /** One word is a little: they would like to hear more. Whoever has just said why is not asked why. */
    @Test
    fun oneWordIsNotMuch() {
        val asked = HashSet<String>()
        for (seed in 1..20) {
            val c = at("Uma loja primeiro", "The small one.", seed = seed)
            val said = c.hears("Coffee.").words()
            asked += said
            assertFalse(said, "why" in said.lowercase())
            assertTrue(said, said.lines().size == 1)
        }
        assertTrue("$asked", asked.any { "Tell us more" in it } && asked.any { "we're listening" in it })
    }

    /** "Can you repeat that?" is about the last thing that was said to the learner, and not about what the others asked each other. */
    @Test
    fun whatIsSaidAgain() {
        for ((title, again) in listOf("Que bicho eu sou?" to "Caio, your turn. Ask me something about it.", "Perdidos na estrada" to "Where are we?", "Entrevista com duas pessoas" to "?", "Cinco minutos para decidir" to "Do we go ahead or not, Caio?")) {
            val c = at(title)
            val said = c.hears("Can you repeat that, please?").words()
            assertTrue("$title: $said", said.trimEnd().endsWith(again) && said.lines().size == 1)
            // Whoever asks for help hears it once more, and not "Okay, let's do that."
            val helped = at(title).hears("Can you help me, please?").words()
            assertTrue("$title: $helped", helped.trimEnd().endsWith(again) && listOf("say it again", "Once more", "Listen").any { it in helped })
        }
        // "I asked Caio!" is said to somebody else.
        val road = at("Perdidos na estrada", "In the middle of nowhere.").hears("Can you repeat, please?").words()
        assertTrue(road, road.trimEnd().endsWith("left or right?"))
    }

    /** A learner who has the name of somebody on the call: what these two say to each other is answered between them. */
    @Test
    fun aNamesakeIsNotAsked() {
        var doubts = 0
        for (seed in 1..12) {
            val c = LivelyCall(scene("Um bichinho novo"), listOf("sofia", "camila"), seed, learner = "Camila", temper = Temper(eager = 0f, doubting = 1f, warm = 0.8f))
            var cues = c.open()
            repeat(8) {
                val i = cues.indexOfFirst { it.act == Act.OBJECT }
                if (i >= 0) {
                    doubts++
                    assertTrue("a doubt in the air: ${cues.words()}", cues.drop(i + 1).any { it.act == Act.ANSWER })
                }
                if (!c.over) cues = c.hears(listOf("A cat, maybe.", "I like dogs.", "Yes, she is right.", "I don't know.")[it % 4])
            }
        }
        assertTrue("$doubts", doubts > 3)
    }

    // ---------------------------------------------------------------- what they had decided the last time

    private fun decided(title: String, yes: Boolean = true, vararg details: Pair<String, String>): Agreement = scene(title).let { g ->
        g.matters.first().let { m -> Agreement(g.situation.id, g.situation.title, listOf(Agreement.Settled(m.id, m.what, g.casts.first().first(), yes, details.toMap()))) }
    }

    private fun again(title: String, a: Agreement, seed: Int = 2) = LivelyCall(scene(title), seed = seed, past = a).also { it.open() }

    /** Every plan of every scene, and either answer that it can have had. */
    @Test
    fun everyPlanCanBeRemembered() {
        var asked = 0
        var still = 0
        for (g in TestData.groups.scenes) for (m in g.matters) for (yes in listOf(true, false)) for (seed in 1..3) {
            val details = if (yes) m.asks.associate { it.about to (listOf("on Friday", "the small one", "at home").firstOrNull { a -> it.read(a).isNotEmpty() } ?: "that one") } else emptyMap()
            val c = LivelyCall(g, seed = seed, past = Agreement(g.situation.id, g.situation.title, listOf(Agreement.Settled(m.id, m.what, g.casts.first().first(), yes, details))))
            val w = "${g.situation.title}, ${m.id}, $yes"
            val open = c.open().words()
            assertFalse("$w: $open", '{' in open)
            val proposed = g.beats.indexOfFirst { b -> b.lines.any { l -> l.marks.any { it.kind == Mark.Kind.PROPOSES && it.matter == m.id } } }
            if (proposed > g.beats.size - 4) {
                assertFalse("they would have to propose it once more, so nobody speaks of it: $w: $open", "still right" in open)
                continue
            }
            asked++
            assertTrue("$w: $open", "Is that still right for you, Caio?" in open)
            val on = c.hears("Yes, it is.").words()
            assertTrue("$w: $on", on.isNotEmpty() && '{' !in on)
            assertEquals(w, yes, c.ideas[m.id]!!.yes)
            assertFalse("proposed once more, $w", c.written.any { l -> l.claims.any { it is Proposes && it.idea == m.id } })
            // "Still on Friday, Caio?" "No." And then they ask when, and not whether it is Friday.
            repeat(8) {
                val q = c.written.lastOrNull { it.text.startsWith("Still ") }
                if (q == null) {
                    if (!c.over) c.hears("I like that.")
                    return@repeat
                }
                still++
                val back = c.hears("No.").words()
                assertTrue("$w: ${q.text} No. $back", back.trimEnd().endsWith("?") && !(q.question!!.yesOrNo && q.question!!.text.replace("{name}", "Caio") in back))
            }
        }
        assertTrue("$asked times asked, $still times about one thing", asked > 40 && still > 5)
    }

    private val asked = "Is that still right for you, Caio?"
    private val fromTheStart = "Okay, then let's look at it again."

    @Test
    fun whatStillHolds() {
        val small = decided("Uma loja primeiro", true, "store" to "the small one")
        for (heard in listOf("Yes.", "Yes, it is.", "That's right.", "Of course.", "I think so.", "It is.", "Right.", "Yeah, why not?", "The small one, yes.", "Sounds good.", "Nothing changed.", "Yes, nothing has changed.", "No changes.", "I didn't change my mind.", "No problem.", "Still the same."))
            for (seed in 1..4) {
                val c = again("Uma loja primeiro", small, seed)
                val said = c.hears(heard).words()
                assertTrue("$heard: $said", "So, the small one. Tell us why, Caio." in said && "all at once" !in said)
                assertTrue(heard, c.ideas["pilot"]!!.yes)
            }
        // It does not hold any more, or nobody is sure: they go through it once more.
        for (heard in listOf("No.", "No, I want to change it.", "I don't know.", "I'm not sure any more.", "Not any more.", "Not really.", "Hmm, no.", "Sorry, no.", "Maybe not.", "Unfortunately, no.", "It's not right.", "I don't remember.", "I want something different now.", "I'm sorry, I have to cancel.", "Maybe. I have to see how much work I have.")) {
            val c = again("Uma loja primeiro", small)
            val said = c.hears(heard).words()
            assertTrue("$heard: $said", fromTheStart in said && "Let's start with one store" in said)
            assertTrue("open again", c.ideas["pilot"]!!.let { it.stands == Idea.Stands.OPEN && it.details.isEmpty() })
        }
        // An old no that still holds is a no, and a yes to it does not turn it around.
        val c = again("Uma loja primeiro", decided("Uma loja primeiro", yes = false))
        val said = c.hears("Yes.").words()
        assertTrue(said, "Okay, no test for now." in said && !c.ideas["pilot"]!!.yes)
        for (heard in listOf("No, let's do it!", "No.", "No, it's a good idea.")) assertTrue(heard, fromTheStart in again("Uma loja primeiro", decided("Uma loja primeiro", yes = false)).hears(heard).words())
        // What nobody has understood is asked for once more, and then they go on.
        val d = again("Uma loja primeiro", small)
        val back = d.hears("What did we decide?").words()
        assertTrue(back, back.endsWith(asked) && back.lines().size == 1)
        assertTrue("So, the small one." in d.hears("Yes, that's right.").words())
    }

    /** One thing about it is another now. Nobody has to begin again because of it, and nobody hears "nothing to change then". */
    @Test
    fun oneThingHasChanged() {
        val trip = decided("Quatro dias livres", true, "place" to "the lake", "day" to "on Friday")
        for ((heard, place, day) in listOf(
            Triple("No, Saturday is better.", "the lake", "on Saturday"), Triple("No, on Saturday.", "the lake", "on Saturday"), Triple("Yes, but on Saturday.", "the lake", "on Saturday"), Triple("What about the beach?", "the beach", "on Friday"),
            Triple("I prefer the beach now.", "the beach", "on Friday"), Triple("No, the beach.", "the beach", "on Friday"), Triple("Not on Friday.", "the lake", null), Triple("Yes, but I can't on Friday.", "the lake", null),
            Triple("Yes, the lake, but can we leave one day later?", "the lake", null), Triple("I thought about the beach, but no, the lake is fine. On Saturday.", "the lake", "on Saturday"),
        )) for (seed in 1..3) {
            val c = again("Quatro dias livres", trip, seed)
            val said = c.hears(heard).words()
            val now = c.ideas["cabin"]!!
            assertTrue("$heard: $said", now.yes && now.details["place"]?.value == place && now.details["day"]?.value == day)
            assertTrue("$heard: $said", "All right. ${place.replaceFirstChar { it.uppercase() }}!" in said && "nothing to change" !in said && fromTheStart !in said)
            assertTrue("$heard: $said", if (day == null) "Which day can you leave, Caio?" in said else "Still $day, Caio?" in said)
        }
        // Where the scene does not ask for it any more, they ask for it at once.
        for (heard in listOf("Can we change the place?", "Not the lake, please.", "Yes, but somewhere else.")) {
            val c = again("Quatro dias livres", trip)
            val said = c.hears(heard).words()
            assertTrue("$heard: $said", said.endsWith("Where would you like to go, Caio?") || said.endsWith("What sounds better to you, Caio?"))
            assertTrue("All right. The mountains!" in c.hears("The mountains.").words() && c.ideas["cabin"]!!.details["day"]!!.value == "on Friday")
        }
        // The party cannot be called off, and it can be somewhere else.
        val party = again("Festa surpresa", decided("Festa surpresa", true, "place" to "at your house"))
        val said = party.hears("No, at the park.").words()
        assertTrue(said, "balloons" !in said && party.ideas["party"]!!.details["place"]!!.value == "in the park")
        // An old no, and now they know where to go.
        val no = again("Quatro dias livres", decided("Quatro dias livres", yes = false))
        val now = no.hears("I want to go to the beach.").words()
        assertTrue(now, "All right. The beach!" in now && no.ideas["cabin"]!!.yes)
    }

    /** "Still on Friday, Caio?" */
    @Test
    fun stillOnFriday() {
        fun asked(seed: Int) = again("Quatro dias livres", decided("Quatro dias livres", true, "place" to "the lake", "day" to "on Friday"), seed).also { assertTrue("Still on Friday, Caio?" in it.hears("Yes, it is.").words()) }
        for (seed in 1..3) {
            for (heard in listOf("Yes.", "Yes, Friday is fine.", "Of course.", "I think so.")) assertTrue(heard, "So we leave on Friday." in asked(seed).hears(heard).words())
            for (heard in listOf("No, on Saturday.", "Saturday is better.", "I work on Friday now, so Saturday.")) assertTrue(heard, "So we leave on Saturday." in asked(seed).hears(heard).words())
            for (heard in listOf("No.", "Not on Friday.", "I can't on Friday.", "Sorry, no.", "Friday is not good any more.", "I'm not sure.")) asked(seed).hears(heard).words().let { assertTrue("$heard: $it", it.endsWith("Okay. Which day can you leave, Caio?")) }
        }
    }

    /** Nobody has answered, or the learner would rather go on: what was decided holds, and the beginning is not played as well. */
    @Test
    fun nobodyBeginsTwice() {
        for (seed in 1..5) for (way in listOf("silence", "skip")) {
            val c = again("Uma loja primeiro", decided("Uma loja primeiro", true, "store" to "the small one"), seed)
            val then = if (way == "silence") c.silent(1).let { c.silent(2) } else c.hears("Can we skip this one?")
            assertTrue("$way: ${then.words()}", "So, the small one. Tell us why, Caio." in then.words())
            val next = c.hears("Because it's cheaper.").words()
            assertFalse("$way: $next", "Let's start with one store" in next || "Then we go on from there" in next)
            assertTrue("$way: $next", "Who pays for it" in next)
        }
    }

    /** Out of the pressure by voice: from then on it is a meeting. */
    @Test
    fun outOfThePressure() {
        val c = at("Cinco minutos para decidir")
        assertEquals(Mode.PRESSURE, c.floor.mode)
        assertEquals(Act.SUPPORT, c.hears("Can we go back to normal?").first().act)
        assertEquals(Mode.MEETING, c.floor.mode)
        assertTrue((1..3).flatMap { c.hears("It depends on many things.") }.none { it.act == Act.PRESS })
    }

    /** What a language model asks in its own words: only the same question is the same question. */
    @Test
    fun anotherQuestionOfTheModel() {
        val leila = People["leila"]
        for ((title, id, about) in listOf(Triple("Que filme vamos ver?", "film", "pick"), Triple("O projeto atrasado", "date", "when"), Triple("Um bichinho novo", "pet", "yes"), Triple("Uma pizza para todos", "big", "count"))) {
            val q = scene(title).matters.first { it.id == id }.asks.first { it.about == about }
            val written = listOf(Cue(People["grace"], q.text.replace("{name}", "Caio"), question = q, asks = LEARNER))
            for (t in listOf("Really?", "A fridge?", "Are you hungry, Caio?", "Do you like salt, Caio?", "What do you think?", "What's the name of that dog, Caio?")) assertEquals("$title: $t", null, Retold(written).of(Cue(leila, t)).question)
            assertEquals("the same words", q, Retold(written).of(Cue(leila, q.text.replace("{name}", "Caio"))).question)
        }
        val day = scene("Quatro dias livres").matters.first().asks.first { it.about == "day" }
        val written = listOf(Cue(People["grace"], "Which day can you leave, Caio?", question = day, asks = LEARNER))
        for (t in listOf("When can you leave, Caio?", "So what day is good for you?")) assertEquals(t, day, Retold(written).of(Cue(leila, t)).question)
    }
}
