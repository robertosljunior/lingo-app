package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.Fact
import app.lingo.core.scenario.PlayerContext
import app.lingo.core.scenario.ScenarioFactory
import app.lingo.core.scenario.SceneTalk
import app.lingo.core.speech.SpokenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.random.Random

/** Whether people answer what was asked: a wrong answer is worse than "I don't know". */
class AnswersTest {
    private val factory = ScenarioFactory(TestData.book, Random(4))

    /** "About ten minutes. Five if you run." and "Ten minutes on foot. Five if you run." are one answer written twice. */
    private fun saysTheSame(a: String, b: String): Boolean {
        fun words(s: String) = SpokenText.words(s).map { it.lowercase() }.filter { it.length > 2 }.map(Gist::stem).toSet()
        val (x, y) = words(a) to words(b)
        return (x intersect y).size * 2 >= minOf(x.size, y.size)
    }

    /** One of the ways to ask is hidden at a time, as learners always find another. */
    @Test
    fun questionsAskedInAnotherWay() {
        var right = 0; var wrong = 0; var admitted = 0
        val odd = ArrayList<String>()
        for (s in TestData.book.situations) {
            val t = TestData.book.talk(s.id)!!
            val c = factory.cast(s, PlayerContext(3.0, false), People["olivia"])
            for (fact in t.facts.filter { it.from == 1 }) for (q in fact.questions) {
                val hidden = SceneTalk(t.goals, t.easier, t.reactions, t.facts.map { if (it === fact) Fact(it.questions - q, it.answer) else it }, t.words, t.surprise)
                val r = GuidedTalk(c, "Ana", Random(7), hidden, meaning = TestData.meaning).answer(q).text
                val other = t.facts.firstOrNull { it.answer in r }
                if (other === fact || other != null && saysTheSame(fact.answer, other.answer)) right++ else if (other == null) admitted++ else { wrong++; odd += "$q -> ${other.answer.take(50)}" }
            }
        }
        println("ANSWERS asked in another way: $right right, $wrong wrong, $admitted admitted")
        odd.forEach { println("ANSWERS   wrong: $it") }
        assertTrue("$wrong wrong", wrong * 100 <= 3 * (right + wrong + admitted))
    }

    @Test
    fun leavingIsNotAnAnswer() {
        for (s in listOf("Bye!", "Okay, see you tomorrow.", "I have to go now, sorry.", "Goodbye, thank you!", "See you soon!")) assertTrue(s, Talk.leaving(s))
        for (s in listOf("I have to go to work.", "Do I have to go by bus?", "I want to see you.", "I need to go to the bank.", "What time do I have to go?")) assertTrue(s, !Talk.leaving(s))
        for (s in listOf("can you speak more slowly please", "a little slower", "slower please", "could you repeat that")) assertTrue(s, Talk.slowDown.containsMatchIn(s))
        assertTrue(!Talk.slowDown.containsMatchIn("is the bus slower"))
    }

    /** Learners ask for it in many ways, and say the same words when they mean something else. */
    @Test
    fun askingToHearItAgain() {
        val asked = listOf(
            "Can you say that again, more slowly?", "Sorry, could you speak a little more slowly, please?", "Would you mind repeating that?", "What did you say?", "Sorry, I didn't hear you.", "You speak very fast!", "Pardon?", "Can you tell me again?",
            "Could you say the last word again, please?", "I can't hear you very well.",
        )
        for (s in asked) for (leads in listOf(true, false)) assertTrue(s, Following.wantsAgain(s, leads))
        val short = listOf("Again, please.", "One more time, please.", "Repeat, please.", "More slowly, please.", "Speak slowly, please.", "Please, say it again.", "Say that one more time.", "Slow, please.")
        for (s in short) {
            assertTrue(s, Following.wantsAgain(s))
            assertTrue("whoever teaches says it to the pupil: $s", !Following.wantsAgain(s, leads = true))
        }
        val told = listOf(
            "I eat more slowly than my sister.", "The bus is a bit slower, but it is cheaper.", "My father drives it slowly.", "Turn it off and on again, please.", "Try again, please.", "Yes, but go slowly.", "Repeat after me.", "I want to see it again.",
            "I repeat: one in the morning.", "I can't hear the birds from my room.", "She told me again and again.", "Can you give it to me again tomorrow?", "It was slow.", "Do you go there again next year?", "Can you tell me the price again?",
        )
        for (s in told) assertTrue(s, !Following.wantsAgain(s))
    }

    /** What is so only later is not known before, and what has passed is not told any more. */
    @Test
    fun whatIsKnownChangesWithTheScene() {
        for (t in TestData.book.situations.map { s -> s to TestData.book.talk(s.id)!! }) {
            val later = t.second.facts.filter { it.from > 1 }
            for (f in later) {
                assertTrue("${t.first.id}: ${f.from}", f.from in 2..t.first.lines.size)
                assertTrue("${t.first.id}: nothing is known before line ${f.from} of ${f.questions}", f.questions.all { q -> t.second.facts.any { it.from == 1 && q in it.questions } })
            }
        }
        val known = Answers(listOf(Fact(listOf("Is it working now?"), "No."), Fact(listOf("Is it working now?"), "Yes!", from = 4)), TestData.meaning)
        assertEquals(listOf("No.", "No.", "Yes!", "Yes!"), listOf(1, 3, 4, 6).map { known.expected("Is it working now?", it) })
        assertEquals("Yes!", known.find("Does it work now?", 5))
    }

    private val chat = listOf("I think it is a good idea for me", "It was on the table near the window", "My brother told me about this place", "We walked along the river all day", "The green one looks better to me")

    /** With everything it knows, each written question must reach its own answer, at the moment for which it was written. */
    @Test
    fun everyWrittenQuestionReachesItsAnswer() {
        val lost = ArrayList<String>()
        for (s in TestData.book.situations) {
            val t = TestData.book.talk(s.id)!!
            val c = factory.cast(s, PlayerContext(3.0, false), People["olivia"])
            for (fact in t.facts) for (q in fact.questions) {
                val talk = GuidedTalk(c, "Ana", Random(7), SceneTalk(t.goals, t.easier, t.reactions, t.facts, t.words, null), meaning = TestData.meaning)
                repeat(fact.from - 1) { talk.answer(chat[it % chat.size]) }
                val r = talk.answer(q).text
                if (fact.answer.replace("{me}", c.person.fullName) !in r) lost += "[${s.id}] line ${fact.from}: $q -> ${r.take(90)}"
            }
        }
        println("ANSWERS lost ${lost.size}: \n" + lost.joinToString("\n") { "ANSWERS   $it" })
        assertEquals(0, lost.size)
    }
}
