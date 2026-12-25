package app.lingo.speak.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import app.lingo.core.scenario.Bustle
import app.lingo.core.scenario.Noise
import app.lingo.core.scenario.Place
import app.lingo.core.scenario.SoundBook
import app.lingo.speak.diagnostics.BlackBox
import java.nio.ByteOrder
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.Executors
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.random.Random

/** Short and long recordings shipped with the app, see assets/places and LICENCAS.md. */
class Sounds(private val context: Context) {
    val book: SoundBook by lazy { SoundBook.parse(context.assets.open("places/places.json").bufferedReader().use { it.readText() }) }
    private val memory = object : LinkedHashMap<String, ShortArray>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, ShortArray>) = values.sumOf { it.size } > 14_000_000
    }

    /** The recording at [RATE], one channel; null when it cannot be read, and the scene goes on without it. */
    fun load(name: String): ShortArray? {
        synchronized(memory) { memory[name] }?.let { return it }
        // The decoder belongs to the system, which now and then takes it back in the middle of the work.
        return runCatching { decode("places/$name.ogg") }.recoverCatching { decode("places/$name.ogg") }.onFailure { BlackBox.note("som $name", it) }.getOrNull()?.also { synchronized(memory) { memory[name] = it } }
    }

    /** Any other recording of the app, for whoever keeps it. */
    fun read(path: String): ShortArray? = runCatching { decode(path) }.recoverCatching { decode(path) }.onFailure { BlackBox.note("som $path", it) }.getOrNull()

    fun take(kind: String, i: Int): ShortArray? = load("${kind}_$i")

    /** Only if it was loaded before: whoever is playing cannot stop to read a file. */
    fun ready(kind: String, i: Int): ShortArray? = synchronized(memory) { memory["${kind}_$i"] }

    @Synchronized
    private fun decode(path: String): ShortArray {
        val x = MediaExtractor()
        val codec: MediaCodec
        context.assets.openFd(path).use { x.setDataSource(it.fileDescriptor, it.startOffset, it.length) }
        val format = x.getTrackFormat(0)
        x.selectTrack(0)
        codec = MediaCodec.createDecoderByType(format.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            val out = ArrayList<ShortArray>()
            val info = MediaCodec.BufferInfo()
            var fed = false
            var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
            var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            var idle = 0
            while (idle < 200) {
                if (!fed) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val n = x.readSampleData(codec.getInputBuffer(i)!!, 0)
                        if (n < 0) {
                            codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                            fed = true
                        } else {
                            codec.queueInputBuffer(i, 0, n, x.sampleTime, 0)
                            x.advance()
                        }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                } else if (o >= 0) {
                    idle = 0
                    if (info.size > 0) {
                        val b = codec.getOutputBuffer(o)!!.order(ByteOrder.nativeOrder())
                        b.position(info.offset).limit(info.offset + info.size)
                        // The files hold nothing above 12 kHz, so every second sample of 48 kHz is enough.
                        val step = channels * max(1, rate / RATE)
                        val s = b.asShortBuffer()
                        out += ShortArray(s.remaining() / step) { s.get(s.position() + it * step) }
                    }
                    codec.releaseOutputBuffer(o, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                } else {
                    idle++
                }
            }
            val all = ShortArray(out.sumOf { it.size })
            var at = 0
            for (p in out) {
                p.copyInto(all, at)
                at += p.size
            }
            return all
        } finally {
            runCatching { codec.stop() }
            codec.release()
            x.release()
        }
    }

    companion object {
        const val RATE = 24_000
    }
}

/**
 * The world around the other person: a street, a school, a kitchen with a dog. It plays under the
 * voices and goes quiet while the learner speaks, because the microphone would hear it too. With
 * headphones it stays, and the learner has to speak in the middle of life.
 */
class Ambience(context: Context, private val sounds: Sounds) {
    private val manager = context.getSystemService(AudioManager::class.java)

    private class Layer(val pcm: ShortArray, val gain: Float, var at: Int)
    private class Voice(val pcm: ShortArray, val left: Float, val right: Float, var at: Int = 0)

    private val started = ConcurrentLinkedQueue<Voice>()
    private val loader = Executors.newSingleThreadExecutor { Thread(it, "sounds") }
    @Volatile private var thread: Thread? = null
    @Volatile private var target = 1f
    @Volatile private var loudness = 0f

    /** Begins to sound like [place]. Loading happens away from the caller, and the place fades in. */
    fun start(place: Place, noise: Noise) {
        stop()
        set(noise)
        val t = Thread({ runCatching { run(place) }.onFailure { BlackBox.note("som do lugar", it) } }, "ambience")
        target = 1f
        thread = t
        t.start()
    }

    /** How far below the voices the place stays. */
    fun set(noise: Noise) {
        loudness = noise.below?.let { gain(VOICE_DB - it - BED_DB) } ?: 0f
    }

    /** The learner is about to speak, or has finished. */
    fun hush(on: Boolean) {
        target = if (on && !hasHeadphones()) 0f else 1f
    }

    /** A sound that belongs to the scene itself, such as a level won in a game: always heard. */
    fun play(kind: String) {
        val now = thread ?: return
        later {
            val pcm = sounds.book.takes[kind]?.let { sounds.take(kind, Random.nextInt(it)) }
            val g = gain(SCENE_DB - EVENT_DB)
            if (pcm != null && thread === now) started += Voice(pcm, g, g)
        }
    }

    /** A sound that cannot be read is a pity, never the end of a call. */
    private fun later(work: () -> Unit) = loader.execute { runCatching(work).onFailure { BlackBox.note("sons", it) } }

    /** Reads the sounds of a scene before they are needed. */
    fun prepare(kinds: Collection<String>) = later { for (k in kinds) repeat(sounds.book.takes[k] ?: 0) { sounds.take(k, it) } }

    fun stop() {
        thread = null
        started.clear()
    }

    private fun hasHeadphones(): Boolean = manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in worn }

    private fun run(place: Place) {
        val me = Thread.currentThread()
        val recipe = sounds.book[place]
        val layers = recipe?.layers.orEmpty().mapNotNull { l -> sounds.load(l.sound)?.takeIf { it.size > 4 * FADE }?.let { Layer(it, gain(l.db), FADE + Random.nextInt(it.size - 3 * FADE)) } }
        val bustle = recipe?.let { Bustle(sounds.book, it) }
        recipe?.let { r -> prepare(r.events.map { it.sound }) }
        val bytes = max(AudioTrack.getMinBufferSize(Sounds.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT), BLOCK * 4 * 3)
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(Sounds.RATE).setChannelMask(AudioFormat.CHANNEL_OUT_STEREO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(bytes).setTransferMode(AudioTrack.MODE_STREAM).build()
        val left = FloatArray(BLOCK)
        val right = FloatArray(BLOCK)
        val out = ShortArray(BLOCK * 2)
        val live = ArrayList<Voice>()
        val scene = ArrayList<Voice>()
        var level = 0f
        var bed = 0f
        try {
            track.play()
            while (thread === me) {
                left.fill(0f)
                right.fill(0f)
                val bedTo = loudness
                for (l in layers) mix(l, left, right)
                bustle?.step(BLOCK / Sounds.RATE.toFloat())?.let { m ->
                    if (bedTo > 0f) sounds.ready(m.sound, m.take)?.let { p ->
                        val g = gain(m.db + BED_DB - EVENT_DB + EVENT_LIFT)
                        val a = (m.side + 1) / 4 * PI.toFloat()
                        live += Voice(p, g * cos(a) * 1.41f, g * sin(a) * 1.41f)
                    }
                }
                // Everything so far belongs to the place and follows its loudness.
                add(live, left, right)
                for (i in 0 until BLOCK) {
                    bed += (bedTo - bed) * 0.0008f
                    left[i] *= bed
                    right[i] *= bed
                }
                while (true) scene += started.poll() ?: break
                add(scene, left, right)
                val to = target
                // Fast to leave the floor to the learner, slow to come back.
                val step = (if (to < level) 1f / (0.10f * Sounds.RATE) else 1f / (0.45f * Sounds.RATE))
                for (i in 0 until BLOCK) {
                    level = if (level < to) min(to, level + step) else max(to, level - step)
                    out[i * 2] = soft(left[i] * level)
                    out[i * 2 + 1] = soft(right[i] * level)
                }
                if (track.write(out, 0, out.size, AudioTrack.WRITE_BLOCKING) <= 0) break
            }
            // A short goodbye instead of a click.
            for (k in 0 until 4) {
                for (i in out.indices) out[i] = (out[i] * 0.5f).toInt().toShort()
                track.write(out, 0, out.size, AudioTrack.WRITE_NON_BLOCKING)
            }
        } finally {
            runCatching { track.stop() }
            track.release()
        }
    }

    /** The two ears hear the same recording half a turn apart: it sounds wide and never like a loop. */
    private fun mix(l: Layer, left: FloatArray, right: FloatArray) {
        val n = l.pcm.size - 2 * FADE
        for (i in left.indices) {
            left[i] += read(l.pcm, (l.at + i) % n) * l.gain
            right[i] += read(l.pcm, (l.at + i + n / 2) % n) * l.gain
        }
        l.at = (l.at + left.size) % n
    }

    /** Position [i] of an endless recording: its last second melts into its first. */
    private fun read(p: ShortArray, i: Int): Float {
        val n = p.size - 2 * FADE
        val x = p[i + FADE] / 32768f
        if (i >= FADE) return x
        val a = i / FADE.toFloat() * PI.toFloat() / 2
        return x * sin(a) + p[n + FADE + i] / 32768f * cos(a)
    }

    private fun add(voices: MutableList<Voice>, left: FloatArray, right: FloatArray) {
        val i = voices.iterator()
        while (i.hasNext()) {
            val v = i.next()
            val n = min(left.size, v.pcm.size - v.at)
            for (k in 0 until n) {
                val x = v.pcm[v.at + k] / 32768f
                left[k] += x * v.left
                right[k] += x * v.right
            }
            v.at += n
            if (v.at >= v.pcm.size) i.remove()
        }
    }

    private fun soft(x: Float): Short = ((if (x > 0.7f) 0.7f + (x - 0.7f) * 0.3f else if (x < -0.7f) -0.7f + (x + 0.7f) * 0.3f else x).coerceIn(-1f, 1f) * 32767).toInt().toShort()
    private fun gain(db: Float) = 10f.pow(db / 20)

    private companion object {
        /** 40 ms. */
        const val BLOCK = 960
        const val FADE = Sounds.RATE

        /** Loudness of the voices, of the long recordings and of the short ones, as prepared in the laboratory. */
        const val VOICE_DB = -20f
        const val BED_DB = -26f
        const val EVENT_DB = -20f
        /** Something that happens stands out from what is always there. */
        const val EVENT_LIFT = 5f
        const val SCENE_DB = -25f

        val worn = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_HEARING_AID, 26, // 26: Bluetooth LE headset, Android 12
        )
    }
}
