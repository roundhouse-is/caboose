package app.caboose.scan

import android.content.Context
import android.content.Intent

/** Release builds ignore the scanner seed extras. */
object ScannerBuild {
    fun read(ctx: Context, intent: Intent): String? = null
}
