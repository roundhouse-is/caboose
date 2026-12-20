package app.caboose.contacts

import android.content.Context
import android.content.Intent
import app.caboose.ui.ChatVm

/** Release builds ignore the contacts screenshot seed. */
object ContactsBuild {
    fun prep(ctx: Context, intent: Intent): String? = null
    fun read(ctx: Context, intent: Intent, chat: ChatVm): String? = null
    fun ask(ctx: Context) {}
}
