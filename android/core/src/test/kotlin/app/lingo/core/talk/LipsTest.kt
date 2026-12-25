package app.lingo.core.talk

import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The mouth against the sound that is really heard (P0-07), on a phone where that is known: every millisecond it takes sound, lets it be
 * heard a while later, and a picture is seen two beats of the screen after it was drawn. What a real phone does nobody has measured yet.
 */
class LipsTest {
    private val rate = 24_000

    /** Syllables with a P between them: an open vowel of 170 ms, the lips closed for 70 ms. */
    private fun speech(seconds: Double): FloatArray = FloatArray((seconds * rate).toInt()) { i ->
        val ms = i * 1000L / rate % 240
        if (ms < 170) (sin(2 * PI * 140 * i / rate) * 0.15 + sin(2 * PI * 700 * i / rate) * 0.3 + sin(2 * PI * 1200 * i / rate) * 0.12).toFloat() else 0f
    }

    /** As version 0.5 did it, for comparison: LipTrack and Speaker.mouth of 4f060f0, without the player. */
    private class Before(private val rate: Int, private val pace: Float) {
        private val reader = LipSync(rate)
        private val lips = object {
            private val mouths = ArrayList<Mouth>()
            private var last = 0.0
            fun add(m: List<Mouth>) { mouths += m }
            fun at(sample: Double): Mouth {
                val x = sample / reader.hopSamples
                val from = last
                last = x
                if (x < 0 || x >= mouths.size) return Mouth.CLOSED
                val i = x.toInt()
                val f = (x - i).toFloat()
                val a = mouths[i]
                val b = mouths.getOrElse(i + 1) { a }
                val here = Mouth(a.open + (b.open - a.open) * f, a.shape + (b.shape - a.shape) * f, a.press + (b.press - a.press) * f)
                if (here.press < 0.5f && x > from && x - from < 6) for (k in ceil(from).toInt()..i) if (mouths[k].press > 0.8f) return mouths[k]
                return here
            }
        }
        private val clock = PlayClock(rate, pace)
        private var asked = Long.MIN_VALUE
        private var stamped = false
        private var head = -1L
        var queued = 0L
        var shown = 0.0

        fun add(pcm: FloatArray) {
            queued += pcm.size
            lips.add(reader.feed(pcm))
        }

        fun finish() = lips.add(reader.finish())

        fun mouth(now: Long, player: Player?, way: FloatArray): Mouth {
            if (player == null) return Mouth.CLOSED
            if (asked == Long.MIN_VALUE || now - asked > if (stamped) 500_000_000L else 40_000_000L) {
                asked = now
                player.stamp()?.takeIf { it.sample > 0 && now - it.nanos < 1_000_000_000L }?.let {
                    clock.told(it.sample.toDouble(), it.nanos)
                    stamped = true
                    val ahead = (player.taken - it.sample) / (rate * pace) - (now - it.nanos) / 1e9f
                    if (ahead in 0f..0.6f) way[0] = ahead
                }
            }
            if (!stamped) player.taken.let { h -> if (h > 0 && h != head) { head = h; clock.told(h.toDouble() - way[0] * rate * pace, now) } }
            shown = clock.at(now, queued)
            return lips.at(shown)
        }
    }

    /** @param way milliseconds from the player to the ear; @param first when the system begins to say where the sound is, null for never */
    private inner class Phone(var way: Int, val pace: Float = 1f, val first: Int? = 110, val burst: Int = 20) : Player {
        var ms = 0
        override var taken = 0L
        var queued = 0L
        var still = false
        var since = 0
        private val air = ArrayDeque<Pair<Int, Long>>()
        private var goal = 0L

        /** What the ear has at every millisecond. */
        val ear = ArrayList<Long>()
        override fun stamp(): Stamp? = if (first == null || ms - since < first || ear.isEmpty() || ear.last() == 0L) null else Stamp(ear[maxOf(0, ear.size - 6)], (ms - 5) * 1_000_000L)

        fun tick() {
            if (!still && ms % burst == 0) {
                taken = minOf(queued, taken + (rate * pace * burst / 1000).toLong())
                air.addLast(ms + way to taken)
            }
            while (air.isNotEmpty() && air.first().first <= ms) goal = maxOf(goal, air.removeFirst().second)
            // It takes sound in portions, and the ear hears it evenly.
            ear += minOf(goal, (ear.lastOrNull() ?: 0L) + (rate * pace / 1000).toLong() + ms % 2)
            ms++
        }
    }

    private class Result(val half: Int, val most: Int, /** Milliseconds with an open mouth while nothing is heard. */ val frozen: Int, /** From the last sound to the closed mouth. */ val end: Int)

    /** What happens while the sound is on its way. */
    private class Scene(val name: String, val seconds: Double = 4.0, val way: Int = 45, val pace: Float = 1f, val first: Int? = 110, val output: Int = 2, /** What the last sentence has shown there. */ val known: Float? = null, val pieces: List<Pair<Int, Double>> = listOf(0 to 4.0), val cut: Int? = null, val happens: Phone.(OutputClock?) -> Unit = {})

    private fun run(s: Scene, now: Boolean): Result {
        val phone = Phone(s.way, s.pace, s.first)
        val ways = Ways().also { w -> s.known?.let { w[s.output] = it } }
        val lips = Lips(rate, s.pace, ways, s.output)
        val before = Before(rate, s.pace)
        val way = floatArrayOf(s.known ?: 0.05f)
        val face = Actor(3).apply { turn(Mood.SPEAKING) }
        val all = speech(s.seconds)
        var given = 0
        var open: Player? = phone
        val pictures = ArrayList<Triple<Int, Double, Float>>()
        val until = ((s.pieces.last().first + s.seconds * 1000 / s.pace) + 1500).toInt()
        for (ms in 0 until until) {
            for ((at, long) in s.pieces) if (at == ms) {
                val piece = all.copyOfRange(given, minOf(all.size, given + (long * rate).toInt()))
                given += piece.size
                phone.queued += piece.size
                lips.queue(piece.size)
                lips.read(piece)
                before.add(piece)
                if (given == all.size) { lips.finish(); before.finish() }
            }
            phone.apply { s.happens(this, lips.clock.takeIf { now }) }
            if (s.cut == ms) { lips.cut(ms * 1_000_000L); open = null; phone.queued = phone.taken }
            phone.tick()
            // The player is closed when it has taken everything, though the last of it is still on its way.
            if (given == all.size && phone.taken == phone.queued) open = null
            if (ms % 33 == 0) {
                val m = if (now) lips.mouth(ms * 1_000_000L, open) else before.mouth(ms * 1_000_000L, open, way)
                pictures += Triple(ms, if (now) lips.shown else before.shown, face.step(0.033f, m).mouth.let { it.open * (1 - it.press) })
            }
        }
        while (phone.ear.size < until + 80) phone.tick()
        val ear = phone.ear
        // Only while something is heard and lips are shown at all.
        val off = pictures.filter { (ms, at, _) -> at > 0 && ear[ms + 33] > 0 && ear[ms + 33] < phone.queued && ear[ms + 40] > ear[ms + 26] }.map { (ms, at, _) -> abs(at - ear[ms + 33]) * 1000 / (rate * s.pace) }.sorted()
        val last = ear.indexOfFirst { it == ear.last() }
        var frozen = 0
        for ((ms, _, open_) in pictures) if (ear[ms + 33] == ear[maxOf(0, ms + 33 - 160)] && open_ > 0.12f) frozen += 33
        val end = pictures.firstOrNull { (ms, _, open_) -> ms + 33 >= last && open_ < 0.05f }?.let { it.first + 33 - last } ?: 9999
        // How long before the last sound the lips had stopped, when they did.
        val early = pictures.lastOrNull { it.third > 0.2f }?.let { last - (it.first + 33) } ?: 0
        return Result(off[off.size / 2].toInt(), off[off.size * 95 / 100].toInt(), frozen, if (early > 90) -early else end)
    }

    private val scenes = listOf(
        Scene("alto-falante, saída a 45 ms"),
        Scene("sem fio, primeira frase, 220 ms", way = 220, output = 8),
        Scene("sem fio, primeira frase, 120 ms", way = 120, output = 8),
        Scene("sem fio, a frase seguinte", way = 220, output = 8, known = 0.22f),
        Scene("nunca diz onde está, 90 ms", way = 90, first = null),
        Scene("mais devagar no tocador, 0,8", pace = 0.8f),
        Scene("fone posto no meio, buraco de 0,3 s") { clock ->
            if (ms == 1500) still = true
            if (ms == 1800) { still = false; way = 220; since = ms; clock?.moved(8, ms * 1_000_000L) }
        },
        Scene("a voz atrasa 0,7 s no meio", pieces = listOf(0 to 1.3, 2000 to 2.7)),
    )

    @Test
    fun theLipsAreWhereTheSoundIs() {
        println("%-38s %28s   %28s".format(Locale.ROOT, "", "0.5: metade, 95%, parada, fim", "agora: metade, 95%, parada, fim"))
        for (s in scenes) {
            val (a, b) = run(s, now = false) to run(s, now = true)
            println("%-38s %6d %6d %6d %6d ms   %6d %6d %6d %6d ms".format(Locale.ROOT, s.name, a.half, a.most, a.frozen, a.end, b.half, b.most, b.frozen, b.end))
            // The plan asks for 95% within 100 ms on a phone. Here every phone but one says where its sound is, so it has to be better than
            // that. Of the one that never says it nobody knows how long its way is: half of the mistake was hidden in 0.5 by pictures that
            // were always late.
            assertTrue("${s.name}: ${b.most} ms", b.most <= if (s.first == null) 100 else 50)
            assertTrue("${s.name}: half within ${b.half} ms", b.half <= 50)
            assertTrue("${s.name}: open in silence for ${b.frozen} ms", b.frozen <= 66)
            assertTrue("${s.name}: closed ${b.end} ms after the last sound", b.end in -60..170)
            assertTrue("${s.name}: no worse than before", (s.first == null || b.most <= a.most) && b.frozen <= a.frozen)
        }
    }

    /** Whoever interrupts gets silence at once, and the mouth closes with it. */
    @Test
    fun aMouthThatIsCutOffIsSoonClosed() {
        val s = Scene("cortada", cut = 1310)
        val r = run(s, now = true)
        assertTrue("${r.frozen}", r.frozen <= 33)
        assertTrue("closed ${r.end} ms after the last sound", r.end in -90..120)
    }

    /** The voice does not wait for whoever draws: without a single picture the same sound is handed over, and nobody is late for it. */
    @Test
    fun nobodyWaitsForThePictures() {
        val lips = Lips(rate)
        val pcm = speech(3.0)
        lips.queue(pcm.size)
        assertEquals("known before the lips were read", pcm.size.toLong(), lips.queued)
        assertEquals("and a picture that comes too early has a closed mouth", Mouth.CLOSED, lips.mouth(1, null))
        lips.read(pcm)
        lips.finish()
        assertEquals(pcm.size.toLong(), lips.queued)
    }
}
