package app.caboose.computer

import android.content.Context
import android.content.Intent
import android.os.Build

/**
 * Debug builds can talk to a computer, named by the launch extra `computer_door`: `line` for real ones, the address of a pretend one, or
 * `pretend` for those inside of the app, see [PretendComputers]. It is kept, because work without a screen asks for it too.
 */
object ComputerBuild {
    /** The talks with the pretend program connect by a typed code. No page does. */
    const val TYPED_CODES = true
    private const val FILE = "computer_debug"
    @Volatile var door: String? = null
        private set(new) { field = new; pretend = new?.takeIf { it == "pretend" || it.startsWith("pretend:") }?.let { PretendComputers(it.substringAfter(':', "")) } }
    /** Made once, because they follow the network from then on. */
    private val lines by lazy { RealLines(LineRules.model(Build.MANUFACTURER, Build.MODEL)) }
    /** The lines to real computers. */
    val real: RealLines? get() = if (door == "line") lines else null
    @Volatile var pretend: PretendComputers? = null
        private set

    fun attach(ctx: Context) { door = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("door", null); real?.follow(ctx) }

    /** Null at an address: the line there connects without a square. */
    val meeting: ComputerMeeting? get() = pretend ?: real
    val standIn: ComputerStandIn? get() = pretend?.takeUnless { it.withCamera } ?: square?.takeIf { real != null }
    /** The code of a real computer, for a phone without a camera that could see it. Only as long as the app runs. */
    @Volatile private var square: Square? = null
    private class Square(override val code: String) : ComputerStandIn { override val noCamera = false; override fun yes() {} }

    /** Null when the phone itself says whether it is on mobile data. */
    val mobile: Boolean? get() = pretend?.mobile
    /** What is free on this phone, in the place of the real number. */
    val free: Long? get() = pretend?.free
    /** In the place of the one that asks for face, finger or PIN, which an emulator has not. */
    val pickKey: PickKey? get() = pretend

    /** The door is one computer, and [ComputerCatchUp] looks whether it is the right one. */
    fun line(id: ComputerId, key: String): ComputerLine? = pretend?.let { return it.line(id) } ?: real?.let { return it.line(id, key) } ?: door?.let { PlainLine(it).with(key) }

    fun read(ctx: Context, intent: Intent) = given(ctx, intent.getStringExtra("computer_door"), intent.getStringExtra("computer_code"))
    /** What is null stays as it is, and a blank address switches the part off again. */
    fun given(ctx: Context, address: String?, code: String? = null) {
        code?.let { square = it.ifBlank { null }?.let(::Square) }
        door = (address ?: return).trim().trimEnd('/').ifEmpty { null }
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("door", door).apply()
        real?.follow(ctx)
    }
}
