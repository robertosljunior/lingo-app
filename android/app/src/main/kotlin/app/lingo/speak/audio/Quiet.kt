package app.lingo.speak.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager

/**
 * Asks music and other apps to stop while somebody talks or studies, and tells when something more
 * important needs the sound, such as a real phone call.
 */
class Quiet(context: Context) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var request: AudioFocusRequest? = null

    @Synchronized
    fun ask(onLost: () -> Unit) {
        leave()
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost() }
            .build().also(manager::requestAudioFocus)
    }

    /** The music may come back. */
    @Synchronized
    fun leave() {
        request?.let(manager::abandonAudioFocusRequest)
        request = null
    }
}
