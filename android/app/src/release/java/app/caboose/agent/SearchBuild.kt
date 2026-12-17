package app.caboose.agent

import android.content.Context
import app.caboose.ui.ChatVm

/** Release builds ignore the web search screenshot seed. */
object SearchBuild {
    @Volatile var openDetail: String? = null
    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) { }
}
