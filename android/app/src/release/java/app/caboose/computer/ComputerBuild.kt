package app.caboose.computer

import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Release builds talk to real computers over the encrypted line only. There is no debug door and
 * no pretend computer.
 */
@Suppress("UNUSED_PARAMETER")
object ComputerBuild {
    const val TYPED_CODES = false
    val door: String? get() = "line"
    /** Made once, because they follow the network from then on. */
    private val lines by lazy { RealLines(LineRules.model(Build.MANUFACTURER, Build.MODEL)) }
    val meeting: ComputerMeeting? get() = lines
    val real: RealLines? get() = lines
    val standIn: ComputerStandIn? get() = null
    /** Null when the phone itself says whether it is on mobile data. */
    val mobile: Boolean? get() = null
    val free: Long? get() = null
    val pickKey: PickKey? get() = null
    fun line(id: ComputerId, key: String): ComputerLine? = lines.line(id, key)
    fun attach(ctx: Context) { lines.follow(ctx) }
    fun read(ctx: Context, intent: Intent) {}
}
