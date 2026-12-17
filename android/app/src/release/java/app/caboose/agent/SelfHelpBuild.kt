package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.ui.ChatVm

/** Release builds ignore the self-help screenshot seed. */
object SelfHelpBuild {
    fun read(ctx: Context, intent: Intent, chat: ChatVm) {}
}
