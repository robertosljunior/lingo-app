package app.lingo.core.talk

import app.lingo.core.voice.Intent
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** How faces move: without jumps, each in their own time, with lips that follow what is heard. */
class FaceTest {
    private val states = buildList {
        for (o in 0..4) for (s in 0..2) if (o != 0 || s != 1) add("mouth_${o}_$s")
        addAll(listOf("press", "smile", "serious", "brow_up", "brow_down", "blink_half", "blink", "gaze_left", "gaze_right", "gaze_up", "gaze_down", "yaw_minus", "yaw_plus", "pitch_minus", "pitch_plus", "roll_minus", "roll_plus"))
    }
    private val mix = FaceMix(states) { states[it].startsWith("mouth") || states[it] == "press" || states[it].startsWith("blink") }

    private fun FaceMix.Share.all() = (0 until count).associate { states[state[it]] to weight[it] }

    @Test
    fun atRestThereIsOnlyThePortrait() {
        mix.set(Pose())
        assertEquals(0, mix.turns.count + mix.moves.count + mix.pictures.count)
    }

    /** Two rows of teeth over each other are the worst a mouth can do. */
    @Test
    fun nowhereOnTheWayAreTwoMouthsSeenForLong() {
        var double = 0
        var all = 0
        for (o in 0..40) for (s in -20..20) {
            mix.set(Pose(mouth = Mouth(o / 40f, s / 20f, 0f)))
            val seen = mix.pictures.all()
            assertTrue("never more than the whole", seen.values.sum() < 1.001f)
            for (name in seen.keys) assertTrue("a picture goes with its motion", name in mix.moves.all())
            all++
            if (seen.values.count { it > 0.2f } > 1) double++
        }
        println("two mouths at once in ${double * 100 / all}% of all positions")
        assertTrue("$double of $all", double < all * 0.42)
        mix.set(Pose(mouth = Mouth(0.5f, 0f, 1f)))
        assertEquals("lips together hide the teeth", setOf("press"), mix.pictures.all().keys)
        mix.set(Pose(mouth = Mouth(0.02f, 1f, 0f)))
        assertTrue("no teeth between closed lips", mix.pictures.all().values.sum() < 0.02f)
    }

    @Test
    fun aMotionHasNoStepAndStaysInsideWhatWasMeasured() {
        var last = emptyMap<String, Float>()
        for (k in 0..1000) {
            val x = k / 1000f
            mix.set(Pose(yaw = x, pitch = x, roll = -x, smile = x - 0.3f, brow = x * 2 - 1, blink = x, gazeX = 1 - 2 * x, gazeY = x, mouth = Mouth(x, 2 * x - 1, 0f)))
            val now = mix.moves.all() + mix.turns.all()
            assertTrue(mix.turns.weight.take(mix.turns.count).sumOf { (it * it).toDouble() } <= 0.5626)
            if (k > 0) for (n in now.keys + last.keys) assertTrue("$n at $x", abs((now[n] ?: 0f) - (last[n] ?: 0f)) < 0.03f)
            last = now
        }
        assertFalse("under a closed lid nobody looks aside", mix.moves.all().keys.any { it.startsWith("gaze") })
    }

    private fun film(a: Actor, seconds: Int, fps: Int, mouth: (Float) -> Mouth = { Mouth.CLOSED }, happens: (Float) -> Mood? = { null }): List<Pose> {
        var was: Mood? = null
        return List(seconds * fps) { i ->
            val t = i / fps.toFloat()
            happens(t)?.let { if (it != was) a.turn(it); was = it }
            a.step(1f / fps, mouth(t))
        }
    }

    /**
     * Speeds and jolts of a face to which everything happens, at 24, 30 and 60 pictures a second. The numbers of version 0.4 in the
     * same scene: the head began to nod at 8.8 a second in one picture, with a jolt of over 500, and a mouth that was cut off
     * closed by 0.86 from one picture to the next.
     */
    @Test
    fun noMovementJumpsWhateverHappens() {
        val moods = Mood.entries
        val speed = sortedMapOf<String, Float>()
        val jolt = sortedMapOf<String, Float>()
        for (seed in 1..12) for (fps in listOf(24, 30, 60)) {
            val a = Actor(seed)
            val poses = film(a, 40, fps, { t -> if (t % 1.7f < 0.8f) Mouth(0.9f, -0.6f, 0f) else if (t % 1.7f < 0.9f) Mouth(0f, 0f, 1f) else Mouth.CLOSED }) { t -> if (t % 9 > 8.5f) a.nod(); moods[((t * 0.7f).toInt() * 5 + seed) % moods.size] }
            for ((name, f) in listOf<Pair<String, (Pose) -> Float>>("yaw" to { it.yaw }, "pitch" to { it.pitch }, "roll" to { it.roll }, "smile" to { it.smile }, "brow" to { it.brow }, "open" to { it.mouth.open }, "press" to { it.mouth.press })) {
                val x = poses.map(f)
                speed.merge(name, x.zipWithNext { p, q -> abs(p - q) }.max() * fps, ::maxOf)
                jolt.merge(name, x.windowed(3) { (p, q, s) -> abs(s - 2 * q + p) }.max() * fps * fps, ::maxOf)
            }
        }
        println("fastest in a second $speed")
        println("hardest $jolt")
        for ((name, most) in mapOf("yaw" to 2.1f, "roll" to 2.4f, "pitch" to 6f, "smile" to 3.3f, "brow" to 5f, "open" to 16.1f, "press" to 22.1f)) assertTrue("$name ${speed[name]}", speed.getValue(name) <= most)
        for ((name, most) in mapOf("yaw" to 40f, "roll" to 50f, "pitch" to 160f, "smile" to 60f)) assertTrue("$name ${jolt[name]}", jolt.getValue(name) <= most)
    }

    /** At any number of pictures a second the same movement comes out. */
    @Test
    fun aSlowPhoneShowsTheSameFace() {
        val quick = Spring(9f)
        val slow = Spring(9f)
        repeat(20) { repeat(4) { quick.to(1f, 0.025f) }; slow.to(1f, 0.1f); assertEquals(quick.at, slow.at, 1e-3f) }
    }

    @Test
    fun peopleDoNotBeginTogether() {
        val ids = listOf("amina", "aoife", "arjun", "camila", "dorothy", "elena", "grace", "isla", "leila", "lily", "lindiwe", "marcus", "mei", "noah", "olivia", "priya", "rohan", "sofia", "tom", "zoe")
        fun firstBlink(id: String, session: Int) = film(Actor(id.hashCode(), session), 12, 30).indexOfFirst { it.blink > 0.8f } / 30f
        val first = ids.map { firstBlink(it, 0) }
        println("first blinks ${first.sorted()}")
        assertTrue("spread over seconds", first.max() - first.min() > 2f)
        for (t in first) assertTrue("never more than a few at once", first.count { abs(it - t) < 0.12f } <= 4)
        assertNotEquals("nor the same in every call", first, ids.map { firstBlink(it, 1) })
        // Three who stop talking at the same moment do not blink as one.
        val three = listOf("grace", "marcus", "zoe").map { id -> film(Actor(id.hashCode()), 8, 30) { t -> if (t < 5) Mood.SPEAKING else Mood.LISTENING }.drop(150).indexOfFirst { it.blink > 0.8f } }
        assertTrue("$three", three.toSet().size == 3)
    }

    /** The head goes where the eyes go: yaw is counted to the left, looks to the right. */
    @Test
    fun theHeadFollowsTheEyes() {
        var same = 0
        var all = 0
        for (seed in 1..40) {
            val a = Actor(seed)
            val rest = film(a, 3, 30).last()
            val p = film(a, 1, 30) { Mood.THINKING }.last()
            if (abs(p.gazeX) > 0.5f) {
                all++
                if ((p.yaw - rest.yaw) * p.gazeX < 0) same++
            }
        }
        assertTrue("$same of $all", all > 30 && same > all * 0.8)
    }

    @Test
    fun aMouthThatIsCutOffClosesSoftlyAndSoon() {
        val a = Actor(3)
        a.turn(Mood.LAUGHING)
        repeat(30) { a.step(1 / 30f, Mouth(1f, 0f, 0f)) }
        a.turn(Mood.LISTENING)
        val after = List(4) { a.step(1 / 30f, Mouth.CLOSED).mouth.open }
        assertTrue("$after", after[0] in 0.3f..0.6f && after[2] == 0f)
    }

    @Test
    fun whatIsToldFromOtherThreadsComesWithTheNextPicture() {
        val a = Actor(9)
        val told = List(4) { n -> Thread { repeat(500) { i -> a.turn(Mood.entries[(i + n) % Mood.entries.size]); if (i % 50 == 0) a.nod() } }.apply { start() } }
        var p = Pose()
        repeat(600) { p = a.step(1 / 60f, Mouth.CLOSED); assertTrue(p.yaw.isFinite() && abs(p.pitch) <= 1f) }
        told.forEach { it.join() }
        a.turn(Mood.LAUGHING)
        repeat(60) { p = a.step(1 / 30f, Mouth.CLOSED) }
        assertTrue("the last word counts", p.smile > 0.9f)
    }

    /** Small, and never against what the person does: a plain line stays plain. */
    @Test
    fun aFaceShowsALittleOfHowALineIsMeant() {
        fun face(i: Intent) = Actor(4).let { a -> a.feel(i); film(a, 6, 30) { Mood.SPEAKING }.drop(60) }
        fun List<Pose>.mean(f: (Pose) -> Float) = map(f).average()
        val plain = face(Intent.PLAIN)
        assertTrue(face(Intent.WELCOME).mean { it.smile } > plain.mean { it.smile } + 0.15)
        assertTrue(face(Intent.SERIOUS).mean { it.smile } < plain.mean { it.smile } - 0.2)
        assertTrue(face(Intent.SURPRISED).mean { it.brow } > plain.mean { it.brow } + 0.3)
        assertTrue(abs(face(Intent.CURIOUS).mean { it.roll } - plain.mean { it.roll }) > 0.12)
        for (i in Intent.entries) assertTrue("$i", face(i).all { it.smile <= 0.7f && abs(it.brow) <= 0.9f })
    }

    @Test
    fun lipsAreReadBetweenTwoPositionsAndAlwaysSeenMeeting() {
        val t = LipTrack(480)
        t.add(listOf(Mouth(0f, 0f, 0f), Mouth(1f, 1f, 0f), Mouth(0.2f, 0f, 0f), Mouth(0f, 0f, 1f), Mouth(0.8f, 0f, 0f), Mouth(0.8f, 0f, 0f)))
        assertEquals(0.5f, t.at(240.0).open, 1e-4f)
        assertEquals(0.75f, t.at(360.0).open, 1e-4f)
        assertEquals("a thirtieth of a second later the lips had met in between", 1f, t.at(480 * 3.9).press, 1e-4f)
        assertEquals(0.8f, t.at(480 * 4.5).open, 1e-4f)
        assertEquals("after the sound", Mouth.CLOSED, t.at(480 * 6.0))
        assertEquals(Mouth.CLOSED, LipTrack(480).at(0.0))
    }

    /** The system answers in steps of twenty milliseconds, or every half second; the mouth has to go on evenly. */
    @Test
    fun theClockOfTheSoundGoesOnBetweenTwoAnswers() {
        val c = PlayClock(24_000)
        assertEquals("nothing is heard before the system says so", 0.0, c.at(5, 48_000), 0.0)
        var worst = 0.0
        var before = 0.0
        for (ms in 100..1900) {
            if (ms % 500 == 100) c.told((ms - 80) * 24.0, ms * 1_000_000L)
            val now = c.at(ms * 1_000_000L, 48_000)
            assertTrue("never back", now >= before)
            before = now
            worst = maxOf(worst, abs(now - (ms - 80) * 24.0))
        }
        assertTrue("$worst samples", worst < 24)
        assertEquals("never ahead of what was handed over", 48_000.0, c.at(9_000_000_000L, 48_000), 0.0)
        // "Let me think." Three seconds of silence, and then the answer: the lips begin with it, and not three seconds into it.
        val p = PlayClock(24_000)
        p.told(0.0, 0)
        for (ms in 0..4000 step 33) p.at(ms * 1_000_000L, 24_000)
        for (ms in 4000..4500 step 33) {
            val now = p.at(ms * 1_000_000L, 24_000 + 48_000)
            assertTrue("$now at $ms ms", now - 24_000 <= (ms - 4000 + 40) * 24.0)
        }
        p.told(24_000 + 400 * 24.0, 4_500_000_000)
        assertEquals("the system says where the sound is", 24_000 + 400 * 24.0, p.at(4_500_000_000, 72_000), 110 * 24.0)
        val q = PlayClock(24_000)
        q.told(0.0, 0)
        for (ms in 0..3000 step 33) q.at(ms * 1_000_000L, 24_000)
        q.told(24_000.0, 1_200_000_000)
        assertEquals("an answer from before the pause is of no use now", 24_000.0, q.at(3_010_000_000, 72_000), 45 * 24.0)
        // The first answer after it is a little older than the last picture: it counts, and tells how much later the loudspeaker is.
        for (ms in 3020..3300 step 33) q.at(ms * 1_000_000L, 72_000)
        q.told(24_000 + 300 * 24.0, 3_700_000_000)
        assertEquals(24_000 + 400 * 24.0, q.at(3_800_000_000, 72_000), 240.0)
        // An answer that is a little behind does not turn the lips back.
        val d = PlayClock(24_000, 0.8f)
        d.told(2400.0, 0)
        val at = d.at(100_000_000, 99_999)
        assertEquals("slower, as it is played", 2400 + 1920.0, at, 0.5)
        d.told(2400 + 1500.0, 100_000_000)
        assertEquals(at, d.at(101_000_000, 99_999), 0.5)
    }

    @Test
    fun thirtyPicturesASecondOnEveryScreen() {
        for (hz in listOf(48, 60, 90, 120, 144)) {
            val beat = Beat()
            val e = Evenness()
            var shown = 0
            for (k in 0 until hz * 20) {
                // Every now and then the phone is late by a beat.
                if (k % 97 == 13) continue
                val at = k * 1_000_000_000L / hz
                if (beat.due(at)) { shown++; e.shown(at) }
            }
            println("$hz Hz: ${shown / 20f} pictures a second, half within ${e.within(.5f)} ms, 95% within ${e.within(.95f)} ms, later than 50 ms ${e.later(50)}")
            assertTrue("$hz", shown / 20f in 23f..31f && e.within(0.95f) <= 50)
        }
        val e = Evenness()
        e.shown(0); e.shown(33_000_000); e.rest(); e.shown(9_000_000_000); e.shown(9_033_000_000)
        assertEquals("a rest is no delay", 33, e.within(1f))
        assertEquals(2, e.pictures)
    }
}
