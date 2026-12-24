package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.PlayerContext
import app.lingo.core.scenario.ScenarioFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class TalkTest {
    private val factory = ScenarioFactory(TestData.book, Random(4))
    private val adult = PlayerContext(3.0, false)
    private fun scene(id: String) = factory.cast(TestData.book.situations.first { it.id == id }, adult, People["olivia"])

    @Test
    fun everySceneCanBePlayedToTheEndWithoutAModel() {
        val answers = listOf(
            "I want to talk about it because it is important for me", "Yes, I think so, thank you very much for the help", "I am not sure but maybe tomorrow in the morning",
            "It was a very good experience and I loved it", "No, I don't have any problem with that today", "I would like to know the price of this one",
        )
        for (s in TestData.book.situations) {
            val talk = GuidedTalk(factory.cast(s, adult, null), "Ana", Random(1), TestData.book.talk(s.id), meaning = TestData.meaning)
            val said = ArrayList<String>()
            var turns = 0
            while (turns < 30) {
                val r = talk.answer(answers[turns++ % answers.size])
                assertTrue(r.text.isNotBlank())
                said += r.text
                if (r.ends) break
            }
            assertTrue("${s.id} took $turns", turns in 5..11)
            assertEquals("${s.id} repeats itself", said.size, said.toSet().size)
            assertTrue(said.last().contains("Ana"))
        }
    }

    @Test
    fun helpIsAlwaysGiven() {
        val s = scene("travel-check-in-no-hotel")
        fun talk() = GuidedTalk(s, "Ana", Random(2), TestData.book.talk(s.situation.id), meaning = TestData.meaning)
        assertTrue(talk().answer("Sorry, can you repeat that please").let { it.slow && s.opener in it.text })
        assertTrue(talk().answer("I don't understand").slow)
        assertTrue(talk().answer("").slow)
        talk().answer("What does booking mean?").let { assertTrue(it.text, "a room that you asked for" in it.text && it.note?.portuguese == "reserva") }
        talk().answer("What do you mean?").let { assertTrue(it.text, it.slow && "Did you ask for a room" in it.text) }
        assertTrue(talk().answer("How old are you").text.contains("twenty-nine"))
        assertTrue(talk().answer("Where are you from").text.contains("London"))
        assertTrue(talk().answer("Are you a robot").text.contains("character in the Lingo app"))
    }

    @Test
    fun shortAnswersGetAPushButNotForever() {
        val t = GuidedTalk(scene("travel-check-in-no-hotel"), "Ana", Random(3), TestData.book.talk("travel-check-in-no-hotel"), meaning = TestData.meaning)
        t.answer("Yes, my name is Ana Souza")
        val replies = List(8) { t.answer("Two").text }
        assertEquals(replies.size, replies.toSet().size)
        assertTrue(t.progress > 0.8f)
    }

    @Test
    fun everySceneHasAllOfItsTalk() {
        for (s in TestData.book.situations) {
            val t = TestData.book.talk(s.id) ?: error("${s.id} has no talk")
            assertEquals(s.id, 3, t.goals.size)
            assertTrue(s.id, t.goals.all { it.size >= 3 } && t.easier.size == s.lines.size && t.reactions.size == s.lines.size && t.surprise != null)
            assertTrue(s.id, t.facts.size >= 3 && t.words.size >= 3)
        }
    }

    @Test
    fun questionsAreAnsweredOrAdmitted() {
        val id = "travel-check-in-no-hotel"
        fun talk() = GuidedTalk(scene(id), "Ana", Random(2), TestData.book.talk(id), meaning = TestData.meaning)
        for (q in listOf("How much is it?", "What does it cost?", "I'd like to know the price")) talk().answer(q).let { assertTrue("$q: ${it.text}", "ninety pounds" in it.text) }
        talk().answer("Do you have a pool?").let { assertTrue(it.text, "no pool" in it.text) }
        for (q in listOf("What is the weather like in London today?", "Who won the football match yesterday?")) {
            val r = talk().answer(q).text
            assertTrue("$q: $r", TestData.book.talk(id)!!.facts.none { it.answer in r } && "think so" !in r && Regex("not sure|don't know|can't help").containsMatchIn(r))
        }
    }

    @Test
    fun goalsNeedTheRightIntention() {
        val t = TestData.book.talk("travel-check-in-no-hotel")!!
        fun after(vararg said: String) = GoalTracker(scene("travel-check-in-no-hotel").situation.goals, t.goals).also { g -> said.forEach(g::hear) }.achieved
        assertEquals(listOf(false, false, false), after("I like long walks and good food very much", "What is the weather like in London today?", "I don't want a quiet room", "It is very important for me to travel"))
        assertEquals(listOf(true, false, true), after("My name is Pedro and I have a booking.", "I'd like a quiet room."))
        val price = GoalTracker(listOf("Ask the price"), listOf(listOf("How much is it?")))
        price.hear("I don't need the price."); assertEquals(listOf(false), price.achieved)
        price.hear("What does it cost?"); assertEquals(listOf(true), price.achieved)
    }

    /** The very things the scene tells the learner to say must not be met with "I don't know", at any moment of the talk. */
    @Test
    fun whatTheSceneAsksForIsAnswered() {
        val admits = Regex("not sure about that one|really don't know|have to check that")
        val chat = listOf("I think it is a good idea for me", "It was on the table near the window", "My brother told me about this place", "We walked along the river all day", "The green one looks better to me")
        var asked = 0; var refused = 0
        for (s in TestData.book.situations) for (w in TestData.book.talk(s.id)!!.goals.flatten()) for (k in s.lines.indices) {
            if (Gist.of(w).asks == false && !w.trim().endsWith("?")) continue
            val t = GuidedTalk(factory.cast(s, adult, null), "Ana", Random(7), TestData.book.talk(s.id), meaning = TestData.meaning)
            if ((0 until k).any { t.answer(chat[it % chat.size]).ends }) continue
            asked++
            t.answer(w).text.let { if (admits.containsMatchIn(it)) { refused++; if (k < 2) println("ANSWERS not answered [${s.id}] $w -> $it") } }
        }
        println("ANSWERS $refused of $asked goals said aloud were not answered")
        assertTrue("$refused of $asked", asked > 900 && refused * 100 <= asked)
    }

    @Test
    fun answeringAndAskingMovesTheTalkOn() {
        val id = "travel-check-in-no-hotel"
        val t = GuidedTalk(scene(id), "Ana", Random(11), TestData.book.talk(id), meaning = TestData.meaning)
        t.answer("Good evening. Yes, my name is Ana Souza.")
        t.answer("Two nights. Is breakfast included?").text.let { assertTrue(it, "breakfast is included" in it && "How many nights" !in it) }
        fun fresh() = GuidedTalk(scene(id), "Ana", Random(11), TestData.book.talk(id), meaning = TestData.meaning)
        // A wish is accepted, thanks and hello answer nothing, and nobody is asked the same thing three times in a row.
        fresh().answer("Could I have a room with a big bed, please?").text.let { assertTrue(it, "How many nights" in it && "not sure" !in it) }
        fresh().answer("Hello! How much is it?").text.let { assertTrue(it, "ninety pounds" in it && "Did you ask for a room" in it || "did you ask for a room" in it) }
        fresh().let { x -> x.answer("How much is it?"); x.answer("Is there a pool?") }.text.let { assertTrue(it, "no pool" in it && "ask for a room" !in it) }
        fresh().answer("I'm fine, thank you. And you?").text.let { assertTrue(it, "don't know" !in it && "not sure" !in it) }
        fresh().answer("Can I ask you a question?").text.let { assertEquals("Of course! Go ahead.", it) }
        assertEquals("a price is a price, not a hard word", true, "ninety pounds" in fresh().answer("What's the price?").text)
    }

    @Test
    fun ordersAndStoriesAreNotQuestions() {
        for (s in listOf("Don't open the oven too early.", "Do one small thing every day.", "When you mix these two things, it makes bubbles.", "What scares me is that people will talk less.", "When I was a child I lived there.", "Have a nice day."))
            assertEquals(s, false, Gist.of(s).asks)
        for (s in listOf("Where is the bathroom", "What time do you close", "How much is it", "Do you have a pool", "Who broke the vase", "How about the blue one", "What happened"))
            assertEquals(s, true, Gist.of(s).asks)
        for (s in listOf("Can I have the fish?", "I'd like a quiet room.", "Could you help me with my bags")) assertEquals(s, null, Gist.of(s).asks)
    }

    @Test
    fun aNetworkTicksOnlyTheLikeliestGoalAndOnlyWhenSure() {
        val net = object : Intention {
            override val sure = 0.8f
            override fun of(goal: String, said: String) = when {
                "zebra" in said && goal.startsWith("Say hello") -> 0.95f
                "zebra" in said -> 0.9f
                "giraffe" in said -> 0.79f
                else -> 0f
            }
        }
        val g = GoalTracker(listOf("Say hello", "Ask the price"), listOf(listOf("Good morning."), listOf("How much is it?")), net)
        g.hear("Something about a giraffe."); assertEquals(listOf(false, false), g.achieved)
        g.hear("Something about a zebra."); assertEquals(listOf(true, false), g.achieved)
        // The same sentence again does the goal that was already reached, not the next best.
        g.hear("Something about a zebra."); assertEquals(listOf(true, false), g.achieved)
    }

    /** Every example, with itself hidden, against its own goal and those of other scenes. The numbers go to the report. */
    @Test
    fun howOftenGoalsAreFollowed() {
        val scenes = TestData.book.situations.map { it to TestData.book.talk(it.id)!! }
        val all = scenes.flatMap { (s, t) -> t.goals.flatMap { g -> g.map { s.id to it } } }
        val random = Random(3)
        var own = 0; var n = 0; var wrong = 0; var m = 0
        for ((s, t) in scenes) for ((g, ways) in t.goals.withIndex()) {
            for (w in ways) { n++; if (GoalTracker(listOf(s.goals[g]), listOf(ways - w)).also { it.hear(w) }.achieved[0]) own++ }
            for ((id, x) in all.shuffled(random).take(8)) if (id != s.id) { m++; if (GoalTracker(listOf(s.goals[g]), listOf(ways)).also { it.hear(x) }.achieved[0]) wrong++ }
        }
        println("GOALS words only: $own of $n reached, $wrong of $m wrongly")
        assertTrue("$wrong of $m", wrong * 100 <= m)
    }

    @Test
    fun textIsCutLikeInTraining() {
        val w = WordPieces(listOf("[PAD]", "[UNK]", "[CLS]", "[SEP]", "ask", "the", "price", "how", "much", "is", "it", "?", "cafe", "##s", "don", "'", "t"))
        assertEquals(listOf(7, 8, 9, 10, 11), w.pieces("How much is it?"))
        assertEquals(listOf(12, 13, 14, 15, 16, 1), w.pieces("Cafés don't xyz"))
        val p = w.pair("Ask the price", "How much?")
        assertEquals(listOf(2L, 4L, 5L, 6L, 3L, 7L, 8L, 11L, 3L), p.ids.toList())
        assertEquals(listOf(0L, 0L, 0L, 0L, 0L, 1L, 1L, 1L, 1L), p.types.toList())
        assertEquals(128, w.pair("price", "much ".repeat(300)).ids.size)
    }

    @Test
    fun startersFitTheQuestion() {
        assertEquals("Because…", Starters.forQuestion("I see. Why do you want to go there?").first())
        assertTrue(Starters.forQuestion("Would you like some tea?").first().startsWith("Yes, please"))
        assertTrue(Starters.forQuestion("No question here.").isNotEmpty())
    }

    @Test
    fun goalsFollowTheTalk() {
        val g = GoalTracker(listOf("Say you have a booking and give your name", "Ask what is included", "Ask for a quiet room"))
        g.hear("Hello, I have a booking, my name is Ana")
        assertEquals(listOf(true, false, false), g.achieved)
        g.hear("Yes")
        assertEquals(listOf(true, false, false), g.achieved)
        g.hear("Is breakfast included?")
        g.hear("Could I have a quiet room, please?")
        assertEquals(listOf(true, true, true), g.achieved)
    }

    @Test
    fun repliesAreSpokenWhileTheyAreWritten() {
        val s = SentenceSplitter()
        val text = "Hi! Mr. Brown is here at 5 p.m. today. Isn't that great? I think so. Well"
        val out = ArrayList<String>()
        for (c in text.chunked(3)) out += s.add(c)
        s.rest()?.let { out += it }
        assertEquals(text.replace(" ", ""), out.joinToString("").replace(" ", ""))
        assertTrue("$out", out.any { it.contains("Mr. Brown is here") })
        assertTrue("$out", out.size in 4..5)
    }

    // -- face ------------------------------------------------------------------------------------

    /** A vowel is a buzz with two resonances. */
    private fun vowel(f1: Double, f2: Double, sr: Int = 16000, seconds: Double = 0.6): FloatArray {
        val n = (sr * seconds).toInt()
        val out = DoubleArray(n)
        for (h in 1..36) {
            val f = 120.0 * h
            fun peak(c: Double, w: Double) = 1 / (1 + ((f - c) / w) * ((f - c) / w))
            val a = (peak(f1, 90.0) + 0.55 * peak(f2, 130.0) + 0.02) / h.toDouble().let { kotlin.math.sqrt(it) }
            for (i in 0 until n) out[i] += a * sin(2 * PI * f * i / sr)
        }
        val m = out.maxOf { abs(it) }
        return FloatArray(n) { (0.5 * out[it] / m).toFloat() }
    }

    private fun settle(x: FloatArray) = LipSync(16000).feed(x).last()

    @Test
    fun vowelsShapeTheMouth() {
        val aa = settle(vowel(750.0, 1150.0))
        val ee = settle(vowel(300.0, 2300.0))
        val oo = settle(vowel(320.0, 800.0))
        println("aa $aa\nee $ee\noo $oo")
        assertTrue(aa.open > ee.open + 0.15f && aa.open > oo.open + 0.15f)
        assertTrue(ee.shape > 0.4f && oo.shape < -0.2f && abs(aa.shape) < 0.3f)
        val hum = settle(FloatArray(9600) { (0.3 * sin(2 * PI * 130 * it / 16000) + 0.1 * sin(2 * PI * 260 * it / 16000)).toFloat() })
        assertTrue("$hum", hum.press > 0.8f && hum.open < 0.1f)
        val silence = settle(FloatArray(9600))
        assertTrue(silence.open < 0.01f)
    }

    @Test
    fun mouthClosesAfterTheSentence() {
        val l = LipSync(24000)
        l.feed(vowel(700.0, 1200.0, 24000))
        assertTrue(l.finish().last().open < 0.05f)
    }

    @Test
    fun facesMoveSmoothlyAndBlinkLikePeople() {
        val a = Actor(5)
        a.turn(Mood.LISTENING)
        var last = a.step(0.016f, Mouth.CLOSED)
        var blinks = 0
        var closed = false
        repeat(60 * 60) { i ->
            if (i % 600 == 0) a.turn(Mood.entries[(i / 600) % Mood.entries.size])
            val p = a.step(1 / 60f, if (i % 40 < 20) Mouth(0.7f, 0.2f, 0f) else Mouth.CLOSED)
            assertTrue("head jumps", abs(p.yaw - last.yaw) < 0.06f && abs(p.pitch - last.pitch) < 0.12f && abs(p.roll - last.roll) < 0.06f)
            assertTrue(abs(p.smile - last.smile) < 0.08f && p.blink in 0f..1f && abs(p.yaw) <= 1f)
            if (p.blink > 0.8f && !closed) blinks++
            closed = p.blink > 0.8f
            last = p
        }
        println("blinks per minute $blinks")
        assertTrue("$blinks", blinks in 10..30)
        assertFalse(last == Pose())
    }

    /** "I don't know" sounds less like a machine when it says what it does not know. */
    @Test
    fun whoeverDoesNotKnowHasUnderstoodTheQuestion() {
        val s = TestData.book.situations.first { it.id == "travel-check-in-no-hotel" }
        fun reply(q: String) = GuidedTalk(factory.cast(s, adult, null), "Ana", Random(7), TestData.book.talk(s.id), meaning = TestData.meaning).answer(q).text
        for ((q, begins) in listOf("When does the museum open?" to "When? ", "Where can I buy an umbrella?" to "Where? ", "Who lives in the castle?" to "Who? ", "Why is the river green?" to "Why? ")) assertTrue("$q -> ${reply(q)}", reply(q).startsWith(begins))
        assertTrue(reply("Do you sell umbrellas?").let { it.startsWith("Hmm") || it.startsWith("Good question") })
    }
}
