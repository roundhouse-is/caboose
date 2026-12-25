package app.caboose

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import androidx.test.core.app.ApplicationProvider
import app.caboose.agent.TripBuild
import app.caboose.audio.MicBuild
import app.caboose.computer.ComputerBuild
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.drive.DriveBuild
import app.caboose.drive.DriveHosts
import app.caboose.net.ServiceBuild
import app.caboose.speech.EarBuild
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Any app and any link can start the main page of a debug build, but only adb the entry where these extras count. */
@RunWith(RobolectricTestRunner::class)
@Config(application = android.app.Application::class)
class DoorBuildTest {
    private val ctx get() = ApplicationProvider.getApplicationContext<Context>()
    private val there = "http://192.0.2.9:80"
    private fun started(name: String?) = Intent().apply {
        name?.let { setClassName(ctx, it) }
        for (extra in listOf("rh_url", "drive_base", "svc_base", "computer_door", "travel_times", "ear_url")) putExtra(extra, there)
        putExtra("rh_key", "a key"); putExtra("mic_wav", "said.wav"); putExtra("system_ear_words", "Send it"); putExtra("svc_no_listener", true)
    }
    /** What of [started] has counted. */
    private fun changed() = buildMap {
        put("server", Prefs.get(ctx).value.servers.any { it.url.startsWith(there) }); put("onboarded", Prefs.get(ctx).value.onboarded)
        put("drive", DriveBuild.hosts(ctx) != DriveHosts.Google); put("services", ServiceBuild.base == there); put("listener", !ServiceBuild.listens)
        put("computer", ComputerBuild.door == there); put("travel", TripBuild.travel(ctx) == there)
        put("ear", EarBuild.active); put("words", EarBuild.fakeWords() != null); put("mic", MicBuild.open(16_000) != null)
    }.filterValues { it }.keys

    @Before fun keys() { TestKeyStore.install(); off() }
    @After fun off() {
        Prefs.get(ctx).update { Settings() }
        DoorBuild.read(ctx, Intent().setClassName(ctx, DoorBuild.DOOR).apply {
            for (extra in listOf("drive_base", "svc_base", "computer_door", "travel_times", "mic_wav")) putExtra(extra, "")
            putExtra("svc_no_listener", false)
        })
    }

    @Test fun onlyAdbChangesWhereTheAppSendsOrWhatItHears() {
        assertEquals(emptySet<String>(), changed())
        for (other in listOf(null, "app.caboose.MainActivity", "app.caboose.DebugDoorX")) {
            DoorBuild.read(ctx, started(other))
            assertEquals("$other", emptySet<String>(), changed()); assertFalse("$other", DoorBuild.open(started(other)))
        }
        DoorBuild.read(ctx, started(DoorBuild.DOOR)); assertTrue(DoorBuild.open(started(DoorBuild.DOOR)))
        assertEquals(setOf("server", "onboarded", "drive", "services", "listener", "computer", "travel", "ear", "words", "mic"), changed())
    }

    /** These put an invented list in the place of the person's servers or keys. Every other seed counts at both entries. */
    @Test fun onlyAdbStartsASeedThatReplacesServersOrKeys() {
        val replacing = setOf("seed_browser_approval", "seed_browser_private", "seed_calendars", "seed_connections", "seed_order", "seed_pages", "seed_parts",
            "seed_probe", "seed_screen_route", "seed_search", "seed_selfhelp", "seed_shop", "seed_slash", "seed_work")
        val adding = setOf("seed_actions", "seed_bill", "seed_trip", "seed_weather", "news_had")
        fun left(name: String?) = Intent().apply { name?.let { setClassName(ctx, it) }; (replacing + adding).forEach { putExtra(it, "demo") } }
            .also { DoorBuild.read(ctx, it) }.extras!!.keySet()
        for (other in listOf(null, "app.caboose.MainActivity")) assertEquals("$other", adding, left(other))
        assertEquals(replacing + adding, left(DoorBuild.DOOR))
    }

    /** An app that somebody installs cannot have this permission, and adb has it. */
    @Test fun theEntryIsForAdbAlone() {
        val door = ctx.packageManager.getActivityInfo(ComponentName(ctx, DoorBuild.DOOR), 0)
        assertEquals(android.Manifest.permission.DUMP, door.permission); assertEquals("app.caboose.MainActivity", door.targetActivity)
    }

    @Test fun theMainPageReadsNoneOfThemItself() {
        val page = File("src/main/java/app/caboose/MainActivity.kt").readText()
        for (word in listOf("rh_url", "rh_key", "picture_look_dir", "DriveBuild.read", "ServiceBuild.read", "ComputerBuild.read", "MicBuild.read", "EarBuild.read"))
            assertFalse("MainActivity names $word", word in page)
        assertTrue("DoorBuild.open(intent) && intent.getBooleanExtra(\"rh_compact\"" in page)
    }
}
