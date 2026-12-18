package app.caboose.agent

import android.content.Context

/** Release builds ignore the probe screenshot seed. */
object ProbeBuild {
    fun apply(ctx: Context, mode: String, theme: String?) {}
}
