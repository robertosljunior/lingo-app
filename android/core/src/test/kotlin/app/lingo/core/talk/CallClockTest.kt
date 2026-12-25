package app.lingo.core.talk

import app.lingo.core.voice.Chunk
import app.lingo.core.voice.Engine
import app.lingo.core.voice.Origin
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** When lines are heard and how far somebody is, on a phone whose time is turned by the test, one millisecond after the other. */
class CallClockTest {
    private var ms = 0L
    private val nanos get() = ms * 1_000_000

    /** Takes sound as a real one does, in portions of ten milliseconds, and lets it be heard a [way] later. What is in the air arrives. */
    private inner class Pretended(var way: Int, val answers: Boolean = true, private val ways: Ways = Ways(), private val output: Int = 2) : Loudspeaker, Player {
        private val rate = 24_000
        private val air = ArrayDeque<Pair<Long, Long>>()
        private var clock = OutputClock(rate, 1f, ways, output) { lips.add(abs(it).toInt()) }
        private var queued = 0L
        private var before = 0.0
        private var open = false
        private var cut = -1L
        private var since = 0L

        /** Up to where the ear has it, for this opening: the truth, which no phone tells. */
        private var ear = 0L
        override var taken = 0L
            private set
        var still = false

        override val lips = Spread()
        override val given get() = before + queued / 24.0
        override val heard get() = before + clock.at(if (cut >= 0) cut else nanos, queued, takeIf { open }) / 24.0
        override val delay get() = clock.way * 1000.0
        override val sure get() = clock.sure
        override val moves get() = clock.moves
        val trueHeard get() = before + ear / 24.0

        /** The system needs a moment before it knows, and then it is always a little behind. */
        override fun stamp() = if (answers && ms - since > 90 && ear > 0 && !still) Stamp(ear - 120, nanos - 5_000_000) else null

        fun open() {
            before = given
            queued = 0
            taken = 0
            ear = 0
            air.clear()
            clock = OutputClock(rate, 1f, ways, output) { lips.add(abs(it).toInt()) }
            open = true
            cut = -1
            since = ms
        }

        fun write(c: Chunk) {
            queued += c.pcm.size
        }

        fun close(whole: Boolean) {
            if (!whole) cut = nanos
            open = false
        }

        /** What the old output still had is not asked about any more. */
        fun moved(to: Int, newWay: Int) {
            way = newWay
            air.clear()
            since = ms
            clock.moved(to, nanos)
        }

        fun tick() {
            if (open && !still && ms % 10 == 0L) {
                taken = minOf(queued, taken + 240)
                air.addLast(ms + way to taken)
            }
            while (air.isNotEmpty() && air.first().first <= ms) ear = maxOf(ear, minOf(air.removeFirst().second, queued))
        }
    }

    private fun CallClock.run(until: Long, vararg players: Pretended, each: () -> Unit = {}) {
        while (ms < until) {
            ms++
            players.forEach { it.tick() }
            if (ms % 60 == 0L) players.indices.forEach(::look)
            each()
        }
    }

    private fun sound(ms: Int, by: Origin? = Origin(Engine.PHONON)) = Chunk(FloatArray(ms * 24), 24_000, by = by)
    private fun CallClock.Entry.say(p: Pretended, vararg parts: Chunk) {
        for (c in parts) made(c)
        whole()
        for (c in parts) {
            give(c)
            p.write(c)
        }
    }

    private fun Long.ms() = this / 1_000_000

    @Test
    fun everyMomentOfALineIsKept() {
        val p = Pretended(way = 60)
        val c = CallClock(listOf(p), ::nanos)
        val e = c.ask(0)
        assertNull("nothing is said yet", c.progress(0))
        assertEquals(0, c.tail)
        ms = 40
        e.begin()
        ms = 200
        val first = sound(1000)
        e.made(first)
        ms = 210
        p.open()
        e.give(first)
        p.write(first)
        c.run(300, p)
        val rest = sound(800)
        e.made(rest)
        e.whole()
        e.give(rest)
        p.write(rest)
        c.run(1000, p)
        val now = c.progress(0)!!
        assertEquals("heard, and not only taken: $now", p.trueHeard, now.heard.toDouble(), 12.0)
        assertEquals(1800, now.heard + now.queued)
        assertTrue(now.whole)
        assertEquals(60.0, now.delay.toDouble(), 6.0)
        c.run(2020, p)
        p.close(whole = true)
        c.closed(0, whole = true)
        assertEquals(listOf(0L, 40L, 200L, 210L), listOf(e.asked, e.queued, e.ready, e.given).map { it.ms() })
        assertEquals("what the player has taken is not heard yet", 270.0, e.audible.ms().toDouble(), 15.0)
        assertEquals("over when the ear has the last of it, and not when the player is closed", 2070.0, e.over.ms().toDouble(), 15.0)
        assertEquals(1800.0, e.heard, 0.001)
        assertFalse(e.cut)
        assertEquals(Engine.PHONON, e.by?.engine)
        assertNull(c.progress(0))
        assertEquals("the player is closed, and the last syllable is still in the air", 50.0, c.tail.toDouble(), 15.0)
        ms = 2200
        assertEquals("and now it is not", 0, c.tail)
    }

    /** Lines of one person that follow each other are one sound for the player, and two for whoever counts. */
    @Test
    fun aLineRunsIntoTheNext() {
        val p = Pretended(way = 50)
        val c = CallClock(listOf(p), ::nanos)
        val (a, b) = listOf(c.ask(0), c.ask(0))
        p.open()
        a.say(p, sound(500))
        c.run(100, p)
        b.made(sound(700))
        assertEquals(0, c.progress(0)!!.line)
        b.whole()
        b.give(sound(700))
        p.write(sound(700))
        c.run(800, p)
        val now = c.progress(0)!!
        assertEquals(1, now.line)
        assertEquals(p.trueHeard - 500, now.heard.toDouble(), 12.0)
        assertEquals(700, now.heard + now.queued)
        assertEquals("one ends where the other begins", a.over.ms().toDouble(), b.audible.ms().toDouble(), 3.0)
    }

    @Test
    fun twoPeopleAtOnceAreCountedApart() {
        val (one, two) = listOf(Pretended(way = 50), Pretended(way = 50))
        val c = CallClock(listOf(one, two), ::nanos)
        val a = c.ask(0)
        a.begin()
        one.open()
        a.say(one, sound(3000))
        c.run(1500, one, two)
        assertNull("the other one is not saying anything", c.progress(1))
        val b = c.ask(1)
        b.begin()
        two.open()
        b.say(two, sound(1000, Origin(Engine.PIPER)))
        var worst = 0.0
        c.run(2400, one, two) {
            if (ms > 1700 && ms % 7 == 0L) for ((i, p) in listOf(one, two).withIndex()) worst = maxOf(worst, abs(c.progress(i)!!.heard - p.trueHeard))
        }
        assertTrue("$worst ms", worst < 14)
        c.run(3200, one, two)
        assertNull(c.progress(1))
        assertEquals(1000.0, (b.over - b.audible) / 1e6, 20.0)
        for (i in 0..1) c.closed(i, whole = true)
        assertTrue("$b", b.audible < a.over && b.over < a.over)
        val s = c.summary()
        println(s.joinToString("\n"))
        assertTrue("whoever cuts in begins before the other has finished", s.single { it.startsWith("relógio B, PIPER quente") }.contains("emenda -"))
    }

    @Test
    fun whatWasCutOffIsNotCountedAsHeard() {
        val p = Pretended(way = 50)
        val c = CallClock(listOf(p), ::nanos)
        val (a, b, d) = listOf(c.ask(0), c.ask(0), c.ask(0))
        a.begin()
        p.open()
        a.say(p, sound(3000))
        // The next one is ready, and the third is still being made.
        b.begin()
        b.made(sound(900))
        b.whole()
        d.begin()
        c.run(1200, p)
        p.close(whole = false)
        c.closed(0, whole = false)
        val heard = p.trueHeard
        c.run(2500, p)
        c.settle()
        assertTrue(a.cut && b.cut && d.cut)
        // What the player had taken is on its way, and nobody can call it back.
        assertEquals(heard + 50, a.heard, 15.0)
        assertEquals(1250.0, a.over.ms().toDouble(), 15.0)
        assertEquals(listOf(CallClock.NEVER, CallClock.NEVER), listOf(b.audible, d.audible))
        assertEquals(0.0, b.heard, 0.0)
        assertNull(c.progress(0))
        val s = c.summary()
        println(s.joinToString("\n"))
        assertTrue("1 cortadas, ouvidos 1.2 de 3.0 s" in s.joinToString())
        assertTrue("A: 2 pedidas e não ouvidas" in s.joinToString())
    }

    /** Another app came to the front. Ten minutes later the sentence is said again from its beginning. */
    @Test
    fun aPauseIsNobodysDelay() {
        val p = Pretended(way = 50)
        val c = CallClock(listOf(p), ::nanos)
        val a = c.ask(0)
        a.begin()
        p.open()
        a.say(p, sound(2000))
        c.run(700, p) { if (ms % 33 == 0L) c.faces.shown(nanos) }
        p.close(whole = false)
        c.closed(0, whole = false)
        c.settle()
        c.faces.rest()
        ms += 600_000
        val again = ms
        val b = c.ask(0)
        b.begin()
        p.open()
        b.say(p, sound(2000))
        c.run(again + 500, p) { if (ms % 33 == 0L) c.faces.shown(nanos) }
        val now = c.progress(0)!!
        assertEquals("it is another line", 1, now.line)
        assertEquals("from its beginning", p.trueHeard - 2000, now.heard.toDouble(), 12.0)
        c.run(again + 2100, p)
        c.closed(0, whole = true)
        assertTrue(a.cut && !b.cut)
        assertEquals("${b.audible.ms() - again}", 50.0, (b.audible.ms() - again).toDouble(), 15.0)
        assertTrue("${c.faces.within(1f)}", c.faces.within(1f) <= 34)
    }

    /**
     * Headphones without a cable are put on in the middle of a sentence: a hole of a third of a second, and from then on everything is heard a
     * fifth of a second later. A clock that only goes on by itself would be half a second ahead, and the lips with it.
     */
    @Test
    fun anotherOutputInTheMiddleOfASentence() {
        val ways = Ways()
        val p = Pretended(way = 50, ways = ways)
        val c = CallClock(listOf(p), ::nanos)
        val a = c.ask(0)
        a.begin()
        p.open()
        a.say(p, sound(6000))
        fun worst(from: Long, until: Long): Double {
            var w = 0.0
            c.run(until, p) { if (ms > from && ms % 11 == 0L) w = maxOf(w, abs(c.progress(0)!!.heard - p.trueHeard)) }
            return w
        }
        worst(0, 1000)
        p.still = true
        var ahead = 0.0
        c.run(1300, p) { ahead = maxOf(ahead, c.progress(0)!!.heard - p.trueHeard) }
        assertTrue("while nothing comes out the clock stands still: $ahead ms ahead", ahead < 14)
        p.still = false
        p.moved(to = 8, newWay = 220)
        assertFalse("what was known is about the old one", p.sure)
        worst(0, 1700)
        assertTrue(p.sure)
        val settled = worst(1700, 3000)
        assertTrue("$settled ms", settled < 14)
        assertEquals(220.0, p.delay, 15.0)
        // Off again, and on again: this time the way is known from the beginning.
        p.moved(to = 2, newWay = 50)
        worst(0, 3500)
        p.moved(to = 8, newWay = 220)
        val known = worst(3500, 5000)
        assertTrue("$known ms, and the way of this output was known", known < 55)
        assertEquals(3, p.moves)
        c.run(6700, p)
        c.closed(0, whole = true)
        val s = c.summary().joinToString("\n")
        println(s)
        assertTrue("a saída mudou 3 vezes no meio" in s)
    }

    /** Some phones never say where the sound is. Then it is worked out, and the record says so. */
    @Test
    fun aPhoneThatNeverAnswers() {
        val p = Pretended(way = 70, answers = false)
        val c = CallClock(listOf(p), ::nanos)
        val a = c.ask(0)
        a.begin()
        p.open()
        a.say(p, sound(2000))
        var worst = 0.0
        c.run(1900, p) { if (ms % 13 == 0L && ms > 80) worst = maxOf(worst, abs(c.progress(0)!!.heard - p.trueHeard)) }
        assertFalse(p.sure)
        assertTrue("the way is only guessed: $worst ms", worst < 35)
        p.close(whole = true)
        c.closed(0, whole = true)
        assertTrue("este celular não diz onde está o som" in c.summary().joinToString())
        assertEquals(2000.0, a.heard, 0.001)
    }

    /** The voice is slower than the player: the clock waits in the hole and goes on with the sound, not before it. */
    @Test
    fun aHoleInTheMiddleOfALine() {
        for (answers in listOf(true, false)) {
            ms = 0
            val p = Pretended(way = 120, answers = answers, ways = Ways().also { it[2] = 0.12f })
            val c = CallClock(listOf(p), ::nanos)
            val a = c.ask(0)
            a.begin()
            val (x, y) = listOf(sound(600), sound(900))
            p.open()
            a.made(x)
            a.give(x)
            p.write(x)
            c.run(1500, p)
            val hole = c.progress(0)!!
            assertEquals("all that is there was heard, and more will come", Triple(600, 0, false), Triple(hole.heard, hole.queued, hole.whole))
            a.made(y)
            a.whole()
            a.give(y)
            p.write(y)
            var ahead = 0.0
            c.run(2300, p) { ahead = maxOf(ahead, abs(c.progress(0)!!.heard - p.trueHeard)) }
            assertTrue("$ahead ms, answers: $answers", ahead < 25)
        }
    }

    @Test
    fun coldAndWarmStartsAreToldApart() {
        val p = Pretended(way = 50)
        val c = CallClock(listOf(p), ::nanos)
        for ((after, by) in listOf(2000L to Origin(Engine.PHONON, cold = true), 100L to Origin(Engine.PHONON), 120L to Origin(Engine.PHONON), 1L to Origin(Engine.PHONON, kept = true), 400L to Origin(Engine.PIPER))) {
            val e = c.ask(0)
            e.begin()
            ms += after
            p.open()
            e.say(p, sound(400, by))
            c.run(ms + 480, p)
            p.close(whole = true)
            c.closed(0, whole = true)
            ms += 1000
        }
        val s = c.summary()
        println(s.joinToString("\n"))
        fun line(what: String) = s.single { what in it }
        assertTrue("1 falas; som pronto em 2000 e 2000 ms; espera 20" in line("PHONON a frio"))
        assertTrue("2 falas; som pronto em 120 e 120 ms; espera 1" in line("PHONON quente"))
        assertTrue("som pronto em 1 e 1 ms" in line("PHONON guardada"))
        assertTrue("som pronto em 400 e 400 ms" in line("PIPER quente"))
        assertTrue("without anybody's voice there is nothing to tell", CallClock(listOf(p), ::nanos).summary().isEmpty())
    }
}
