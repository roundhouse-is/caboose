package app.caboose.bills

import android.content.Context
import app.caboose.ui.ChatVm

/** Release builds have no test bill. */
object BillBuild {
    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {}
}
