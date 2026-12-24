package app.caboose.place

import android.Manifest
import android.app.Application
import android.app.NotificationManager
import android.location.Location
import android.location.LocationManager
import android.location.provider.ProviderProperties
import android.os.ParcelFileDescriptor
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.work.Notif
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.temporal.ChronoUnit

/** **Directions** in the notice of the shade, with Caboose not on the screen: the way is followed, and the maps app opens. All data is invented. */
class WayUiTest {
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext; private val dao = FolderDesk.dao(ctx)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }
    @Before fun up() {
        assumeTrue("the booking has to be of today", LocalTime.now() < LocalTime.of(23, 5))
        for (p in listOf(Manifest.permission.POST_NOTIFICATIONS, Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) inst.uiAutomation.grantRuntimePermission(ctx.packageName, p)
        shell("cmd location set-location-enabled true"); Notif.channels(ctx); clean(); LeaveDesk.lookup = { _, _ -> null }
        shell("appops set ${ctx.packageName} android:mock_location allow"); mocked.forEach { lm.addTestProvider(it, ProviderProperties.Builder().build()); lm.setTestProviderEnabled(it, true) }
        shell("input keyevent WAKEUP"); shell("wm dismiss-keyguard"); shell("input keyevent HOME")
    }
    @After fun down() { mocked.forEach { runCatching { lm.removeTestProvider(it) } }; clean(); shell("cmd statusbar collapse"); shell("input keyevent HOME") }
    private fun clean() = runBlocking { TripFollow.stop(ctx); nm.cancelAll(); for (f in listOf(AheadWatch.TAG, "leave")) ctx.getSharedPreferences(f, Application.MODE_PRIVATE).edit().clear().commit(); Prefs.get(ctx).update { it.copy(lockOn = false) }; dao.clear() }
    private fun wait(what: String, ms: Long = 15_000, there: () -> Boolean) { val end = System.currentTimeMillis() + ms; while (!there()) { assertTrue(what, System.currentTimeMillis() < end); runCatching { inst.uiAutomation.waitForIdle(200, 1_000) } } }
    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun find(s: String) = (inst.uiAutomation.windows.flatMap { nodes(it.root) } + nodes(inst.uiAutomation.rootInActiveWindow)).firstOrNull { it.text?.toString().equals(s, ignoreCase = true) }
    private suspend fun folder(kind: String, e: (Long) -> FolderEntry): Long { val f = dao.insert(Folder(name = "Selvhaven", state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, kind = kind)); dao.insertEntries(listOf(e(f))); return f }

    private fun title(s: String) = nm.activeNotifications.any { it.tag == null && s == it.notification.extras.getCharSequence("android.title")?.toString() }
    private fun said(s: String) = nm.activeNotifications.any { it.tag == null && s in it.notification.extras.getCharSequence("android.text")?.toString().orEmpty() }
    private val lm = ctx.getSystemService(LocationManager::class.java); private val mocked = listOf(LocationManager.NETWORK_PROVIDER, LocationManager.FUSED_PROVIDER)
    private fun network(lat: Double) = mocked.forEach { p ->
        lm.setTestProviderLocation(p, Location(p).apply { latitude = lat; longitude = 10.14; accuracy = 60f; time = System.currentTimeMillis(); elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos() })
    }

    @Test fun directionsInTheNoticeFollowsTheWay() {
        val at = ZonedDateTime.now().plusMinutes(50).truncatedTo(ChronoUnit.MINUTES).toLocalDateTime()
        runBlocking { folder(Folder.TRIP) { f -> FolderEntry(folderId = f, kind = Leg.KIND, words = "Rental car", value = "$at", quote = "x", source = FolderEntry.MAIL, sourceId = 0, at = 1, plan = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", lat = 54.32, lon = 10.14)).text) } }
        runBlocking { AheadWatch.run(ctx) }; wait("the notice stands") { nm.activeNotifications.any { it.tag == AheadWatch.TAG } }
        assertEquals("Caboose is not on the screen", false, LocationAccess.shown())
        shell("cmd statusbar expand-notifications"); wait("Directions is in the shade") { find("Directions") != null }
        var n = find("Directions"); while (n != null && !n.isClickable) n = n.parent
        n!!.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        wait("the way is followed") { TripFollow.trip.value != null && nm.activeNotifications.any { it.tag == null && "On the way to Kestrel Cars" == it.notification.extras.getCharSequence("android.title")?.toString() } }
        wait("the maps app is on the screen, and Caboose is not") { inst.uiAutomation.rootInActiveWindow?.packageName?.toString().let { it != null && it != ctx.packageName && it != "com.android.systemui" } }
        assertEquals("On the way", TripFollow.trip.value?.let { t -> assertTrue(t.quiet); nm.activeNotifications.first { it.tag == null && it.notification.publicVersion != null }.notification.publicVersion.extras.getCharSequence("android.title")?.toString() })
        // A position from the network now and then is enough, and the satellites stay off.
        network(54.40); wait("how far it is") { said("km to go in a straight line.") }
        val asked = shell("dumpsys location").lines().filter { "${ctx.packageName}/" in it && " Request[" in it && "registration" !in it }; assertTrue("$asked", asked.isNotEmpty() && asked.all { "BALANCED" in it && "@+2m" in it })
        wait("you are there", ms = 90_000) { network(54.3205); TripFollow.trip.value == null && title("You are close to Kestrel Cars") }
        assertTrue("the notice of the way is gone", !title("On the way to Kestrel Cars"))
        assertEquals("nothing is marked", 1, runBlocking { dao.keptOnce().flatMap { dao.entriesOnce(it.id) }.size })
    }
}
