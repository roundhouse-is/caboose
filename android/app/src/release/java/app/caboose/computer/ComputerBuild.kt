package app.caboose.computer

import android.content.Context
import android.content.Intent

/** A release build knows no pretend computer and has no way to be given one. */
@Suppress("UNUSED_PARAMETER")
object ComputerBuild {
    const val TYPED_CODES = false
    val door: String? get() = null
    val meeting: ComputerMeeting? get() = null
    val real: RealLines? get() = null
    val standIn: ComputerStandIn? get() = null
    /** Null when the phone itself says whether it is on mobile data. */
    val mobile: Boolean? get() = null
    val free: Long? get() = null
    val pickKey: PickKey? get() = null
    fun line(id: ComputerId, key: String): ComputerLine? = null
    fun attach(ctx: Context) {}
    fun read(ctx: Context, intent: Intent) {}
}
