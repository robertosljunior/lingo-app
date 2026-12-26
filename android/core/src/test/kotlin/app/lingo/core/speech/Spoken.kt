package app.lingo.core.speech

import app.lingo.core.TestData
import kotlin.math.PI
import kotlin.math.ln
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Speech made by hand, to ask the judge about one thing at a time: exactly these sounds, in this rhythm. Both ears hear what was put there.
 *
 * "AY | TH IH NG K | (700) S OW" is "I think so" with 0.7 s of silence before the last word. A sound may last longer: "OW:200".
 */
class Spoken(script: String, /** Milliseconds of a sound together with what follows it; people say some twelve in a second. */ private val pace: Int = 80, /** A word that stands out: the voice is louder there, starts high and comes down within 400 ms, or as far as the word lasts. */ peak: Int? = null) {
    private class Heard(val phone: Phone, val from: Int, val to: Int)

    private val sounds = ArrayList<Heard>()
    val frames: Int
    private val silent = ArrayList<IntRange>()
    private var high = IntRange.EMPTY

    init {
        var at = 8
        for ((number, word) in script.split('|').map { it.trim() }.filter { it.isNotEmpty() }.withIndex()) for (s in word.split(' ').filter { it.isNotEmpty() }) {
            if (s.startsWith("(")) {
                val n = s.trim('(', ')').toInt() / 20
                silent += at until at + n
                at += n
                continue
            }
            val long = s.substringAfter(':', "").toIntOrNull() ?: pace
            val n = maxOf(2, long / 20)
            sounds += Heard(requireNotNull(Phone.parse(s.substringBefore(':'))) { s }, at, at + maxOf(1, n / 2) - 1)
            at += n
            if (number == peak) high = (if (high.isEmpty()) at - n else high.first) until at
        }
        frames = at + 8
    }

    val posteriors: PhonePosteriors
        get() {
            val phones = FloatArray(frames * Phone.COUNT) { ln(0.02f / Phone.COUNT) }
            val blank = FloatArray(frames) { ln(0.98f) }
            for (s in sounds) for (f in s.from..s.to) {
                phones[f * Phone.COUNT + s.phone.ordinal] = ln(0.96f)
                blank[f] = ln(0.02f)
            }
            return PhonePosteriors(phones, blank, 20.0)
        }

    /** A voice that goes down at the end, silent in the pauses. In the middle of each sound two samples carry its name to the second ear. */
    val pcm: FloatArray
        get() {
            val quiet = BooleanArray(frames) { f -> f < 6 || f >= frames - 6 || silent.any { f in it } }
            // After a pause the melody goes on where it was: only the pause is different.
            val before = IntArray(frames + 1).also { b -> for (f in 0 until frames) b[f + 1] = b[f] + if (quiet[f]) 0 else 1 }
            var turn = 0.0
            val x = FloatArray(frames * 320) { i ->
                val t = before[i / 320] * 320.0 + i % 320
                turn += 2 * PI * (140 - 45.0 * t / (before[frames] * 320) + 14 * sin(2 * PI * t / 9000.0)) * (if (i / 320 in high) 1 + 0.35 * maxOf(0.0, 1 - (i / 320.0 - high.first) / 20) else 1.0) / 16_000
                if (quiet[i / 320]) ((i * 7919L % 101) / 101f - 0.5f) * 0.0006f else (1..12).sumOf { h -> sin(turn * h) / h }.toFloat() * if (i / 320 in high) 0.18f else 0.12f
            }
            for (s in sounds) ((s.from + s.to + 1) / 2.0 * 320).toInt().let { c ->
                x[c] = KEY
                x[c + 1] = KEY * (s.phone.ordinal + 1) / 64f
            }
            return x
        }

    private val ear = SecondEar { windows ->
        Array(windows.size) { w ->
            val (a, b) = windows[w][SecondEar.WINDOW / 2] to windows[w][SecondEar.WINDOW / 2 + 1]
            val q = (b / a * 64).roundToInt() - 1
            FloatArray(Phone.COUNT) { ln(if (it == q) 0.9f else 0.1f / Phone.COUNT) }
        }
    }

    fun judged(text: String, links: LinkEar? = null, child: Boolean = false, accent: AccentTarget = AccentTarget.ANY, witness: Witness? = null, second: Spoken = this, misreadings: Misreadings? = null): SpeechAssessment = assessed(text, links, child, accent, witness, second, misreadings).result

    /** @param second what the second ear hears, when it is something else: the first one knows how words are written, and hears what it expects */
    fun assessed(text: String, links: LinkEar? = null, child: Boolean = false, accent: AccentTarget = AccentTarget.ANY, witness: Witness? = null, second: Spoken = this, misreadings: Misreadings? = null): AssessedSpeech {
        require(second.frames == frames) { "both ears hear the same recording: $frames and ${second.frames}" }
        val linking = links?.let { Linking(it, TestData.asset("links.json").readText()) }
        val judge = PronunciationAssessor(TestData.lexicon, calibration, habits, "test", linking, TestData.homographs, misreadings = misreadings)
        return judge.assess(text, second.pcm, posteriors, ear = ear, isChild = child, accent = accent, witness = witness)
    }

    companion object {
        private const val KEY = 0.4f
        private val calibration by lazy { Calibration.parse(TestData.asset("calibration.json").readText()) }
        val habits by lazy { Habits.parse(TestData.asset("habits.json").readText()) }

        /** The sentence as the dictionary says it, word by word. @param pauses milliseconds of silence before a word, by its number */
        fun plainly(text: String, pauses: Map<Int, Int> = emptyMap(), pace: Int = 80, peak: Int? = null): Spoken = Spoken(
            SpokenText.words(text).mapIndexed { i, w -> (pauses[i]?.let { "($it) " } ?: "") + TestData.lexicon.find(w)!!.pronunciations.first().sounds.joinToString(" ") { it.phone.name } }.joinToString(" | "), pace, peak,
        )

        /** A link network that hears silence and nothing else: apart when there is more than [gap] ms between the middles of the two sounds. */
        fun gaps(gap: Int = 150) = LinkEar { _, at -> FloatArray(at.size) { if ((at[it].to - at[it].from) * 5 > gap) 9f else -9f } }
    }
}
