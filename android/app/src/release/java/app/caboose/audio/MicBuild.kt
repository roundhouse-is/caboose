package app.caboose.audio

import android.content.Context
import android.content.Intent

/** A release build hears the microphone and nothing else. */
@Suppress("UNUSED_PARAMETER")
object MicBuild {
    fun open(rate: Int): MicIn? = null
    fun read(ctx: Context, intent: Intent) {}
}
