package app.caboose.computer

import android.content.Context
import android.content.Intent

/** A release build knows no pretend computer and has no way to be given one. */
@Suppress("UNUSED_PARAMETER")
object ComputerBuild {
    val door: String? get() = null
    fun line(id: ComputerId, key: String): ComputerLine? = null
    fun attach(ctx: Context) {}
    fun read(ctx: Context, intent: Intent) {}
}
