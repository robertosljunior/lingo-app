package app.lingo.core.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxTensorLike
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.text.Normalizer
import java.util.Random
import kotlin.math.ceil
import kotlin.math.sqrt

/** Text as Phonon was taught to read it. The same as the tokenizer of its makers does for English; see tools/lab/phonon.py. */
class PhononText(private val pieces: Pieces) {

    fun pieces(part: String): List<Int> = pieces.of(part)

    /**
     * What is said in one go: whole sentences together as long as they fit, because a voice that knows what comes next
     * pauses and falls like a person. A sentence that is too long is cut at a comma.
     */
    fun parts(text: String): List<String> {
        val out = ArrayList<String>()
        for (s in sentence.findAll(tidy(text)).map { it.value }) {
            for (q in if (pieces.of(s).size <= MOST) listOf(s) else clause.findAll(s).map { it.value }.toList()) {
                if (out.isNotEmpty() && pieces.of((out.last() + q).trim()).size <= MOST) out[out.lastIndex] = out.last() + q else out += q
            }
        }
        return out.map(::tidy).filter { p -> p.any(Char::isLetterOrDigit) }
    }

    companion object {
        /** So many pieces at a time the network reads well. */
        private const val MOST = 50
        private val sentence = Regex("""[^.!?]*[.!?]+["')]*\s*|[^.!?]+$""")
        private val clause = Regex("""[^,;:]*[,;:]\s*|[^,;:]+$""")
        private val aside = Regex("""(?<!\S):|:(?!\S)|[;()]""")
        private val beforeEnd = Regex("""(?:\s|[!()*,\-./:;<=>?\[\]\\^_`{|}~]|(?<![0-9])\$)+(?=[.,])""")
        private val spaces = Regex("""\s+""")
        private val lastQuotes = Regex("\"+$")
        private val lastApostrophe = Regex("(?<=[.!?,;])'$")
        private val marks = Regex("\\p{Mn}+")

        /** Letters of the other languages of the family: they are in its alphabet and stay as they are. */
        private const val KEPT = "àáâãäçèéêëíîïñóôõöùúûüÀÁÂÃÄÇÈÉÊËÍÎÏÑÓÔÕÖÙÚÛÜ"

        /** Plain quotes and letters, a comma where ; : ( ) stood, a capital at the beginning and an end at the end. */
        internal fun tidy(text: String): String {
            val plain = buildString {
                for (c in Normalizer.normalize(text, Normalizer.Form.NFC)) when (c) {
                    '‘', '’' -> append('\'')
                    '“', '”' -> append('"')
                    '…' -> append('.')
                    '–', '—' -> append(' ')
                    else -> if (c.code < 128 || c in KEPT) append(c) else append(marks.replace(Normalizer.normalize(c.toString(), Normalizer.Form.NFD), ""))
                }
            }
            var t = beforeEnd.replace(aside.replace(plain, ", "), "")
            t = spaces.replace(t, " ").trim()
            t = lastApostrophe.replace(lastQuotes.replace(t, ""), "").trim()
            t = t.replaceFirstChar(Char::uppercaseChar)
            return if (t.isNotEmpty() && t.last().isLetterOrDigit()) "$t." else t
        }
    }
}

/**
 * Phonon 31M by Gradium (Apache-2.0): a small network that writes 80 ms of sound at a time, so the first sound is there
 * before the sentence is finished. Two graphs: one goes from the voice and the text to what each moment sounds like, the
 * other makes sound of it. Everything both of them remember goes in and comes out at every step.
 *
 * A voice is 125 moments of 512 numbers. It is heard once, and every sentence starts from the state it leaves behind.
 * Used by one task at a time.
 */
class Phonon(private val env: OrtEnvironment, private val flow: OrtSession, private val codec: OrtSession, private val text: PhononText, private val voices: (String) -> FloatArray) : Closeable {
    private val flowPast = flow.inputNames.filter { it.startsWith("past") }.associateWith { it.replace("past_key_values.", "present.") }
    private val codecPast = codec.inputNames.filter { it.startsWith("past") }.associateWith { if (it.startsWith("past_key_values.")) it.replace("past_key_values.", "present.") else it.replaceFirst("past_", "present_") }

    /** What the last voices left behind; a call has three at most, at one pace each. */
    private val heard = object : LinkedHashMap<Pair<String, Float>, OrtSession.Result>(8, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Pair<String, Float>, OrtSession.Result>): Boolean = (size > 6).also { if (it) e.value.close() }
    }

    private fun floats(values: FloatArray, vararg shape: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape)
    private fun longs(values: LongArray, vararg shape: Long) = OnnxTensor.createTensor(env, LongBuffer.wrap(values), shape)

    /** One step of the first graph. [past] stays open: whoever has it closes it. */
    private fun step(past: Map<String, OnnxTensorLike>, delta: Float, ids: List<Int> = emptyList(), voice: FloatArray? = null, latent: FloatArray? = null, noise: FloatArray? = null): OrtSession.Result {
        val own = mapOf(
            "text_ids" to longs(LongArray(ids.size) { ids[it].toLong() }, 1, ids.size.toLong()),
            "voice_latents" to floats(voice ?: FloatArray(0), 1, VOICE.toLong(), (voice?.size ?: 0).toLong() / VOICE),
            "latent" to floats(latent ?: FloatArray(0), 1, if (latent == null) 0 else 1, LATENT.toLong()),
            "noise" to floats(noise ?: FloatArray(LATENT), 1, LATENT.toLong()),
            "num_speakers" to longs(longArrayOf(1), 1), "duration_delta" to floats(floatArrayOf(delta), 1),
        )
        return try {
            flow.run(own + past)
        } finally {
            own.values.forEach { it.close() }
        }
    }

    private fun OrtSession.Result.past(names: Map<String, String>): Map<String, OnnxTensorLike> = names.mapValues { (_, out) -> get(out).get() as OnnxTensorLike }

    private fun OrtSession.Result.numbers(name: String): FloatArray = (get(name).get() as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) }

    /** Hears a voice before it has to speak. */
    fun prepare(voice: String, delta: Float = 0f) {
        state(voice, delta)
    }

    private fun state(voice: String, delta: Float): OrtSession.Result = heard.getOrPut(voice to delta) {
        val nothing = flowPast.keys.associateWith { n ->
            val shape = (flow.inputInfo.getValue(n).info as ai.onnxruntime.TensorInfo).shape
            floats(FloatArray(0), shape[0], shape[1], 0, shape[3])
        }
        try {
            step(nothing, delta, voice = voices(voice))
        } finally {
            nothing.values.forEach { it.close() }
        }
    }

    /** The second graph in silence, before the first moment. */
    private fun silence(): Map<String, OnnxTensor> = codecPast.keys.associateWith { n ->
        val info = codec.inputInfo.getValue(n).info as ai.onnxruntime.TensorInfo
        val shape = LongArray(info.shape.size) { info.shape[it].coerceAtLeast(0) }
        val size = shape.fold(1L) { a, b -> a * b }.toInt()
        if (info.type == ai.onnxruntime.OnnxJavaType.INT64) longs(LongArray(size), *shape) else floats(FloatArray(size), *shape)
    }

    /**
     * Gives away sound at [RATE], 80 ms at a time and more later on, until [onPart] refuses it.
     *
     * @param delta how much time to take: -0.3 is quick, 0.3 calm, 1 slow. The network was taught with it, so vowels and pauses
     * grow like a person's, and nothing is stretched afterwards.
     * @param warmth how much chance there is in a reading; without any the same text always sounds the same
     */
    fun speak(line: String, voice: String, delta: Float = 0f, warmth: Float = WARMTH, chance: Random = Random(), onPart: (FloatArray) -> Boolean) {
        for (part in text.parts(line)) if (!speakPart(part, voice, delta, warmth, chance, onPart)) return
    }

    private fun speakPart(part: String, voice: String, delta: Float, warmth: Float, chance: Random, onPart: (FloatArray) -> Boolean): Boolean {
        val ids = text.pieces(part)
        val spread = sqrt(warmth)
        // A little longer than any reading takes: a network that does not find its end may not talk for ever.
        val most = ceil((ids.size / (if (delta <= 0) 3f else 2f) + 2) * FRAMES).toInt()
        val after = if (part.count { it == ' ' } < 4) 3 else 1
        var past = step(state(voice, delta).past(flowPast), delta, ids)
        var open: Map<String, OnnxTensor>? = silence()
        var sound: OrtSession.Result? = null
        val waiting = ArrayList<FloatArray>()
        var latent = FloatArray(LATENT) { Float.NaN }
        var left = -1
        var frames = 0
        try {
            while (frames < most) {
                val next = step(past.past(flowPast), delta, latent = latent, noise = FloatArray(LATENT) { (chance.nextGaussian() * spread).toFloat() })
                past.close()
                past = next
                latent = next.numbers("latent_out")
                waiting += latent
                frames++
                if (left < 0 && next.numbers("eos_logit")[0] > END) left = after else if (left > 0) left--
                // The first moment at once, for whoever waits; then several together, which costs less.
                val enough = if (frames <= 2) 1 else if (frames <= 8) 2 else 4
                if (waiting.size < enough && left != 0 && frames < most) continue
                val all = FloatArray(waiting.size * LATENT) { waiting[it / LATENT][it % LATENT] }
                val made = floats(all, 1, waiting.size.toLong(), LATENT.toLong()).use { t -> codec.run(mapOf<String, OnnxTensorLike>("latent" to t) + (sound?.past(codecPast) ?: open!!)) }
                sound?.close()
                open?.values?.forEach { it.close() }
                open = null
                sound = made
                waiting.clear()
                if (!onPart(made.numbers("audio"))) return false
                if (left == 0) break
            }
            return true
        } finally {
            past.close()
            sound?.close()
            open?.values?.forEach { it.close() }
        }
    }

    override fun close() {
        heard.values.forEach { it.close() }
        heard.clear()
        flow.close()
        codec.close()
    }

    companion object {
        const val RATE = 24_000

        /** Samples of one moment, and moments in a second. */
        const val FRAME = 1920
        private const val FRAMES = 12.5f
        const val VOICE = 512
        private const val LATENT = 32
        private const val WARMTH = 0.3f

        /** Over this the network says that everything was said. */
        private const val END = 4f
    }
}
