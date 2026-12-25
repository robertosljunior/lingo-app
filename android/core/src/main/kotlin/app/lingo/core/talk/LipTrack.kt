package app.lingo.core.talk

import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * The mouths of one sound, each for [hop] samples of it, in order. Written by who makes the sound and read by who draws it.
 */
class LipTrack(private val hop: Int) {
    private val mouths = ArrayList<Mouth>()
    private var last = 0.0

    /** When the sound was last seen to go on, in nanoseconds. */
    private var going = Long.MIN_VALUE

    /** @param again so many at the head of [m] take the place of the last ones: they look otherwise by what was heard since */
    @Synchronized
    fun add(m: List<Mouth>, again: Int = 0) {
        mouths.subList(mouths.size - again, mouths.size).clear()
        mouths += m
    }

    /** So many samples have a mouth. When everything was read they reach a little beyond the sound: there the lips come to rest. */
    val length: Long @Synchronized get() = mouths.size.toLong() * hop

    /**
     * The mouth at the sample that is heard at this moment, on the way between the two that were read from the sound. If the
     * lips met since the last picture, they are shown meeting: at thirty pictures a second a "p" would fall in between.
     *
     * Before the first sound and after the last one they are closed, and also when the sound stands still for longer than a "p"
     * takes, because the voice is late or the headphones are being changed: a mouth that stays open in silence looks frozen.
     *
     * @param nanos when it is looked at
     */
    @Synchronized
    fun at(sample: Double, nanos: Long): Mouth {
        val x = sample / hop
        val from = last
        last = x
        if (x != from || going == Long.MIN_VALUE) going = nanos
        if (x <= 0 || x >= mouths.size || nanos - going > STILL) return Mouth.CLOSED
        val i = x.toInt()
        val f = (x - i).toFloat()
        val a = mouths[i]
        val b = mouths.getOrElse(i + 1) { a }
        val here = Mouth(a.open + (b.open - a.open) * f, a.shape + (b.shape - a.shape) * f, a.press + (b.press - a.press) * f)
        if (here.press < 0.5f && x > from && x - from < 6) for (k in ceil(from).toInt()..i) if (mouths[k].press > 0.8f) return mouths[k]
        return here
    }

    private companion object {
        const val STILL = 80_000_000L
    }
}

/**
 * Which sample is being heard at this moment. The system tells it rarely and in steps, and between two answers the sound simply
 * goes on. It never goes back, and never ahead of what was handed over.
 *
 * @param rate samples in a second of the recording; @param pace how fast it is played, 1 is as recorded
 */
class PlayClock(private val rate: Int, private val pace: Float = 1f) {
    private var frames = 0.0
    private var since = Long.MIN_VALUE
    private var heard = 0.0

    /** The system says that sample [f] was heard at [nanos]. */
    @Synchronized
    fun told(f: Double, nanos: Long) {
        // An answer from before the last pause says nothing about what came after it, unless it is about what came after it.
        if (since != Long.MIN_VALUE && nanos <= since && f <= frames) return
        frames = f
        since = nanos
    }

    /** @param end how many samples were handed over so far */
    @Synchronized
    fun at(nanos: Long, end: Long): Double {
        if (since == Long.MIN_VALUE) return 0.0
        val now = frames + (nanos - since) * 1e-9 * rate * pace
        if (now >= end) {
            // Everything was heard. The clock waits here for the next sentence: running on, it would be ahead of it by the whole pause.
            frames = end.toDouble()
            since = nanos
        }
        heard = max(heard, min(now, end.toDouble()))
        return heard
    }
}

/** Chooses the beats of the screen that get a new picture: every second one of a screen with sixty, every fourth of one with a hundred and twenty. */
class Beat(private val every: Long = 1_000_000_000L / 30) {
    private var next = Long.MIN_VALUE

    fun due(nanos: Long): Boolean {
        // Half a beat of the quickest screen early is on time.
        if (next != Long.MIN_VALUE && nanos < next - 4_000_000) return false
        next = if (next == Long.MIN_VALUE || nanos - next > every) nanos + every else next + every
        return true
    }
}

/** How often each number of milliseconds came, without keeping every one of them. What is longer than [most] counts as that. */
class Spread(private val most: Int = 300) {
    private val counts = IntArray(most + 1)
    var size = 0
        private set

    @Synchronized
    fun add(ms: Int) {
        counts[ms.coerceIn(0, most)]++
        size++
    }

    /** So many milliseconds or fewer, in the share [q] of all of them. */
    @Synchronized
    fun within(q: Float): Int {
        var left = (size * q).toInt().coerceAtLeast(1)
        for (ms in counts.indices) {
            left -= counts[ms]
            if (left <= 0) return ms
        }
        return 0
    }

    /** Share of those that took longer than [ms]. */
    @Synchronized
    fun later(ms: Int): Float = if (size == 0) 0f else counts.drop(ms + 1).sum() / size.toFloat()
}

/** How evenly the pictures came: the time between two of them. */
class Evenness {
    private val between = Spread()
    private var last = Long.MIN_VALUE
    val pictures: Int get() = between.size

    @Synchronized
    fun shown(nanos: Long) {
        if (last != Long.MIN_VALUE) between.add(((nanos - last) / 1_000_000).coerceIn(0, 300).toInt())
        last = nanos
    }

    /** The pictures stopped on purpose: what comes next is no delay. */
    @Synchronized
    fun rest() {
        last = Long.MIN_VALUE
    }

    /** So many milliseconds or fewer, in the share [q] of all pictures. */
    fun within(q: Float): Int = between.within(q)

    /** Share of the pictures that came later than [ms] after the one before. */
    fun later(ms: Int): Float = between.later(ms)
}
