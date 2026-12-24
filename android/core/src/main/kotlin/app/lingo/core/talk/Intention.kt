package app.lingo.core.talk

import java.text.Normalizer

/** Tells how surely [said] does what [goal] asks, 0..1. The network that ships in the app, or a test. */
fun interface Intention {
    fun of(goal: String, said: String): Float

    /** From here on it is likely enough. Measured in the lab for this very network, never guessed. */
    val sure: Float get() = 0.5f

    companion object {
        /** A goal and up to three ways to reach it, written as in the training (tools/lab/intent/train.py). */
        fun shown(goal: String, ways: List<String>): String = if (ways.isEmpty()) goal else goal + ". " + ways.take(3).joinToString(" / ")
    }
}

/** Cuts text into the pieces the network knows (WordPiece, lower case), as its training did. */
class WordPieces(vocabulary: List<String>) {
    private val ids = HashMap<String, Int>(vocabulary.size * 2).also { m -> vocabulary.forEachIndexed { i, w -> m[w] = i } }
    private val unknown = ids.getValue("[UNK]")
    private val start = ids.getValue("[CLS]")
    private val end = ids.getValue("[SEP]")

    class Pair(val ids: LongArray, /** 0 for the first text, 1 for the second. */ val types: LongArray)

    /** [CLS] a [SEP] b [SEP], never longer than [longest]: the end of the longer one is lost first. */
    fun pair(a: String, b: String, longest: Int = 128): Pair {
        val x = pieces(a).toMutableList()
        val y = pieces(b).toMutableList()
        while (x.size + y.size > longest - 3) (if (x.size > y.size) x else y).removeAt((if (x.size > y.size) x else y).lastIndex)
        val all = listOf(start) + x + end + y + end
        return Pair(LongArray(all.size) { all[it].toLong() }, LongArray(all.size) { if (it < x.size + 2) 0L else 1L })
    }

    fun pieces(text: String): List<Int> {
        val plain = accents.replace(Normalizer.normalize(text.lowercase(), Normalizer.Form.NFD), "")
        return words.findAll(plain).flatMap { word(it.value) }.toList()
    }

    private fun word(w: String): List<Int> {
        if (w.length > 100) return listOf(unknown)
        val out = ArrayList<Int>()
        var from = 0
        while (from < w.length) {
            var to = w.length
            var id: Int? = null
            while (to > from) {
                id = ids[(if (from > 0) "##" else "") + w.substring(from, to)]
                if (id != null) break
                to--
            }
            out += id ?: return listOf(unknown)
            from = to
        }
        return out
    }

    private companion object {
        val accents = Regex("""\p{Mn}+""")
        /** Letters and digits stay together; every other sign is a word of its own. */
        val words = Regex("""[\p{L}\p{N}]+|[^\p{L}\p{N}\s]""")
    }
}
