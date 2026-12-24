package app.lingo.core.speech

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** Points of a line that only goes up. */
typealias Curve = List<List<Double>>

fun Curve.at(x: Double): Double {
    if (x <= first()[0]) return first()[1]
    for (i in 1 until size) {
        val (a, b) = this[i - 1] to this[i]
        if (x <= b[0]) return a[1] + (b[1] - a[1]) * (x - a[0]) / (b[0] - a[0])
    }
    return last()[1]
}

/**
 * What five expert teachers taught the scorer: small networks fitted on the "train" speakers of
 * speechocean762 by tools/lab/calibrate.py and checked on people it never heard. The same file
 * carries the thresholds of the two strictness modes.
 */
@Serializable
class Calibration(
    val version: Int,
    val phones: List<String>,
    val insertable: List<String>,
    val thresholds: Groups,
    /** Above this free-listening advantage per sound, another sentence was said. */
    val differentTextGap: Double,
    val phone: Net,
    val word: Net,
    val utterance: Heads,
    val spread: Spread = Spread(),
) {
    /**
     * Networks are shy: they rarely give a very low or a very high mark, not even to a native speaker.
     * Pairs of (mark of the network, mark of the experts) at the same rank, both 0..10, put the marks
     * where the experts would. Written by tools/lab/spread.py.
     */
    @Serializable
    class Spread(val overall: Curve = straight, val pronunciation: Curve = straight, val fluency: Curve = straight, val melody: Curve = straight)

    /** Children are harder to judge, so they get their own, more careful limits. */
    @Serializable
    class Groups(val adult: Thresholds, val child: Thresholds)

    @Serializable
    class Thresholds(
        val normal: Double, val advanced: Double,
        /** Below this the app may say what it heard; above, only that the sound deserves another try. */
        val certain: Double,
    )

    @Serializable
    class Heads(val accuracy: Net, val fluency: Net, val prosody: Net, val overall: Net)

    /** One hidden ReLU layer on standardised inputs. */
    @Serializable
    class Net(
        val inputs: Int,
        val hidden: Int,
        private val mean: FloatArray,
        private val scale: FloatArray,
        private val w1: FloatArray,
        private val b1: FloatArray,
        private val w2: FloatArray,
        private val b2: Float,
    ) {
        fun run(x: FloatArray): Double {
            require(x.size == inputs) { "expected $inputs features, got ${x.size}" }
            var y = b2.toDouble()
            for (h in 0 until hidden) {
                var s = b1[h].toDouble()
                val o = h * inputs
                for (i in 0 until inputs) s += w1[o + i] * (x[i] - mean[i]).toDouble() * scale[i]
                if (s > 0) y += w2[h] * s
            }
            return y
        }
    }

    companion object {
        private val straight: Curve = listOf(listOf(0.0, 0.0), listOf(10.0, 10.0))

        private val json = Json { ignoreUnknownKeys = true }

        fun parse(text: String): Calibration = json.decodeFromString<Calibration>(text).also {
            check(it.phones == Phone.entries.map(Phone::name)) { "calibration was fitted for another phone inventory" }
        }
    }
}
