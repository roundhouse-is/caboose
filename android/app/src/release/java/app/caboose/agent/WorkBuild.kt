package app.caboose.agent

import android.content.Context
import android.content.Intent

/** Release builds have no seed. */
object WorkBuild {
    fun stop() {}
    fun read(intent: Intent): Pair<String, String?>? = null
    fun apply(ctx: Context, mode: String, theme: String?): Pair<Long, String> = 0L to ""
}
