package app.caboose.net

import android.content.Context
import android.content.Intent

/** A release build talks to the real services and has no way to be pointed elsewhere. */
@Suppress("UNUSED_PARAMETER")
object ServiceBuild {
    const val base = ""
    const val listens = true
    fun attach(ctx: Context) {}
    fun read(ctx: Context, intent: Intent) {}
}
