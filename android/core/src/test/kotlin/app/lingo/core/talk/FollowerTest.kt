package app.lingo.core.talk

import app.lingo.core.TestData
import app.lingo.core.speech.ConnectedSpeech
import app.lingo.core.speech.Phone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Lips that know what is said, and only look for the moment in the sound (P0-07). */
class FollowerTest {
    private val shapes = SoundShapes.parse(TestData.asset("lips.tsv").readText())
    private val melted by lazy { ConnectedSpeech(TestData.lexicon).melted }
    private fun read(text: String) = Follower.sounds(text, TestData.lexicon) { w -> melted[w] ?: Names.read(w) }
    private fun spoken(text: String) = Spoken(shapes, read(text))

    /** A sentence by a voice of the app, as numbers, and where a large network that knows sounds hears each of them. */
    private class Sentence(val who: String, val text: String, val sounds: List<Phone?>, val at: List<Int?>, val looks: List<FloatArray>)

    private val sentences = javaClass.getResource("/talk/follower.txt")!!.readText().lines().filter { !it.startsWith("#") }.joinToString("\n").trim().split("\n\n").map { p ->
        val l = p.lines()
        Sentence(l[0].substringBefore('\t'), l[0].substringAfter('\t'), l[1].split(' ').map { s -> Phone.entries.firstOrNull { it.name == s } }, l[2].split(' ').map { it.toIntOrNull() }, l.drop(3).map { r -> r.split(' ').map(String::toFloat).toFloatArray() })
    }

    private val lips = setOf(Phone.P, Phone.B, Phone.M)

    @Test
    fun everySoundIsKnown() {
        for (p in Phone.entries) assertTrue(p.name, shapes[p].looks in 1f..30f)
        assertTrue(shapes[null].looks > 1f)
    }

    /**
     * "m", "p" and "b" are found where the large network hears them, by a table of five thousand letters. The third sentence is murmured from
     * "him" on: as long as a sound could last for ever, the rest of it passed for one long "m", in six of the voices.
     */
    @Test
    fun theSoundsAreFoundInTheRecording() {
        for (s in sentences) {
            assertEquals("the text gives the same sounds", s.sounds.filterNotNull().size, read(s.text).filterNotNull().size)
            val f = Follower(shapes, s.sounds)
            s.looks.forEach(f::look)
            val at = f.last(s.looks.size, over = true)
            assertEquals(s.looks.size, at.size)
            assertTrue("forwards, and nobody jumps over a sound", at.toList().zipWithNext().all { (a, b) -> b == a || b == a + 1 || b == a + 2 && s.sounds[a + 1] == null })
            assertTrue("to the end", at.last() >= s.sounds.size - 2)
            var said = 0
            val off = ArrayList<Pair<Phone, Int>>()
            for ((j, p) in s.sounds.withIndex()) if (p != null) {
                val gold = s.at[said++] ?: continue
                // A look is about the 43 ms that begin with it.
                val mine = at.indices.filter { at[it] == j }
                off += p to if (mine.isEmpty()) 999 else (mine.average() * 20 + 21 - gold).toInt()
                // "Prime minister" has two of them in one: together is together.
                if (p in lips) assertTrue("${s.who}: $p at $gold ms", at.indices.any { s.sounds[at[it]] in lips && abs(it * 20 + 21 - gold) <= 60 })
            }
            println("${s.who}: " + off.joinToString(" ") { (p, d) -> "$p$d" })
            assertTrue("$off", off.count { abs(it.second) <= 80 } >= off.size * 0.8)
        }
    }

    /** What has come so far is enough: the sound is given piece by piece, and the lips cannot wait for the end of the sentence. */
    @Test
    fun aTenthOfASecondOfTheFutureIsEnough() {
        for (s in sentences) {
            val whole = Follower(shapes, s.sounds).also { f -> s.looks.forEach(f::look) }.last(s.looks.size, over = true)
            val f = Follower(shapes, s.sounds)
            val soon = ArrayList<Int>()
            for ((t, x) in s.looks.withIndex()) {
                f.look(x)
                if (t >= 5) soon += f.last(6).first()
            }
            val same = soon.indices.count { t -> (s.sounds[soon[t]] in lips) == (s.sounds[whole[t]] in lips) }
            assertTrue("${s.who}: $same of ${soon.size}", same >= soon.size * 0.9)
        }
    }

    @Test
    fun aTextIsReadAsItIsSaid() {
        fun plain(text: String) = read(text).filterNotNull().joinToString(" ")
        assertEquals("AY M EH T M EY AE T T EH N", plain("I met Mei at 10."))
        assertEquals("pauses around every word", listOf(null, Phone.AY, null, Phone.S, Phone.IY, null), read("I see."))
        assertTrue("as people melt it", read("Whatcha doing?").size > 5)
        assertTrue("a name of Brazil", read("Hi, João!").size > 4)
        assertEquals("nothing to say", 0, read("...").size)
    }

    private val rate = 24_000

    /** A hum with nothing above it, as an "m" has it, and an "n" of many voices as well. */
    private fun hum(ms: Int) = FloatArray(rate * ms / 1000) { (0.3 * sin(2 * PI * 130 * it / rate) + 0.1 * sin(2 * PI * 260 * it / rate)).toFloat() }

    private fun mouths(sync: LipSync, vararg pieces: Pair<FloatArray, Spoken?>): List<Mouth> {
        val all = ArrayList<Mouth>()
        fun put(m: List<Mouth>) {
            repeat(sync.again) { all.removeAt(all.lastIndex) }
            all += m
        }
        for ((pcm, says) in pieces) for (o in pcm.indices step 1920) put(sync.feed(pcm.copyOfRange(o, minOf(o + 1920, pcm.size)), says.takeIf { o == 0 }))
        put(sync.finish())
        return all
    }

    /** The same sound: by itself it is taken for closed lips, in "no" nobody closes them, and in "mum" everybody does. */
    @Test
    fun theLipsMeetWhereTheTextSaysSo() {
        assertTrue(mouths(LipSync(rate), hum(600) to null).any { it.press > 0.8f })
        assertTrue("nobody can read it", mouths(LipSync(rate), hum(600) to Spoken.UNKNOWN).any { it.press > 0.8f })
        assertTrue(mouths(LipSync(rate), hum(600) to spoken("No, no.")).none { it.press > 0f })
        assertTrue(mouths(LipSync(rate), hum(600) to spoken("Mum.")).any { it.press > 0.8f })
        assertTrue("hums on when the word is over", mouths(LipSync(rate), hum(900) to spoken("Mum.")).drop(36).take(8).all { it.press > 0.8f })
        // One line after the other in one breath: each has its own text.
        val both = mouths(LipSync(rate), hum(600) to spoken("No, no."), hum(600) to spoken("Mum."))
        assertTrue(both.take(29).none { it.press > 0f })
        assertTrue(both.drop(30).any { it.press > 0.8f })
        assertEquals("a mouth for every fiftieth of a second, and none twice", both.size, mouths(LipSync(rate), hum(1200) to null).size)
    }

    /** The "oo" of these voices has the high second resonance of an "ee": by the sound alone the mouth got broad in "you". */
    @Test
    fun eachSoundHasItsShape() {
        // A buzz with much in it above two thousand, as in "ee".
        val buzz = FloatArray(rate) { i -> (0.2 * sin(2 * PI * 150 * i / rate) + 0.15 * sin(2 * PI * 300 * i / rate) + 0.1 * sin(2 * PI * 2300 * i / rate) + 0.05 * sin(2 * PI * 500 * i / rate)).toFloat() }
        assertTrue(mouths(LipSync(rate), buzz to null).maxOf { it.shape } > 0.4f)
        val round = mouths(LipSync(rate), buzz to spoken("Ooh!"))
        assertTrue("$round", round.minOf { it.shape } < -0.6f && round.maxOf { it.shape } <= 0f)
        assertTrue("$round", round.maxOf { it.open } <= 0.45f)
        assertTrue(mouths(LipSync(rate), buzz to spoken("E.")).maxOf { it.shape } > 0.4f)
    }

    /** What was drawn already stays as it was; what comes may look otherwise by what was heard since. */
    @Test
    fun theTrackTakesALaterAnswer() {
        val t = LipTrack(480)
        fun m(v: Float) = Mouth(v, 0f, 0f)
        t.add(listOf(m(0.1f), m(0.2f), m(0.3f)))
        t.add(listOf(m(0.5f), m(0.6f), m(0.7f)), again = 2)
        assertEquals(4L * 480, t.length)
        assertEquals(listOf(0.1f, 0.5f, 0.6f, 0.7f), List(4) { t.at(480.0 * it + 1e-6, it * 20_000_000L).open }.map { Math.round(it * 10) / 10f }.let { listOf(0.1f) + it.drop(1) })
    }
}
