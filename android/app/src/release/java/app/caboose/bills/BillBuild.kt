package app.caboose.bills

import android.content.Context
import app.caboose.ui.ChatVm

/** Release builds have no test bill. */
object BillBuild {
    fun folder(ctx: Context, theme: String?, changed: Boolean = false): Long = 0
    fun yoursFolder(ctx: Context, theme: String?, medical: Boolean = false, join: Boolean = false, subs: Boolean = false, paidMode: Boolean = false): Long = 0
    fun mailFolder(ctx: Context, mode: String, theme: String?): Long = 0
    fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm) {}
}
