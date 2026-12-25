package app.lingo.core.talk

import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Origin
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** The sound of one seat, for whoever keeps the time. All of it in milliseconds as they are played, counted over the whole call. */
interface Loudspeaker {
    /** Everything it was given so far. */
    val given: Double

    /** Up to where that was heard. What is cut off is never heard: the count stays there until something new is given, and goes on behind it. */
    val heard: Double

    /** What it is given now is heard so much later. */
    val delay: Double

    /** The system says where the sound is; otherwise it is worked out from the way of the last one. */
    val sure: Boolean

    /** How many milliseconds the lips were off the sound, each time the system said where that was. */
    val lips: Spread

    /** How often the sound went to another output while it was heard. */
    val moves: Int
}

/** How far somebody is with the line they are saying, in milliseconds as it is played. */
data class Progress(
    /** Another line has another number, also when its words are the same. */ val line: Int,
    /** So much of it has left the loudspeaker. */ val heard: Int,
    /** So much of it is made and still to be heard. */ val queued: Int,
    /** Nothing else of it will come: when [queued] has been heard, the line is over. */ val whole: Boolean,
    /** What another player is given now is heard so much later: whoever wants to meet a moment of this line has to begin earlier. */ val delay: Int,
)

/** What the talk asks while people speak. Null when nothing of a line of this seat is on its way to the ear. */
fun interface Airtime {
    fun progress(seat: Int): Progress?
}

/**
 * When every line of a call was asked for, made, heard and over, seat by seat, on a clock that never goes back. "Heard" is what has left
 * the loudspeaker, and not what the player took. There are no words, no sound and no names in here: a seat is a number, and a letter in
 * the [summary], which may leave the phone with the record of failures.
 *
 * It only looks when it is asked to, see [look]: between two looks the sound goes on evenly, and the moments are worked out from that.
 *
 * @param players one for each seat; @param now nanoseconds
 */
class CallClock(private val players: List<Loudspeaker>, private val now: () -> Long = System::nanoTime) : Airtime {
    /** One line. Its moments are nanoseconds, [NEVER] until they come, and its lengths are milliseconds. */
    inner class Entry internal constructor(val seat: Int, val number: Int, val asked: Long) {
        /** The voice took it up. Until then it stood behind other lines. */
        var queued = NEVER
            private set

        /** The first sound was there. */
        var ready = NEVER
            private set

        /** The player got it. Until then somebody else was being heard. */
        var given = NEVER
            private set

        /** The first sound left the loudspeaker. */
        var audible = NEVER
            internal set

        /** The last sound did, or somebody cut it off. */
        var over = NEVER
            internal set
        var cut = false
            internal set

        /** Who said it; null as long as there is no sound. */
        var by: Origin? = null
            private set

        /** So much was made of it, went to the player, and was heard. */
        var made = 0.0
            private set
        var sent = 0.0
            private set
        var heard = 0.0
            internal set
        var whole = false
            private set

        /** Where it begins in the sound of its seat. */
        internal var from = 0.0

        fun begin() = synchronized(this@CallClock) { queued = now() }

        fun made(c: Chunk) = synchronized(this@CallClock) {
            if (ready == NEVER) ready = now()
            by = by ?: c.by
            made += c.ms
        }

        /** The voice has finished with it, or was stopped. */
        fun whole() = synchronized(this@CallClock) { whole = true }

        /** Told right before the player gets it: that may take as long as the sound itself. */
        fun give(c: Chunk) = synchronized(this@CallClock) {
            if (given == NEVER) {
                given = now()
                from = players[seat].given
                places[seat].playing += this
            }
            sent += c.ms
        }

        internal val all: Boolean get() = whole && sent >= made
        internal val end: Double get() = from + sent
    }

    private class Place {
        /** Lines that were given and are not over, the one that is heard first. */
        val playing = ArrayList<Entry>()
        var at = 0.0
        var seen = NEVER
    }

    private val places = players.map { Place() }
    private val entries = ArrayList<Entry>()

    /** How evenly their pictures came. */
    val faces = Evenness()

    /** Every line so far. */
    val lines: List<Entry> @Synchronized get() = entries.toList()

    /** So many milliseconds of the last line are still on their way to the ear, though every player is closed. */
    val tail: Int @Synchronized get() = now().let { t -> ((max(t, entries.maxOfOrNull { it.over } ?: t) - t) / 1_000_000).toInt() }

    /** A line of [seat] is wanted from this moment on. */
    @Synchronized
    fun ask(seat: Int): Entry = Entry(seat, entries.size, now()).also { entries += it }

    /** Looks where the sound of [seat] is. */
    @Synchronized
    fun look(seat: Int) {
        val p = places[seat]
        val t = now()
        val at = players[seat].heard
        for (e in p.playing) {
            // Between this look and the one before the sound went on by itself: that tells when an edge of the line was passed.
            if (e.audible == NEVER && at > e.from) e.audible = (t - nanos(at - e.from)).coerceIn(max(e.given, p.seen), t)
            e.heard = min(at - e.from, e.sent).coerceAtLeast(e.heard)
            if (e.all && at >= e.end) e.over = max(e.audible + nanos(e.sent), if (p.seen == NEVER) NEVER else p.seen + nanos(e.end - p.at)).coerceAtMost(t)
        }
        p.playing.removeAll { it.over != NEVER }
        p.at = at
        p.seen = t
    }

    @Synchronized
    override fun progress(seat: Int): Progress? {
        look(seat)
        val e = places[seat].playing.firstOrNull() ?: return null
        return Progress(e.number, e.heard.toInt(), (e.made - e.heard).coerceAtLeast(0.0).toInt(), e.whole, players[seat].delay.toInt())
    }

    /**
     * The player of [seat] is closed. What it took before is on its way and cannot be called back.
     *
     * @param whole it has played everything; false when somebody cut it off, and then what it had not taken yet is never heard
     */
    @Synchronized
    fun closed(seat: Int, whole: Boolean) {
        look(seat)
        val p = places[seat]
        for (e in p.playing) {
            e.cut = !whole || !e.all
            val last = if (e.cut) min(p.at + players[seat].delay, e.end) else e.end
            if (e.audible == NEVER && last > e.from) e.audible = p.seen + nanos(e.from - p.at)
            e.heard = (last - e.from).coerceAtLeast(0.0)
            e.over = p.seen + nanos((last - p.at).coerceAtLeast(0.0))
        }
        p.playing.clear()
    }

    /** Nobody speaks any more, and nobody is about to: whatever was asked for and is not heard yet never will be. */
    @Synchronized
    fun settle() {
        for (i in places.indices) closed(i, whole = false)
        for (e in entries) if (e.over == NEVER) {
            e.cut = true
            e.over = now()
        }
    }

    private fun nanos(ms: Double) = (ms * 1e6).toLong()

    /**
     * What the technical record gets when a call is over: a few lines of numbers, for whoever looks for what was slow. "Espera" is the
     * silence before a line that was asked for while nobody spoke; "emenda" is the time from the last sound of the others to its first
     * one, less than nothing when people cut in; "saída" is the way from the player to the ear.
     */
    @Synchronized
    fun summary(): List<String> {
        val heard = entries.filter { it.audible != NEVER }.sortedBy { it.audible }
        if (heard.isEmpty()) return emptyList()
        val out = arrayListOf("relógio: ${heard.size} falas ouvidas; cada par de tempos é a metade e 95% delas")
        // Until when somebody was heard before each of them.
        val quiet = HashMap<Entry, Long>()
        var last = NEVER
        for (e in heard) {
            quiet[e] = last
            last = max(last, e.over)
        }
        for (seat in players.indices) {
            val name = "relógio ${'A' + seat}"
            val mine = heard.filter { it.seat == seat }
            for ((by, some) in mine.groupBy { it.by }.toSortedMap(compareBy({ it?.engine }, { it?.kept }, { it?.cold }))) {
                val (first, next) = some.partition { quiet.getValue(it) <= it.asked }
                out += listOfNotNull(
                    "$name, ${by?.engine ?: "?"} ${if (by?.kept == true) "guardada" else if (by?.cold == true) "a frio" else "quente"}: ${some.size} falas",
                    two("som pronto em", some.map { it.ready - it.queued }), two("espera", first.map { it.audible - it.asked }), two("emenda", next.map { it.audible - quiet.getValue(it) }), two("saída", some.map { it.audible - it.given }),
                ).joinToString("; ")
            }
            val cut = mine.filter { it.cut }
            if (cut.isNotEmpty()) out += "$name: ${cut.size} cortadas, ouvidos ${seconds(cut.sumOf { it.heard })} de ${seconds(cut.sumOf { it.made })} s"
            entries.count { it.seat == seat && it.audible == NEVER }.let { if (it > 0) out += "$name: $it pedidas e não ouvidas" }
            val p = players[seat]
            if (mine.isNotEmpty()) out += "$name, boca: ${if (p.lips.size > 0) "a ${p.lips.within(0.5f)} e ${p.lips.within(0.95f)} ms do som, ${p.lips.size} vezes conferida" else "este celular não diz onde está o som"}${if (p.moves > 0) "; a saída mudou ${p.moves} vezes no meio" else ""}"
        }
        if (faces.pictures > 0) out += "relógio, rostos: ${faces.pictures} quadros, a cada ${faces.within(0.5f)} e ${faces.within(0.95f)} ms, ${"%.1f".format(Locale.ROOT, faces.later(50) * 100)}% depois de 50 ms"
        return out
    }

    private fun seconds(ms: Double) = "%.1f".format(Locale.ROOT, ms / 1000)
    private fun two(what: String, nanos: List<Long>): String? = nanos.sorted().takeIf { it.isNotEmpty() }?.let { n -> "$what ${n[n.size / 2].ms()} e ${n[(n.size * 95 / 100).coerceAtMost(n.lastIndex)].ms()} ms" }
    private fun Long.ms() = (this / 1e6).roundToInt()

    companion object {
        /** Before anything has happened. */
        const val NEVER = Long.MIN_VALUE
    }
}
