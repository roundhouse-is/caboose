package app.caboose.browser

import android.content.Context
import app.caboose.ui.ChatVm

/** Release builds have no seed. */
object BrowserPrivateBuild {
    @Suppress("UNUSED_PARAMETER")
    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {}
}
