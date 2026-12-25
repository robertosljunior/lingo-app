package app.lingo.core.speech

/**
 * What the phonetic network hears inside, before it writes any sound down: the state of one layer in its middle, [width] numbers for every frame
 * of 20 ms. It is one more answer of a graph that runs anyway, see tools/lab/inner.py.
 */
class Inside(private val values: FloatArray, val width: Int) {
    val frames: Int get() = values.size / width

    /** The mean of each number from frame [from] to [to], both included. */
    fun over(from: Int, to: Int): FloatArray {
        val sum = DoubleArray(width)
        for (f in from..to) for (i in 0 until width) sum[i] += values[f * width + i].toDouble()
        return FloatArray(width) { (sum[it] / (to - from + 1)).toFloat() }
    }

    /**
     * What was heard over sound [i]. The network writes a sound down in one or two frames, somewhere in it: with [reach] the frames around
     * them belong to it too, half the way to its neighbours and no more than [reach] on each side. Null for a sound that has no place in the recording.
     */
    fun of(spans: List<FrameSpan>, i: Int, reach: Int = 0): FloatArray? {
        val s = spans[i]
        if (s.isEmpty || s.start >= frames) return null
        val before = spans.getOrNull(i - 1)?.takeIf { !it.isEmpty }?.let { (it.end + s.start) / 2 + 1 } ?: 0
        val after = spans.getOrNull(i + 1)?.takeIf { !it.isEmpty }?.let { (s.end + it.start) / 2 } ?: (frames - 1)
        return over(minOf(s.start, maxOf(before, s.start - reach, 0)), minOf(frames - 1, maxOf(s.end, minOf(after, s.end + reach))))
    }
}
