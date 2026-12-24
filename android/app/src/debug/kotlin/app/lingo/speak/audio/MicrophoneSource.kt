package app.lingo.speak.audio

import android.content.Context
import android.util.Log
import app.lingo.speak.speech.MIC_RATE
import java.io.File

/** Uses files/mic/{name}.wav (16 kHz mono), one per turn in alphabetical order, when that folder exists. */
fun microphone(context: Context): Microphone = File(context.filesDir, "mic").takeIf { it.isDirectory }?.let(::RecordedMicrophone) ?: PhoneMicrophone()

/** An emulator has no headphones: the file mic/headphones stands for them. */
fun pretendHeadphones(context: Context): Boolean = File(context.filesDir, "mic/headphones").exists()

/** Plays recordings into the app at real speed, so whole calls can be tested on an emulator. */
private class RecordedMicrophone(private val dir: File) : Microphone {
    private var pcm = FloatArray(0)
    private var at = 0
    private var due = 0L
    private var taken: File? = null

    override fun open() {
        val next = dir.listFiles { f -> f.name.endsWith(".wav") }.orEmpty().minByOrNull { it.name }
        Log.i("Lingo", "recorded microphone: ${next?.name ?: "silence"}")
        // Half a second of quiet first, as when somebody takes a breath.
        pcm = FloatArray(MIC_RATE / 2) + (next?.let { Wav.read(it).pcm } ?: FloatArray(0))
        taken = next?.let { n -> File(dir, n.name + ".used").also { n.renameTo(it) } }
        at = 0
        due = System.nanoTime()
    }

    override fun read(frame: FloatArray) {
        for (i in frame.indices) frame[i] = if (at < pcm.size) pcm[at++] else ((i * 7919) % 13 - 6) * 1e-5f
        due += frame.size * 1_000_000_000L / MIC_RATE
        val wait = (due - System.nanoTime()) / 1_000_000
        if (wait > 0) Thread.sleep(wait)
    }

    /** Whoever closed it before the first word has not used the recording. */
    override fun close() {
        if (at <= MIC_RATE * 3 / 5) taken?.let { it.renameTo(File(dir, it.name.removeSuffix(".used"))) }
        taken = null
    }
}
