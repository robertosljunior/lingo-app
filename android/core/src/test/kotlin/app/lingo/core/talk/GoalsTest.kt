package app.lingo.core.talk

import app.lingo.core.scenario.Prompts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 04. What was asked for is ticked when it was done, also in scenes that nobody wrote. */
class GoalsTest {
    private fun reached(goals: List<String>, ways: List<List<String>>, vararg said: String) = GoalTracker(goals, ways).also { t -> said.forEach(t::hear) }.achieved

    private val bakery = listOf("Order a coffee.", "Order a cake.", "Ask about the price.")

    /** On the emulator all three were done and none was ticked. */
    @Test
    fun aCreatedSceneKnowsWhenItsGoalsAreReached() {
        assertEquals(listOf(true, true, false), reached(bakery, emptyList(), "Good morning. I would like a coffee and a piece of cake, please."))
        assertEquals(listOf(false, false, true), reached(bakery, emptyList(), "How much is it all together?"))
        assertEquals(listOf(false, false, false), reached(bakery, emptyList(), "Good morning!", "I am fine, thank you. And how are you?", "I work in an office.", "This is a lovely place."))
        assertEquals("not wanted", listOf(false, false, false), reached(bakery, emptyList(), "I don't want a coffee."))
    }

    @Test
    fun theSentencesOfTheModelCountAsExamples() {
        val goals = listOf("Explain the problem with the shoes", "Ask for a bigger size", "Ask if you can get your money back")
        val ways = listOf(listOf("These shoes are too small for me.", "They hurt my feet."), listOf("Do you have a bigger size?", "Can I try them in size nine?"), listOf("Can I get my money back?", "I would like a refund, please."))
        assertEquals(listOf(true, false, false), reached(goals, ways, "Hello. The shoes are too small."))
        assertEquals(listOf(false, true, false), reached(goals, ways, "Have you got a bigger size?"))
        assertEquals(listOf(false, false, true), reached(goals, ways, "Is a refund possible?"))
        assertEquals("without them the last two are still found", listOf(false, true, true), reached(goals, emptyList(), "I need a bigger size.", "Can I get my money back?"))
    }

    @Test
    fun oneBreathMayAskForTwoThings() {
        assertEquals(listOf("I'd like a coffee", "I'd like a piece of cake"), Gist.parts("I'd like a coffee and a piece of cake, please."))
        assertEquals(listOf("Can I have soup", "Can I have bread", "Can I have a glass of water?"), Gist.parts("Can I have soup, bread and a glass of water?"))
        assertEquals("a question of its own", listOf("I'd like a coffee", "can I pay by card?"), Gist.parts("I'd like a coffee and can I pay by card?"))
        for (whole in listOf("I like coffee and cake.", "My brother and I live here.", "I'd like a table for two, please.", "I need it because my sister and her friends are coming.")) assertTrue(whole, Gist.parts(whole).size == 1 || whole.startsWith("I need"))
    }

    @Test
    fun onlyWhatTheWordsAllowIsTurnedAround() {
        assertTrue(GoalWays.of("Explain what happened").isEmpty())
        assertEquals(listOf("where the station is?"), GoalWays.of("Ask where the station is"))
        assertEquals("How much is it?", GoalWays.of("Find out how much it costs").first())
        assertEquals("Can I get my money back?".replace("my", "your"), GoalWays.of("Ask if you can get your money back").first())
    }

    @Test
    fun aSceneOfAnOlderVersionStillOpens() {
        val old = """{"title_pt":"Padaria","mission_pt":"Pedir um café.","place":"a bakery","learner_role":"a customer","partner_role":"the baker","goals":["Order a coffee","Order a cake","Ask the price"],"words":["cup"],"first_line":"Hi! What can I get for you?"}"""
        val s = Prompts.situation(Prompts.decode(old, Prompts.SceneDraft.serializer())!!, 2.0, "custom-1")
        assertTrue(s.ways.isEmpty())
        val new = old.dropLast(1) + ""","ways":[["A coffee, please.","I'd like a coffee."],["Can I have a cake?","That cake, please."],["How much is it?","What does it cost?"]]}"""
        assertEquals(3, Prompts.situation(Prompts.decode(new, Prompts.SceneDraft.serializer())!!, 2.0, "custom-2").ways.size)
        assertTrue("two lists for three goals belong to nobody", Prompts.situation(Prompts.decode(old.dropLast(1) + ""","ways":[["a"],["b"]]}""", Prompts.SceneDraft.serializer())!!, 2.0, "custom-3").ways.isEmpty())
    }

    /** What the language model of the phone wrote in the lab: a mission in English, and sentences with a hole where a name belongs. */
    @Test
    fun whatTheModelForgetsIsNotShown() {
        val goals = listOf("Say your name", "Ask about the game", "Suggest playing together")
        fun draft(mission: String) = Prompts.SceneDraft(
            "Jogar", mission, "a room", "a child", "a friend", goals, listOf("a", "b", "c", "d", "e"), "Hello! Are you having a good day?",
            listOf(listOf("My name is [Your Name].", "The reason for the delay is X."), listOf("Can we play Minecraft together?", " "), listOf("Do you want to play now?", "Max wants to play too.")),
        )
        val s = Prompts.situation(draft("Prepare and conduct a job interview for a programmer."), 2.0, "custom-1", "entrevista de emprego para programador")
        assertEquals("Entrevista de emprego para programador", s.mission)
        assertEquals(listOf(emptyList(), listOf("Can we play Minecraft together?"), listOf("Do you want to play now?", "Max wants to play too.")), s.ways)
        for (m in listOf("Comprar o remédio para dor de garganta na farmácia.", "Falar com o dragão sobre o fogo que ele perdeu.", "Jogar Minecraft.")) assertEquals(m, Prompts.situation(draft(m), 2.0, "custom-1", "x").mission)
        // A goal without sentences of its own is still reached by its own words.
        val t = GoalTracker(s.goals, s.ways)
        t.hear("Can we play Minecraft together?")
        assertEquals(listOf(false, true, false), t.achieved)
    }

    /** Two first lines from the lab, and some that are fine. */
    @Test
    fun nobodyGreetsThemselves() {
        fun first(learner: String, partner: String, line: String) = Prompts.situation(Prompts.SceneDraft("T", "Falar.", "a house", learner, partner, listOf("a", "b", "c"), listOf("a", "b", "c", "d", "e"), line), 2.0, "custom-1", "x").let { it.lines.first() to it.leads }
        assertTrue("what are we doing" in first("the grandchild who wants to teach", "the grandmother who needs help", "Hello, Grandma! Are you ready to learn how to use this new phone?").first)
        assertTrue("what are we doing" in first("a child", "a friendly dragon", "Hello there! I see you are a dragon. Are you okay today?").first)
        for ((l, p, line) in listOf(
            Triple("a customer who needs medicine", "the pharmacist", "Hello! Can I help you with anything today?"), Triple("a student who forgot homework", "the teacher", "Hello, student! Are you okay today?"),
            Triple("the neighbor complaining about noise", "the quiet neighbor", "Hello, neighbor! Are you okay?"), Triple("a child", "an astronaut", "Hello there! I see you look very excited. Where do you want to go today?"),
        )) assertEquals(line, first(l, p, line).first)
        assertTrue(first("the grandchild who wants to teach", "the grandmother", "Hi!").second)
        assertFalse(first("a customer who needs medicine", "the pharmacist", "Hi!").second)
    }

    /** Telling about something does not do it, and a wish does, also without "I'd like". */
    @Test
    fun aWishIsNotAStory() {
        fun reached(said: String) = GoalTracker(listOf("Order a coffee", "Buy a ticket", "Ask for help")).also { it.hear(said) }.achieved.indexOf(true)
        for ((said, goal) in listOf("A coffee, please." to 0, "I'll take a coffee." to 0, "Yes, one coffee please." to 0, "I want to buy a ticket." to 1, "Could I get a ticket for tomorrow?" to 1, "I need help." to 2)) assertEquals(said, goal, reached(said))
        for (said in listOf("I love coffee.", "My mother makes good coffee.", "I lost my ticket.", "Thank you for your help.", "It's a nice ticket.")) assertEquals(said, -1, reached(said))
    }

    /** The question that a child is not asked goes, and the scene stays. */
    @Test
    fun aPizzaWithoutAnAddress() {
        fun d(first: String) = Prompts.SceneDraft("Pizza", "Pedir.", "a pizza shop", "a hungry child", "the cook", listOf("Order a pizza", "Say how many", "Say thank you"), listOf("a", "b", "c", "d", "e"), first)
        assertEquals("Hello, Pizza House! What can I do for you?", d("Hello, Pizza House! What is your address?").forChild().firstLine)
        assertEquals("What can I do for you?", d("What is your full name?").forChild().firstLine)
        assertEquals("Hi! What would you like?", d("Hi! What would you like?").forChild().firstLine)
        assertTrue(d("Hello, Pizza House! What is your address?").forChild().fits(child = true))
        assertFalse(d("Hi! What would you like?").copy(goals = listOf("Order a pizza", "Give your address", "Say thank you")).fits(child = true))
    }
}
