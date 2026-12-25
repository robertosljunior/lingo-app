package app.lingo.core.talk

import app.lingo.core.speech.Fft
import app.lingo.core.speech.Phone
import java.util.EnumMap
import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Mouth position: [open] 0..1, [shape] -1 round .. 0 .. +1 wide, [press] 0..1 lips together. */
data class Mouth(val open: Float, val shape: Float, val press: Float) {
    companion object {
        val CLOSED = Mouth(0f, 0f, 0f)
    }
}

/**
 * Reads mouth positions from a sound. How far the jaw drops follows loudness and the first resonance of the voice; rounding and spreading
 * follow the second one, which is low for "oo" and high for "ee". That works for any voice and needs no text.
 *
 * But an "m" sounds like an "n", in some voices even like an "ee", and the "oo" of "you" has the second resonance of an "ee". When the text
 * of a line is known ([Spoken]), its sounds are followed through the recording, see [Follower]: then the lips meet in "p", "b" and "m" and
 * nowhere else, and each sound has the shape that people give it. The voice still says how far the mouth opens, up to what the sound allows.
 */
class LipSync(private val sampleRate: Int) {
    /** How the lips are held in a sound: how broad, and how far open at most, however loud the voice is. */
    private class Held(val shape: Float, val most: Float)

    /** What one look at the sound says by itself. The lips are slower and take their time to get there. */
    private class Look(val open: Float, val shape: Float, val hums: Boolean)

    private val n = if (sampleRate > 20000) 1024 else 512
    val hopSamples = sampleRate / FPS
    private val window = FloatArray(n) { (0.5 - 0.5 * cos(2 * PI * it / (n - 1))).toFloat() }
    private val fft = Fft(n)
    private var pending = FloatArray(0)
    private var peak = -30f

    /** Everything that was looked at so far, and the mouths for it. */
    private val looks = ArrayList<Look>()
    private val mouths = ArrayList<Mouth>()

    /** The line that is being said, and with which look it began; and the one that begins with a look that has not come yet. */
    private var line: Follower? = null
    private var since = 0
    private var coming: Pair<Int, Follower?>? = null
    private var fed = 0L

    /** So many of the mouths that were given before come once more at the head of the last answer: what was heard since shows them in another light. */
    var again = 0
        private set

    /**
     * Feeds audio in order; returns one mouth position per 20 ms, slightly ahead of the sound as in real speech.
     *
     * @param said what is said from here on, when a line begins with this piece
     */
    fun feed(pcm: FloatArray, said: Spoken? = null): List<Mouth> {
        if (said != null) coming = ceil(fed / hopSamples.toDouble()).toInt() to said.follower()
        fed += pcm.size
        val given = mouths.size
        var first = given
        val x = pending + pcm
        var o = 0
        while (o + n <= x.size) {
            coming?.takeIf { looks.size >= it.first }?.let {
                first = min(first, settle())
                since = looks.size
                line = it.second
                coming = null
            }
            look(x, o)
            o += hopSamples
        }
        pending = x.copyOfRange(o, x.size)
        first = min(first, settle())
        again = given - first
        return ArrayList(mouths.subList(first, mouths.size))
    }

    /** Closes the mouth at the end of a sentence. */
    fun finish(): List<Mouth> = feed(FloatArray(n + 8 * hopSamples)).also { pending = FloatArray(0) }

    /** Mouths for the looks that have none yet, and once more for the last ones before them. @return the first that is new or may be another */
    private fun settle(): Int {
        val f = line
        val from = if (f == null) mouths.size else max(since, min(mouths.size, looks.size - UNSURE))
        if (from == looks.size) return from
        // A little more than is asked for: where a sound began says how much of it is a closed mouth.
        val at = f?.last(looks.size - from + CONTEXT)
        mouths.subList(from, mouths.size).clear()
        for (k in from until looks.size) {
            val l = looks[k]
            val before = mouths.lastOrNull() ?: Mouth.CLOSED
            if (at == null) {
                mouths += if (l.hums) ease(before, 0f, 0f, 1f) else ease(before, l.open, l.shape, 0f)
                continue
            }
            val i = k - looks.size + at.size
            val sound = f.sounds[at[i]]
            // The lips are on their way to the next sound before the voice is: the "oo" of "you" is there in its first letter.
            var shape = 0f
            for (n in i..i + AHEAD) shape += HELD[f.sounds[at[min(n, at.lastIndex)]]]?.shape ?: 0f
            shape /= AHEAD + 1
            // Whoever says "hmm" for long hums on into what the follower takes for a pause.
            mouths += if (meets(sound, at, i) || sound == null && l.hums) ease(before, 0f, shape, 1f, quick = 0.8f) else ease(before, min(l.open, HELD[sound]?.most ?: 1f), shape, 0f)
        }
        return from
    }

    /** Whether the lips are together in look [i] of [at]: all through an "m", and in a "p" and a "b" until they burst open. */
    private fun meets(sound: Phone?, at: IntArray, i: Int): Boolean {
        if (sound == Phone.M) return true
        if (sound != Phone.P && sound != Phone.B) return false
        var a = i
        while (a > 0 && at[a - 1] == at[i]) a--
        var z = i
        while (z < at.lastIndex && at[z + 1] == at[i]) z++
        return i - a < ceil(0.6 * (z - a + 1))
    }

    private fun look(x: FloatArray, o: Int) {
        val re = FloatArray(n)
        val im = FloatArray(n)
        var e = 0f
        for (i in 0 until n) {
            val v = x[o + i]
            e += v * v
            re[i] = v * window[i]
        }
        val db = 10 * log10(e / n + 1e-9f)
        peak = max(peak - 0.02f, db)
        val loud = ((db - peak + 32) / 28).coerceIn(0f, 1f)
        val f = line
        if (loud <= 0.02f && f == null) {
            looks += Look(0f, 0f, false)
            return
        }
        fft(re, im)
        fun band(lo: Int, hi: Int): Float {
            var s = 0f
            for (k in lo * n / sampleRate..min(hi * n / sampleRate, n / 2 - 1)) s += re[k] * re[k] + im[k] * im[k]
            return s + 1e-9f
        }
        f?.look(numbers(FloatArray(EDGES.size - 1) { log10(band(EDGES[it], EDGES[it + 1])) }, db))
        looks += if (loud <= 0.02f) Look(0f, 0f, false) else {
            val hum = band(80, 420)
            val f1 = band(420, 1050)
            val back = band(650, 1250)
            val front = band(1700, 2900)
            val hiss = band(3800, 7600)
            val voiced = hum + f1 + front
            when {
                // "sss" and "sh": teeth nearly together, lips slightly spread.
                hiss > voiced * 0.9f -> Look(0.12f * loud + 0.05f, 0.35f, false)
                // Humming with nothing above it. Only when it is as good as certain: lips that miss an "m" are noticed less than lips that close in an "ee".
                hum > HUM * (f1 + front + hiss) -> Look(0f, 0f, true)
                else -> {
                    val height = (0.5f + 0.42f * log10(f1 / hum)).coerceIn(0.12f, 1f)
                    // An open "ah" also has a low second resonance, but the lips stay neutral.
                    val second = (0.62f * log10(front / back) + 0.4f).coerceIn(-1f, 1f)
                    val spread = if (second < 0) second * (1.15f - height).coerceIn(0.1f, 1f) else second
                    Look((loud * (0.25f + 0.95f * height)).coerceIn(0f, 1f), spread * (0.45f + 0.55f * loud), false)
                }
            }
        }
    }

    /** The look before this one, for what has changed since. */
    private var last = FloatArray(0)
    private var level = 0f

    /** What a [Follower] goes by: how much there is above the hum in five bands, how loud it is, and what has just changed of it. */
    private fun numbers(b: FloatArray, db: Float): FloatArray {
        val above = FloatArray(b.size - 1) { b[it + 1] - b[0] }
        // The first look of a line has nothing before it.
        if (looks.size == since) {
            last = above
            level = db
        }
        return floatArrayOf(above[0], above[1], above[2], above[3], above[4], (db - peak) / 10, (db - level) / 10, above[0] - last[0], above[2] - last[2]).also {
            last = above
            level = db
        }
    }

    private fun ease(m: Mouth, o: Float, s: Float, p: Float, quick: Float = 0.6f) =
        Mouth(m.open + (o - m.open) * if (o > m.open) 0.62f else 0.45f, m.shape + (s - m.shape) * 0.38f, m.press + (p - m.press) * quick)

    companion object {
        const val FPS = 50

        /** Between which pitches the energy is counted for a [Follower]. */
        private val EDGES = intArrayOf(80, 420, 1050, 1700, 2900, 3800, 7600)

        /** So many looks may still turn out to be another sound: half a second. */
        private const val UNSURE = 25
        private const val CONTEXT = 15

        /** So many looks before a sound the lips begin to take its shape: a tenth of a second is a little more than they need to get there. */
        private const val AHEAD = 4

        /** The lips of English as books on phonetics describe them; how far open was chosen by looking at the faces of the app (P0-07). */
        private val HELD = EnumMap<Phone, Held>(Phone::class.java).apply {
            fun put(shape: Float, most: Float, vararg p: Phone) = p.forEach { put(it, Held(shape, most)) }
            put(0f, 1f, Phone.AA, Phone.AY)
            put(-0.1f, 1f, Phone.AW)
            put(0.3f, 0.95f, Phone.AE)
            put(0f, 0.75f, Phone.AH, Phone.HH)
            put(0.2f, 0.75f, Phone.EH)
            put(0.45f, 0.6f, Phone.EY)
            put(0.25f, 0.5f, Phone.IH)
            put(0.75f, 0.4f, Phone.IY, Phone.Y)
            put(-0.7f, 0.6f, Phone.OW)
            put(-0.4f, 0.7f, Phone.OY)
            put(-0.4f, 0.45f, Phone.UH)
            put(-0.95f, 0.35f, Phone.UW, Phone.W)
            put(-0.15f, 0.5f, Phone.ER)
            put(-0.35f, 0.4f, Phone.R)
            put(0f, 0.45f, Phone.L)
            put(0.3f, 0.2f, Phone.S, Phone.Z)
            put(-0.4f, 0.25f, Phone.SH, Phone.CH, Phone.JH)
            put(0.1f, 0.35f, Phone.T, Phone.D, Phone.N)
            put(0f, 0.45f, Phone.K, Phone.G, Phone.NG)
            put(0.05f, 0.3f, Phone.TH, Phone.DH)
            // The lower lip touches the teeth.
            put(0f, 0.12f, Phone.F, Phone.V)
            // After the lips have burst open; before that they are together, and in an "m" all the time.
            put(0f, 0.25f, Phone.P, Phone.B, Phone.M)
        }

        /** So much more hum than anything else is no vowel: that is so in 1 of 125 looks at other sounds. With 14, as in 0.5, it was so in every sixth (P0-07). */
        private const val HUM = 300f

        fun loudness(pcm: FloatArray): Float {
            if (pcm.isEmpty()) return 0f
            var s = 0f
            for (v in pcm) s += v * v
            return sqrt(s / pcm.size)
        }
    }
}
