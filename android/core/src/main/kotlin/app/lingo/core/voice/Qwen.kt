package app.lingo.core.voice

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OnnxTensorLike
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import java.io.Closeable
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.util.Random
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

/**
 * The three networks of Qwen3-TTS 0.6B, as far as the rest has to know them: one goes from the text and what was said so far to what
 * comes next, one fills in the finer codes of that moment, and one makes sound of the codes.
 */
interface QwenNets : Closeable {
    /** A new line: the talker hears [rows], one after the other, and knows nothing of what was before. */
    fun begin(rows: FloatArray)

    /** How much speaks for each first code of the next moment. */
    fun likely(): FloatArray

    /**
     * The sixteen codes of a moment that begins with [first]. The talker hears them together with [word], the next piece of the text.
     *
     * @param chance fifteen numbers from 0 to 1, one for each finer code; [warmth] and [among] as in [Qwen.Taste]
     */
    fun moment(first: Int, word: FloatArray, chance: FloatArray, warmth: Float, among: Int): IntArray

    /** The sound of [codes], sixteen for each moment. It may be asked for while the next moment is thought of. */
    fun sound(codes: IntArray): FloatArray

    /** The line is over, and what was remembered of it may go. */
    fun forget()
}

/**
 * Qwen3-TTS 0.6B Base by Alibaba's Qwen team (Apache-2.0), converted for phones by YofarDev. It is the experiment of the options: large,
 * and slow on most phones. A moment is 80 ms of sound; the text goes in one piece per moment while it speaks.
 *
 * What this export takes notice of: the text, the language, the likeness of the voice, and how much chance there is. It has no input for
 * "say it warmly" and none for the pace: whoever wants it slower has to ask the player, see [Ability.left].
 *
 * Thinking of what to say and making sound of it go on at the same time, where there are threads for both: the sound is the slower half.
 *
 * Used by one task at a time.
 */
class Qwen(private val nets: QwenNets, private val text: QwenText, private val rows: QwenRows, private val shape: QwenShape, private val voices: (String) -> QwenVoice?, private val taste: Taste = Taste()) : Maker, Closeable {
    /**
     * How a reading is chosen among the likely ones, as its makers set it.
     *
     * @param warmth 0 always takes the likeliest; [among] so many of them are considered; [again] how much a code that was used already
     * loses, which keeps the voice from getting stuck; [fine] the warmth of the finer codes
     * @param first moments before the first sound is given away; then as many again as were given already, up to [most]: whoever waits
     * hears something soon, and later it costs less to make more at once
     * @param before moments that are heard again before each piece, so that it goes on in the same voice; see V05-10 for what fewer do
     */
    class Taste(val warmth: Float = 0.9f, val among: Int = 50, val again: Float = 1.05f, val fine: Float = 0.9f, val first: Int = 6, val most: Int = 50, val before: Int = BEFORE)

    override suspend fun make(line: Line, said: String, ability: Ability, wanted: () -> Boolean, onChunk: (Chunk) -> Boolean) {
        val voice = checkNotNull(voices(line.person)) { "${line.person} has no such voice" }
        // The same reading of the same words is the same sound again.
        val chance = Random(said.hashCode() * 31L + line.reading)
        speak(said, voice, chance, wanted) { onChunk(Chunk(it, shape.rate, ability.left(line.pace))) }
    }

    /** Gives away sound in pieces until [onPart] refuses it or nobody [wanted] it any more. Looks for that at every moment. */
    suspend fun speak(line: String, voice: QwenVoice, chance: Random, wanted: () -> Boolean = { true }, onPart: (FloatArray) -> Boolean) {
        for (part in parts(line)) if (!speakPart(part, voice, chance, wanted, onPart)) return
    }

    private suspend fun speakPart(part: String, voice: QwenVoice, chance: Random, wanted: () -> Boolean, onPart: (FloatArray) -> Boolean): Boolean {
        val prompt = prompt(part, voice)
        if (!wanted()) return false
        try {
            return coroutineScope {
                val moments = Channel<IntArray>(Channel.UNLIMITED)
                val thinker = launch {
                    try {
                        think(prompt, longest(part), chance, wanted) { moments.trySend(it) }
                    } finally {
                        moments.close()
                    }
                }
                // Whoever refuses more sound does not want more thoughts either; a moment that was begun is awaited, for it uses the networks.
                sound(moments, voice, wanted, onPart).also { if (!it) thinker.cancelAndJoin() }
            }
        } finally {
            nets.forget()
        }
    }

    private suspend fun think(prompt: Prompt, longest: Int, chance: Random, wanted: () -> Boolean, tell: (IntArray) -> Unit) {
        val used = HashSet<Int>()
        nets.begin(prompt.rows)
        for (step in 0 until longest) {
            // Whoever interrupts is obeyed within one moment, and others who share the thread get their turn.
            yield()
            if (!wanted()) return
            val first = pick(nets.likely(), step, used, chance.nextDouble())
            if (first == shape.end) return
            used += first
            tell(nets.moment(first, prompt.later.getOrNull(step) ?: prompt.nothing, FloatArray(shape.groups - 1) { chance.nextFloat() }, max(taste.fine, 1e-5f), if (taste.fine <= 0) 1 else taste.among))
        }
    }

    /** Makes sound of [moments] in pieces that grow. Each piece is made without knowing the ones before to the end, so their edges are laid over each other for 20 ms. */
    private suspend fun sound(moments: Channel<IntArray>, voice: QwenVoice, wanted: () -> Boolean, onPart: (FloatArray) -> Boolean): Boolean {
        val codes = Codes(voice.codes)
        val edge = shape.frame / 4
        var held = FloatArray(0)
        var given = 0
        var over = false
        while (!over) {
            val enough = if (given == 0) taste.first else min(given, taste.most)
            while (!over && codes.size - given < enough) moments.receiveCatching().getOrNull()?.let { codes += it } ?: run { over = true }
            // What was thought of while the last piece was made goes along.
            while (!over && codes.size - given < taste.most) codes += moments.tryReceive().getOrNull() ?: break
            if (!wanted()) return false
            val new = codes.size - given
            val out: FloatArray
            if (new == 0) out = held else {
                val before = min(taste.before, codes.first + given)
                val pcm = nets.sound(codes.last(new + before))
                val from = before * shape.frame
                val end = pcm.size - if (over) 0 else edge
                out = FloatArray(held.size + end - from) { i ->
                    if (i >= held.size) pcm[from + i - held.size] else ((i + 1f) / (held.size + 1)).let { held[i] * (1 - it) + pcm[from - held.size + i] * it }
                }
                held = pcm.copyOfRange(end, pcm.size)
                given = codes.size
            }
            if (!wanted() || out.isNotEmpty() && !onPart(FloatArray(out.size) { (out[it] * voice.gain).coerceIn(-1f, 1f) })) return false
        }
        return true
    }

    /** The codes of a line, after the ones of the voice it is said with. */
    private inner class Codes(private val voice: IntArray) {
        private var all = IntArray(64 * shape.groups)
        val first = voice.size / shape.groups
        var size = 0
            private set

        operator fun plusAssign(moment: IntArray) {
            check(moment.size == shape.groups) { "${moment.size} codes in a moment" }
            if ((size + 1) * shape.groups > all.size) all = all.copyOf(all.size * 2)
            moment.copyInto(all, size++ * shape.groups)
        }

        fun last(n: Int): IntArray {
            val own = min(n, size) * shape.groups
            val lent = n * shape.groups - own
            return voice.copyOfRange(voice.size - lent, voice.size) + all.copyOfRange(size * shape.groups - own, size * shape.groups)
        }
    }

    /** What the talker hears before it speaks, what it is told while it does, and what when there is nothing left to tell. */
    internal class Prompt(val rows: FloatArray, val later: List<FloatArray>, val nothing: FloatArray)

    internal fun prompt(line: String, voice: QwenVoice, language: String = "english"): Prompt {
        require(voice.speaker.size == shape.hidden) { "the voice was made for another model" }
        val nothing = rows.text(shape.noText)
        val sounds = (shape.languages[language]?.let { listOf(shape.think, shape.thinkBegins, it, shape.thinkEnds) } ?: listOf(shape.dontThink, shape.thinkBegins, shape.thinkEnds)).map(rows::sound) + listOf(voice.speaker, rows.sound(shape.silence))
        val out = ArrayList<FloatArray>()
        // "<|im_start|>assistant\n", as every answer of the model begins.
        out += listOf(TURN, *text.of("assistant").toTypedArray(), *text.of("\n").toTypedArray()).map(rows::text)
        sounds.forEachIndexed { i, s -> out += (if (i < sounds.lastIndex) nothing else rows.text(shape.textBegins)) + s }
        val words = text.of(line).map(rows::text) + listOf(rows.text(shape.textEnds))
        val later: List<FloatArray>
        if (voice.codes.isEmpty() || voice.words.isBlank()) {
            out += words[0] + rows.sound(shape.begin)
            later = words.drop(1)
        } else {
            // The words of the recording, then ours, over the sound of the recording: the model goes on where it ends.
            val all = text.of(voice.words).map(rows::text) + words
            val heard = listOf(rows.sound(shape.begin)) + List(voice.rows.size / shape.hidden) { voice.rows.copyOfRange(it * shape.hidden, (it + 1) * shape.hidden) }
            heard.forEachIndexed { i, s -> out += (all.getOrNull(i) ?: nothing) + s }
            later = all.drop(heard.size)
        }
        return Prompt(FloatArray(out.size * shape.hidden) { out[it / shape.hidden][it % shape.hidden] }, later, nothing)
    }

    private operator fun FloatArray.plus(b: FloatArray): FloatArray = FloatArray(size) { this[it] + b[it] }

    /**
     * The first code of a moment: one of the likeliest, by [u] from 0 to 1. Codes that only steer the model are never taken, nobody ends
     * before the third moment, and what was [used] already loses a little.
     */
    internal fun pick(likely: FloatArray, step: Int, used: Set<Int>, u: Double): Int {
        val x = likely.copyOf()
        for (i in x.size - 1024 until x.size) if (i != shape.end || step < 2) x[i] = Float.NEGATIVE_INFINITY
        if (taste.again != 1f) for (i in used) x[i] = if (x[i] > 0) x[i] / taste.again else x[i] * taste.again
        if (taste.warmth <= 0 || taste.among == 1) return x.indices.maxBy { x[it] }
        val best = x.indices.sortedByDescending { x[it] }.take(taste.among)
        val share = DoubleArray(best.size) { i -> x[best[i]].let { if (it.isFinite()) exp((it - x[best[0]]) / taste.warmth.toDouble()) else 0.0 } }
        var left = u * share.sum()
        for (i in best.indices) {
            left -= share[i]
            if (left <= 0) return best[i]
        }
        return best[share.indexOfLast { it > 0 }]
    }

    override fun close() {
        nets.close()
        rows.close()
    }

    companion object {
        private const val TURN = 151644
        private const val BEFORE = 12

        /** So many letters are said in one go; longer lines are cut where a sentence ends, or a part of one. */
        private const val MOST = 250
        private val sentence = Regex("[^.!?…]*[.!?…]+[\"'”’)]*\\s*|[^.!?…]+$")
        private val clause = Regex("[^,;:]*[,;:]\\s*|[^,;:]+$")

        internal fun parts(line: String): List<String> {
            val out = ArrayList<String>()
            for (s in sentence.findAll(line.trim().replace(Regex("\\s+"), " ")).map { it.value }) for (q in if (s.length <= MOST) listOf(s) else clause.findAll(s).map { it.value }.toList()) {
                if (out.isNotEmpty() && out.last().length + q.trimEnd().length <= MOST) out[out.lastIndex] += q else out += q
            }
            return out.map(String::trim).filter { p -> p.any(Char::isLetterOrDigit) }
        }

        /** Nobody needs more moments than this for a line, slow speech and pauses included. A model that does not find its end may not talk for ever. */
        internal fun longest(line: String): Int = 30 + line.length * 5 / 2

        /**
         * @param folder the files of the pack, laid out as where they come from
         * @param weights "int4" or "int8"
         */
        fun open(env: OrtEnvironment, folder: File, voices: (String) -> QwenVoice?, taste: Taste = Taste(), weights: String = "int4", options: (net: String) -> OrtSession.SessionOptions): Qwen {
            val shape = QwenShape.parse(File(folder, "config.json").readText())
            val text = File(folder, "tokenizer/merges.txt").useLines { QwenText.parse(it) }
            val rows = QwenRows.open(folder, shape)
            return try {
                Qwen(QwenNet.open(env, folder, shape, weights, options), text, rows, shape, voices, taste)
            } catch (e: Throwable) {
                rows.close()
                throw e
            }
        }
    }
}

/** The networks themselves, with ONNX Runtime. What the talker remembers of a line goes in and comes out at every moment and never touches the memory of the app. */
class QwenNet(private val env: OrtEnvironment, private val talker: OrtSession, private val finer: OrtSession, private val voice: OrtSession, private val shape: QwenShape) : QwenNets {
    private var heard: OrtSession.Result? = null

    private fun floats(values: FloatArray, vararg shape: Long) = OnnxTensor.createTensor(env, FloatBuffer.wrap(values), shape)
    private fun longs(values: LongArray, vararg shape: Long) = OnnxTensor.createTensor(env, LongBuffer.wrap(values), shape)
    private fun OrtSession.Result.part(name: String): OnnxTensorLike = get(name).get() as OnnxTensorLike
    private fun OrtSession.Result.floats(name: String): FloatArray = (get(name).get() as OnnxTensor).floatBuffer.let { b -> FloatArray(b.remaining()).also(b::get) }

    override fun begin(rows: FloatArray) {
        forget()
        floats(rows, 1, rows.size.toLong() / shape.hidden, shape.hidden.toLong()).use { t ->
            floats(FloatArray(0), shape.layers.toLong(), 1, shape.heads.toLong(), 0, shape.head.toLong()).use { nothing ->
                heard = talker.run(mapOf<String, OnnxTensorLike>("inputs_embeds" to t, "past_keys" to nothing, "past_values" to nothing))
            }
        }
    }

    override fun likely(): FloatArray = checkNotNull(heard) { "nothing was said yet" }.floats("logits")

    override fun moment(first: Int, word: FloatArray, chance: FloatArray, warmth: Float, among: Int): IntArray {
        val before = checkNotNull(heard) { "nothing was said yet" }
        val own = mapOf(
            "group0" to longs(longArrayOf(first.toLong()), 1), "text_embed" to floats(word, 1, word.size.toLong()), "rand" to floats(chance, chance.size.toLong()),
            "temperature" to floats(floatArrayOf(warmth), 1), "top_k" to longs(longArrayOf(among.toLong()), 1),
        )
        try {
            finer.run(own + ("talker_hidden" to before.part("hidden"))).use { made ->
                heard = talker.run(mapOf("inputs_embeds" to made.part("next_input"), "past_keys" to before.part("present_keys"), "past_values" to before.part("present_values")))
                before.close()
                val codes = (made.part("codes") as OnnxTensor).longBuffer
                return IntArray(codes.remaining()) { codes.get(it).toInt() }
            }
        } finally {
            own.values.forEach { it.close() }
        }
    }

    override fun sound(codes: IntArray): FloatArray {
        val n = codes.size / shape.groups
        // It wants all first codes, then all second ones. Of a single moment it makes nothing: that one is heard twice.
        val pad = if (n < 2) 1 else 0
        val turned = LongArray(shape.groups * (n + pad)) { i -> codes[max(0, i % (n + pad) - pad) * shape.groups + i / (n + pad)].toLong() }
        longs(turned, 1, shape.groups.toLong(), (n + pad).toLong()).use { t -> voice.run(mapOf<String, OnnxTensorLike>("codes" to t)).use { return it.floats("audio").let { a -> if (pad == 0) a else a.copyOfRange(shape.frame, a.size) } } }
    }

    override fun forget() {
        heard?.close()
        heard = null
    }

    override fun close() {
        forget()
        talker.close()
        finer.close()
        voice.close()
    }

    companion object {
        /** What has to be in the folder of the pack. */
        fun files(weights: String = "int4") = listOf("$weights/talker.onnx", "$weights/code_predictor.onnx", "vocoder.onnx")

        fun open(env: OrtEnvironment, folder: File, shape: QwenShape, weights: String, options: (String) -> OrtSession.SessionOptions): QwenNet {
            val open = ArrayList<OrtSession>()
            try {
                for (f in files(weights)) options(f).use { o -> open += env.createSession(File(folder, f).path, o) }
            } catch (e: Throwable) {
                open.forEach { it.close() }
                throw e
            }
            return QwenNet(env, open[0], open[1], open[2], shape)
        }
    }
}
