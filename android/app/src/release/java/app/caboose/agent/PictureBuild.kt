package app.caboose.agent

import android.content.Context
import android.content.Intent

/** Release builds have no seed. */
object PictureBuild {
    fun read(intent: Intent): Pair<String, String?>? = null
    fun apply(ctx: Context, mode: String, theme: String?): Pair<Long, Long> = 0L to 0L
}
