package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.scenario.Fact
import app.lingo.core.speech.SpokenText
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Questions that another model wrote without seeing how the scenes expect them (tools/lab/ask.py), read by hand: only what
 * somebody could ask who does not know the answer yet stayed, with the facts that answer it, or none.
 *
 * The first even scenes taught [Answers] its weights. The odd ones, and thirty more, were read after those were fixed, and judge.
 */
class AskedTest {
    private class Tally(var right: Int = 0, var wrong: Int = 0, var admitted: Int = 0, var fine: Int = 0, var odd: Int = 0) {
        val asked get() = right + wrong + admitted
        override fun toString() = "%.1f%% right, %.1f%% wrong of %d; without an answer in the scene and answered all the same: %.1f%% of %d".format(100.0 * right / asked, 100.0 * wrong / asked, asked, 100.0 * odd / (fine + odd), fine + odd)
    }

    /** "About ten minutes. Five if you run." and "Ten minutes on foot. Five if you run." are one answer written twice. */
    private fun same(a: String, b: String): Boolean {
        fun words(s: String) = SpokenText.words(s).map { it.lowercase() }.filter { it.length > 2 }.map(Gist::stem).toSet()
        return (words(a) intersect words(b)).size * 2 >= minOf(words(a).size, words(b).size)
    }

    private fun ask(file: String): Tally {
        val t = Tally()
        for (l in javaClass.getResource("/talk/$file")!!.readText().trim().lines()) {
            val (title, fits, question) = l.split('\t')
            val facts = TestData.book.talk(TestData.book.situations.first { it.title == title }.id)!!.facts
            val said = Answers(facts, TestData.meaning).find(question)
            val good = fits.split(',').map { it.toInt() }.filter { it >= 0 && facts[it].from == 1 }.map { facts[it].answer }
            when {
                fits == "-1" -> if (said == null) t.fine++ else t.odd++
                // It is only so later in the scene.
                good.isEmpty() -> Unit
                said == null -> t.admitted++
                good.any { it == said || same(it, said) } -> t.right++
                else -> t.wrong++
            }
        }
        println("ASKED $file: $t")
        return t
    }

    @Test
    fun whoeverAsksInTheirOwnWordsGetsAnAnswer() {
        for (t in listOf(ask("asked-even.tsv"), ask("asked-odd.tsv"), ask("asked-more.tsv"))) {
            assertTrue("$t", t.right * 100 >= 45 * t.asked)
            assertTrue("a wrong answer is worse than none: $t", t.wrong * 100 <= 2 * t.asked)
            assertTrue("$t", t.odd * 100 <= 14 * (t.fine + t.odd))
        }
    }

    /** Friends know three to nine things about their scene. Each written way to ask is hidden in turn and asked. */
    @Test
    fun soDoFriends() {
        var right = 0; var wrong = 0; var admitted = 0
        for (g in TestData.groups.scenes) {
            val now = g.facts.filter { it.from == 1 }
            for (f in now) for (q in f.questions) {
                val said = Answers(now.map { if (it === f) Fact(it.questions - q, it.answer) else it }, TestData.meaning).find(q)
                if (said == null) admitted++ else if (said == f.answer || same(said, f.answer)) right++ else { wrong++; println("ASKED in ${g.situation.title}: $q -> $said") }
            }
        }
        println("ASKED of friends: $right right, $wrong wrong, $admitted admitted")
        assertTrue("$right right, $wrong wrong, $admitted admitted", right > admitted / 2 && wrong * 100 <= 4 * (right + wrong + admitted))
    }

    /** Little words that learners add or lose change nothing. */
    @Test
    fun politeOrBroken() {
        val a = Answers(TestData.book.talk("travel-check-in-no-hotel")!!.facts, TestData.meaning)
        val price = a.expected("How much is it?")
        for (q in listOf("Excuse me, how much is it?", "How much is it, please?", "Sorry, could you tell me how much is it?")) assertEquals(q, price, a.expected(q))
        for (q in listOf("How much it cost, please?", "How much I have to pay?", "What price of room?")) assertEquals(q, price, a.find(q))
    }

    /** Words that mean nearly the same lie side by side, and others do not. */
    @Test
    fun theTableKnowsWhatIsNear() {
        val m = TestData.meaning
        fun near(a: String, b: String) = Meaning.near(m.of(a), m.of(b))
        for ((a, b, far) in listOf(Triple("near", "close", "soup"), Triple("price", "expensive", "dog"), Triple("doctor", "medicine", "guitar"), Triple("start", "begin", "yellow"))) assertTrue("$a, $b, $far", near(a, b) > near(a, far) + 0.2f)
        assertEquals(1f, near("Where is it?", "where is it"), 1e-3f)
        assertEquals("nothing is known of it", 0f, Meaning.near(m.of("…"), m.of("price")), 0f)
    }
}
