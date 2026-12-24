package app.lingo.core.talk

import app.lingo.core.scenario.Fact
import app.lingo.core.speech.SpokenText

/** What the people of a scene know, with every way to ask it already read. */
class Answers(facts: List<Fact>) {
    private class Known(val answer: String, val ways: List<Pair<String, Gist>>, val from: Int)

    private val all by lazy { facts.map { f -> Known(f.answer, f.questions.map { plain(it) to Gist.of(it) }, f.from) } }

    /** What is so at the [line]th line of the scene, the newest first: the computer that was dead shows a blue picture now. */
    private fun known(line: Int) = all.filter { it.from <= line }.sortedByDescending { it.from }

    /** Word for word a question of the scene: no general rule may take it for something else. */
    fun expected(sentence: String, line: Int = 1): String? = plain(sentence).let { p -> known(line).firstOrNull { f -> f.ways.any { it.first == p } } }?.answer

    /** What was asked, in other words; null when nothing here is surely about it. */
    fun find(sentence: String, line: Int = 1): String? {
        val g = Gist.of(sentence)
        val p = plain(sentence)
        return known(line).map { f -> f to f.ways.maxOf { (q, gist) -> if (g.about.isEmpty()) alike(p, q) else g.like(gist) } }.maxByOrNull { it.second }?.takeIf { it.second >= 0.5 }?.first?.answer
    }

    /** The fact about one thing: "what's the rent?" is answered by what the scene says of the rent. */
    fun about(word: String, line: Int = 1): String? {
        val ideas = Gist.of(word).about
        if (ideas.isEmpty()) return null
        return known(line).flatMap { f -> f.ways.map { f to it.second.about } }.filter { it.second.containsAll(ideas) }.minByOrNull { it.second.size }?.first?.answer
    }

    /** "What should I do?" has no word that says what it is about: there the whole sentence has to be nearly the same. */
    private fun alike(a: String, b: String): Double {
        val (x, y) = a.split(' ').toSet() to b.split(' ').toSet()
        return (x intersect y).size.toDouble() / (x union y).size * 0.7
    }

    companion object {
        private val short = Regex("\\b(what|where|who|how|when|why|that|it|there|here|he|she)'s\\b")

        /** The words alone, as they are compared: "What's your name?" and "what is your name" are the same question. */
        fun plain(s: String): String = short.replace(SpokenText.words(s).joinToString(" ") { it.lowercase() }, "$1 is").replace("i'm ", "i am ").replace("you're ", "you are ").replace("they're ", "they are ")
    }
}
