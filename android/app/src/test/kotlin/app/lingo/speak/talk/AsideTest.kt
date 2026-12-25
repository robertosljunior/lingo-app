package app.lingo.speak.talk

import app.lingo.core.floor.Act
import app.lingo.core.floor.Clauses
import app.lingo.core.floor.Murmur
import app.lingo.core.people.People
import app.lingo.core.scenario.Join
import app.lingo.core.talk.Cue
import app.lingo.core.talk.Mouth
import app.lingo.core.voice.Chunk
import app.lingo.speak.PretendSpeaker
import app.lingo.speak.kit
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Mm-hmm" of somebody who listens: in a pause of whoever speaks, without taking anything from them, and gone when nobody wants it. */
@RunWith(RobolectricTestRunner::class)
@Config(shadows = [PretendSpeaker::class], instrumentedPackages = ["app.lingo.speak.audio.Speaker"])
class AsideTest {
    private val mei = People["mei"]
    private val tom = People["tom"]
    private val line = "We could take a cabin by the lake, it has a boat, and there's a big kitchen."
    private val mm = Murmur(1, tom, "tom-mm", 320)
    @Volatile private var cut = false

    private class Moment(val heard: Int, val tom: Float, val speaking: Set<String>, val line: Int, /** Where Mei looks: to the right when positive, and that is where Tom sits. */ val gaze: Float, /** Up when positive. */ val up: Float) {
        /** Right at Tom. Eyes that wander by themselves go anywhere, and hardly ever just there. */
        val atTom: Boolean get() = gaze > 0.64f && kotlin.math.abs(up) < 0.05f
    }

    /** A second of voice for each piece of the line, and a pause of [rest] milliseconds between two of them; given away as it is made. */
    private fun stage(rest: Int, soundAfterMs: Long = 0) = Stage(listOf(mei, tom), { cue, _, _, part ->
        Clauses.of(cue.text).forEachIndexed { i, _ ->
            if (i > 0 && rest > 0) part(Chunk(FloatArray(24 * rest), 24_000))
            repeat(5) { part(Chunk(FloatArray(4800) { 0.1f }, 24_000)) }
        }
    }, kit.sounds, kit.ambience) { name ->
        delay(soundAfterMs)
        if (name == "tom-mm") Small(FloatArray(Quietly.RATE * 320 / 1000) { 0.2f }, "Mm-hmm.") else null
    }

    private fun play(stage: Stage, vararg cues: Cue, each: (Moment) -> Unit = {}): Pair<List<Moment>, List<String>> {
        val seen = Collections.synchronizedList(ArrayList<Moment>())
        val lines = Collections.synchronizedList(ArrayList<String>())
        val toms = stage.seats[1].aside
        runBlocking(Dispatchers.Default) {
            withTimeout(20_000) {
                val watch = launch {
                    var last = System.nanoTime()
                    while (true) {
                        val p = stage.progress("mei")
                        // As much time as has really passed, however busy this machine is.
                        val now = System.nanoTime()
                        val eyes = stage.seats[0].actor.step(((now - last) / 1e9f).coerceIn(0.001f, 0.05f), Mouth.CLOSED)
                        last = now
                        Moment(p?.heard ?: -1, toms.left(), stage.speaking.value, p?.line ?: -1, eyes.gazeX, eyes.gazeY).let { seen += it; each(it) }
                        delay(10)
                    }
                }
                stage.perform(flowOf(*cues), 1f, { cut }) { lines += it.text }
                watch.cancel()
            }
        }
        return seen.toList() to lines.toList()
    }

    @Test
    fun itComesInThePauseAndTakesNothing() {
        assertEquals(3, Clauses.of(line).size)
        val stage = stage(rest = 400)
        val (seen, lines) = play(stage, Cue(mei, line, murmur = mm), Cue(tom, "Lovely."))
        val heard = seen.filter { it.tom > 0 }
        assertTrue("nobody murmured", heard.isNotEmpty())
        assertTrue("it began at ${heard.first().heard} ms of the line", heard.first().heard in 960..1180)
        assertTrue("it went on until ${heard.last().heard} ms", heard.last().heard < 1000 + 400 + 180 + 60)
        assertTrue("whoever murmurs is not the one who speaks", heard.none { "tom" in it.speaking } && heard.all { "mei" in it.speaking })
        assertEquals("only what is said has a caption", listOf(line, "Lovely."), lines)
        assertEquals("nobody waited for it", 3800.0, stage.clock.lines[0].heard, 1.0)
        assertEquals(320.0, stage.seats[1].aside.given, 5.0)
        assertEquals("1 sinais previstos, 1 numa pausa, 1 com som", stage.signs.toString())
    }

    /** Its words are shown while it lasts and a moment longer, and are no line of anybody. */
    @Test
    fun itsWordsStandBesideTheOthers() {
        val stage = stage(rest = 400)
        val told = Collections.synchronizedList(ArrayList<Pair<String, String?>>())
        stage.murmured = { p, words -> told += p.id to words }
        val (_, lines) = play(stage, Cue(mei, line, murmur = mm))
        assertEquals(listOf("tom" to "Mm-hmm.", "tom" to null), told.toList())
        assertEquals(listOf(line), lines)
        // Nobody opens the mouth to hum.
        assertTrue(Small(FloatArray(1), "Mm-hmm.").hums && Small(FloatArray(1), "Hmm.").hums && !Small(FloatArray(1), "Right.").hums)
    }

    @Test
    fun withoutAPauseThereIsOnlyANod() {
        val stage = stage(rest = 0)
        play(stage, Cue(mei, line, murmur = mm))
        assertEquals(0.0, stage.seats[1].aside.given, 0.0)
        assertEquals("1 sinais previstos, 0 numa pausa, 0 com som", stage.signs.toString())
        // The sound was not ready in time: it is not played later over the next words.
        val late = stage(rest = 300, soundAfterMs = 900)
        val (seen, _) = play(late, Cue(mei, line, murmur = mm))
        assertTrue("over the words at ${seen.firstOrNull { it.tom > 0 }?.heard}", seen.none { it.tom > 0 && it.heard in 1480..2300 })
    }

    @Test
    fun itNeverRunsOverWhatFollows() {
        // Longer than the pause and what may lie under the next words.
        val stage = stage(rest = 200)
        play(stage, Cue(mei, line, murmur = mm.copy(lasts = 450)))
        assertEquals(0.0, stage.seats[1].aside.given, 0.0)
    }

    @Test
    fun whoeverInterruptsStopsItToo() {
        val stage = stage(rest = 400)
        var at = 0L
        val (seen, _) = play(stage, Cue(mei, line, murmur = mm)) { if (it.tom > 0 && !cut) { cut = true; at = System.nanoTime() } }
        val ms = (System.nanoTime() - at) / 1_000_000
        assertTrue("silence after $ms ms", at > 0 && ms < 400)
        assertTrue(seen.isNotEmpty() && stage.seats.all { it.aside.left() == 0f && it.voice.left() == 0f })
    }

    /** The plan asks for silence within 200 ms, 95 times of 100. How the sound that is already on its way to the ear fares is for a phone to say. */
    @Test
    fun silenceComesAtOnce() {
        val took = (1..20).map { n ->
            cut = false
            val stage = stage(rest = 400)
            var at = 0L
            var quiet = 0L
            fun silent() = stage.seats.all { it.aside.left() == 0f && it.voice.left() == 0f && it.laughter.left() == 0f }
            play(stage, Cue(mei, line, murmur = mm), Cue(tom, "But what about the rain?")) {
                if (it.heard >= 90 * n && !cut) {
                    // What a tap does, and a voice that is heard with headphones on.
                    at = System.nanoTime()
                    cut = true
                    stage.hush()
                    if (silent()) quiet = System.nanoTime()
                } else if (cut && quiet == 0L && silent()) quiet = System.nanoTime()
            }
            assertTrue(silent())
            ((if (quiet == 0L) System.nanoTime() else quiet) - at) / 1_000_000
        }.sorted()
        println("SILENCE after ${took[took.size / 2]} ms, 95% after ${took[took.size * 95 / 100 - 1]} ms, ${took.last()} at most")
        assertTrue("$took", took[took.size * 95 / 100 - 1] < 200)
    }

    /** One comes in too early, is asked to wait, and everything that was planned is heard in its order. */
    @Test
    fun aDisputeIsHeardInItsOrder() {
        val stage = stage(rest = 200).also { it.lively = true }
        val said = arrayOf(
            Cue(mei, "We could take a cabin by the lake."), Cue(tom, "But what about—", Join.OVER, act = Act.YIELD), Cue(mei, "One second, Tom.", Join.OVER, act = Act.HOLD),
            Cue(mei, "It has a boat."), Cue(mei, "Okay, Tom, your turn.", act = Act.HAND_OVER), Cue(tom, "But what about the rain?"),
        )
        val (seen, lines) = play(stage, *said)
        assertEquals(listOf("We could take a cabin by the lake.", "But what about—", "One second, Tom.", "It has a boat.", "Okay, Tom, your turn.", "But what about the rain?"), lines)
        val (a, b, c) = stage.clock.lines
        assertTrue("Tom begins before Mei has finished", b.audible < a.over)
        assertTrue("and Mei goes on", c.audible > a.audible)
        // Whoever asks somebody to wait looks at them, and so does whoever gives them the floor. Nobody stares.
        for (line in listOf(2, 4)) assertTrue("${lines[line]} ${seen.filter { it.line == line }.maxOf { it.gaze }}", seen.any { it.line == line && it.atTom })
        assertTrue("not all the time", seen.count { it.atTom } < seen.size * 0.7)
        // In a call that nobody has changed, they look where they have always looked. By chance that may be at Tom, but not three times.
        assertTrue("without being asked to", (1..3).any { play(stage(rest = 200), *said).first.none { (it.line == 2 || it.line == 4) && it.atTom } })
    }

    /** Whoever gives way gets quieter from the first word to the last, however the voice cuts its sound into pieces. */
    @Test
    fun whoGivesWayFadesEvenly() {
        val sound = Collections.synchronizedList(ArrayList<Float>())
        PretendSpeaker.writing = { sound += it.toList() }
        try {
            play(stage(rest = 0), Cue(tom, "But what about the rain", act = Act.YIELD))
        } finally {
            PretendSpeaker.writing = {}
        }
        // Five pieces of 0.2 s: between two of them the voice never comes back up.
        assertEquals(24_000, sound.size)
        assertTrue("it came back up", sound.zipWithNext().all { (a, b) -> b <= a })
        assertTrue("from ${sound.first()} to ${sound.last()}", sound.first() > 0.08f && sound.last() < 0.035f)
    }

    /** The finger comes down while the player is still being opened: there was nothing to silence yet, and nobody speaks afterwards. */
    @Test
    fun aTapWhileThePlayerOpens() {
        for (what in listOf(Cue(mei, line), Cue(mei, "Lovely.", laugh = true), Cue(tom, "", clip = "tom-mm", act = Act.CHEER))) {
            cut = false
            val stage = stage(rest = 0)
            PretendSpeaker.opening = {
                cut = true
                stage.hush()
            }
            try {
                play(stage, what)
            } finally {
                PretendSpeaker.opening = {}
            }
            assertTrue("$what", cut)
            for (s in stage.seats) assertEquals("nothing is given to a player that nobody wants, ${what.text}", 0.0, s.voice.given + s.aside.given + s.laughter.given, 0.0)
        }
        cut = false
    }
}
