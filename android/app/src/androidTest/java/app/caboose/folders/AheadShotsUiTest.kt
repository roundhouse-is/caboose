package app.caboose.folders

import android.Manifest
import android.app.Application
import android.app.KeyguardManager
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Color
import android.os.ParcelFileDescriptor
import android.view.accessibility.AccessibilityNodeInfo
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.Prefs
import app.caboose.work.Notif
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** The two notices as the phone shows them, in the shade and on the lock screen, light and dark, normal and largest. A lock screen that hides
 *  needs a screen lock, which whoever runs this sets first: `adb shell locksettings set-pin 1234`. All data is invented. */
class AheadShotsUiTest {
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val zone = ZoneId.systemDefault()
    /** Days ahead, so that the clock of the phone never says that a notice is over. */
    private val day = LocalDate.now().plusDays(2)

    private fun shell(cmd: String) = ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(cmd)).use { it.readBytes().decodeToString() }
    @Before fun up() {
        inst.uiAutomation.grantRuntimePermission(ctx.packageName, Manifest.permission.POST_NOTIFICATIONS)
        Notif.channels(ctx); clean(); LeaveDesk.lookup = { _, _ -> null }
    }
    @After fun down() {
        clean(); shell("cmd statusbar collapse"); unlock()
        shell("cmd uimode night no"); shell("settings put system font_scale 1.0"); shell("settings put secure lock_screen_allow_private_notifications 1")
    }
    private fun clean() = runBlocking {
        ctx.getSystemService(NotificationManager::class.java).cancelAll(); ctx.getSharedPreferences(AheadWatch.TAG, Application.MODE_PRIVATE).edit().clear().commit(); ctx.getSharedPreferences("leave", Application.MODE_PRIVATE).edit().clear().commit()
        Prefs.get(ctx).update { it.copy(lockOn = false) }; dao.clear()
    }

    private fun texts(n: AccessibilityNodeInfo?): List<String> = if (n == null) emptyList() else listOfNotNull(n.text?.toString()) + (0 until n.childCount).flatMap { texts(n.getChild(it)) }
    private fun shown(): String = inst.uiAutomation.windows.flatMap { texts(it.root) }.joinToString("\n") + texts(inst.uiAutomation.rootInActiveWindow).joinToString("\n")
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

    private suspend fun trip() {
        val ms = System.currentTimeMillis() - 864_000_000L
        val f = dao.insert(Folder(name = "Selvhaven in March", state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = Folder.TRIP))
        val m = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 1, messageId = "<m1@trip.example>", sender = "bookings@kestrel-cars.example", senderName = "Kestrel Cars", subject = "Booking", at = ms,
            text = "Your booking KC-7719.", place = FolderMail.IN, readAt = ms))
        fun plan(words: String, value: String, leg: Leg) = FolderEntry(folderId = f, kind = Leg.KIND, words = words, value = value, quote = words, source = FolderEntry.MAIL, sourceId = m, at = ms, plan = leg.text)
        dao.insertEntries(listOf(
            plan("Rental car", "${day}T11:30", Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven", phone = "+49 30 5550 7788"), end = "${day.plusDays(4)}T17:00")),
            plan("Hotel", "${day}T15:00", Leg(type = Leg.STAY, name = "Casa Azulina", booking = "ST-4410", from = Spot("Casa Azulina", address = "1 Quay Lane, Selvhaven"), end = "${day.plusDays(4)}T11:00")),
        ))
    }
    private suspend fun health() {
        val ms = System.currentTimeMillis() - 864_000_000L
        val f = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = Folder.HEALTH))
        val m = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 1, messageId = "<m2@clinic.example>", sender = "clinic@lindenhof.example", senderName = "Lindenhof practice", subject = "Appointment", at = ms,
            text = "Your appointment.", place = FolderMail.IN, readAt = ms))
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = "appointment", words = "Blood test with Dr. Linde", value = "${day}T09:20", quote = "x", source = FolderEntry.MAIL, sourceId = m, at = ms)))
    }
    private fun at(d: LocalDate, t: String): ZonedDateTime = LocalDateTime.parse("${d}T$t").atZone(zone)

    /** [open] is what only an unlocked phone shows, [shut] what stands there while it is locked. */
    private fun look(name: String, now: ZonedDateTime, open: String, shut: String) {
        for ((night, scale, tag) in listOf(Triple("no", "1.0", "light-normal"), Triple("yes", "1.0", "dark-normal"), Triple("no", "2.0", "light-largest"), Triple("yes", "2.0", "dark-largest"))) {
            // The shade draws its rows anew only for another text size, else they keep the ground of the look before.
            shell("cmd uimode night $night"); shell("settings put system font_scale 1.5"); wait("the look") { ctx.resources.configuration.fontScale == 1.5f }
            shell("settings put system font_scale $scale"); shell("settings put secure lock_screen_allow_private_notifications 0")
            unlock()
            val nm = ctx.getSystemService(NotificationManager::class.java); nm.cancelAll()
            shell("cmd statusbar expand-notifications")
            // The app looks at a changed folder by the clock of the phone, for which it is too early, and takes the notice away. Then it comes again.
            wait(open) {
                if (nm.activeNotifications.none { it.tag == AheadWatch.TAG }) { ctx.getSharedPreferences(AheadWatch.TAG, Application.MODE_PRIVATE).edit().clear().commit(); runBlocking { AheadWatch.run(ctx, now = now) } }
                open in shown()
            }
            shot("notice-$name-unlocked-$tag"); shell("cmd statusbar collapse")
            shell("input keyevent SLEEP"); shell("input keyevent WAKEUP"); wait(shut) { shut in shown() }
            assertFalse("the lock screen shows $open", open in shown())
            shot("notice-$name-locked-$tag")
        }
    }
    @Before fun locks() = assumeTrue("the lock screen hides only with a screen lock", ctx.getSystemService(KeyguardManager::class.java).isDeviceSecure)

    @Test fun theEveningBefore() { runBlocking { trip() }; look("evening", at(day.minusDays(1), "18:00"), "4 Harbour Road", "Unlock to see where") }
    @Test fun theTimeToGo() { runBlocking { trip() }; look("go", at(day, "10:30"), "KC-7719", "Unlock to see where") }
    /** A train with a ticket whose code is kept: **Show ticket** in place of **Directions**. */
    @Test fun theTimeToShowTheTicket() {
        runBlocking {
            val ms = System.currentTimeMillis() - 864_000_000L; val m = MultiFormatWriter().encode("INVENTED-CODE-4471", BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4))
            val b = Bitmap.createBitmap(m.width * 12, m.height * 12, Bitmap.Config.ARGB_8888); for (y in 0 until b.height) for (x in 0 until b.width) b.setPixel(x, y, if (m[x / 12, y / 12]) Color.BLACK else Color.WHITE)
            val png = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            val f = dao.insert(Folder(name = "Trip to Nordhafen", state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = Folder.TRIP))
            val row = FolderFile(folderId = f, mailId = 0, name = "ticket.png", mime = "image/png", size = png.size.toLong()).let { it.copy(id = dao.insertFile(it)) }
            FolderFiles.file(ctx, row).apply { parentFile!!.mkdirs(); writeBytes(png) }; assertTrue(TravelCodeStore.scan(ctx, row).size == 1)
            val paper = dao.insertMail(FolderPapers.added(f, FolderMail.SHARED, "ticket.png", ms, "Ticket").copy(file = row.id, readAt = ms, filesAt = ms))
            dao.insertEntries(listOf(FolderEntry(folderId = f, kind = Leg.KIND, words = "Train to Nordhafen", value = "${day}T13:14", quote = "13:14", source = FolderEntry.MAIL, sourceId = paper, at = ms,
                plan = Leg(Leg.TRAIN, "ICE 9903", "", "700100200300", Spot("Ammerfeld Hbf", address = "Bahnhofsplatz 1, Ammerfeld"), Spot("Nordhafen Hbf"), "${day}T17:52").text)))
        }
        look("ticket", at(day, "12:44"), "Show ticket", "Unlock to see where")
    }
    /** When to leave, from the hotel of the night before, and the same for a doctor. */
    @Test fun theTimeToLeave() {
        runBlocking { trip(); known("4 Harbour Road, 7410 Selvhaven" to (54.32 to 10.14)); stay() }
        look("leave", at(day, "10:30"), "Leave by 11:00", "Unlock to see where")
    }
    @Test fun theTimeToLeaveForADoctor() {
        runBlocking { stay(); health(); val f = dao.keptOnce().single { it.kind == Folder.HEALTH }.id; dao.updateEntries(dao.entriesOnce(f).map { it.copy(place = """{"at":"Praxis Linde","address":"7 Elm Street, Selvhaven","lat":54.325,"lon":10.16}""") }) }
        look("leave-health", at(day, "08:20"), "Leave by 08:50", "Unlock to see more")
    }
    /** The evening asks: which of two times is right, and at what time something is. */
    @Test fun theQuestionOfTwoTimes() { runBlocking { asks(two = true) }; look("ask", at(day.minusDays(1), "18:00"), "Which time is right?", "Unlock to see where") }
    @Test fun theQuestionForATime() { runBlocking { asks(two = false) }; look("asktime", at(day.minusDays(1), "18:00"), "At what time is it?", "Unlock to see where") }
    /** Tapped and typed in the shade itself: the entry has the answer, and the notice says so with **Undo**. */
    @Test fun theAnswerInTheNotice() {
        for (two in listOf(true, false)) {
            clean(); runBlocking { asks(two) }; unlock(); shell("cmd statusbar expand-notifications")
            val label = if (two) "17:00" else "Enter the time"
            wait(label) {
                val nm = ctx.getSystemService(NotificationManager::class.java)
                if (nm.activeNotifications.none { it.tag == AheadWatch.TAG }) { ctx.getSharedPreferences(AheadWatch.TAG, Application.MODE_PRIVATE).edit().clear().commit(); runBlocking { AheadWatch.run(ctx, now = at(day.minusDays(1), "18:00")) } }
                button(label) != null
            }
            press(button(label)!!)
            if (!two) { wait("the field") { nodes(inst.uiAutomation.rootInActiveWindow).any { it.isEditable } }; shot("notice-asktime-typing"); shell("input text 19:30"); shell("input keyevent ENTER") }
            val time = if (two) "17:00" else "19:30"
            val f = runBlocking { dao.keptOnce().single().id }
            wait("the folder has $time") { runBlocking { dao.entriesOnce(f) }.any { it.value == "${day}T$time" && it.fix == FolderEntry.MINE } }
            // Android closes the shade on some taps. The answer stands in it all the same.
            shell("cmd statusbar expand-notifications"); wait("Set to $time") { "Set to $time" in shown() }; shot("notice-answered-${if (two) "tapped" else "typed"}")
            shell("cmd statusbar collapse")
        }
    }
    private fun nodes(n: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> = if (n == null) emptyList() else listOf(n) + (0 until n.childCount).flatMap { nodes(n.getChild(it)) }
    private fun button(label: String) = nodes(inst.uiAutomation.rootInActiveWindow).firstOrNull { it.text?.toString() == label }
    /** A tap where the person taps, once the shade rests. */
    private fun press(n: AccessibilityNodeInfo) { inst.uiAutomation.waitForIdle(700, 10_000); val r = android.graphics.Rect(); n.refresh(); n.getBoundsInScreen(r); shell("input tap ${r.centerX()} ${r.centerY()}") }
    private suspend fun asks(two: Boolean) {
        val ms = System.currentTimeMillis() - 864_000_000L; val f = dao.insert(Folder(name = "Selvhaven in March", state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = Folder.TRIP))
        suspend fun mail(uid: Long, name: String, text: String) = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = uid, messageId = "<a$uid@trip.example>", sender = "post@trip.example", senderName = name, subject = "Booking", at = ms, text = text, place = FolderMail.IN, readAt = ms))
        fun plan(mail: Long, words: String, value: String, leg: Leg) = FolderEntry(folderId = f, kind = Leg.KIND, words = words, value = value, quote = words, source = FolderEntry.MAIL, sourceId = mail, at = ms, plan = leg.text)
        val car = Leg(type = Leg.CAR, name = "Kestrel Cars", booking = "KC-7719", from = Spot("Kestrel Cars", address = "4 Harbour Road, 7410 Selvhaven"), end = "${day.plusDays(4)}T17:00")
        dao.insertEntries(if (two) listOf(plan(mail(1, "Kestrel Cars", "Pick-up at 10:00."), "Rental car", "${day}T10:00", car), plan(mail(2, "Kestrel Cars", "Pick-up at 17:00."), "Rental car", "${day}T17:00", car))
            else listOf(plan(mail(3, "Gasthof Lind", "Your table is booked."), "Table for two", "$day", Leg(type = Leg.TABLE, name = "Gasthof Lind", from = Spot("Gasthof Lind", address = "2 Mill Lane, Selvhaven")))))
    }
    private fun known(vararg l: Pair<String, Pair<Double, Double>>) { val m = l.toMap(); LeaveDesk.lookup = { _, a -> m[a]?.let { app.caboose.place.Located(app.caboose.place.Spot(it.first, it.second)) } } }
    private suspend fun stay() {
        val ms = System.currentTimeMillis() - 864_000_000L; val f = dao.insert(Folder(name = "The night before", state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = Folder.TRIP))
        val m = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 7, messageId = "<m7@trip.example>", sender = "desk@brygga.example", senderName = "Hotel Brygga", subject = "Your room", at = ms, text = "Your room.", place = FolderMail.IN, readAt = ms))
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = Leg.KIND, words = "Hotel", value = "${day.minusDays(1)}T15:00", quote = "Hotel", source = FolderEntry.MAIL, sourceId = m, at = ms, plan = Leg(type = Leg.STAY, name = "Hotel Brygga", from = Spot("Hotel Brygga", address = "1 Quay Lane, Selvhaven", lat = 54.336, lon = 10.14), end = "${day.plusDays(1)}T11:00").text)))
    }
    /** Without a time, and read when the evening before was over. */
    private suspend fun tour() {
        val ms = System.currentTimeMillis() - 864_000_000L
        val f = dao.insert(Folder(name = "Selvhaven visits", state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = Folder.TRIP))
        val m = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 1, messageId = "<m3@trip.example>", sender = "tours@fortress.example", senderName = "Fortress tours", subject = "Your tour", at = ms, text = "Your tour of the fortress.", place = FolderMail.IN, readAt = ms))
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = Leg.KIND, words = "Fortress tour", value = "$day", quote = "Your tour of the fortress.", source = FolderEntry.MAIL, sourceId = m, at = ms,
            plan = Leg(name = "Fortress tour", booking = "FT-20", from = Spot("Old gate", address = "2 Castle Hill, Selvhaven")).text)))
    }
    @Test fun whatIsForToday() { runBlocking { tour() }; look("today", at(day, "07:00"), "2 Castle Hill", "Unlock to see where") }
    @Test fun anAppointment() { runBlocking { health() }; look("health", at(day, "08:20"), "Dr. Linde", "Unlock to see more") }
    @Test fun anAppointmentTheEveningBefore() { runBlocking { health() }; look("health-evening", at(day.minusDays(1), "18:00"), "Dr. Linde", "Tomorrow: appointment") }
}
