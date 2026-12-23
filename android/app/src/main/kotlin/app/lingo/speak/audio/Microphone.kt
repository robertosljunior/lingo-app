package app.lingo.speak.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import app.lingo.speak.speech.MIC_RATE
import kotlin.math.max

/** Where speech comes from. Development builds can swap it for recordings (see src/debug). */
interface Microphone {
    fun open()

    /** Fills [frame] completely, waiting for the sound to happen. */
    fun read(frame: FloatArray)
    fun close()
}

/**
 * The raw microphone, without the phone's noise tricks: they distort the very sounds that have to
 * be judged.
 */
class PhoneMicrophone : Microphone {
    private var record: AudioRecord? = null

    @SuppressLint("MissingPermission")
    override fun open() {
        val size = max(AudioRecord.getMinBufferSize(MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT), MIC_RATE)
        val r = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, MIC_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, size)
        check(r.state == AudioRecord.STATE_INITIALIZED) { "microphone unavailable" }
        record = r
        r.startRecording()
    }

    override fun read(frame: FloatArray) {
        val r = record ?: error("microphone closed")
        var n = 0
        while (n < frame.size) {
            val got = r.read(frame, n, frame.size - n, AudioRecord.READ_BLOCKING)
            check(got > 0) { "microphone stopped ($got)" }
            n += got
        }
    }

    override fun close() {
        val r = record ?: return
        record = null
        if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) r.stop()
        r.release()
    }
}
