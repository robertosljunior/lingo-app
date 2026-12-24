package app.lingo.core.voice

import java.io.Closeable
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

private val json = Json { ignoreUnknownKeys = true }

/** Sizes and special numbers of the model, as its config.json tells them. */
@Serializable
class QwenShape(
    @SerialName("hidden_size") val hidden: Int, @SerialName("talker_layers") val layers: Int, @SerialName("talker_kv_heads") val heads: Int, @SerialName("talker_head_dim") val head: Int,
    @SerialName("talker_vocab_size") val vocabulary: Int, @SerialName("num_code_groups") val groups: Int, @SerialName("frame_samples") val frame: Int, @SerialName("sample_rate") val rate: Int,
    /** Moments that the maker of the sound has to hear again before the new ones. */
    @SerialName("vocoder_left_context") val before: Int, @SerialName("vocoder_max_frames") val most: Int,
    @SerialName("codec_special_offset") val special: Int, @SerialName("tts_bos_token_id") val textBegins: Int, @SerialName("tts_eos_token_id") val textEnds: Int, @SerialName("tts_pad_token_id") val noText: Int,
    @SerialName("codec_eos_token_id") val end: Int, @SerialName("codec_think_id") val think: Int, @SerialName("codec_nothink_id") val dontThink: Int, @SerialName("codec_think_bos_id") val thinkBegins: Int, @SerialName("codec_think_eos_id") val thinkEnds: Int,
    @SerialName("codec_pad_id") val silence: Int, @SerialName("codec_bos_id") val begin: Int, @SerialName("codec_language_id") val languages: Map<String, Int>,
) {
    companion object {
        fun parse(text: String): QwenShape = json.decodeFromString(serializer(), text)
    }
}

/**
 * What each piece of text and each special sound means to the model: a row of numbers. The table for text is 156 MB and a line needs
 * some twenty rows of it, so they are read one by one and the file is never in memory.
 *
 * @param special the rows of the special sounds, from [first] on
 */
class QwenRows(file: File, private val special: FloatArray, private val first: Int) : Closeable {
    private val table = RandomAccessFile(file, "r")
    val hidden: Int
    private val count: Int
    private val scales: FloatArray

    init {
        val head = read(0, 12)
        check(String(ByteArray(4) { head.get(it) }) == "QTE1") { "${file.name} is something else" }
        count = head.getInt(4)
        hidden = head.getInt(8)
        check(table.length() == 12L + 4L * count + count.toLong() * hidden) { "${file.name} is cut short" }
        scales = read(12, 4 * count).asFloatBuffer().let { b -> FloatArray(count).also(b::get) }
    }

    private fun read(at: Long, size: Int): ByteBuffer = ByteArray(size).let { b ->
        table.seek(at)
        table.readFully(b)
        ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN)
    }

    /** Pieces that come again and again. A few thousand are at most sixteen megabytes. */
    private val known = object : LinkedHashMap<Int, FloatArray>(256, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<Int, FloatArray>) = size > 1024
    }

    /** Not to be changed by whoever reads it. */
    @Synchronized
    fun text(id: Int): FloatArray = known.getOrPut(id) {
        require(id in 0 until count) { "there is no piece $id" }
        val b = read(12L + 4L * count + id.toLong() * hidden, hidden)
        FloatArray(hidden) { b.get(it) * scales[id] }
    }

    fun sound(id: Int): FloatArray = ((id - first) * hidden).let { special.copyOfRange(it, it + hidden) }

    @Synchronized
    override fun close() = table.close()

    companion object {
        fun open(folder: File, shape: QwenShape): QwenRows {
            val b = ByteBuffer.wrap(File(folder, "codec_embeddings.bin").readBytes()).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
            return QwenRows(File(folder, "text_embeddings.q8"), FloatArray(b.remaining()).also(b::get), shape.special).also { check(it.hidden == shape.hidden) { "the tables do not belong together" } }
        }
    }
}

/**
 * Somebody to speak like. Ours are invented: described in words to Qwen3-TTS VoiceDesign, which answers with a voice that nobody
 * has. The recording itself is not needed any more.
 *
 * @param speaker what the voice is like, in as many numbers as a row
 * @param codes and [rows] of that first recording, with the [words] that are said in it. With them the likeness is greater and the
 * first sound comes later; without them only [speaker] counts
 */
class QwenVoice(val speaker: FloatArray, val words: String = "", val codes: IntArray = IntArray(0), val rows: FloatArray = FloatArray(0), val gain: Float = 1f) {
    /** Only the likeness, for whoever cannot wait. */
    fun light() = QwenVoice(speaker, gain = gain)

    companion object {
        /** The format of qwen3_tts_flutter (Apache-2.0): "QVOX", a line of JSON, the likeness, then codes and rows. */
        fun parse(bytes: ByteArray, gain: Float = 1f): QwenVoice {
            require(bytes.size > 8 && String(bytes, 0, 4) == "QVOX") { "not a voice" }
            val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN).position(4) as ByteBuffer
            val head = ByteArray(b.getInt()).also(b::get)
            val about = json.parseToJsonElement(String(head)).jsonObject
            val hidden = about.getValue("hidden").jsonPrimitive.int
            val frames = about.getValue("frames").jsonPrimitive.int
            require(b.remaining() == 4 * hidden + frames * (2 * GROUPS + 4 * hidden)) { "the voice is cut short" }
            val speaker = FloatArray(hidden) { b.getFloat() }
            val codes = IntArray(frames * GROUPS) { b.getShort().toInt() }
            return QwenVoice(speaker, about["ref_text"]?.jsonPrimitive?.content.orEmpty(), codes, FloatArray(frames * hidden) { b.getFloat() }, gain)
        }

        private const val GROUPS = 16
    }
}
