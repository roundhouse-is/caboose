package app.caboose

import android.content.Context
import android.content.Intent

/** A release build reads no launch extras. */
object DoorBuild {
    @Suppress("UNUSED_PARAMETER") fun open(intent: Intent?): Boolean = false
    @Suppress("UNUSED_PARAMETER") fun read(ctx: Context, intent: Intent) {}
}
