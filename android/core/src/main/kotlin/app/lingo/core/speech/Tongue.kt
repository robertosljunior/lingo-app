package app.lingo.core.speech

import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Whether a sentence was said in Portuguese. The recogniser only writes English: whoever is stuck and says "não sei"
 * would be answered as if they had said something strange. But its first half, which turns sound into numbers before any
 * word is written, tells the languages apart: the average of each number over the sentence, and how much it moves, are enough.
 *
 * The numbers come from tools/lab/tongue.py, which judged them on people it had never heard and on English spoken by
 * Brazilians: an accent may not be taken for Portuguese.
 */
class Tongue private constructor(private val numbers: Numbers) {
    @Serializable
    private class Numbers(val version: Int, val limit: Double, val bias: Double, val weights: List<Double>, val certainty: Double = 0.0)

    /**
     * @param heard what the listener wrote: [moments] values for each of its numbers, one number after the other
     * @param certainty how sure it was of the English words it made of that
     */
    fun isPortuguese(heard: FloatArray, moments: Int, certainty: Float): Boolean {
        val width = heard.size / moments
        require(2 * width == numbers.weights.size) { "made for another recogniser: $width" }
        var sum = certainty * numbers.certainty + numbers.bias
        for (i in 0 until width) {
            var mean = 0.0
            for (t in 0 until moments) mean += heard[i * moments + t]
            mean /= moments
            var spread = 0.0
            for (t in 0 until moments) (heard[i * moments + t] - mean).let { spread += it * it }
            sum += mean * numbers.weights[i] + sqrt(spread / moments) * numbers.weights[width + i]
        }
        return sum > numbers.limit
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String) = Tongue(json.decodeFromString(Numbers.serializer(), text).also { require(it.version == 1) { "tongue.json was made for something else" } })
    }
}
