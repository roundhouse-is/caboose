package app.caboose.computer

import android.content.Context
import android.content.Intent

/**
 * Debug builds can talk to a pretend computer, named by the launch extra `computer_door`: an address, or `pretend` for the one inside of the
 * app, see [PretendComputers]. It is kept, because work without a screen asks for it too.
 */
object ComputerBuild {
    /** The talks with the pretend program connect by a typed code. No page does. */
    const val TYPED_CODES = true
    private const val FILE = "computer_debug"
    @Volatile var door: String? = null
        private set(new) { field = new; pretend = new?.takeIf { it == "pretend" || it.startsWith("pretend:") }?.let { PretendComputers(it.substringAfter(':', "")) } }
    @Volatile var pretend: PretendComputers? = null
        private set

    fun attach(ctx: Context) { door = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("door", null) }

    /** Null at an address: the line there connects without a square. */
    val meeting: ComputerMeeting? get() = pretend
    val standIn: ComputerStandIn? get() = pretend?.takeUnless { it.withCamera }

    /** Null when the phone itself says whether it is on mobile data. */
    val mobile: Boolean? get() = pretend?.mobile
    /** What is free on this phone, in the place of the real number. */
    val free: Long? get() = pretend?.free

    /** The door is one computer, and [ComputerCatchUp] looks whether it is the right one. */
    fun line(id: ComputerId, key: String): ComputerLine? = pretend?.let { return it.line(id) } ?: door?.let { PlainLine(it).with(key) }

    /** A blank address switches the part off again. */
    fun read(ctx: Context, intent: Intent) {
        val given = intent.getStringExtra("computer_door") ?: return
        door = given.trim().trimEnd('/').ifEmpty { null }
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("door", door).apply()
    }
}
