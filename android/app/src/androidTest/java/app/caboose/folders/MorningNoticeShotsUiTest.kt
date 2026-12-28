package app.caboose.folders

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.R
import app.caboose.data.Prefs
import app.caboose.work.Notif
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeFalse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.ZonedDateTime

/** The notice of the morning as the phone shows it: closed, open and on the lock screen, light and dark, normal and largest. A lock screen that hides
 *  needs a screen lock, which whoever runs this sets first: `adb shell locksettings set-pin 1234`. All data is invented. */
class MorningNoticeShotsUiTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val today = LocalDate.now()
    private val then = System.currentTimeMillis() - 9 * 86_400_000L

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }
    @Before fun up() {
        assumeTrue("the lock screen hides only with a screen lock", ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure)
        assumeFalse("no notice comes in the quiet hours", FolderRemind.asleep(ZonedDateTime.now()))
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        Notif.channels(ctx); clean()
    }
    @After fun down() {
        clean(); shell("cmd statusbar collapse"); unlock()
        shell("cmd uimode night no"); shell("settings put system font_scale 1.0"); shell("settings put secure lock_screen_allow_private_notifications 1")
    }
    private fun again() { nm.cancelAll(); ctx.getSharedPreferences("morning_said", Application.MODE_PRIVATE).edit().clear().commit() }
    private fun clean() = runBlocking { again(); Prefs.get(ctx).update { it.copy(lockOn = false) }; dao.clear() }

    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun shown(): String = (inst.uiAutomation.windows.map { it.root } + inst.uiAutomation.rootInActiveWindow).flatMap { nodes(it) }.mapNotNull { it.text }.joinToString("\n")
    private fun wait(what: String, there: () -> Boolean) {
        val end = System.currentTimeMillis() + 15_000
        while (!there()) { assertTrue("$what: ${shown()}", System.currentTimeMillis() < end); runCatching { inst.uiAutomation.waitForIdle(200, 1_000) } }
    }
    private fun unlock() {
        val guard = ctx.getSystemService(KeyguardManager::class.java)
        shell("input keyevent WAKEUP"); shell("wm dismiss-keyguard")
        if (guard.isKeyguardLocked) { wait("the PIN is asked") { shown().let { "Enter PIN" in it || "Emergency" in it } }; shell("input text 1234"); shell("input keyevent ENTER") }
        wait("unlocked") { !guard.isKeyguardLocked }
    }
    private fun shot(name: String) {
        runCatching { inst.uiAutomation.waitForIdle(700, 10_000) }
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private suspend fun folder(name: String, kind: String = "", entry: (Long, Long) -> FolderEntry) {
        val now = System.currentTimeMillis()
        val f = dao.insert(Folder(name = name, state = Folder.KEPT, kind = kind, createdAt = then, checkedAt = now, seenAt = now))
        val m = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = f, messageId = "<m$f@matter.example>", sender = "post@matter.example", senderName = name, subject = "Your matter", at = then,
            text = "We write to you.", place = FolderMail.IN, readAt = then, foundAt = then, filesAt = then))
        dao.insertEntries(listOf(entry(f, m).copy(quote = "We write to you.", source = FolderEntry.MAIL, sourceId = m, at = then)))
    }
    private suspend fun form() = folder("Garden") { f, _ -> FolderEntry(folderId = f, kind = "step", words = "Send the signed form", quote = "", who = "person", due = "$today") }
    private suspend fun bill(due: LocalDate) = folder("Your bills", Folder.BILLS) { f, _ ->
        val i = FolderBill.Info("Water works", "84.20", "EUR", "$due", how = "model")
        FolderEntry(folderId = f, kind = "step", label = FolderBill.PAY, words = FolderBill.pay(i), quote = "", who = "person", due = i.due, plan = FolderBill.write(i))
    }

    private fun look(name: String, title: String, buttons: List<String>) {
        fun say() { again(); runBlocking { dao.keptOnce().forEach { dao.setTold(it.id, "") }; FolderWatch.say(ctx, dao.keptOnce(), dao.keptOnce().map { it.id }.toSet()) } }
        for ((night, scale, tag) in listOf(Triple("no", "1.0", "light-normal"), Triple("yes", "2.0", "dark-largest"))) {
            // The shade draws its rows anew only for another text size, else they keep the ground of the look before.
            shell("cmd uimode night $night"); shell("settings put system font_scale 1.5"); wait("the look") { ctx.resources.configuration.fontScale == 1.5f }
            shell("settings put system font_scale $scale"); shell("settings put secure lock_screen_allow_private_notifications 0")
            unlock(); say()
            val n = nm.activeNotifications.map { it.notification }.single { it.flags and Notification.FLAG_GROUP_SUMMARY == 0 }
            assertEquals(title, "${n.extras.getCharSequence(Notification.EXTRA_TITLE)}"); assertEquals(buttons, n.actions.map { "${it.title}" })
            shell("cmd statusbar expand-notifications"); wait("the open notice") { "Later" in shown() }; shot("morning-$name-open-$tag")
            // Only the first notice of the shade is open, so another one above it closes this one.
            nm.notify("above", 1, Notification.Builder(ctx, Notif.CH_REMIND).setSmallIcon(R.drawable.ic_stat_caboose).setContentTitle("Another notice").setSortKey("a").build())
            wait("the closed notice") { "Another notice" in shown() }; shot("morning-$name-closed-$tag")
            nm.cancel("above", 1); shell("cmd statusbar collapse")
            shell("input keyevent SLEEP"); shell("input keyevent WAKEUP"); wait("Reminder") { "Unlock to read it" in shown() }
            assertFalse("the lock screen says it", title in shown()); shot("morning-$name-locked-$tag")
            shell("settings put secure lock_screen_allow_private_notifications 1"); wait("a phone set to show all") { title in shown() }; shot("morning-$name-lockedall-$tag")
        }
    }

    @Test fun oneThing() { runBlocking { form() }; look("one", "Send the signed form today", listOf("Done", "Later")) }
    @Test fun aBill() { runBlocking { bill(today) }; look("bill", "Water works, 84.20 EUR, due today", listOf("I paid it", "Later")) }
    @Test fun several() {
        runBlocking {
            form(); bill(today.plusDays(1))
            for (n in listOf("Laptop repair", "Flat on Elm Street", "Car claim", "Lost parcel")) folder(n) { f, _ -> FolderEntry(folderId = f, kind = "deadline", words = "They write back", quote = "", value = "${today.minusDays(3)}") }
        }
        look("several", "Send the signed form today", listOf("Later"))
    }
}
