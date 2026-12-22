package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.ui.ChatVm

/** Release builds ignore the same-sign screenshot seed. */
object SlashBuild {
    fun read(ctx: Context, intent: Intent, chat: ChatVm) {}
}
