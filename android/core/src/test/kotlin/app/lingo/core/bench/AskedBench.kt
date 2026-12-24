package app.lingo.core.bench

import app.lingo.core.TestData
import app.lingo.core.scenario.Fact
import app.lingo.core.speech.SpokenText
import app.lingo.core.talk.Answers
import app.lingo.core.talk.Gist
import java.io.File
import java.util.Locale
import kotlin.random.Random

/**
 * Whether the people of the scenes find the answer to a question that comes in other words. Not part of the app.
 *
 *   hidden     each way to ask that is written in a scene is taken away in turn and asked
 *   nearly     a written one as learners say it: without its little words, or with a "please" more
 *   elsewhere  a question from another scene. Often the answer that is found is a good one, so this is only looked at
 *   asked      written by a model that saw the answer and not the ways to ask it (tools/lab/ask.py), and read by hand
 *   unknown    from the same model: it belongs to the scene, and no answer there fits
 *
 * usage: java -Dlingo.assets=<assets> -cp "bench/&#42;" app.lingo.core.bench.AskedBench <out.tsv> [asked.tsv]
 */
object AskedBench {
    private fun says(a: String) = SpokenText.words(a).map { it.lowercase() }.filter { it.length > 2 }.map(Gist::stem).toSet()

    private fun same(a: String, b: String) = says(a).let { x -> says(b).let { y -> (x intersect y).size * 2 >= minOf(x.size, y.size) } }

    private fun nearly(q: String, random: Random): String? {
        val words = q.trimEnd('?', '.').split(' ')
        val said = when (random.nextInt(4)) {
            0 -> words + "please"
            1 -> words.filterNot { it.lowercase() in setOf("the", "a", "an", "any", "some") }
            2 -> words.indexOfFirst { it.lowercase() in setOf("do", "does", "did", "is", "are", "was", "will", "have", "should") }.let { k -> if (k < 0) words else words.filterIndexed { n, _ -> n != k } }
            else -> listOf("Sorry,") + words
        }
        return if (said == words || said.size < 3) null else said.joinToString(" ") + "?"
    }

    @JvmStatic
    fun main(args: Array<String>) {
        val random = Random(4)
        val scenes = TestData.book.situations.map { it to TestData.book.talk(it.id)!!.facts.filter { f -> f.from == 1 } }
        val every = scenes.flatMap { (s, facts) -> facts.flatMap { f -> f.questions.map { s.id to it } } }
        File(args[0]).printWriter().use { out ->
            fun row(scene: Int, right: Set<Int>, kind: String, q: String, answers: Answers) {
                val signs = answers.signs(q, 1).joinToString(";") { f -> f.joinToString(",") { "%.4f".format(Locale.ROOT, it) } }
                out.println(listOf(scene, right.ifEmpty { setOf(-1) }.joinToString(","), kind, q, signs).joinToString("\t"))
            }
            fun good(facts: List<Fact>, k: Int) = facts.indices.filter { it == k || same(facts[it].answer, facts[k].answer) }.toSet()
            for ((i, entry) in scenes.withIndex()) {
                val (s, facts) = entry
                for ((k, f) in facts.withIndex()) if (f.questions.size > 1) for (q in f.questions) {
                    row(i, good(facts, k), "hidden", q, Answers(facts.map { if (it === f) Fact(it.questions - q, it.answer) else it }, TestData.meaning))
                }
                val whole = Answers(facts, TestData.meaning)
                for ((k, f) in facts.withIndex()) for (q in f.questions) nearly(q, random)?.let { row(i, good(facts, k), "nearly", it, whole) }
                val own = facts.flatMap { f -> f.questions.map(Answers::plain) }.toSet()
                every.shuffled(random).filter { it.first != s.id && Answers.plain(it.second) !in own }.take(14).forEach { row(i, emptySet(), "elsewhere", it.second, whole) }
            }
            // title, numbers of the facts of the scene that answer it (-1: none), question
            args.drop(1).flatMap { File(it).readLines() }.forEach { l ->
                val (title, fits, q) = l.split('\t')
                val i = scenes.indexOfFirst { it.first.title == title }
                val all = TestData.book.talk(scenes[i].first.id)!!.facts
                val facts = scenes[i].second
                // What only becomes so later in the scene is not known at its beginning.
                val right = fits.split(',').map { it.toInt() }.filter { it >= 0 && all[it].from == 1 }.flatMap { good(facts, facts.indexOf(all[it])) }.toSet()
                if (right.isNotEmpty() || fits == "-1") row(i, right, if (right.isEmpty()) "unknown" else "asked", q, Answers(facts, TestData.meaning))
            }
        }
    }
}
