package app.caboose.drive

import android.content.Context
import android.content.Intent

/** Debug builds can use a stand-in for Google, named by the launch extra `drive_base`. It is kept, because the backup job also starts without the app. */
object DriveBuild {
    private const val FILE = "drive_debug"
    fun hosts(ctx: Context): DriveHosts = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString("base", "").orEmpty().ifBlank { null }
        ?.let { DriveHosts("$it/auth", "$it/token", "$it/drive/v3", "$it/upload/drive/v3") } ?: DriveHosts.Google

    fun read(ctx: Context, intent: Intent) {
        intent.getStringExtra("drive_base")?.let { ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString("base", it.trimEnd('/')).apply() }
    }
}
