package app.lingo.core

import app.lingo.core.content.MinimalPairs
import app.lingo.core.content.SentenceBank
import app.lingo.core.scenario.ScenarioBook
import app.lingo.core.speech.Lexicon
import java.io.File

/** The real files shipped in the app: tests run against what people will use. */
object TestData {
    private val assets = File("../app/src/main/assets")
    fun asset(name: String) = File(assets, name)

    val lexicon: Lexicon by lazy { asset("lexicon.bin").inputStream().use(Lexicon::load) }
    val bank: SentenceBank by lazy { asset("sentences.bin").inputStream().use(SentenceBank::load) }
    val pairs: MinimalPairs by lazy { MinimalPairs.parse(asset("minimal_pairs.tsv").readText()) }
    val book: ScenarioBook by lazy { ScenarioBook.parse(asset("scenarios.txt").readText()) }

    /** "error type, wrong sentence, accepted corrections" written for this project. */
    class Pair(val type: String, val wrong: String, val right: List<String>)

    val grammarPairs: List<Pair> by lazy {
        File("../tools/lab/data/grammar_pairs.tsv").readLines().filter { it.isNotBlank() && !it.startsWith("#") }.map { l ->
            val c = l.split('\t')
            Pair(c[0], c[1], c.getOrNull(2)?.split('|').orEmpty())
        }
    }
}
