package app.caboose.agent

import android.content.Context
import android.content.Intent
import app.caboose.ui.ChatVm

/** Release builds ignore the health seed extras. */
object HealthBuild {
    fun read(ctx: Context, intent: Intent, chat: ChatVm): Boolean = false
}
