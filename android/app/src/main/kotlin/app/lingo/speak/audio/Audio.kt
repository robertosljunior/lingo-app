package app.lingo.speak.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.PlaybackParams
import app.lingo.core.talk.LipSync
import app.lingo.core.talk.Mouth
import app.lingo.core.talk.TurnDetector
import app.lingo.speak.speech.MIC_RATE
import app.lingo.speak.speech.Sound
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.max
import kotlin.math.min

/** What the microphone hears right now, for the drawing on the screen. */
data class Hearing(val level: Float, val speaking: Boolean, val quietMs: Int)

/**
 * Records one answer: starts by itself when a voice begins and ends when the learner is done.
 * The raw microphone is used, without the phone's noise tricks, because they distort the very
 * sounds that have to be judged.
 */
class Listener(context: Context) {
    private val vad = Vad(
        context.assets,
        VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = "silero_vad.int8.onnx", threshold = 0.5f, windowSize = WINDOW), sampleRate = MIC_RATE, numThreads = 1),
    )

    /**
     * Returns the answer with a little silence around it, or null when nobody spoke for [giveUpMs].
     * [finishNow] lets the learner end the turn with a tap.
     */
    @SuppressLint("MissingPermission")
    suspend fun listen(turn: TurnDetector, giveUpMs: Int, finishNow: () -> Boolean, onHear: (Hearing) -> Unit): FloatArray? = withContext(Dispatchers.IO) {
        val size = max(AudioRecord.getMinBufferSize(MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT), WINDOW * 4 * 8)
        val mic = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, size)
        check(mic.state == AudioRecord.STATE_INITIALIZED) { "microphone unavailable" }
        vad.reset()
        val kept = ArrayDeque<FloatArray>()
        var spoke = false
        var waited = 0
        try {
            mic.startRecording()
            val frame = FloatArray(WINDOW)
            while (true) {
                currentCoroutineContext().ensureActive()
                var n = 0
                while (n < WINDOW) {
                    val r = mic.read(frame, n, WINDOW - n, AudioRecord.READ_BLOCKING)
                    check(r > 0) { "microphone stopped ($r)" }
                    n += r
                }
                val state = turn.feed(vad.compute(frame))
                onHear(Hearing(min(1f, LipSync.loudness(frame) * 9), state == TurnDetector.State.SPEAKING, turn.quietMs))
                kept.addLast(frame.copyOf())
                if (state == TurnDetector.State.WAITING) {
                    // Keep the half second before the voice: the first sound of a word is quiet.
                    while (kept.size > PRE_ROLL) kept.removeFirst()
                    waited += WINDOW * 1000 / MIC_RATE
                    if (waited >= giveUpMs) return@withContext null
                } else {
                    spoke = true
                }
                if (state == TurnDetector.State.ENDED || spoke && finishNow()) break
                if (!spoke && finishNow()) return@withContext null
            }
        } finally {
            runCatching { mic.stop() }
            mic.release()
        }
        val extra = max(0, turn.quietMs * MIC_RATE / 1000 / WINDOW - POST_ROLL)
        val out = FloatArray(max(0, kept.size - extra) * WINDOW)
        for (i in 0 until out.size / WINDOW) kept[i].copyInto(out, i * WINDOW)
        out
    }

    fun close() = vad.release()

    private companion object {
        const val WINDOW = 512
        const val PRE_ROLL = 14
        const val POST_ROLL = 8
    }
}

/** Plays speech as it is produced and knows, at every moment, how the mouth should look. */
class Speaker {
    private var track: AudioTrack? = null
    private var lips = LipSync(24_000)
    private val mouths = ArrayList<Mouth>()
    private var written = 0L

    @Volatile private var hop = 480

    fun open(sampleRate: Int, speed: Float = 1f) {
        close()
        lips = LipSync(sampleRate)
        synchronized(mouths) { mouths.clear() }
        hop = lips.hopSamples
        written = 0
        val bytes = max(AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), sampleRate * 4 / 4)
        track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(bytes).setTransferMode(AudioTrack.MODE_STREAM).build().apply {
                if (speed != 1f) playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
                play()
            }
    }

    /** Queues audio; waits while the buffer is full. Returns false when playback was closed. */
    fun write(pcm: FloatArray): Boolean {
        val t = track ?: return false
        val m = lips.feed(pcm)
        synchronized(mouths) { mouths += m }
        var o = 0
        while (o < pcm.size) {
            val n = t.write(pcm, o, min(pcm.size - o, 4096), AudioTrack.WRITE_BLOCKING)
            if (n <= 0) return false
            o += n
            written += n
        }
        return true
    }

    /** Waits until the last sound has been heard. */
    suspend fun finish() {
        val t = track ?: return
        val m = lips.finish()
        synchronized(mouths) { mouths += m }
        val end = written
        t.stop()
        var last = -1L
        var still = 0
        while (currentCoroutineContext().isActive) {
            val at = t.playbackHeadPosition.toLong() and 0xffffffffL
            if (at >= end || track == null) break
            // Some phones stop counting a little before the end.
            if (at == last && ++still > 12) break
            if (at != last) still = 0
            last = at
            delay(20)
        }
        close()
    }

    /** Seconds of speech already heard. */
    val playedSeconds: Float get() = track?.let { (it.playbackHeadPosition.toLong() and 0xffffffffL) / it.sampleRate.toFloat() } ?: 0f

    fun mouth(): Mouth {
        val t = track ?: return Mouth.CLOSED
        val i = ((t.playbackHeadPosition.toLong() and 0xffffffffL) / hop).toInt()
        return synchronized(mouths) { mouths.getOrNull(i) } ?: Mouth.CLOSED
    }

    fun close() {
        track?.let { t ->
            track = null
            runCatching { t.pause() }
            runCatching { t.flush() }
            t.release()
        }
        synchronized(mouths) { mouths.clear() }
    }
}

/** Small mono WAV files, readable by any player if the owner exports them. */
object Wav {
    fun write(file: File, pcm: FloatArray, rate: Int) {
        file.parentFile?.mkdirs()
        val b = ByteBuffer.allocate(44 + pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + pcm.size * 2).put("WAVEfmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(pcm.size * 2)
        for (v in pcm) b.putShort((v.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        file.writeBytes(b.array())
    }

    fun read(file: File): Sound = RandomAccessFile(file, "r").use { f ->
        val bytes = ByteArray(f.length().toInt()).also(f::readFully)
        val b = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val rate = b.getInt(24)
        var o = 12
        while (String(bytes, o, 4) != "data") o += 8 + b.getInt(o + 4)
        val n = min(b.getInt(o + 4), bytes.size - o - 8) / 2
        Sound(FloatArray(n) { b.getShort(o + 8 + it * 2) / 32768f }, rate)
    }
}
