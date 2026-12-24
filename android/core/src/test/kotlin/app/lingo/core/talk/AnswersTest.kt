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
            for (fact in t.facts) for (q in fact.questions) {
                val hidden = SceneTalk(t.goals, t.easier, t.reactions, t.facts.map { if (it === fact) Fact(it.questions - q, it.answer) else it }, t.words, t.surprise)
                val r = GuidedTalk(c, "Ana", Random(7), hidden).answer(q).text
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

    /** With everything it knows, each written question must reach its own answer. */
    @Test
    fun everyWrittenQuestionReachesItsAnswer() {
        val lost = ArrayList<String>()
        for (s in TestData.book.situations) {
            val t = TestData.book.talk(s.id)!!
            val c = factory.cast(s, PlayerContext(3.0, false), People["olivia"])
            for (fact in t.facts) for (q in fact.questions) {
                val r = GuidedTalk(c, "Ana", Random(7), t).answer(q).text
                if (fact.answer !in r) lost += "[${s.id}] $q -> ${r.take(90)}"
            }
        }
        println("ANSWERS lost ${lost.size}: \n" + lost.joinToString("\n") { "ANSWERS   $it" })
        assertEquals(0, lost.size)
    }
}
