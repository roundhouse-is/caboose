package app.caboose.drive

import android.content.Context
import android.content.Intent

/** A release build talks to Google and has no way to be pointed elsewhere. */
object DriveBuild {
    fun hosts(@Suppress("UNUSED_PARAMETER") ctx: Context): DriveHosts = DriveHosts.Google
    @Suppress("UNUSED_PARAMETER") fun read(ctx: Context, intent: Intent) {}
}
