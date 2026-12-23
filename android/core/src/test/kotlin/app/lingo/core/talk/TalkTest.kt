package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.people.People
import app.lingo.core.scenario.PlayerContext
import app.lingo.core.scenario.ScenarioFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.random.Random

class TalkTest {
    private val factory = ScenarioFactory(TestData.book, Random(4))
    private val adult = PlayerContext(3.0, false)
    private fun scene(id: String) = factory.cast(TestData.book.situations.first { it.id == id }, adult, People["olivia"])

    @Test
    fun everySceneCanBePlayedToTheEndWithoutAModel() {
        val answers = listOf(
            "I want to talk about it because it is important for me", "Yes, I think so, thank you very much for the help", "I am not sure but maybe tomorrow in the morning",
            "It was a very good experience and I loved it", "No, I don't have any problem with that today", "I would like to know the price of this one",
        )
        for (s in TestData.book.situations) {
            val talk = GuidedTalk(factory.cast(s, adult, null), "Ana", Random(1))
            val said = ArrayList<String>()
            var turns = 0
            while (turns < 30) {
                val r = talk.answer(answers[turns++ % answers.size])
                assertTrue(r.text.isNotBlank())
                said += r.text
                if (r.ends) break
            }
            assertTrue("${s.id} took $turns", turns in 5..9)
            assertEquals("${s.id} repeats itself", said.size, said.toSet().size)
            assertTrue(said.last().contains("Ana"))
        }
    }

    @Test
    fun helpIsAlwaysGiven() {
        val s = scene("travel-check-in-no-hotel")
        fun talk() = GuidedTalk(s, "Ana", Random(2))
        assertTrue(talk().answer("Sorry, can you repeat that please").let { it.slow && s.opener in it.text })
        assertTrue(talk().answer("I don't understand").slow)
        assertTrue(talk().answer("").slow)
        assertTrue(talk().answer("What does booking mean").text.contains("booking"))
        assertTrue(talk().answer("How old are you").text.contains("twenty-nine"))
        assertTrue(talk().answer("Where are you from").text.contains("London"))
        assertTrue(talk().answer("Are you a robot").text.contains("character in the Lingo app"))
    }

    @Test
    fun shortAnswersGetAPushButNotForever() {
        val t = GuidedTalk(scene("travel-check-in-no-hotel"), "Ana", Random(3))
        t.answer("Yes, my name is Ana Souza")
        val replies = List(8) { t.answer("Two").text }
        assertEquals(replies.size, replies.toSet().size)
        assertTrue(t.progress > 0.8f)
    }

    @Test
    fun startersFitTheQuestion() {
        assertEquals("Because…", Starters.forQuestion("I see. Why do you want to go there?").first())
        assertTrue(Starters.forQuestion("Would you like some tea?").first().startsWith("Yes, please"))
        assertTrue(Starters.forQuestion("No question here.").isNotEmpty())
    }

    @Test
    fun goalsFollowTheTalk() {
        val g = GoalTracker(listOf("Say you have a booking and give your name", "Ask what is included", "Ask for a quiet room"))
        g.hear("Hello, I have a booking, my name is Ana", 0)
        assertEquals(listOf(true, false, false), g.achieved)
        g.hear("Yes", 1)
        assertEquals(listOf(true, false, false), g.achieved)
        g.hear("Is breakfast included?", 1)
        g.hear("Could I have a quiet room, please?", 2)
        assertEquals(listOf(true, true, true), g.achieved)
    }

    @Test
    fun repliesAreSpokenWhileTheyAreWritten() {
        val s = SentenceSplitter()
        val text = "Hi! Mr. Brown is here at 5 p.m. today. Isn't that great? I think so. Well"
        val out = ArrayList<String>()
        for (c in text.chunked(3)) out += s.add(c)
        s.rest()?.let { out += it }
        assertEquals(text.replace(" ", ""), out.joinToString("").replace(" ", ""))
        assertTrue("$out", out.any { it.contains("Mr. Brown is here") })
        assertTrue("$out", out.size in 4..5)
    }

    // -- face ------------------------------------------------------------------------------------

    /** A vowel is a buzz with two resonances. */
    private fun vowel(f1: Double, f2: Double, sr: Int = 16000, seconds: Double = 0.6): FloatArray {
        val n = (sr * seconds).toInt()
        val out = DoubleArray(n)
        for (h in 1..36) {
            val f = 120.0 * h
            fun peak(c: Double, w: Double) = 1 / (1 + ((f - c) / w) * ((f - c) / w))
            val a = (peak(f1, 90.0) + 0.55 * peak(f2, 130.0) + 0.02) / h.toDouble().let { kotlin.math.sqrt(it) }
            for (i in 0 until n) out[i] += a * sin(2 * PI * f * i / sr)
        }
        val m = out.maxOf { abs(it) }
        return FloatArray(n) { (0.5 * out[it] / m).toFloat() }
    }

    private fun settle(x: FloatArray) = LipSync(16000).feed(x).last()

    @Test
    fun vowelsShapeTheMouth() {
        val aa = settle(vowel(750.0, 1150.0))
        val ee = settle(vowel(300.0, 2300.0))
        val oo = settle(vowel(320.0, 800.0))
        println("aa $aa\nee $ee\noo $oo")
        assertTrue(aa.open > ee.open + 0.15f && aa.open > oo.open + 0.15f)
        assertTrue(ee.shape > 0.4f && oo.shape < -0.2f && abs(aa.shape) < 0.3f)
        val hum = settle(FloatArray(9600) { (0.3 * sin(2 * PI * 130 * it / 16000) + 0.1 * sin(2 * PI * 260 * it / 16000)).toFloat() })
        assertTrue("$hum", hum.press > 0.8f && hum.open < 0.1f)
        val silence = settle(FloatArray(9600))
        assertTrue(silence.open < 0.01f)
    }

    @Test
    fun mouthClosesAfterTheSentence() {
        val l = LipSync(24000)
        l.feed(vowel(700.0, 1200.0, 24000))
        assertTrue(l.finish().last().open < 0.05f)
    }

    @Test
    fun facesMoveSmoothlyAndBlinkLikePeople() {
        val a = Actor(5)
        a.turn(Mood.LISTENING)
        var last = a.step(0.016f, Mouth.CLOSED)
        var blinks = 0
        var closed = false
        repeat(60 * 60) { i ->
            if (i % 600 == 0) a.turn(Mood.entries[(i / 600) % Mood.entries.size])
            val p = a.step(1 / 60f, if (i % 40 < 20) Mouth(0.7f, 0.2f, 0f) else Mouth.CLOSED)
            assertTrue("head jumps", abs(p.yaw - last.yaw) < 0.06f && abs(p.pitch - last.pitch) < 0.12f && abs(p.roll - last.roll) < 0.06f)
            assertTrue(abs(p.smile - last.smile) < 0.08f && p.blink in 0f..1f && abs(p.yaw) <= 1f)
            if (p.blink > 0.8f && !closed) blinks++
            closed = p.blink > 0.8f
            last = p
        }
        println("blinks per minute $blinks")
        assertTrue("$blinks", blinks in 10..30)
        assertFalse(last == Pose())
    }
}
