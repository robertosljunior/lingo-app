package app.lingo.core.bench

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import app.lingo.core.TestData
import app.lingo.core.grammar.Correction
import app.lingo.core.grammar.GrammarChecker
import app.lingo.core.grammar.GreedyCorrector
import app.lingo.core.grammar.PieceTokenizer
import app.lingo.core.grammar.SentenceCorrector
import app.lingo.core.grammar.SpokenGrammar
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.LongBuffer
import kotlin.random.Random

/**
 * The grammar of the app, with its real network, on whole sentences of a conversation. Not part of the app.
 *
 * usage: java -Dlingo.assets=<assets> -cp "bench/&#42;" app.lingo.core.bench.GrammarBench <encoder> <decoder> <lab data folder> [how many right sentences] [sweep]
 */
object GrammarBench {
    private fun network(encoder: String, decoder: String): SentenceCorrector {
        val env = OrtEnvironment.getEnvironment()
        val options = OrtSession.SessionOptions().apply { setIntraOpNumThreads(Runtime.getRuntime().availableProcessors()) }
        val enc = env.createSession(encoder, options)
        val dec = env.createSession(decoder, options)
        val greedy = GreedyCorrector(PieceTokenizer.load(TestData.asset("grammar-vocab.tsv").readText()))
        fun ids(v: IntArray) = OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(v.size) { v[it].toLong() }), longArrayOf(1, v.size.toLong()))
        return SentenceCorrector { s ->
            greedy.run(s) { said ->
                val memory = enc.run(mapOf("ids" to ids(said)))[0] as OnnxTensor
                GreedyCorrector.Decoder { soFar -> ids(soFar).use { y -> dec.run(mapOf("ids" to y, "memory" to memory)).use { (it[0] as OnnxTensor).floatBuffer } } }
            }
        }
    }

    private fun flat(s: String) = " " + SpokenGrammar.words(s).joinToString(" ").lowercase() + " "

    /** For every limit of courage: how much is put right, and how much that was right is changed. The network answers each sentence once. */
    private suspend fun sweep(net: SentenceCorrector, talk: List<List<String>>, right: List<String>) {
        val known = HashMap<String, Correction>()
        val once = SentenceCorrector { s -> known[s] ?: net.correct(s).also { known[s] = it } }
        for (limit in listOf(0f, 1f, 2f, 3f, 4f, 5f, 6f, 7f, 8f, 10f, 12f, 99f)) {
            val c = GrammarChecker(once).apply { bold = limit }
            var gone = 0
            var all = 0
            var perfect = 0
            for ((said, good, wrong) in talk) {
                val r = flat(c.check(said).corrected)
                all += wrong.split(';').size
                gone += wrong.split(';').count { !still(r, it) }
                if (r == flat(good)) perfect++
            }
            println("SWEEP $limit: $gone of $all gone, $perfect exact; ${right.count { !c.check(it).isCorrect }} of ${right.size} right ones changed")
        }
    }

    private fun still(corrected: String, wrong: String) = corrected.contains(flat(wrong).let { if (wrong.trim().endsWith(".")) it.trimEnd() + " " else it })

    @JvmStatic
    fun main(args: Array<String>) = runBlocking {
        val net = network(args[0], args[1])
        val checker = GrammarChecker(net)
        val talk = File(args[2], "grammar_talk.tsv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { it.split('\t') }
        // Right sentences must stay as they are, in the bank and among the good corrections.
        val right = talk.map { it[1] } + TestData.grammarPairs.filter { it.type == "ok" }.map { it.wrong } + TestData.bank.sentences.map { it.english }.shuffled(Random(5)).take(args.getOrNull(3)?.toInt() ?: 300)
        if (args.getOrNull(4) == "sweep") return@runBlocking sweep(net, talk, right)
        var gone = 0
        var all = 0
        var perfect = 0
        for ((said, good, wrong) in talk) {
            val r = checker.check(said)
            val left = wrong.split(';').filter { still(flat(r.corrected), it) }
            all += wrong.split(';').size
            gone += wrong.split(';').size - left.size
            if (flat(r.corrected) == flat(good)) perfect++
            if (left.isNotEmpty()) println("LEFT $left: $said => ${r.corrected}") else if (flat(r.corrected) != flat(good)) println("  ok? ${r.corrected}   (${good})")
        }
        println("TALK: $gone of $all mistakes gone; ${talk.size} sentences, $perfect exactly like the reference")

        val hurt = right.map { it to checker.check(it) }.filter { !it.second.isCorrect }
        hurt.forEach { (s, r) -> println("HURT $s => ${r.corrected}  ${r.issues.map { it.skillId }}") }
        println("RIGHT: ${hurt.size} of ${right.size} right sentences changed")
    }
}
