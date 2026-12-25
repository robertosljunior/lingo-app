package app.lingo.speak

import app.lingo.core.learning.Listening
import app.lingo.core.people.People
import app.lingo.core.scenario.Scenario
import app.lingo.core.talk.Cue
import app.lingo.core.voice.Line
import app.lingo.speak.data.Profile
import app.lingo.speak.data.Study.Companion.notes
import app.lingo.speak.talk.CallPhase
import app.lingo.speak.talk.Manner
import app.lingo.speak.talk.Stage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * What the third independent review found on a call. The call is the real one, in real time; only the voices, the ears, the
 * loudspeaker and the language model are pretended (see [World]). Every test called "control" passes and shows that its
 * neighbours measure the right thing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(
    shadows = [PretendVoice::class, PretendSpeaker::class, PretendEars::class, PretendAmbience::class, PretendMind::class, PretendTalk::class],
    instrumentedPackages = ["com.k2fsa.sherpa.onnx", "app.lingo.speak.speech.Ears", "app.lingo.speak.audio.Speaker", "app.lingo.speak.audio.Ambience", "app.lingo.speak.talk.Mind"],
)
class ThirdReviewedTest {
    private lateinit var ana: Profile
    private var call: RealCall? = null

    @Before
    fun someone() {
        allowMicrophone()
        ana = runBlocking { newProfile() }
    }

    @After
    fun goodbye() {
        call?.leave()
    }

    private fun scene(title: String = "No café", person: String = "olivia"): Scenario = kit.knowledge.situations.situations.first { it.title == title }.let { Scenario(it, person, opener = it.lines.first()) }
    private fun ring(s: Scenario = scene()) = RealCall(ana, s).also { call = it; it.session.start() }

    // -- a cut while a voice is being made ---------------------------------------------------------

    /** A voice needs a moment before its first sound. Whoever cuts in that moment is waited for, for ever. */
    @Test
    fun theStageIsFreeAfterACutWhileTheVoiceIsBeingMade() = runBlocking {
        World.enter()
        // A quarter of a second: no slow phone is needed.
        World.slowly["Good morning"] = 250
        val olivia = People["olivia"]
        val stage = Stage(listOf(olivia), { cue, _, pace, onChunk -> kit.engines.say(Line(cue.who!!.id, cue.text, pace = pace), onChunk) }, kit.sounds, kit.ambience)
        var cut = false
        val play = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { stage.perform(flowOf(Cue(olivia, "Good morning and welcome.")), 1f, { cut }) { } }
        while (World.making.isEmpty()) Thread.sleep(5)
        Thread.sleep(50)
        cut = true
        assertTrue("five seconds later the stage still waits for a voice that nobody makes any more", withTimeoutOrNull(5_000) { play.join() } != null)
    }

    /** Control: the same cut a moment later, when the voice is heard, ends at once. */
    @Test
    fun controlTheStageIsFreeAfterACutWhileTheVoiceIsHeard() = runBlocking {
        World.enter()
        val olivia = People["olivia"]
        val stage = Stage(listOf(olivia), { cue, _, pace, onChunk -> kit.engines.say(Line(cue.who!!.id, cue.text, pace = pace), onChunk) }, kit.sounds, kit.ambience)
        var cut = false
        var heard = false
        val play = CoroutineScope(SupervisorJob() + Dispatchers.Default).launch { stage.perform(flowOf(Cue(olivia, "Good morning and welcome.")), 1f, { cut }) { heard = true } }
        while (!heard) Thread.sleep(5)
        cut = true
        assertTrue(withTimeoutOrNull(5_000) { play.join() } != null)
    }

    /** Control for everything below: a whole turn of a call, from the ring to the second question, and hanging up. */
    @Test
    fun controlACallGoesOn() {
        World.enter()
        val c = ring()
        assertTrue("${c.view}", c.until(CallPhase.LISTENING))
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue("${c.view}", c.until { it.turns == 1 && it.phase == CallPhase.SPEAKING })
        assertTrue("${c.view}", c.until(CallPhase.LISTENING))
        assertEquals(3, c.turns().size)
        assertEquals("me: I would like a coffee, please.", c.turns()[1])
        c.session.end()
        assertTrue("${c.view}", c.until(CallPhase.DONE))
    }

    /** "Desligar" while the other person is about to answer: the report has to come. */
    @Test
    fun hangingUpWhileTheVoiceIsBeingMadeEndsTheCall() {
        World.enter()
        val c = ring()
        assertTrue(c.until(CallPhase.LISTENING))
        // From here on this phone needs a second for the first sound of a sentence.
        World.slowly[""] = 1_000
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.until { it.turns == 1 })
        assertTrue("the voice of the answer is being made", c.soon { World.making.isNotEmpty() })
        Thread.sleep(200)
        c.session.end()
        val over = c.until(CallPhase.DONE, 10)
        assertTrue("ten seconds after hanging up the screen still says ${c.view.phase}", over)
    }

    /** The phone rings for real in that same moment. */
    @Test
    fun aPauseWhileTheVoiceIsBeingMadeIsAPause() {
        World.enter()
        val c = ring()
        assertTrue(c.until(CallPhase.LISTENING))
        World.slowly[""] = 1_000
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.until { it.turns == 1 })
        assertTrue(c.soon { World.making.isNotEmpty() })
        Thread.sleep(200)
        c.session.pause()
        val paused = c.until(CallPhase.PAUSED, 10)
        assertTrue("ten seconds after leaving the app the screen still says ${c.view.phase}, and nothing brings the call back", paused)
    }

    /** The same between two sentences: the first ones are over, the next is being made, and somebody wants to say something. */
    @Test
    fun interruptingBetweenTwoSentencesGivesTheTurn() {
        World.enter()
        val c = ring()
        assertTrue(c.until(CallPhase.LISTENING))
        // "Good choice. I've just ground the coffee. Small, medium or large?"
        World.slowly["Small"] = 5_000
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.until { it.turns == 1 && it.phase == CallPhase.SPEAKING })
        assertTrue("${c.view.captions} ${World.making}", c.soon { World.making.any { it.startsWith("Small") } && World.quietFor(200) })
        c.session.tap()
        val mine = c.until(CallPhase.LISTENING, 10)
        assertTrue("ten seconds after the tap it is still ${c.view.phase}, and nobody speaks or listens", mine)
    }

    // -- a free talk ------------------------------------------------------------------------------

    private val aloud = listOf("Let me think.", "Give me a second.", "That's a good question.")

    /** The language model is there; with [headphones] the learner may also interrupt by speaking. */
    private fun free(headphones: Boolean = false): RealCall {
        runBlocking { kit.settings.setSpeakingUp(ana.id, headphones) }
        World.enter(headphones)
        World.withMind()
        val c = ring()
        assertTrue("${c.view}", c.until(CallPhase.LISTENING))
        assertEquals(World.notes(), Manner.FREE, c.view.manner)
        return c
    }

    /** Back from a real phone call, while the answer is still being written: "Sua vez. Pode falar.", says the screen, and no microphone is open. */
    @Test
    fun theScreenDoesNotGiveATurnThatHasNotCome() {
        val c = free()
        World.written += 9_000L to "That is a lovely choice."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.soon { World.asked.size == 1 })
        c.session.pause()
        assertTrue("${c.view.phase}", c.until(CallPhase.PAUSED, 10))
        c.session.resume()
        Thread.sleep(1_500)
        assertEquals("no microphone is open", World.opened.get(), World.closed.get())
        assertNotEquals("nobody listens, and the answer is still being written", CallPhase.LISTENING, c.view.phase)
    }

    /** "Prefiro escrever" is on the screen in that moment, because it takes it for the learner's turn; and it throws the answer away. */
    @Test
    fun whoeverPrefersToWriteStillGetsTheAnswer() {
        val c = free()
        World.written += 6_000L to "That is a lovely choice."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.soon { World.asked.size == 1 })
        c.session.pause()
        assertTrue(c.until(CallPhase.PAUSED, 10))
        c.session.resume()
        Thread.sleep(500)
        // The button is only there when it is the learner's turn, or when the screen thinks so.
        if (c.view.phase == CallPhase.LISTENING) c.session.write(true)
        c.soon(12) { "lovely choice" in c.view.captions.joinToString { it.text } }
        assertTrue("the answer never came: ${c.turns()}, on the screen: ${c.view.captions}", "lovely choice" in c.view.captions.joinToString { it.text })
    }

    /** Control: after a pause the answer that was being written comes, when nobody touches anything. */
    @Test
    fun controlTheAnswerComesAfterAPause() {
        val c = free()
        World.written += 6_000L to "That is a lovely choice."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.soon { World.asked.size == 1 })
        c.session.pause()
        assertTrue(c.until(CallPhase.PAUSED, 10))
        c.session.resume()
        assertTrue("${c.turns()}", c.until { v -> v.captions.any { "lovely choice" in it.text } })
        assertEquals("nobody was asked twice", 1, World.asked.size)
    }

    /** "Let me think.", and then silence: "… está falando. Toque para interromper.", says the screen, and touching it does nothing. */
    @Test
    fun whoeverThinksIsNotSpeaking() {
        val c = free()
        World.written += 12_000L to "That is a lovely choice."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue("${c.view}", c.until { v -> v.captions.any { it.text in aloud } })
        Thread.sleep(300)
        assertTrue(c.soon { World.quietFor(2_000) })
        assertEquals("nobody has made a sound for two seconds", CallPhase.THINKING, c.view.phase)
    }

    /** With headphones. What was said before a question was asked cannot be the answer to it. */
    @Test
    fun whatIsSaidOverLetMeThinkDoesNotAnswerTheNextQuestion() {
        val c = free(headphones = true)
        World.written += 9_000L to "Of course. Do you want a small one or a large one?"
        World.written += 500L to "Perfect."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue("${c.view}", c.until { v -> v.captions.any { it.text in aloud } })
        World.say("No problem, take your time.", inMs = 200)
        assertTrue("${c.view}", c.until { v -> v.captions.any { "large one" in it.text } })
        assertTrue(c.soon { World.quietFor(50) })
        World.say("A large one, please.", inMs = 900)
        assertTrue("${c.view}", c.until(30) { it.turns >= 2 })
        Thread.sleep(300)
        val asked = c.turns().indexOfFirst { "large one?" in it }
        assertEquals("the answer to: ${c.turns()[asked]}", "me: A large one, please.", c.turns()[asked + 1])
    }

    /** Control: an answer that is really being given is interrupted by speaking, and what was said over it is heard. */
    @Test
    fun controlARealAnswerIsInterruptedBySpeaking() {
        val c = free(headphones = true)
        World.written += 300L to "Of course. We have a lot of very good coffee here and I can tell you everything about every single one of them if you like."
        World.written += 300L to "Sure."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.until { it.turns == 1 && it.phase == CallPhase.SPEAKING })
        World.say("Excuse me, with milk, please.", inMs = 1_200)
        assertTrue("${c.view}", c.until { it.turns == 2 })
        Thread.sleep(300)
        assertEquals("me: Excuse me, with milk, please.", c.turns().last { it.startsWith("me: ") })
    }

    /** With headphones, on a phone that runs out of memory: the goodbye opens a second microphone, and nobody closes the first. */
    @Test
    fun noMicrophoneStaysOpenAfterTheCall() {
        val c = free(headphones = true)
        World.written += 300L to "Nice. And what would you like to eat with that today?"
        World.written += 300L to "Good idea. They are very fresh this morning."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.until { it.turns == 1 && it.phase == CallPhase.SPEAKING })
        World.memory(low = true)
        assertTrue(c.until(CallPhase.LISTENING))
        World.say("A cookie, please.", inMs = 300)
        assertTrue("${c.view}", c.until(CallPhase.DONE, 40))
        Thread.sleep(500)
        assertEquals("opened, and closed", World.opened.get(), World.closed.get())
    }

    /** Control: with enough memory the same call closes all of them. */
    @Test
    fun controlEveryMicrophoneIsClosed() {
        val c = free(headphones = true)
        World.written += 300L to "Nice. And what would you like to eat with that today?"
        World.written += 300L to "Good idea. They are very fresh this morning."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.until { it.turns == 1 && it.phase == CallPhase.SPEAKING })
        assertTrue(c.until(CallPhase.LISTENING))
        World.say("A cookie, please.", inMs = 300)
        assertTrue(c.until { it.turns == 2 && it.phase == CallPhase.SPEAKING })
        assertTrue(c.until(CallPhase.LISTENING))
        c.session.end()
        assertTrue(c.until(CallPhase.DONE))
        Thread.sleep(500)
        assertTrue("${World.opened.get()}", World.opened.get() >= 3)
        assertEquals(World.opened.get(), World.closed.get())
    }

    // -- "thirteen or thirty?" --------------------------------------------------------------------

    /** @return the call, when the other person has just asked which number it was */
    private fun doubtful(said: String): RealCall {
        World.enter()
        val c = ring()
        assertTrue(c.until(CallPhase.LISTENING))
        World.say(said, ms = 2_000, inMs = 300, sure = 0.5f)
        assertTrue("${c.view}", c.until { v -> v.captions.any { "thirteen or thirty?" in it.text } })
        assertTrue(c.until(CallPhase.LISTENING))
        return c
    }

    /** The doubt itself was not heard. Whoever asks for it politely loses the whole sentence, and hears an older question. */
    @Test
    fun aDoubtThatWasNotHeardLosesNothing() {
        val c = doubtful("I would like thirteen cookies, please.")
        World.say("Sorry, can you say that again, please?", inMs = 300)
        assertTrue(c.until { it.phase == CallPhase.SPEAKING })
        assertTrue(c.until(CallPhase.LISTENING))
        val told = c.turns()
        assertTrue("asked again, or the talk goes on with the sentence: $told", told.any { "cookies" in it } || "thirteen or thirty?" in told.last())
    }

    /** "Thirteen or thirty?" "No, forty." The app writes down that they said thirty. */
    @Test
    fun aThirdNumberIsNotTheOneThatWasDenied() {
        val c = doubtful("I would like thirty cookies, please.")
        World.say("No, forty.", inMs = 300)
        assertTrue(c.until { it.turns == 1 })
        Thread.sleep(300)
        val mine = c.turns().last { it.startsWith("me: ") }
        assertFalse(mine, "thirty" in mine)
    }

    /** In a noisy bus: the number is written down, and the sentence it belongs to is gone. */
    @Test
    fun aNumberInWritingSettlesTheDoubtToo() {
        val c = doubtful("I would like thirty cookies, please.")
        c.session.write(true)
        assertTrue(c.until(CallPhase.WRITING))
        c.session.send("Thirty.")
        assertTrue(c.until { it.turns == 1 })
        Thread.sleep(300)
        val mine = c.turns().last { it.startsWith("me: ") }
        assertTrue(mine, "thirty cookies" in mine)
    }

    /** Control: said aloud it does. */
    @Test
    fun controlANumberSaidAloudSettlesTheDoubt() {
        val c = doubtful("I would like thirteen cookies, please.")
        World.say("Thirty.", inMs = 300)
        assertTrue(c.until { it.turns == 1 })
        Thread.sleep(300)
        assertEquals("me: I would like thirty cookies, please.", c.turns().last { it.startsWith("me: ") })
    }

    /** "Sorry?" twice: the third time the talk goes on with what was understood, instead of asking for ever. */
    @Test
    fun aDoubtIsAskedTwiceAndNotForEver() {
        val c = doubtful("I would like thirteen cookies, please.")
        World.say("Sorry, what did you say?", inMs = 300)
        assertTrue(c.until { it.phase == CallPhase.SPEAKING })
        assertTrue(c.until(CallPhase.LISTENING))
        assertEquals("nothing is written down yet: ${c.turns()}", 0, c.view.turns)
        assertTrue("thirteen or thirty?" in c.turns().last())
        World.say("Sorry?", inMs = 300)
        assertTrue(c.until { it.turns == 1 })
        Thread.sleep(300)
        assertEquals("me: I would like thirteen cookies, please.", c.turns().last { it.startsWith("me: ") })
    }

    /** A loudspeaker that Android takes for headphones: the microphone hears the others, who would stop at every word of their own. */
    @Test
    fun whoeverHearsTheirOwnEchoGoesOn() {
        val c = free(headphones = true)
        World.written += 300L to "Of course. We have a lot of very good coffee here and I can tell you everything about every single one of them."
        World.written += 300L to "Sure. Here you are."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.until { it.turns == 1 && it.phase == CallPhase.SPEAKING })
        World.say("we have a lot of very good coffee here", inMs = 900)
        assertTrue("${c.view}", c.until { it.notice != null })
        assertEquals("their own words are not the learner's", 1, c.view.turns)
        assertTrue("and the answer is heard after all: ${c.view.captions}", c.until { v -> v.captions.any { "every single one" in it.text } })
        assertTrue(c.until(CallPhase.LISTENING, 30))
        World.say("With milk, please.", inMs = 300)
        assertTrue(c.until { it.turns == 2 && it.phase == CallPhase.SPEAKING })
        Thread.sleep(500)
        assertEquals("nobody listens over the others any more", World.opened.get(), World.closed.get())
        assertEquals(null, c.view.notice)
    }

    /** People who are not sure that the phone noticed tap again. */
    @Test
    fun aSecondTapDoesNotThrowTheAnswerAway() {
        val c = free()
        World.written += 2_000L to "That is a lovely choice."
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.soon { World.asked.size == 1 })
        repeat(3) {
            c.session.tap()
            Thread.sleep(200)
        }
        assertTrue("${c.turns()}", c.until { v -> v.captions.any { "lovely choice" in it.text } })
        assertEquals(1, World.asked.size)
    }

    /** What the advice for the ear is made of: things that were said to the learner once, and only where they answered aloud. */
    @Test
    fun theEarIsCountedFairly() {
        World.enter()
        val c = ring()
        c.session.captions(false)
        assertTrue(c.until(CallPhase.LISTENING))
        World.say("I would like a coffee, please.", inMs = 300)
        assertTrue(c.until { it.turns == 1 && it.phase == CallPhase.SPEAKING })
        assertTrue(c.until(CallPhase.LISTENING))
        World.say("Can you say that again, please?", inMs = 300)
        assertTrue(c.until { it.turns == 2 && it.phase == CallPhase.SPEAKING })
        assertTrue(c.until(CallPhase.LISTENING))
        c.session.end()
        assertTrue(c.until(CallPhase.DONE))
        // The report is written a moment after the call is over.
        fun listening() = runBlocking { kit.dao.session(c.view.sessionId)!!.notes().listening }
        assertTrue(World.notes(), c.soon { listening() != null })
        val heard = listening()!!
        assertEquals("the opener and one question; the slow one was the same", 2, heard.lines)
        assertEquals(1, heard.again)
        assertEquals("the words were switched off on the call", Listening.Captions.OFF, heard.captions)
    }

    @Test
    fun whoOnlyWroteGetsNoAdviceForTheEar() {
        World.enter()
        val c = ring()
        assertTrue(c.until(CallPhase.LISTENING))
        for (n in 1..2) {
            c.session.write(true)
            assertTrue(c.until(CallPhase.WRITING))
            c.session.send("I would like a tea, please.")
            assertTrue(c.until { it.turns == n && it.phase == CallPhase.SPEAKING })
            assertTrue(c.until(CallPhase.LISTENING))
        }
        c.session.end()
        assertTrue(c.until(CallPhase.DONE))
        assertTrue(c.soon { runBlocking { kit.dao.session(c.view.sessionId)!!.endedAt > 0 } })
        assertEquals(null, runBlocking { kit.dao.session(c.view.sessionId)!!.notes().listening })
    }
}
