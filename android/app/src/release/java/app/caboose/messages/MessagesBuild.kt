package app.caboose.messages

import android.content.Context

/** Release builds ignore the messages screenshot seed. */
object MessagesBuild {
    val fakeSummary: SummaryResult? = null
    fun seed(ctx: Context, mode: String, theme: String?): String? = null
}
