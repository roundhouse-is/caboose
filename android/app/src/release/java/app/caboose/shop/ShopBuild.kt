package app.caboose.shop

import android.content.Context
import app.caboose.ui.ChatVm

/** Release builds have no shopping seed. */
object ShopBuild {
    suspend fun apply(ctx: Context, mode: String, theme: String?, chat: ChatVm): String = ""
}
