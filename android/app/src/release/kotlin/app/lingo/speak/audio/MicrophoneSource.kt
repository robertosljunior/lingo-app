package app.lingo.speak.audio

import android.content.Context

@Suppress("UNUSED_PARAMETER")
fun microphone(context: Context): Microphone = PhoneMicrophone()
