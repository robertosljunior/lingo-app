package app.lingo.core.content

import app.lingo.core.speech.Phone
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.random.Random

/** A natural sentence written by a native speaker, with its translation. */
class BankSentence(
    val id: Int, val level: Int, val kidSafe: Boolean, private val once: Long, private val twice: Long, val tags: Set<String>, val english: String, val portuguese: String,
) {
    fun has(p: Phone) = once shr p.ordinal and 1L == 1L
    fun hasTwice(p: Phone) = twice shr p.ordinal and 1L == 1L
    val words: Int get() = english.count { it == ' ' } + 1
}

/** 15,500 sentences from Tatoeba (CC BY 2.0 FR), indexed by sound and structure. */
class SentenceBank(val sentences: List<BankSentence>) {
    private val byWord: Map<String, List<BankSentence>> by lazy {
        val m = HashMap<String, ArrayList<BankSentence>>(16000)
        for (s in sentences) for (w in WORD.findAll(s.english.lowercase()).map { it.value }.toSet()) m.getOrPut(w) { ArrayList(4) } += s
        m
    }

    /** Real sentences that use a word, so it never has to be practised alone. */
    fun using(word: String): List<BankSentence> = byWord[word.lowercase()].orEmpty()

    /**
     * Unseen sentences first; a seen one is only returned when nothing new fits, so practice does
     * not go round in circles.
     */
    fun pick(count: Int, level: Double, kid: Boolean, seen: Set<Int>, random: Random, where: (BankSentence) -> Boolean): List<BankSentence> {
        val fit = sentences.filter { (!kid || it.kidSafe) && where(it) }
        val near = { s: BankSentence -> kotlin.math.abs(s.level - level.coerceIn(1.0, 5.0)) }
        val fresh = fit.filter { it.id !in seen }
        val out = LinkedHashSet<BankSentence>()
        for (pool in listOf(fresh.filter { near(it) <= 0.8 }, fresh.filter { near(it) <= 1.8 }, fresh, fit)) {
            out += pool.filter { it !in out }.shuffled(random).sortedBy { similarity(it, out) }.take(count - out.size)
            if (out.size >= count) break
        }
        return out.toList()
    }

    /** Avoids serving three sentences in a row that start the same way. */
    private fun similarity(s: BankSentence, chosen: Set<BankSentence>): Int {
        val first = s.english.substringBefore(' ')
        return chosen.count { it.english.substringBefore(' ') == first }
    }

    companion object {
        val WORD = Regex("[a-z]+(?:'[a-z]+)*")

        fun load(gz: InputStream): SentenceBank {
            val out = ArrayList<BankSentence>(16000)
            GZIPInputStream(gz).bufferedReader().useLines { lines ->
                var names = emptyMap<Char, String>()
                lines.forEachIndexed { i, l ->
                    if (l.startsWith("#")) {
                        names = l.drop(1).split(',').associate { it[0] to it.substring(2) }
                    } else {
                        val c = l.split('\t')
                        if (c.size == 7) {
                            out += BankSentence(i, c[0].toInt(), c[1] == "1", c[2].toLong(16), c[3].toLong(16), c[4].mapNotNull { names[it] }.toSet(), c[5], c[6])
                        }
                    }
                }
            }
            return SentenceBank(out)
        }
    }
}

data class MinimalPair(val contrast: String, val first: String, val second: String)

class MinimalPairs(private val pairs: Map<String, List<MinimalPair>>) {
    operator fun get(contrast: String): List<MinimalPair> = pairs[contrast].orEmpty()

    companion object {
        fun parse(tsv: String) = MinimalPairs(
            tsv.lineSequence().filter { it.isNotBlank() }.map { l -> l.split('\t').let { MinimalPair(it[0], it[1], it[2]) } }.groupBy { it.contrast },
        )
    }
}
