package app.caboose

import android.content.Context
import android.content.Intent
import app.caboose.agent.TripBuild
import app.caboose.audio.MicBuild
import app.caboose.computer.ComputerBuild
import app.caboose.data.Prefs
import app.caboose.drive.DriveBuild
import app.caboose.net.ServiceBuild
import app.caboose.scan.PictureLookMeasure
import app.caboose.speech.EarBuild

/**
 * The launch extras of debug builds that name where the app sends something, what it hears, or work on the person's own data. Any app and
 * any link can start the main page, so they count only at [DOOR], as do the seeds in [REPLACING]. The others only add or show invented data.
 */
object DoorBuild {
    /** The way in for adb alone, see the manifest of the debug builds. */
    const val DOOR = "app.caboose.DebugDoor"

    /** Seeds that put invented servers or keys in the place of the person's own. */
    private val REPLACING = listOf("seed_browser_approval", "seed_browser_private", "seed_calendars", "seed_connections", "seed_order", "seed_pages", "seed_parts",
        "seed_probe", "seed_screen_route", "seed_search", "seed_selfhelp", "seed_shop", "seed_slash", "seed_work")

    /** The system names what it has started, and not whoever asked for it. */
    fun open(intent: Intent?): Boolean = intent?.component?.className == DOOR

    /** Comes before every other reader of [intent]: at the main page it takes out what counts only at [DOOR]. */
    fun read(ctx: Context, intent: Intent) {
        // What an earlier start made up for the ear ends with the next one, at either entry.
        EarBuild.read(intent.takeIf(::open))
        if (!open(intent)) { REPLACING.forEach(intent::removeExtra); return }
        DriveBuild.read(ctx, intent)
        ServiceBuild.read(ctx, intent)
        ComputerBuild.read(ctx, intent)
        MicBuild.read(ctx, intent)
        TripBuild.times(intent)
        val url = intent.getStringExtra("rh_url"); val key = intent.getStringExtra("rh_key")
        if (!url.isNullOrBlank() && !key.isNullOrBlank()) Prefs.get(ctx).update { it.at(url, key).copy(onboarded = true) }
        intent.getStringExtra("picture_look_dir")?.takeIf { it.isNotBlank() }?.let { PictureLookMeasure.run(ctx, it) }
    }
}
