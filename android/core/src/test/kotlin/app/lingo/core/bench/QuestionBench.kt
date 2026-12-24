package app.lingo.core.bench

import app.lingo.core.TestData
import app.lingo.core.scenario.Fact
import app.lingo.core.talk.Answers
import app.lingo.core.talk.Intention
import java.io.File
import kotlin.random.Random

/**
 * Whether the network that knows what was meant also finds the answer to a question that comes in other words. Not part of the app.
 *
 * Each written question is hidden and asked, as learners always find another way. The answer has to come from its own fact; a
 * question from another scene has to get none. The way to ask the network and its limit are chosen on half of the scenes, and
 * the other half judges them.
 *
 * usage: java -Dlingo.assets=<assets> -cp "bench/&#42;" app.lingo.core.bench.QuestionBench <folder with the network>
 */
object QuestionBench {
    private class Row(val first: Boolean, /** The right fact; null for a question from elsewhere. */ val right: Int?, val scores: FloatArray, val byWords: Int?)

    private fun same(a: String, b: String): Boolean {
        fun w(s: String) = Answers.plain(s).split(' ').filter { it.length > 2 }.toSet()
        return (w(a) intersect w(b)).size * 2 >= minOf(w(a).size, w(b).size)
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val net = IntentionBench.network(File(args[0]))
        val scenes = TestData.book.situations.map { it to TestData.book.talk(it.id)!!.facts }
        val random = Random(4)
        val templates = mapOf<String, (List<String>) -> String>(
            "the questions alone" to { q -> Intention.shown(q.first(), q.drop(1)) }, "ask a question" to { q -> Intention.shown("Ask a question", q) }, "ask + question" to { q -> Intention.shown("Ask " + q.first().replaceFirstChar { it.lowercase() }.trimEnd('?'), q) },
        )
        for ((name, shown) in templates) {
            val rows = ArrayList<Row>()
            for ((i, entry) in scenes.withIndex()) {
                val (s, facts) = entry
                val first = i % 2 == 0
                fun row(q: String, right: Int?) {
                    val left = facts.map { f -> Fact(f.questions - q, f.answer) }
                    val words = Answers(left, TestData.meaning).find(q)?.let { a -> facts.indexOfFirst { it.answer == a } }
                    rows += Row(first, right, FloatArray(facts.size) { k -> if (left[k].questions.isEmpty()) 0f else net.of(shown(left[k].questions), q) }, words)
                }
                for ((k, f) in facts.withIndex()) if (f.questions.size > 1) for (q in f.questions) row(q, k)
                scenes.filter { it.first.id != s.id }.shuffled(random).take(5).map { it.second.random(random).questions.random(random) }.filter { q -> facts.none { f -> f.questions.any { same(it, q) } } }.forEach { row(it, null) }
            }
            fun count(half: Boolean?, limit: Float, wordsFirst: Boolean): Triple<Double, Double, Double> {
                val r = rows.filter { half == null || it.first == half }
                fun pick(x: Row): Int? = (if (wordsFirst) x.byWords else null) ?: x.scores.indices.maxByOrNull { x.scores[it] }?.takeIf { x.scores[it] >= limit }
                val own = r.filter { it.right != null }
                val foreign = r.filter { it.right == null }
                return Triple(own.count { pick(it) == it.right } / own.size.toDouble(), own.count { pick(it).let { p -> p != null && p != it.right } } / own.size.toDouble(), foreign.count { pick(it) != null } / foreign.size.toDouble())
            }
            val own = rows.count { it.right != null }
            println("$name: $own questions of the scene, ${rows.size - own} from elsewhere; words alone: ${rows.count { it.right != null && it.byWords == it.right }} right, ${rows.count { it.right != null && it.byWords != null && it.byWords != it.right }} wrong, ${rows.count { it.right == null && it.byWords != null }} from elsewhere answered")
            for (wordsFirst in listOf(false, true)) {
                val limit = (1..99).map { it / 100f }.filter { l -> count(true, l, wordsFirst).let { it.second <= 0.03 && it.third <= 0.05 } }.minOrNull()
                if (limit == null) { println("  words first $wordsFirst: no limit keeps the wrong ones low"); continue }
                val (a, b, c) = count(true, limit, wordsFirst)
                val (x, y, z) = count(false, limit, wordsFirst)
                println("  words first %-5s limit %.2f | chosen on: right %.1f%%, wrong %.1f%%, from elsewhere %.1f%% | judged on: right %.1f%%, wrong %.1f%%, from elsewhere %.1f%%".format(wordsFirst, limit, a * 100, b * 100, c * 100, x * 100, y * 100, z * 100))
            }
        }
    }
}
