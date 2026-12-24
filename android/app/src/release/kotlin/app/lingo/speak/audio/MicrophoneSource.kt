package app.lingo.speak.audio

import android.content.Context

@Suppress("UNUSED_PARAMETER")
fun microphone(context: Context): Microphone = PhoneMicrophone()

/** Only development builds pretend. */
fun pretendHeadphones(@Suppress("UNUSED_PARAMETER") context: Context): Boolean = false
