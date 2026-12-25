package app.lingo.speak.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRouting
import android.media.AudioTimestamp
import android.media.AudioTrack
import android.media.PlaybackParams
import app.lingo.core.talk.LipSync
import app.lingo.core.talk.LipTrack
import app.lingo.core.talk.Loudspeaker
import app.lingo.core.talk.Mouth
import app.lingo.core.talk.OutputClock
import app.lingo.core.talk.Player
import app.lingo.core.talk.SpeakingUp
import app.lingo.core.talk.Spread
import app.lingo.core.talk.Stamp
import app.lingo.core.talk.TurnDetector
import app.lingo.core.talk.Ways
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
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** What the microphone hears right now, for the drawing on the screen. */
data class Hearing(val level: Float, val speaking: Boolean, val quietMs: Int)

/** Everything recorded until a silence in the middle of an answer, which may turn out to be its end. */
class Pause(/** As in [TurnDetector.pause]. */ val number: Int, val pcm: FloatArray, private val end: Int) {
    /** What the whole answer would be if nothing followed, sample by sample. */
    val answer: FloatArray get() = pcm.copyOf(end)
}

/** Tells a voice from everything else, 32 ms at a time. */
interface VoiceMeter {
    fun reset()

    /** 0..1, how surely there is a voice in [frame]. */
    fun of(frame: FloatArray): Float
    fun close()
}

private class Silero(context: Context) : VoiceMeter {
    private val vad = Vad(
        context.assets,
        VadModelConfig(sileroVadModelConfig = SileroVadModelConfig(model = "silero_vad.int8.onnx", threshold = 0.5f, windowSize = Listener.WINDOW), sampleRate = MIC_RATE, numThreads = 1),
    )

    override fun reset() = vad.reset()
    override fun of(frame: FloatArray) = vad.compute(frame)
    override fun close() = vad.release()
}

/** Records one answer: starts by itself when a voice begins and ends when the learner is done. */
class Listener(private val voice: VoiceMeter, private val microphone: () -> Microphone) {
    constructor(context: Context) : this(Silero(context), { microphone(context) })

    internal class Frame(val pcm: FloatArray, val voice: Float)

    /**
     * A microphone that is open while others talk. It belongs to whoever asked for it, who closes it when nobody needs it any
     * more; [listen] can go on with it, and then not even the first word of the learner is lost.
     */
    inner class Ear internal constructor() {
        internal val mic = microphone()
        internal val frames = ArrayDeque<Frame>()
        @Volatile private var over = false

        /** Listens until [handOver]. [onVoice] is told once, when the learner speaks up. */
        suspend fun watch(onVoice: () -> Unit) = withContext(Dispatchers.IO) {
            val up = SpeakingUp()
            var heard = false
            voice.reset()
            mic.open()
            val room = FloatArray(WINDOW)
            while (!over) {
                currentCoroutineContext().ensureActive()
                mic.read(room)
                val f = Frame(room.copyOf(), voice.of(room))
                frames.addLast(f)
                if (heard) continue
                while (frames.size > PRE_ROLL + SpeakingUp.FRAMES) frames.removeFirst()
                if (up.feed(f.voice)) {
                    heard = true
                    onVoice()
                }
            }
            // An "mm-hm" while the others talked is no answer. Somebody who has just begun is in the middle of one.
            if (!heard && frames.takeLast(4).none { it.voice >= 0.5f }) frames.clear()
        }

        /** The others have stopped: [watch] ends, and the microphone stays open. */
        fun handOver() {
            over = true
        }

        /** Not while [watch] is still going on. Closing twice does no harm. */
        fun close() = mic.close()
    }

    fun ear() = Ear()

    /**
     * Returns the answer with a little silence around it, or null when nobody spoke for [giveUpMs].
     * [finishNow] lets the learner end the turn with a tap. [onPause] is told once about every longer silence and may not
     * take long: the microphone does not wait.
     *
     * @param ear what was heard already while the others talked, and its open microphone
     */
    suspend fun listen(turn: TurnDetector, giveUpMs: Int, finishNow: () -> Boolean, onPause: (Pause) -> Unit = {}, ear: Ear? = null, onHear: (Hearing) -> Unit): FloatArray? = withContext(Dispatchers.IO) {
        val mic = ear?.mic ?: microphone()
        val early = ear?.frames
        if (ear == null) voice.reset()
        val kept = ArrayDeque<FloatArray>()
        var spoke = false
        var waited = 0
        // What remains when the silence at the end is cut.
        fun kept() = max(0, kept.size - max(0, turn.quietMs * MIC_RATE / 1000 / WINDOW - POST_ROLL))
        fun sound(frames: Int) = FloatArray(frames * WINDOW).also { out -> for (i in 0 until frames) kept[i].copyInto(out, i * WINDOW) }
        try {
            if (ear == null) mic.open()
            val room = FloatArray(WINDOW)
            while (true) {
                currentCoroutineContext().ensureActive()
                val before = early?.removeFirstOrNull()
                if (before == null) mic.read(room)
                val frame = before?.pcm ?: room.copyOf()
                val state = turn.feed(before?.voice ?: voice.of(frame))
                onHear(Hearing(min(1f, LipSync.loudness(frame) * 9), state == TurnDetector.State.SPEAKING, turn.quietMs))
                kept.addLast(frame)
                if (state == TurnDetector.State.WAITING) {
                    // Keep the half second before the voice: the first sound of a word is quiet.
                    while (kept.size > PRE_ROLL) kept.removeFirst()
                    waited += WINDOW * 1000 / MIC_RATE
                    if (waited >= giveUpMs) return@withContext null
                } else {
                    spoke = true
                }
                if (turn.asks) onPause(Pause(turn.pause, sound(kept.size), kept() * WINDOW))
                if (state == TurnDetector.State.ENDED || spoke && finishNow()) break
                if (!spoke && finishNow()) return@withContext null
            }
        } finally {
            mic.close()
        }
        sound(kept())
    }

    fun close() = voice.close()

    internal companion object {
        const val WINDOW = 512
        private const val PRE_ROLL = 14
        private const val POST_ROLL = 8
    }
}

/**
 * Plays speech as it is produced and knows, at every moment, how the mouth should look. The learner
 * may interrupt at any instant, from another thread than the one that writes: a track that was just
 * closed plays nothing and says so, instead of taking the app down.
 */
class Speaker : Loudspeaker {
    @Volatile private var track: AudioTrack? = null
    private var reader = LipSync(24_000)
    private var written = 0L

    /** The sound that was opened last: its mouths, and which of its samples is heard. Read by whoever draws and by whoever keeps the time. */
    private class Playing(val track: AudioTrack, val lips: LipTrack, val clock: OutputClock, val rate: Int, val pace: Float, /** Milliseconds of sound before it. */ val before: Double) : Player, AudioRouting.OnRoutingChangedListener {
        private val stamp = AudioTimestamp()
        @Volatile var queued = 0L

        /** When somebody cut it off: from then on nothing more of it is heard. */
        @Volatile var cut = 0L

        /** Samples the player has taken; none once the track is closed. */
        override val taken: Long
            get() = try {
                track.playbackHeadPosition.toLong() and 0xffffffffL
            } catch (_: IllegalStateException) {
                0
            }

        override fun stamp(): Stamp? = if (runCatching { track.getTimestamp(stamp) }.getOrDefault(false)) Stamp(stamp.framePosition, stamp.nanoTime) else null

        /** Headphones were put on or taken off. The first answer only says where the sound goes. */
        override fun onRoutingChanged(router: AudioRouting) {
            val to = runCatching { router.routedDevice?.type }.getOrNull() ?: return
            output = to
            clock.moved(to, System.nanoTime())
        }

        fun ms(samples: Double) = samples * 1000 / (rate * pace)
    }

    @Volatile private var playing: Playing? = null

    fun open(sampleRate: Int, speed: Float = 1f) {
        close()
        reader = LipSync(sampleRate)
        written = 0
        val bytes = max(AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT), sampleRate / 4 * 4)
        val t = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(sampleRate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).setEncoding(AudioFormat.ENCODING_PCM_FLOAT).build())
            .setBufferSizeInBytes(bytes).setTransferMode(AudioTrack.MODE_STREAM).build()
        moved = moves
        val p = Playing(t, LipTrack(reader.hopSamples), OutputClock(sampleRate, speed, ways, output) { lips.add(abs(it).roundToInt()) }, sampleRate, speed, given)
        playing = p
        if (speed != 1f) t.playbackParams = PlaybackParams().setSpeed(speed).setPitch(1f)
        runCatching { t.addOnRoutingChangedListener(p, null) }
        t.play()
        track = t
    }

    /** Seconds already queued and not taken by the player yet. */
    fun left(): Float = playing?.takeIf { it.track === track }?.let { (it.queued - it.taken).coerceAtLeast(0) / (it.rate * it.pace) } ?: 0f

    /** Queues audio; waits while the buffer is full. Returns false when playback was closed. */
    fun write(pcm: FloatArray): Boolean {
        val t = track ?: return false
        playing?.let {
            it.queued += pcm.size
            it.lips.add(reader.feed(pcm))
        }
        var o = 0
        while (o < pcm.size) {
            val n = try {
                t.write(pcm, o, min(pcm.size - o, 4096), AudioTrack.WRITE_BLOCKING)
            } catch (_: IllegalStateException) {
                return false
            }
            if (n <= 0) return false
            o += n
            written += n
        }
        return true
    }

    /** Waits until the player has taken the last sound. */
    suspend fun finish() {
        val t = track ?: return
        val p = playing ?: return
        p.lips.add(reader.finish())
        val end = written
        var last = -1L
        var still = 0
        if (runCatching { t.stop() }.isSuccess) {
            while (currentCoroutineContext().isActive && track === t) {
                val at = p.taken
                if (at >= end) break
                // Some phones stop counting a little before the end.
                if (at == last && ++still > 12) break
                if (at != last) still = 0
                last = at
                delay(20)
            }
        }
        // Somebody may have opened the next sentence in the meantime.
        if (track === t) release()
    }

    /** Which sample leaves the loudspeaker now, see [OutputClock]. After [finish] the last ones are still on their way. */
    private fun Playing.now(): Double = clock.at(if (cut != 0L) cut else System.nanoTime(), queued, takeIf { track === this@Speaker.track })

    /** How the mouth looks at this moment, by the sound that has left the loudspeaker. */
    fun mouth(): Mouth = playing?.takeIf { it.track === track }?.let { it.lips.at(it.now()) } ?: Mouth.CLOSED

    override val given: Double get() = playing?.let { it.before + it.ms(it.queued.toDouble()) } ?: 0.0
    override val heard: Double get() = playing?.let { it.before + it.ms(it.now()) } ?: 0.0
    override val delay: Double get() = ways[output] * 1000.0
    override val sure: Boolean get() = playing?.clock?.sure == true
    override val lips = Spread()

    /** Changes of the output in the middle of the sounds before this one. */
    private var moved = 0
    override val moves: Int get() = moved + (playing?.clock?.moves ?: 0)

    /** Cuts off whatever is playing. */
    fun close() {
        if (track != null) playing?.cut = System.nanoTime()
        release()
    }

    private fun release() {
        val t = synchronized(this) { track.also { track = null } }
        if (t != null) {
            runCatching { t.pause() }
            runCatching { t.flush() }
            t.release()
        }
    }

    private companion object {
        /** How long the sound is on its way on each kind of output, and the kind it took last: the same for everybody on this phone. */
        val ways = Ways()
        @Volatile var output = 0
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
