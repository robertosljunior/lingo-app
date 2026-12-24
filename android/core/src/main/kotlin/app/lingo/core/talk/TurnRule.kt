package app.lingo.core.talk

import app.lingo.core.speech.SpokenText
import kotlin.math.exp
import kotlin.math.ln
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * How much longer than usual to wait in a silence. Two witnesses are asked: the melody of the last seconds, which is known at
 * once, and the words, which take a moment more. Somebody who sounds finished is answered sooner; somebody who stops after "I
 * went to the" gets time. The numbers come from tools/lab/turns.py, which judged them on real conversations and on learners.
 *
 * @param written its turns.json
 */
class TurnRule(written: String) {
    @Serializable
    private class Numbers(val version: Int, val melody: List<Double>, val both: List<Double>, val high: Double, val quick: Double, val low: Double, val slow: Double)

    private val n = json.decodeFromString(Numbers.serializer(), written).also { require(it.version == 1 && it.melody.size == 2 && it.both.size == 7) { "turns.json was made for something else" } }

    /** @param melody 0..1, how finished the network says it sounded; @param said the words so far, once they are known */
    fun stretch(melody: Float, said: String? = null): Double {
        val m = melody.toDouble().coerceIn(1e-4, 1 - 1e-4).let { ln(it / (1 - it)) }
        // What sounded finished is not made to wait by its words: by then somebody may be answering already.
        if (sure(m * n.melody[0] + n.melody[1]) >= n.high) return n.quick
        if (said == null) return 1.0
        val words = said.split(' ').filter { it.isNotEmpty() }
        val last = words.lastOrNull().orEmpty()
        val seen = listOf(m, yes(last.lastOrNull() in ".?!"), yes(last.endsWith(',')), yes(dangling(words.takeLast(3))), yes(plain(last) in prepositions), ln(1.0 + words.size), 1.0)
        return if (sure(seen.indices.sumOf { seen[it] * n.both[it] }) <= n.low) n.slow else 1.0
    }

    private fun sure(x: Double) = 1 / (1 + exp(-x))
    private fun yes(b: Boolean) = if (b) 1.0 else 0.0
    private operator fun String.contains(c: Char?) = c != null && indexOf(c) >= 0

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Nobody ends an answer with these. */
        private val open = "the a an my your our their its and but or because if although while than as of into onto the every each very quite be been being i'm you're we're they're he's she's it's whose which um uh er erm uhm mm like".split(' ').toSet()
        private val prepositions = "to for in on at with from by about after before until without between under over through during".split(' ').toSet()
        private val being = "is are was were am be been".split(' ').toSet()
        private val people = "i we he they".split(' ').toSet()

        /** "Yes, I am." and "I don't know who they are" are over; "my brother is" is not. */
        private val mayEnd = "i you he she it we they there that this to have has had never always will can could would should may might must".split(' ').toSet()

        private fun plain(w: String) = w.lowercase().filter { it in 'a'..'z' || it == '\'' }

        /** The sentence cannot be over yet: "I went to the". */
        internal fun dangling(words: List<String>): Boolean {
            val w = words.map(::plain).filter { it.isNotEmpty() }
            val last = w.lastOrNull() ?: return false
            return when (last) {
                in people -> true
                in being -> w.size < 2 || w[w.size - 2] !in mayEnd
                else -> last in open
            }
        }
    }
}
