package app.lingo.core.talk

import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.min

/** What the system says now and then: this sample left the loudspeaker at that moment. */
class Stamp(val sample: Long, val nanos: Long)

/** What can be asked of a player that has sound. */
interface Player {
    /** Samples it has taken. They are on their way, and not heard yet. */
    val taken: Long

    /** Null when the system does not say: at the beginning, for a while after another output, and on some phones always. */
    fun stamp(): Stamp?
}

/**
 * How long the sound is on its way from the player to the ear, in seconds, for each kind of output, as it was last measured there. One
 * for the whole phone: the next sentence takes the same way as this one.
 */
class Ways {
    private val known = ConcurrentHashMap<Int, Float>()

    operator fun get(output: Int): Float = known[output] ?: if (output in WIRELESS) FAR else FIRST

    operator fun set(output: Int, seconds: Float) {
        known[output] = seconds
    }

    private companion object {
        /** Of an output that was never measured. */
        const val FIRST = 0.05f

        /**
         * The same without a wire: such headphones are said to need between 0.1 and 0.3 s, and lips that come long before their sound are
         * noticed more than lips that come a little after it. Not measured by us on any phone yet.
         */
        const val FAR = 0.15f

        /** Kinds of output as Android numbers them: Bluetooth, the old and the new one, and hearing aids. */
        val WIRELESS = setOf(7, 8, 23, 26, 27, 30)
    }
}

/**
 * Which sample leaves the loudspeaker at this moment. What the player took is not heard yet: between the two lie some hundredths of a
 * second, and more with wireless headphones. The system says where the sound is, though not at once and not on every phone; until
 * then the way of the last sound counts. When the sound goes to another output in the middle of a sentence, everything that was known
 * is about the old one: from there on the clock goes by what the new one takes.
 *
 * @param rate samples in a second; @param pace how fast they are played, 1 is as recorded
 * @param output the kind of output of the last sound, 0 when nobody knows
 * @param off told how many milliseconds the clock, and the lips with it, were ahead of the sound, each time the system says where that is
 */
class OutputClock(private val rate: Int, private val pace: Float = 1f, private val ways: Ways = Ways(), output: Int = 0, private val off: (Float) -> Unit = {}) {
    private val clock = PlayClock(rate, pace)
    private var begun = false
    private var asked = Long.MIN_VALUE

    /** How often the system was asked about this output, its last answer, and whether two of them agreed that the sound goes on. */
    private var times = 0
    private var last: Stamp? = null
    private var steady = false

    /** Everything that was taken is heard: the player stands still, or has just begun. */
    private var dry = true
    private var taken = 0L

    /** What the system says about an earlier moment is about another output. */
    private var since = Long.MIN_VALUE

    var output = output
        private set

    /** The system has said where the sound is, on the output that it takes now. */
    var sure = false
        private set

    /** How often the sound went to another output while it was heard. */
    var moves = 0
        private set

    /** Seconds from the player to the ear. */
    val way: Float get() = ways[output]

    /** The sound goes to an output of the kind [to] from now on. */
    @Synchronized
    fun moved(to: Int, nanos: Long) {
        if (to == 0 || to == output) return
        output = to
        if (!begun) return
        moves++
        sure = false
        dry = true
        taken = 0
        asked = Long.MIN_VALUE
        times = 0
        last = null
        steady = false
        since = nanos
    }

    /**
     * @param end how many samples were handed over so far
     * @param player null once it is closed: the last of its sound is still on its way, and the clock goes on to the [end] by itself
     */
    @Synchronized
    fun at(nanos: Long, end: Long, player: Player?): Double {
        if (player == null) return clock.at(nanos, end)
        // Nothing is heard that the player has not taken: when it stands still, the clock does not run away from it.
        val most = min(end, player.taken)
        // Asked rarely: the answer costs a trip through the system, and in between the clock goes on by itself. At the beginning often: the
        // first answers may be about a sound that does not move yet.
        if (asked == Long.MIN_VALUE || nanos - asked > if (steady || times > 40) 500_000_000L else 40_000_000L) {
            asked = nanos
            times++
            player.stamp()?.takeIf { it.sample > 0 && it.nanos > since && nanos - it.nanos < 1_000_000_000L }?.let { told(it, nanos, most) }
        }
        // Without an answer, and after every silence: what is taken now is heard when it has gone all the way.
        if ((dry || !sure) && most > taken) {
            clock.told(most - way.toDouble() * rate * pace, nanos)
            begun = true
            dry = false
        }
        taken = most
        return clock.at(nanos, most).also { if (it >= most) dry = true }
    }

    private fun told(s: Stamp, nanos: Long, most: Long) {
        val here = s.sample + (nanos - s.nanos) * 1e-9 * rate * pace
        // An answer from before a silence: since then everything was heard, and it says nothing about the way.
        if (here >= most) return
        if (begun) off(((clock.at(nanos, most) - here) * 1000 / (rate * pace)).toFloat())
        clock.told(s.sample.toDouble(), s.nanos)
        last?.takeIf { s.nanos > it.nanos }?.let { steady = abs(s.sample - it.sample - (s.nanos - it.nanos) * 1e-9 * rate * pace) < 0.02 * rate * pace }
        last = s
        begun = true
        sure = true
        dry = false
        ((most - here) / (rate * pace)).toFloat().let { if (it < LONGEST) ways[output] = it }
    }

    private companion object {
        /** No output is this far away: such an answer is about something else. */
        const val LONGEST = 0.6f
    }
}
