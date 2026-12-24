package app.caboose.computer

import android.content.Context
import android.content.Intent

/** Debug builds can talk to a pretend computer, named by the launch extra `computer_door`. It is kept, because work without a screen asks for it too. */
object ComputerBuild {
    private const val FILE = "computer_debug"
    @Volatile var door: String? = null
        private set

    fun attach(ctx: Context) { door = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("door", null) }

    /** The door is one computer, and [ComputerCatchUp] looks whether it is the right one. */
    fun line(id: ComputerId, key: String): ComputerLine? = door?.let { PlainLine(it).with(key) }

    /** A blank address switches the part off again. */
    fun read(ctx: Context, intent: Intent) {
        val given = intent.getStringExtra("computer_door") ?: return
        door = given.trim().trimEnd('/').ifEmpty { null }
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("door", door).apply()
    }
}
