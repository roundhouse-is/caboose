package app.caboose.calendar

import android.content.Context
import android.content.Intent
import app.caboose.ui.ChatVm

/** Release builds have no lookup seed. */
object LookupBuild {
    @Suppress("UNUSED_PARAMETER") fun read(intent: Intent): String? = null
    @Suppress("UNUSED_PARAMETER") fun apply(ctx: Context, mode: String, open: ChatVm? = null): Pair<String, String> = "" to ""
}
