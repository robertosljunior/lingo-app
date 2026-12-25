package app.lingo.core.talk

import kotlin.math.max
import kotlin.math.min

/**
 * The lips of one sound, from the first piece that a player is given until the last one was heard. The sound never waits for them: it
 * is read when the player has it, and whoever draws asks where the lips are, whenever there is a picture to be drawn.
 *
 * @param rate samples in a second; @param pace how fast they are played, 1 is as recorded
 * @param ways, output, off see [OutputClock]
 */
class Lips(val rate: Int, val pace: Float = 1f, ways: Ways = Ways(), output: Int = 0, off: (Float) -> Unit = {}) {
    private val reader = LipSync(rate)
    private val track = LipTrack(reader.hopSamples)
    val clock = OutputClock(rate, pace, ways, output, off)

    /** Samples that the player was given so far, or is being given. */
    @Volatile var queued = 0L
        private set

    /** When somebody cut the sound off: from then on nothing more of it is heard. */
    @Volatile private var cut = 0L

    /** Everything was handed over: the clock goes on beyond the last sample, for the moment in which the lips come to rest. */
    @Volatile private var all = false

    /** Where the lips of the last picture were in the sound, for who measures. */
    internal var shown = 0.0
        private set

    /** Told before the player gets them: that may take as long as the sound itself. */
    fun queue(samples: Int) {
        queued += samples
    }

    /** What the player has just got. It is heard a little later, and until then the lips know what to do. @param says what is said from here on, when a line begins */
    fun read(pcm: FloatArray, says: Spoken? = null) = reader.feed(pcm, says).let { track.add(it, reader.again) }

    /** Nothing else will come. */
    fun finish() {
        reader.finish().let { track.add(it, reader.again) }
        all = true
    }

    fun cut(nanos: Long) {
        if (cut == 0L) cut = nanos
    }

    private fun at(nanos: Long, player: Player?): Double = clock.at(if (cut != 0L) cut else nanos, if (all) max(queued, track.length) else queued, player)

    /** How many samples have left the loudspeaker. @param player null once it is closed: what it took is still on its way */
    fun heard(nanos: Long, player: Player?): Double = min(at(nanos, player), queued.toDouble())

    /**
     * The mouth of the picture that is drawn now, by the sound that is heard when that picture is seen. It goes on until the last sound
     * was heard, which is after the player has finished; whoever is cut off closes it at once.
     */
    fun mouth(nanos: Long, player: Player?): Mouth {
        if (cut != 0L) return Mouth.CLOSED
        val now = at(nanos, player)
        // Nothing is heard yet: the lips do not begin before the voice does.
        shown = if (now <= 0) 0.0 else now + SEEN * 1e-9 * rate * pace
        return track.at(shown, nanos)
    }

    private companion object {
        /** From the moment a mouth is chosen until its picture is on the glass, in nanoseconds: two beats of a usual screen. Not measured on a phone yet. */
        const val SEEN = 33_000_000L
    }
}
