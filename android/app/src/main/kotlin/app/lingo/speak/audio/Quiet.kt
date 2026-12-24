package app.lingo.speak.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.core.content.ContextCompat

/**
 * Asks music and other apps to stop while somebody talks or studies, and tells when something more
 * important needs the sound, such as a real phone call, or when the headphones are pulled out: nobody
 * wants the talk to go on aloud in the bus. The newest one who asked has the sound: a word looked up in the
 * middle of a call may not take it away from the call when it is closed.
 */
class Quiet(private val context: Context) {
    /** Proof of having asked; worth nothing as soon as somebody else asks. */
    class Ticket internal constructor()

    private val manager = context.getSystemService(AudioManager::class.java)
    private var request: AudioFocusRequest? = null
    private var unplugged: BroadcastReceiver? = null
    private var newest: Ticket? = null

    @Synchronized
    fun ask(onLost: () -> Unit): Ticket {
        giveBack()
        request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setOnAudioFocusChangeListener { if (it == AudioManager.AUDIOFOCUS_LOSS || it == AudioManager.AUDIOFOCUS_LOSS_TRANSIENT) onLost() }
            .build().also(manager::requestAudioFocus)
        unplugged = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) = onLost()
        }.also { ContextCompat.registerReceiver(context, it, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED) }
        return Ticket().also { newest = it }
    }

    /** Whether nobody else has asked since. */
    @Synchronized
    fun holds(t: Ticket): Boolean = newest === t

    /** The others are heard in somebody's ears only, so the microphone hears nothing but the learner. */
    fun headphones(): Boolean = pretendHeadphones(context) || manager.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any { it.type in WORN }

    /** The music may come back, unless somebody else has the sound by now. */
    @Synchronized
    fun leave(t: Ticket) {
        if (newest === t) giveBack()
    }

    private fun giveBack() {
        newest = null
        request?.let(manager::abandonAudioFocusRequest)
        request = null
        unplugged?.let(context::unregisterReceiver)
        unplugged = null
    }

    private companion object {
        val WORN = setOf(
            AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, AudioDeviceInfo.TYPE_BLUETOOTH_SCO,
            AudioDeviceInfo.TYPE_BLE_HEADSET,
        )
    }
}
