package app.lingo.core.speech

import kotlin.math.sqrt
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The very small network of tools/lab/tongue.py: the higher the answer, the more it was Portuguese. */
fun interface TongueEar {
    fun portuguese(numbers: FloatArray): Float
}

/**
 * Whether a sentence was said in Portuguese. The recogniser only writes English: whoever is stuck and says "não sei"
 * would be answered as if they had said something strange. But its first half, which turns sound into numbers before any
 * word is written, tells the languages apart: the average of each number while there is a voice, and how much it moves.
 *
 * The network was judged on people it had never heard and on English spoken by Brazilians: an accent may not be taken for
 * Portuguese. In very short answers there is too little to tell the languages apart, and nothing is said about them.
 *
 * @param written its tongue.json
 */
class Tongue(private val ear: TongueEar, written: String) {
    @Serializable
    private class Numbers(val version: Int, val limit: Double, val least: Double)

    private val rule = json.decodeFromString(Numbers.serializer(), written).also { require(it.version == 3) { "tongue.json was made for something else" } }

    /**
     * @param heard what the listener wrote: [moments] values for each of its numbers, one number after the other
     * @param certainty how sure it was of the English words it made of that
     */
    fun isPortuguese(heard: FloatArray, moments: Int, pcm: FloatArray, certainty: Float): Boolean =
        moments > 0 && spoken(moments, pcm) >= rule.least - 1e-6 && ear.portuguese(numbers(heard, moments, pcm) + certainty) > rule.limit

    companion object {
        private val json = Json { ignoreUnknownKeys = true }

        /** Samples of 16 kHz in each moment of the listener. */
        private const val MOMENT = 1280

        /** The moments with a voice. */
        private fun voice(moments: Int, pcm: FloatArray): List<Int> {
            val loud = DoubleArray(moments) { t ->
                val from = t * MOMENT
                val to = minOf(pcm.size, from + MOMENT)
                if (from >= to) 0.0 else sqrt((from until to).sumOf { pcm[it].toDouble() * pcm[it] } / (to - from) + 1e-12)
            }
            val most = loud.max()
            return loud.indices.filter { loud[it] > 0.1 * most }
        }

        /** Seconds from the first moment with a voice to the last. */
        internal fun spoken(moments: Int, pcm: FloatArray): Double = voice(moments, pcm).let { (it.last() - it.first() + 1) * MOMENT / 16_000.0 }

        /** Average and spread of each number over the moments with a voice, as in the laboratory. */
        internal fun numbers(heard: FloatArray, moments: Int, pcm: FloatArray): FloatArray {
            val voice = voice(moments, pcm)
            val width = heard.size / moments
            val out = FloatArray(2 * width)
            for (i in 0 until width) {
                val mean = voice.sumOf { heard[i * moments + it].toDouble() } / voice.size
                out[i] = mean.toFloat()
                out[width + i] = sqrt(voice.sumOf { t -> (heard[i * moments + t] - mean).let { it * it } } / voice.size).toFloat()
            }
            return out
        }
    }
}
