package app.lingo.speak.talk

import app.lingo.core.people.People
import app.lingo.core.scenario.Join
import app.lingo.core.talk.Cue
import app.lingo.core.voice.Chunk
import app.lingo.speak.kit
import java.util.Collections
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Whoever interrupts, or leaves for a real phone call, gets the floor at once, whatever was being made at that moment. */
@RunWith(RobolectricTestRunner::class)
class StageTest {
    private val mei = People["mei"]
    private val tom = People["tom"]
    @Volatile private var cut = false

    private fun stage(voices: Voicing) = Stage(listOf(mei, tom), voices, kit.sounds, kit.ambience)

    /** Interrupts after a moment; fails when nobody gives way. */
    private fun interrupted(voices: Voicing, cues: List<Cue>, endless: Boolean = false) = runBlocking(Dispatchers.Default) {
        launch {
            delay(200)
            cut = true
        }
        withTimeout(5000) {
            stage(voices).perform(
                flow {
                    cues.forEach { emit(it) }
                    if (endless) awaitCancellation()
                },
                1f, { cut },
            ) { }
        }
    }

    /** What the emulator showed: "Mei is thinking" for ever, because the end of the line never came. */
    @Test
    fun whileTheFirstVoiceIsBeingMade() = interrupted({ _, _, _, _ -> awaitCancellation() }, listOf(Cue(mei, "I have three cakes today.")))

    @Test
    fun whileTheModelIsStillWriting() = interrupted({ _, _, _, _ -> }, emptyList(), endless = true)

    @Test
    fun whileSeveralPeopleTalkAtOnce() = interrupted(
        { cue, _, _, _ -> if (cue.who === tom) awaitCancellation() },
        listOf(Cue(mei, "Well, I think"), Cue(tom, "No, wait!", Join.OVER), Cue(mei, "Let me finish.", Join.OVER), Cue(null, "", sound = "pop"), Cue(tom, "Sorry.", Join.WITH)), endless = true,
    )

    /** A voice that does not listen to anybody and gives its pieces away until one is refused. */
    @Test
    fun whileAStubbornVoiceGoesOn() = interrupted(
        { _, _, _, part -> withContext(Dispatchers.IO) { while (part(Chunk(FloatArray(240), 24_000))) Thread.sleep(5) } }, listOf(Cue(mei, "I could go on for ever.")),
    )

    /** Undisturbed, everybody is heard, one after the other. The pretended loudspeaker takes one piece of each turn, so nobody speaks twice in a row here. */
    @Test
    fun nobodyIsCutWithoutAReason() = runBlocking(Dispatchers.Default) {
        val made = Collections.synchronizedList(ArrayList<String>())
        val lines = Collections.synchronizedList(ArrayList<String>())
        withTimeout(20_000) {
            stage { cue, _, _, part ->
                made += "${cue.who!!.name}: ${cue.text}"
                part(Chunk(FloatArray(2400) { 0.1f }, 24_000))
            }.perform(flowOf(Cue(mei, "Hello, Tom."), Cue(tom, "Fine, thanks."), Cue(mei, "Good to hear.")), 1f, { cut }) { lines += it.text }
        }
        assertEquals(listOf("Mei: Hello, Tom.", "Tom: Fine, thanks.", "Mei: Good to hear."), made.toList())
        assertEquals(listOf("Hello, Tom.", "Fine, thanks.", "Good to hear."), lines.toList())
        assertTrue(!cut)
    }
}
