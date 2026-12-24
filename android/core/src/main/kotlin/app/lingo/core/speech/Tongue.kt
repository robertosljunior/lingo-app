package app.lingo.core.speech

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * Whether a sentence was said in Portuguese. The recogniser only writes English: whoever is stuck and says "não sei"
 * would be answered as if they had said something strange. But its first half, which turns sound into numbers before any
 * word is written, tells the languages apart, and the average over the sentence is enough.
 *
 * The numbers come from tools/lab/tongue.py, which judged them on people it had never heard and on English spoken by
 * Brazilians: an accent may not be taken for Portuguese.
 */
class Tongue private constructor(private val numbers: Numbers) {
    @Serializable
    private class Numbers(val version: Int, val limit: Double, val bias: Double, val weights: List<Double>, val certainty: Double = 0.0)

    /**
     * @param mean what the listener wrote for every 80 ms, averaged
     * @param certainty how sure it was of the English words it made of that: of Portuguese it hardly ever is
     */
    fun isPortuguese(mean: FloatArray, certainty: Float): Boolean {
        require(mean.size == numbers.weights.size) { "made for another recogniser: ${mean.size}" }
        return mean.indices.sumOf { mean[it] * numbers.weights[it] } + certainty * numbers.certainty + numbers.bias > numbers.limit
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true }
        fun parse(text: String) = Tongue(json.decodeFromString(Numbers.serializer(), text).also { require(it.version == 1) { "tongue.json was made for something else" } })
    }
}
