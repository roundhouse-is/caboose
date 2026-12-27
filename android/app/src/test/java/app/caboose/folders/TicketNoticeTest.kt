package app.caboose.folders

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Bitmap
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.data.Prefs
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import app.caboose.work.Notif
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowAlarmManager
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.TimeZone

/** **Show ticket** in the time to go, from the stored folder with a picture of a ticket to the notice on the phone. Invented data and codes. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TicketNoticeTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = FolderDesk.dao(ctx)
    private val nm = ctx.getSystemService(NotificationManager::class.java)
    private val berlin = ZoneId.of("Europe/Berlin")
    private val saved = TimeZone.getDefault(); private val service = LeaveDesk.service; private val lookup = LeaveDesk.lookup
    private val ms = LocalDateTime.parse("2027-01-20T09:00").atZone(berlin).toInstant().toEpochMilli()
    private val secret = "INVENTED-CODE-4471"
    private val kept = File(ctx.cacheDir, "boarding-codes")

    @Before fun up() {
        TimeZone.setDefault(TimeZone.getTimeZone(berlin)); shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        // A maps app, without which there is no Directions.
        val maps = ComponentName(ctx, "maps.example"); shadowOf(ctx.packageManager).run {
            addActivityIfNotPresent(maps); addIntentFilterForActivity(maps, IntentFilter(Intent.ACTION_VIEW).apply { addCategory(Intent.CATEGORY_DEFAULT); addDataScheme("https") })
        }
        LeaveDesk.service = { null }; LeaveDesk.lookup = { _, _ -> null }; Notif.channels(ctx); clean()
    }
    @After fun down() { clean(); LeaveDesk.service = service; LeaveDesk.lookup = lookup; TimeZone.setDefault(saved) }
    private fun clean() {
        nm.cancelAll(); ShadowAlarmManager.setCanScheduleExactAlarms(true); kept.deleteRecursively(); LeaveDesk.here = null
        for (f in listOf(AheadWatch.TAG, "leave", "leave_asked")) ctx.getSharedPreferences(f, Context.MODE_PRIVATE).edit().clear().commit()
        Prefs.get(ctx).update { it.copy(lockOn = false) }; runBlocking { dao.clear() }
    }

    private fun at(t: String) = LocalDateTime.parse("2027-02-09T$t").atZone(berlin)
    private fun train(notCovered: Boolean = false) = Leg(Leg.TRAIN, "ICE 9903", "", "700100200300", Spot("Ammerfeld Hbf", address = "Bahnhofsplatz 1, Ammerfeld"), Spot("Nordhafen Hbf"), "2027-02-09T17:52", notCovered = notCovered)

    /** A trip with the picture of a ticket, which has one invented code, and the train that was read in it. */
    private suspend fun trip(leg: Leg = train(), kind: String = Folder.TRIP): Pair<Long, FolderFile> {
        val m = MultiFormatWriter().encode(secret, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.MARGIN to 4)); val cell = 12
        val b = Bitmap.createBitmap(m.width * cell, m.height * cell, Bitmap.Config.ARGB_8888)
        for (y in 0 until b.height) for (x in 0 until b.width) b.setPixel(x, y, if (m[x / cell, y / cell]) Color.BLACK else Color.WHITE)
        val f = dao.insert(Folder(name = "Trip to Nordhafen", state = Folder.KEPT, createdAt = ms, checkedAt = ms, seenAt = ms, kind = kind))
        val out = java.io.ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
        val row = FolderFile(folderId = f, mailId = 0, name = "ticket.png", mime = "image/png", size = out.size.toLong()).let { it.copy(id = dao.insertFile(it)) }
        FolderFiles.file(ctx, row).apply { parentFile!!.mkdirs(); writeBytes(out) }
        val paper = dao.insertMail(FolderPapers.added(f, FolderMail.SHARED, "ticket.png", ms, "Ticket").copy(file = row.id, readAt = ms, filesAt = ms))
        dao.insertEntries(listOf(FolderEntry(folderId = f, kind = Leg.KIND, words = "Train to Nordhafen", value = "2027-02-09T13:14", quote = "13:14", source = FolderEntry.MAIL, sourceId = paper, at = ms, plan = leg.text)))
        return f to row
    }

    private suspend fun run(t: String) = AheadWatch.run(ctx, now = at(t))
    private fun go(): Notification = nm.activeNotifications.single { it.tag == AheadWatch.TAG && it.id == AheadWatch.GO }.notification
    private fun buttons() = go().actions.map { it.title.toString() }
    private fun words(n: Notification) = listOf(Notification.EXTRA_TITLE, Notification.EXTRA_BIG_TEXT).map { n.extras.getCharSequence(it).toString() }

    @Test fun aTrainWithAKeptCodeHasShowTicketWhichOpensItsFullScreen() = runBlocking {
        val (f, file) = trip(); assertEquals(1, TravelCodeStore.scan(ctx, file).size)
        run("12:44"); assertEquals(listOf("On board", "Show ticket"), buttons())
        val a = go().actions[1]; assertTrue("the unlock comes first", a.isAuthenticationRequired); assertTrue(a.actionIntent.isActivity)
        val to = Links.place(shadowOf(a.actionIntent).savedIntent.dataString) as Place.Folder
        val paper = dao.mailsOnce(f).single().id; assertEquals(f to "$paper:0:0", to.id to FolderSpot.ticketOf(to.at))
        assertEquals("a locked phone says what and when", listOf("Train at 13:14", "Unlock to see where"), words(go().publicVersion!!))
        assertFalse("nothing of the code", secret in go().extras.toString() + go().publicVersion!!.extras + to)
    }

    @Test fun aCodeThatIsNotKeptIsNotReadForTheNotice() = runBlocking {
        val (_, file) = trip()
        run("12:44"); assertEquals(listOf("On board", "Directions"), buttons()); assertFalse("no file was scanned", kept.exists())
        // It is read while the notice stands, which then says so without a sound.
        TravelCodeStore.scan(ctx, file); run("12:46"); assertEquals(listOf("On board", "Show ticket"), buttons())
        assertTrue(FolderFiles.file(ctx, file).delete()); run("12:48"); assertEquals("the file is gone", listOf("On board", "Directions"), buttons())
    }

    @Test fun aTrainThatTheTicketDoesNotCoverKeepsDirections() = runBlocking {
        val (_, file) = trip(train(notCovered = true)); assertEquals(1, TravelCodeStore.scan(ctx, file).size)
        run("12:44"); assertEquals(listOf("On board", "Directions"), buttons())
    }

    /** A train without a ticket is nothing to leave for. When the person says that the ticket stands, its notice comes. */
    @Test fun aTicketThatAMailCancelsHasNoTimeToGo() = runBlocking {
        val (f, file) = trip(); assertEquals(1, TravelCodeStore.scan(ctx, file).size); val paper = dao.mailsOnce(f).single().id
        val mail = dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 3, sender = "tickets@nordbahn.example", subject = "Cancelled", at = ms + 1000, text = "Your ticket is cancelled.", fits = "yes", place = FolderMail.IN, readAt = ms, filesAt = ms, termsAt = ms, hintAt = ms))
        fun term(from: Long, topic: String, words: String, effect: String = TermFact.BASE) = FolderEntry(folderId = f, kind = TermFact.KIND, label = topic, words = topic, value = words, quote = words, source = FolderEntry.MAIL, sourceId = from, at = ms + 2000,
            plan = TermFact(agreement_kind = "train", agreement_id = "700100200300", parties = "Nordbahn", topic = topic, effect = effect, label = topic, summary = words, quote = words).text())
        dao.insertEntries(listOf(term(paper, "plan_tier", "Saver"), term(mail, "agreement", "Your ticket is cancelled.", TermFact.CANCELS)))
        run("12:44"); assertTrue("it is time to go to a cancelled train", nm.activeNotifications.none { it.tag == AheadWatch.TAG && it.id == AheadWatch.GO })
        dao.setTold(f, FolderTold.write(FolderTold(cancels = listOf(CancelTold(mail, paper, "train:700100200300", not = true)))))
        run("12:46"); assertEquals(listOf("On board", "Show ticket"), buttons())
    }

    @Test fun onlyAFolderOfATripHasTickets() = runBlocking {
        val (_, file) = trip(kind = ""); assertEquals(1, TravelCodeStore.scan(ctx, file).size)
        run("12:44"); assertEquals(listOf("On board", "Directions"), buttons())
    }
}
