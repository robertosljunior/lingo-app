package app.lingo.core.voice

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/**
 * Cuts a text into the pieces a network was taught with: SentencePiece's unigram model, the likeliest way to put the text
 * together. What no piece covers goes byte by byte. Read from the tokenizer.json that comes with the network.
 */
class Pieces(private val numbers: Map<String, Int>, private val scores: FloatArray, private val unknown: Int) {
    private val longest = numbers.keys.maxOf { it.length }

    /** A letter without a piece costs more than any piece, so it is only used where there is no other way. */
    private val last = scores.min() - 10

    /** @param text with single spaces, as it would be read */
    fun of(text: String): List<Int> {
        val x = SPACE + text.replace(' ', SPACE[0])
        val best = FloatArray(x.length + 1) { Float.NEGATIVE_INFINITY }
        val from = IntArray(x.length + 1)
        val piece = IntArray(x.length + 1) { NONE }
        best[0] = 0f
        for (i in x.indices) {
            if (best[i] == Float.NEGATIVE_INFINITY) continue
            for (n in 1..minOf(longest, x.length - i)) {
                val k = numbers[x.substring(i, i + n)] ?: continue
                if (best[i] + scores[k] > best[i + n]) {
                    best[i + n] = best[i] + scores[k]
                    from[i + n] = i
                    piece[i + n] = k
                }
            }
            if (x.substring(i, i + 1) !in numbers && best[i] + last > best[i + 1]) {
                best[i + 1] = best[i] + last
                from[i + 1] = i
                piece[i + 1] = NONE
            }
        }
        val out = ArrayDeque<Int>()
        var i = x.length
        while (i > 0) {
            val a = from[i]
            if (piece[i] != NONE) out.addFirst(piece[i])
            else x.substring(a, i).encodeToByteArray().reversed().forEach { b -> out.addFirst(numbers["<0x%02X>".format(b.toInt() and 0xff)] ?: unknown) }
            i = a
        }
        return out
    }

    companion object {
        private const val SPACE = "▁"
        private const val NONE = -1

        fun parse(tokenizer: String): Pieces {
            val model = Json.parseToJsonElement(tokenizer).jsonObject.getValue("model").jsonObject
            require(model.getValue("type").jsonPrimitive.content == "Unigram") { "another kind of tokenizer" }
            val vocab = model.getValue("vocab").jsonArray
            val numbers = HashMap<String, Int>(vocab.size * 2)
            val scores = FloatArray(vocab.size)
            vocab.forEachIndexed { i, e ->
                numbers[e.jsonArray[0].jsonPrimitive.content] = i
                scores[i] = e.jsonArray[1].jsonPrimitive.float
            }
            return Pieces(numbers, scores, model.getValue("unk_id").jsonPrimitive.int)
        }
    }
}
