package app.caboose.agent

import android.content.Context
import android.content.Intent

/** Release builds have no seed. */
object TripBuild {
    const val OUTSIDE = "outside"
    fun read(intent: Intent): Pair<String, String?>? = null
    fun apply(ctx: Context, mode: String, theme: String?): Long = 0L
}
