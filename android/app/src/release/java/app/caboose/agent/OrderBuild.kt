package app.caboose.agent

import android.content.Context
import app.caboose.ui.ChatVm

/** Release builds have no seed. */
object OrderBuild {
    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {}
}
