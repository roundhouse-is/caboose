package app.caboose.shop

import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.testing.TestListenableWorkerBuilder
import app.caboose.TestKeyStore
import app.caboose.data.AppDb
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderModel
import app.caboose.folders.FolderPapers
import app.caboose.folders.FolderWork
import app.caboose.mail.Full
import app.caboose.mail.Header
import app.caboose.mail.Linked
import app.caboose.mail.MailBackend
import app.caboose.mail.MailFile
import app.caboose.mail.MailStore
import app.caboose.mail.MapKv
import app.caboose.mail.Parsed
import app.caboose.scan.PictureLook
import app.caboose.scan.Reader
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayInputStream
import java.io.File
import java.io.InputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** The waiting list keeps one entry for a file, never calls the server, and one bad item never stops the round. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaitingStoreTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db get() = AppDb.get(app)
    private var file: File? = null
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 0x01, 0x02, 0x03, 0x04)

    @Before fun clean() = runBlocking {
        TestKeyStore.install()
        db.folders().clear()
        db.shop().clearPages()
        db.shop().clearWaiting()
        db.shop().clearGifts()
        FolderDesk.workFor = null
        ShopLook.workFor = null
        app.getSharedPreferences("shop_look", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("shop_waiting", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        val f = File.createTempFile("receipt-", ".png", app.cacheDir)
        f.writeBytes(png)
        file = f
    }

    @After fun tidy() = runBlocking {
        file?.delete()
        FolderDesk.workFor = null
        ShopLook.workFor = null
        db.folders().clear()
        db.shop().clearPages()
        db.shop().clearWaiting()
        app.getSharedPreferences("shop_waiting", android.content.Context.MODE_PRIVATE).edit().clear().commit()
        Unit
    }

    @Test fun theSameFileTwiceIsOneWaitingReceipt() = runBlocking {
        val shopping = ShopDesk.start(app)
        val uri = Uri.fromFile(file)
        val first = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(uri), "receipt.png")
        assertFalse(first.existed)
        assertEquals(Folder.KEPT, db.folders().one(first.id)?.state)
        assertEquals(1, db.shop().allWaiting().size)
        assertEquals(1, db.shop().ordersOnce(shopping).size)
        val paper = db.folders().mailsOnce(first.id).single { it.isPaper }
        assertTrue(paper.added && paper.place == FolderMail.IN)
        assertTrue(FolderDesk.dao(app).allFiles().single { it.id == paper.file }.size == png.size.toLong())

        val second = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(uri), "receipt.png")
        assertTrue(second.existed)
        assertEquals("one order page", first.id, second.id)
        assertEquals("one waiting entry", 1, db.shop().allWaiting().size)
        assertEquals("one row", 1, db.shop().ordersOnce(shopping).size)
    }

    @Test fun takingOutAWWaitingReceiptRemovesItsEntryAndUndoPutsItBack() = runBlocking {
        val shopping = ShopDesk.start(app)
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png")
        val undo = ShopReceipt.takeOut(app, kept.id)
        assertNotNull(undo)
        assertEquals(Folder.REMOVED, db.folders().one(kept.id)?.state)
        assertNull(db.shop().waitingFor(kept.id))
        undo!!.invoke()
        assertEquals(Folder.KEPT, db.folders().one(kept.id)?.state)
        assertNotNull(db.shop().waitingFor(kept.id))
    }

    @Test fun aRoundStopsWithoutAFailureWhenTheServerIsAway() = runBlocking {
        val now = 1_000_000L
        val item = WaitingItem(kind = WaitingDesk.RECEIPT, ref = 1, key = "k", since = now, nextAt = now)
        var noUse = 0; var done = 0
        val r = WaitingDesk.round(listOf(item), now, reachable = { false }, read = { WaitOutcome.Away },
            onDone = { _, _ -> done++ }, onNoUse = { _, _ -> noUse++ })
        assertEquals(WaitingDesk.Round.AWAY, r)
        assertEquals(0, noUse); assertEquals(0, done)
    }

    @Test fun oneBadItemWaitsAnHourAndTheNextItemStillGoes() = runBlocking {
        val now = 1_000_000L
        val a = WaitingItem(id = 1, kind = WaitingDesk.RECEIPT, ref = 1, key = "a", since = now - 20, nextAt = now)
        val b = WaitingItem(id = 2, kind = WaitingDesk.RECEIPT, ref = 2, key = "b", since = now - 10, nextAt = now)
        val saved = ArrayList<WaitingItem>(); val done = ArrayList<Long>()
        val r = WaitingDesk.round(listOf(b, a), now, reachable = { true },
            read = { if (it.id == 1L) WaitOutcome.NoUse else WaitOutcome.Done {} },
            onDone = { it, _ -> done += it.id }, onNoUse = { _, next -> saved += next })
        assertEquals(WaitingDesk.Round.DONE, r)
        assertEquals(listOf(2L), done)
        assertEquals(1, saved.size)
        assertEquals(1, saved[0].failures)
        assertEquals(now + WaitingDesk.HOUR, saved[0].nextAt)
        val again = WaitingDesk.afterNoUse(saved[0], now)
        assertEquals(now + WaitingDesk.DAY, again.nextAt)
        val stop = WaitingDesk.afterNoUse(again, now)
        assertEquals(3, stop.failures); assertEquals(0L, stop.nextAt)
        assertFalse(WaitingDesk.due(stop, now + 100 * WaitingDesk.DAY))
    }

    private fun fakeModel(json: String, ask: suspend (String, String) -> String = { _, _ -> json }) {
        FolderDesk.workFor = { ctx -> FolderWork(FolderDesk.dao(ctx), { emptyList() }, { FolderModel(8_000, ask) }) }
    }

    private suspend fun setPaperText(folderId: Long, text: String) {
        val paper = db.folders().mailsOnce(folderId).first { it.isPaper }
        db.folders().updateMails(listOf(paper.copy(text = text)))
    }

    private fun jpegFile(): File {
        val bmp = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        bmp.eraseColor(Color.RED)
        val f = File.createTempFile("receipt-", ".jpg", app.cacheDir)
        f.outputStream().use { bmp.compress(Bitmap.CompressFormat.JPEG, 92, it) }
        bmp.recycle()
        return f
    }

    @Test fun aReadFailureCountsAndKeepsTheFileAndEntry() = runBlocking {
        val shopping = ShopDesk.start(app)
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png")
        val item = db.shop().waitingFor(kept.id)!!
        val now = item.nextAt + 1
        WaitingDesk.run(app, now, reachable = { true }, read = { WaitOutcome.NoUse })
        val after = db.shop().waitingFor(kept.id) ?: error("waiting entry kept")
        assertEquals(1, after.failures)
        assertEquals(now + WaitingDesk.HOUR, after.nextAt)
        assertEquals(Folder.KEPT, db.folders().one(kept.id)?.state)
        val paper = db.folders().mailsOnce(kept.id).single { it.isPaper }
        assertTrue(FolderDesk.dao(app).allFiles().any { it.id == paper.file })
    }

    @Test fun readingAReceiptWritesEntriesAndDropsTheEntryInOneRound() = runBlocking {
        val shopping = ShopDesk.start(app)
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png")
        setPaperText(kept.id, "Kornhaus GmbH\nReceipt\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        fakeModel("""{"shop":"Kornhaus","day":"2026-12-18","order":"","received":true,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}""")
        val item = db.shop().waitingFor(kept.id)!!
        WaitingDesk.run(app, item.nextAt + 1, reachable = { true })
        assertNull(db.shop().waitingFor(kept.id))
        val entries = db.folders().entriesOnce(kept.id)
        assertTrue(entries.any { it.kind == "item" && it.words == "Desk lamp" })
        assertTrue(entries.any { it.kind == "stage" && it.value == "received" })
        assertEquals("Kornhaus: Desk lamp", db.folders().one(kept.id)?.name)
    }

    @Test fun aReceiptRowLookedAsALabelGivesNoFactsAndIsMarkedRead() = runBlocking {
        val shopping = ShopDesk.start(app)
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png")
        val now = System.currentTimeMillis()
        val paper = db.folders().mailsOnce(kept.id).single { it.isPaper }
        db.folders().updateMails(listOf(paper.copy(text = "Kornhaus GmbH\nTotal 24.90 EUR\n", photoKind = PictureLook.LABEL,
            shows = "A sticker.", lookedAt = now, filesAt = now, readAt = 0)))
        var asked = 0
        fakeModel("""{"shop":"Kornhaus","day":"2026-12-18","order":"","received":true,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}""") { system, _ ->
            if (system == ReceiptRead.ASK) asked++
            """{"shop":"Kornhaus","day":"2026-12-18","order":"","received":true,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}"""
        }
        val item = db.shop().waitingFor(kept.id)!!
        WaitingDesk.run(app, item.nextAt + 1, reachable = { true })
        assertEquals("the receipt reader is not asked about a label", 0, asked)
        assertTrue("a label gives no receipt facts", db.folders().entriesOnce(kept.id).isEmpty())
        assertTrue("the label row is marked read", db.folders().mailsOnce(kept.id).single { it.isPaper }.readAt > 0)
        assertNull("the waiting entry is done", db.shop().waitingFor(kept.id))
    }

    @Test fun aNewerStickerPaperInAWaitingReceiptDoesNotTakeItsPlace() = runBlocking {
        val shopping = ShopDesk.start(app)
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png")
        setPaperText(kept.id, "Kornhaus GmbH\nReceipt\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        val now = System.currentTimeMillis()
        val parentId = db.folders().insertMail(FolderMail(folderId = kept.id, account = "1", box = "INBOX", uid = 77, messageId = "<sticker@example>",
            sender = "office@example.test", senderName = "Office", subject = "Sticker", at = now + 1000, text = "Here is a sticker.",
            place = FolderMail.IN, readAt = now + 1000, filesAt = now + 1000))
        val parent = db.folders().mailsOnce(kept.id).first { it.id == parentId }
        db.folders().insertMail(FolderPapers.of(parent, "sticker.jpg", 0, "", now + 1000).copy(text = "SN-44017", reader = Reader.SERVER,
            photoKind = PictureLook.LABEL, shows = "A sticker.", lookedAt = now + 1000, readAt = 0))
        var asked = 0
        fakeModel("""{"shop":"Kornhaus","day":"2026-12-18","order":"","received":true,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}""") { system, _ ->
            if (system == ReceiptRead.ASK) asked++
            """{"shop":"Kornhaus","day":"2026-12-18","order":"","received":true,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}"""
        }
        val item = db.shop().waitingFor(kept.id)!!
        WaitingDesk.run(app, item.nextAt + 1, reachable = { true })
        assertEquals("the receipt reader reads the added receipt", 1, asked)
        assertTrue("the receipt gives its facts", db.folders().entriesOnce(kept.id).any { it.kind == "item" && it.words == "Desk lamp" })
        assertNull("the waiting entry is done", db.shop().waitingFor(kept.id))
    }

    @Test fun aReceiptWithOnlyAShopStopsWaitingAndCanNotBeTakenOut() = runBlocking {
        val shopping = ShopDesk.start(app)
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png")
        setPaperText(kept.id, "Voltwerk GmbH\nInvoice\n")
        fakeModel("""{"shop":"Voltwerk","day":"","order":"","received":false,"items":[],"total":"","method":""}""")
        val item = db.shop().waitingFor(kept.id)!!
        WaitingDesk.run(app, item.nextAt + 1, reachable = { true })
        assertNull("a paper that gives only a shop stops waiting", db.shop().waitingFor(kept.id))
        assertEquals(Folder.KEPT, db.folders().one(kept.id)?.state)
        assertTrue("a paper with only a shop has no entries", db.folders().entriesOnce(kept.id).isEmpty())
        assertNull("Take it out does nothing after the receipt was read", ShopReceipt.takeOut(app, kept.id))
    }

    @Test fun theSamePhotoAfterReadingIsOneReceipt() = runBlocking {
        val shopping = ShopDesk.start(app)
        val photo = jpegFile()
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(photo)), "photo.jpg")
        setPaperText(kept.id, "Kornhaus GmbH\nReceipt\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        fakeModel("""{"shop":"Kornhaus","day":"2026-12-18","order":"","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}""")
        val item = db.shop().waitingFor(kept.id)!!
        WaitingDesk.run(app, item.nextAt + 1, reachable = { true })
        assertNull(db.shop().waitingFor(kept.id))
        assertTrue(db.folders().entriesOnce(kept.id).any { it.kind == "item" })
        val again = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(photo)), "photo.jpg")
        assertTrue("the same photo after it was read is one receipt", again.existed)
        assertEquals(kept.id, again.id)
        assertEquals("one order row", 1, db.shop().ordersOnce(shopping).size)
        assertTrue(photo.delete())
    }

    @Test fun aReceiptJoinsAKnownOrderByItsNumber() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        val known = db.folders().insert(Folder(name = "Voltwerk: Desk lamp", state = Folder.KEPT, createdAt = now, checkedAt = now))
        db.shop().putPage(ShopPage(folderId = known, role = ShopPage.ORDER, parentId = shopping, number = "VW-418833", shop = "voltwerk.example"))
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png")
        setPaperText(kept.id, "Voltwerk GmbH\nInvoice VW-418833\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        fakeModel("""{"shop":"Voltwerk","day":"2026-12-18","order":"VW-418833","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}""")
        val item = db.shop().waitingFor(kept.id)!!
        WaitingDesk.run(app, item.nextAt + 1, reachable = { true })
        assertEquals(Folder.REMOVED, db.folders().one(kept.id)?.state)
        assertTrue(db.folders().entriesOnce(known).any { it.kind == "item" && it.words == "Desk lamp" })
        assertNull(db.shop().waitingFor(kept.id))
    }

    @Test fun takingOutDuringAReadAndUndoWritesNothing() = runBlocking {
        val shopping = ShopDesk.start(app)
        val kept = ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png")
        setPaperText(kept.id, "Kornhaus GmbH\nReceipt\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n")
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fakeModel("") { _, _ -> entered.complete(Unit); release.await(); """{"shop":"Kornhaus","day":"","order":"","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}""" }
        val item = db.shop().waitingFor(kept.id)!!
        val job = async { WaitingDesk.run(app, item.nextAt + 1, reachable = { true }) }
        entered.await()
        val undo = ShopReceipt.takeOut(app, kept.id)
        assertNotNull(undo)
        undo!!.invoke()
        release.complete(Unit)
        job.await()
        assertTrue("the old read does not write after Take it out and Undo", db.folders().entriesOnce(kept.id).isEmpty())
        val restored = db.shop().waitingFor(kept.id) ?: error("the waiting entry comes back")
        assertEquals("Undo does not carry the counted try", 0, restored.failures)
        assertTrue("and it can be tried at once", restored.nextAt in 1..System.currentTimeMillis())
    }

    @Test fun aKillDuringAddingIsRepairedAtStart() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        val empty = db.folders().insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = now, checkedAt = now))
        db.shop().putPage(ShopPage(folderId = empty, role = ShopPage.ORDER, parentId = shopping))
        val half = db.folders().insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = now, checkedAt = now))
        db.shop().putPage(ShopPage(folderId = half, role = ShopPage.ORDER, parentId = shopping))
        db.folders().insertMails(listOf(FolderMail(folderId = half, account = "", box = "", uid = 0, sender = "", subject = "receipt.png", at = now, text = "", paper = FolderMail.SHARED, place = FolderMail.IN)))
        WaitingJob.resume(app)
        assertEquals("an empty row from a kill before the file goes", Folder.REMOVED, db.folders().one(empty)?.state)
        assertNotNull("a kept file without a waiting entry gets one", db.shop().waitingFor(half))
    }

    @Test fun aServerLostDuringThePictureStepIsNotAFailure() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        val folder = db.folders().insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = now, checkedAt = now))
        db.shop().putPage(ShopPage(folderId = folder, role = ShopPage.ORDER, parentId = shopping, receiptKey = "k"))
        val paperId = db.folders().insertMail(FolderMail(folderId = folder, account = "", box = "", uid = 0, sender = "", subject = "receipt.png", at = now, text = "", paper = FolderMail.SHARED, place = FolderMail.IN))
        val item = WaitingItem(kind = WaitingDesk.RECEIPT, ref = folder, key = "k", since = now, nextAt = now)
        val id = db.shop().insertWaiting(item)
        val before = db.shop().waiting(id)!!
        var checks = 0
        fakeModel("{}")
        WaitingDesk.run(app, before.nextAt + 1, reachable = { checks++; checks == 1 })
        val after = db.shop().waiting(id)!!
        assertEquals("a server gone during the picture read counts no failure", 0, after.failures)
        assertEquals(before.nextAt, after.nextAt)
        assertTrue(paperId > 0)
    }

    @Test fun aFailureIsCountedBeforeTheReadStarts() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        val folder = db.folders().insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = now, checkedAt = now))
        val id = db.shop().insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = folder, key = "k", since = now, nextAt = now))
        var seen = -1
        WaitingDesk.run(app, now + 1, reachable = { true }, read = { seen = db.shop().waiting(id)?.failures ?: -1; WaitOutcome.NoUse })
        assertEquals("the try is saved before the model is asked, so a killed read counts", 1, seen)
    }

    @Test fun takeItOutNeverRemovesAnOrderFromMail() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        val folder = db.folders().insert(Folder(name = "Voltwerk: Desk lamp", state = Folder.KEPT, createdAt = now, checkedAt = now))
        db.shop().putPage(ShopPage(folderId = folder, role = ShopPage.ORDER, parentId = shopping, number = "VW-418833"))
        db.folders().insertMails(listOf(FolderMail(folderId = folder, account = "1", box = "INBOX", uid = 1, sender = "orders@voltwerk.example", subject = "Order", at = now, text = "Your order", place = FolderMail.IN)))
        db.shop().insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = folder, key = "k", since = now, nextAt = now))
        assertNull(ShopReceipt.takeOut(app, folder))
        assertEquals(Folder.KEPT, db.folders().one(folder)?.state)
    }

    private class StubBackend(private val items: List<Full>, override val own: String = "me@example.test") : MailBackend {
        override fun list(folder: String, criteria: String, limit: Int): List<Full> = items.take(limit)
        override fun get(folder: String, uid: Long): Full? = items.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = error("no file")
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) {}
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    private fun mailFull(uid: Long, subject: String, text: String, listHeader: Boolean = false): Full {
        val h = Header(uid = uid, from = "orders@voltwerk.example", fromName = "Voltwerk", subject = subject, dateMs = System.currentTimeMillis(), messageId = "<$uid@voltwerk.example>", listHeader = listHeader)
        val headers = if (listHeader) mapOf("list-id" to "<offers.example>") else emptyMap()
        return Full(h, "me@example.test", Parsed(headers, text, emptyList(), emptyList()))
    }

    @Test fun aBadMailGoesOnTheWaitingListAndTheLookIsStillMarkedDone() = runBlocking {
        val shopping = ShopDesk.start(app)
        val old = System.currentTimeMillis() - 120_000
        ShopLook.markLook(app, old)
        val backend = StubBackend(listOf(mailFull(7, "Order VW-418833", "Your order is on its way.")))
        val linked = Linked("1", "me@example.test", MailStore(MapKv()), null) { backend }
        ShopLook.workFor = { ctx -> FolderWork(FolderDesk.dao(ctx), { listOf(linked) }, { FolderModel(8_000) { _, _ -> "not json" } }) }
        ShopLook.look(app)
        val waiting = db.shop().allWaiting()
        assertEquals(1, waiting.size)
        assertEquals(WaitingDesk.MAIL, waiting.single().kind)
        assertEquals("<7@voltwerk.example>", ShopMailKey.locator(waiting.single().key)?.messageId)
        assertTrue("the look is marked done", ShopLook.lastLook(app) > old)
    }

    @Test fun oneBadMailNeitherEndsNorEmptiesTheLookAndAListHeaderCanBecomeAnOrder() = runBlocking {
        val shopping = ShopDesk.start(app)
        ShopLook.markLook(app, System.currentTimeMillis() - 120_000)
        val bad = mailFull(1, "Order bad", "This one fails.")
        val good = mailFull(2, "Order VW-418833", "Thank you for your order VW-418833.\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR", listHeader = true)
        val backend = StubBackend(listOf(bad, good))
        val linked = Linked("1", "me@example.test", MailStore(MapKv()), null) { backend }
        val json = """{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order VW-418833.","items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"paid":{"amount":"24.90 EUR","method":""},"expected":{"from":"","to":""},"return":{"days":0,"from":"","none":false},"carrier":"","parcel":"","asks":""}"""
        ShopLook.workFor = { ctx -> FolderWork(FolderDesk.dao(ctx), { listOf(linked) }, { FolderModel(8_000) { _, user -> if (user.contains("This one fails")) "not json" else json } }) }
        ShopLook.look(app)
        assertEquals(1, db.shop().allWaiting().count { it.kind == WaitingDesk.MAIL })
        val orders = db.shop().ordersOnce(shopping)
        assertTrue("the list header mail still becomes an order", orders.any { it.number == "VW-418833" })
    }

    @Test fun aHandledMailIsNotReadTwice() = runBlocking {
        val shopping = ShopDesk.start(app)
        ShopLook.markLook(app, System.currentTimeMillis() - 120_000)
        val backend = StubBackend(listOf(mailFull(3, "Order update", "Our winter sale starts today.")))
        val linked = Linked("1", "me@example.test", MailStore(MapKv()), null) { backend }
        var asks = 0
        ShopLook.workFor = { ctx -> FolderWork(FolderDesk.dao(ctx), { listOf(linked) }, { FolderModel(8_000) { _, _ -> asks++; """{"kind":"none","booking":"none","order":"","shop":""}""" } }) }
        ShopLook.look(app)
        assertEquals(1, asks)
        ShopLook.markLook(app, System.currentTimeMillis() - 120_000)
        ShopLook.look(app)
        assertEquals("a handled mail stays handled", 1, asks)
        assertEquals(0, db.shop().ordersOnce(shopping).size)
    }

    @Test fun aMailThatFailsOnceReadsWellOnItsRetryThroughTheJob() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        // The whole mail is longer than what the search kept, so the order is read once more, after the waiting entry is gone.
        val backend = StubBackend(listOf(mailFull(7, "Order VW-418833", "Thank you for your order VW-418833.\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\nGift wrapping was added.")))
        val linked = Linked("1", "me@example.test", MailStore(MapKv()), null) { backend }
        val mail = FolderMail(folderId = shopping, account = "1", box = "all", uid = 7, sender = "orders@voltwerk.example", senderName = "Voltwerk",
            subject = "Order VW-418833", at = now - 60_000, text = "Thank you for your order VW-418833.\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR", messageId = "<7@voltwerk.example>")
        val id = db.shop().insertWaiting(WaitingItem(kind = WaitingDesk.MAIL, ref = shopping, key = ShopMailKey.key(mail), since = now - 60_000, failures = 1, nextAt = now, lastAt = now - 60_000))
        val json = """{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order VW-418833.","items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"paid":{"amount":"24.90 EUR","method":""},"expected":{"from":"","to":""},"return":{"days":0,"from":"","none":false},"carrier":"","parcel":"","asks":""}"""
        val waitedOnTransaction = java.util.concurrent.atomic.AtomicBoolean(false)
        val calls = AtomicInteger(0)
        FolderDesk.workFor = { ctx -> FolderWork(FolderDesk.dao(ctx), { listOf(linked) }, { FolderModel(8_000) { system, _ ->
            if (system == OrderRead.ASK && calls.getAndIncrement() > 0) {
                val stillListed = withTimeoutOrNull(1_000) { ShopDesk.dao(app).waiting(id) != null } ?: true
                if (stillListed) waitedOnTransaction.set(true)
            }
            json
        } }, isOrder = { true }) }
        val round = withTimeoutOrNull(5_000) { WaitingDesk.run(app, now + 1, reachable = { true }) }
        assertFalse("the order is read after the waiting entry is taken off", waitedOnTransaction.get())
        assertEquals("the waiting round finishes without a hang", WaitingDesk.Round.DONE, round)
        assertNull("the waiting entry is gone", db.shop().waiting(id))
        val order = db.shop().ordersOnce(shopping).firstOrNull { it.number == "VW-418833" }
        assertNotNull("the order is kept", order)
        val mails = db.folders().mailsOnce(order!!.folderId)
        assertTrue("the order folder is read: calls=${calls.get()} fault=${FolderDesk.busy.value[order.folderId]} mails=${mails.map { listOf(it.id, it.readAt, it.text.length, it.account, it.box, it.uid) }} entries=${db.folders().entriesOnce(order.folderId)}", db.folders().entriesOnce(order.folderId).isNotEmpty())
    }

    @Test fun aReadCancelledByTheSystemGivesItsTryBack() = runBlocking {
        val now = System.currentTimeMillis()
        val id = db.shop().insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = 1, key = "k", since = now, nextAt = now))
        val before = db.shop().waiting(id)!!
        val entered = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            WaitingDesk.run(app, now + 1, reachable = { true }, read = {
                entered.complete(Unit)
                awaitCancellation()
            })
        }
        entered.await()
        assertEquals("the try is counted while the read runs", 1, db.shop().waiting(id)!!.failures)
        job.cancelAndJoin()
        val after = db.shop().waiting(id)!!
        assertEquals("a cancelled read gives its try back", before.failures, after.failures)
        assertEquals("and keeps its next time", before.nextAt, after.nextAt)
    }

    @Test fun aCancelledReadDoesNotWriteBackAnEntryTakenOffTheList() = runBlocking {
        val now = System.currentTimeMillis()
        val id = db.shop().insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = 1, key = "old", since = now, nextAt = now))
        val entered = CompletableDeferred<Unit>()
        val job = launch(Dispatchers.Default) {
            WaitingDesk.run(app, now + 1, reachable = { true }, read = {
                entered.complete(Unit)
                awaitCancellation()
            })
        }
        entered.await()
        db.shop().dropWaiting(id)
        db.shop().insertWaiting(WaitingItem(id = id, kind = WaitingDesk.RECEIPT, ref = 2, key = "new", since = now, failures = 1, nextAt = now + 5_000))
        job.cancelAndJoin()
        val after = db.shop().waiting(id) ?: error("the entry that took its place stays")
        assertEquals("the cancelled read does not overwrite an entry that took its place", "new", after.key)
        assertEquals(1, after.failures)
        assertEquals(now + 5_000, after.nextAt)
    }

    @Test fun anEntryAddedDuringARoundIsReadByTheSameWork() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        suspend fun receipt(key: String): Long {
            val f = db.folders().insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = now, checkedAt = now))
            db.shop().putPage(ShopPage(folderId = f, role = ShopPage.ORDER, parentId = shopping, number = "", shop = "", receiptKey = key))
            db.folders().insertMails(listOf(FolderMail(folderId = f, account = "", box = "", uid = 0, sender = "", subject = "receipt.png", at = now,
                text = "Kornhaus GmbH\nReceipt\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR\n", paper = FolderMail.SHARED, place = FolderMail.IN)))
            return f
        }
        val first = receipt("one")
        val second = receipt("two")
        db.shop().insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = first, key = "one", since = now, nextAt = now))
        var added = false
        var asks = 0
        val json = """{"shop":"Kornhaus","day":"2026-12-18","order":"","received":false,"items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"total":"24.90 EUR","method":""}"""
        fakeModel(json) { _, _ ->
            if (!added) {
                added = true
                val at = System.currentTimeMillis()
                db.shop().insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = second, key = "two", since = at, nextAt = at))
            }
            asks++
            json
        }
        assertEquals("one entry waits due", 1, db.shop().allWaiting().count { WaitingDesk.due(it, System.currentTimeMillis()) })
        MockWebServer().use { s ->
            s.enqueue(MockResponse().setBody("""{"data":[]}"""))
            val before = Prefs.get(app).value
            Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, s.url("/").toString().trimEnd('/'), "Test", key = "k"))) }
            try {
                val worker = TestListenableWorkerBuilder<WaitingWorker>(app).build()
                assertEquals("the work finishes", androidx.work.ListenableWorker.Result.success(), worker.doWork())
            } finally {
                Prefs.get(app).update { it.copy(servers = before.servers) }
            }
        }
        assertEquals("both receipts are read by the same work", 2, asks)
        assertNull("the first entry is gone", db.shop().waitingFor(first))
        assertNull("the entry added during the round is read too", db.shop().waitingFor(second))
        assertTrue(db.folders().entriesOnce(first).isNotEmpty())
        assertTrue(db.folders().entriesOnce(second).isNotEmpty())
    }

    private fun active(name: String): List<WorkInfo> =
        WorkManager.getInstance(app).getWorkInfosForUniqueWork(name).get(5, TimeUnit.SECONDS)
            .filter { it.state == WorkInfo.State.ENQUEUED || it.state == WorkInfo.State.RUNNING || it.state == WorkInfo.State.BLOCKED }

    private fun workManager(): WorkManager {
        if (!WorkManager.isInitialized()) WorkManager.initialize(app, Configuration.Builder().build())
        return WorkManager.getInstance(app)
    }

    @Test fun aScheduledTryIsNotCancelledByKickOrResumeAndTheRunningWorkKeepsItsId() = runBlocking {
        val wm = workManager()
        wm.cancelUniqueWork("shop-waiting-now"); wm.cancelUniqueWork("shop-waiting-later")
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        db.shop().insertWaiting(WaitingItem(kind = WaitingDesk.RECEIPT, ref = shopping, key = "k", since = now - 1_000, nextAt = now + 3_600_000))
        WaitingJob.schedule(app, now)
        val scheduled = active("shop-waiting-later")
        assertEquals("one scheduled trigger", 1, scheduled.size)
        val scheduledId = scheduled.single().id
        WaitingJob.kick(app)
        assertEquals("kick leaves the scheduled try alone", listOf(scheduledId), active("shop-waiting-later").map { it.id })
        WaitingJob.resume(app)
        assertEquals("resume leaves the scheduled try alone", listOf(scheduledId), active("shop-waiting-later").map { it.id })
        val run = active("shop-waiting-now")
        assertEquals("one running work", 1, run.size)
        val runId = run.single().id
        WaitingJob.kick(app)
        WaitingJob.resume(app)
        WaitingJob.schedule(app, now + 1_000)
        assertEquals("a running read keeps its work", listOf(runId), active("shop-waiting-now").map { it.id })
    }

    @Test fun threeRepairsAtOnceMakeOneEntry() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        val half = db.folders().insert(Folder(name = "Receipt", state = Folder.KEPT, createdAt = now, checkedAt = now))
        db.shop().putPage(ShopPage(folderId = half, role = ShopPage.ORDER, parentId = shopping, receiptKey = "k"))
        db.folders().insertMails(listOf(FolderMail(folderId = half, account = "", box = "", uid = 0, sender = "", subject = "receipt.png", at = now, text = "", paper = FolderMail.SHARED, place = FolderMail.IN)))
        withContext(Dispatchers.Default) {
            (1..3).map { async { ShopReceipt.repair(app) } }.awaitAll()
        }
        assertEquals("three repairs at once make one entry", 1, db.shop().allWaiting().count { it.ref == half })
    }

    private class PausedStream(private val data: ByteArray, private val started: CountDownLatch, private val release: CountDownLatch) : InputStream() {
        private var pos = 0
        private var blocked = false
        override fun read(): Int {
            val b = ByteArray(1)
            val n = read(b, 0, 1)
            return if (n < 0) -1 else b[0].toInt() and 0xff
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (!blocked) { blocked = true; started.countDown(); release.await() }
            if (pos >= data.size) return -1
            val n = minOf(len, data.size - pos)
            System.arraycopy(data, pos, b, off, n)
            pos += n
            return n
        }
    }

    @Test fun addingAReceiptIsNotRemovedByARepair() = runBlocking {
        val shopping = ShopDesk.start(app)
        val uri = Uri.parse("content://app.caboose.test/receipt.png")
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val opens = AtomicInteger(0)
        shadowOf(app.contentResolver).registerInputStreamSupplier(uri) {
            if (opens.getAndIncrement() == 0) ByteArrayInputStream(png) else PausedStream(png, started, release)
        }
        val keeping = async(Dispatchers.Default) { ShopReceipt.keep(app, shopping, FolderMail.SHARED, listOf(uri), "receipt.png") }
        assertTrue("the file is being stored", started.await(5, TimeUnit.SECONDS))
        val repairing = async(Dispatchers.Default) { ShopReceipt.repair(app) }
        withTimeoutOrNull(1_000) { repairing.join() }
        release.countDown()
        val kept = runCatching { keeping.await() }.getOrElse { error("adding a receipt while repair runs keeps it: ${it.message}") }
        repairing.await()
        assertEquals(Folder.KEPT, db.folders().one(kept.id)?.state)
        assertNotNull("the waiting entry is there", db.shop().waitingFor(kept.id))
        assertEquals(1, db.shop().ordersOnce(shopping).count { it.folderId == kept.id })
    }

    private class FullPhone(base: Application, private val root: File) : ContextWrapper(base) {
        override fun getApplicationContext(): Context = this
        override fun getFilesDir(): File = root
    }

    @Test fun aFullPhoneSaysNothingWasKept() = runBlocking {
        val shopping = ShopDesk.start(app)
        val root = File.createTempFile("full-phone-", null, app.cacheDir).apply { writeText("not a folder") }
        val phone = FullPhone(app, root)
        val err = runCatching { ShopReceipt.keep(phone, shopping, FolderMail.SHARED, listOf(Uri.fromFile(file)), "receipt.png") }.exceptionOrNull()
        assertEquals("a full phone says nothing was kept", "Nothing was kept. Make some room, then add it again.", err?.message)
    }

    @Test fun anOrderLeftUntickedInFindThemIsNotAddedByALook() = runBlocking {
        val shopping = ShopDesk.start(app)
        ShopLook.markLook(app, System.currentTimeMillis() - 120_000)
        val backend = StubBackend(listOf(mailFull(5, "Order VW-418833", "Thank you for your order VW-418833.\nDesk lamp, 1 x 24.90 EUR\nTotal 24.90 EUR")))
        val linked = Linked("1", "me@example.test", MailStore(MapKv()), null) { backend }
        val json = """{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order VW-418833.","items":[{"name":"Desk lamp","qty":1,"amount":"24.90 EUR"}],"paid":{"amount":"24.90 EUR","method":""},"expected":{"from":"","to":""},"return":{"days":0,"from":"","none":false},"carrier":"","parcel":"","asks":""}"""
        FolderDesk.workFor = { ctx -> FolderWork(FolderDesk.dao(ctx), { listOf(linked) }, { FolderModel(8_000) { _, _ -> json } }) }
        val card = ShopFind.scan(app)
        assertEquals("the look found one order", 1, card.orders.size)
        ShopFind.keep(app, shopping, card, emptySet())
        ShopLook.look(app)
        assertEquals("an order left unticked in Find them is not added by a later look", 0, db.shop().ordersOnce(shopping).size)
    }

    @Test fun aMailWhoseOwnDayIsOldIsStillReadByArrival() = runBlocking {
        val shopping = ShopDesk.start(app)
        val prev = System.currentTimeMillis() - 120_000
        ShopLook.markLook(app, prev)
        val oldDay = System.currentTimeMillis() - 10 * 86_400_000L
        val h = Header(uid = 8, from = "orders@voltwerk.example", fromName = "Voltwerk", subject = "Order VW-418833", dateMs = oldDay, messageId = "<8@voltwerk.example>")
        val full = Full(h, "me@example.test", Parsed(emptyMap(), "Your order VW-418833 is on its way.", emptyList(), emptyList()))
        val linked = Linked("1", "me@example.test", MailStore(MapKv()), null) { StubBackend(listOf(full)) }
        var asks = 0
        FolderDesk.workFor = { ctx -> FolderWork(FolderDesk.dao(ctx), { listOf(linked) }, { FolderModel(8_000) { _, _ -> asks++; """{"kind":"none","booking":"none","order":"","shop":""}""" } }) }
        ShopLook.look(app)
        assertEquals("a late or forwarded mail is read by arrival", 1, asks)
    }

    @Test fun waitingMailsCollapseBySenderAndReason() = runBlocking {
        val shopping = ShopDesk.start(app)
        val now = System.currentTimeMillis()
        val answer = kotlinx.serialization.json.JsonObject(mapOf("kind" to kotlinx.serialization.json.JsonPrimitive("order")))
        fun read(uid: Long, sender: String, subject: String, failed: Boolean = false): ReadMail {
            val m = FolderMail(
                folderId = shopping,
                account = "1",
                box = "all",
                uid = uid,
                messageId = "<$uid@wait.example>",
                sender = sender,
                senderName = "",
                subject = subject,
                at = now + uid,
                text = "Published.",
                failed = failed,
            )
            return ReadMail(m, answer, OrderRead.Accepted(emptyList(), emptyList(), "", mark = ShopPage.ORDER))
        }
        val reads = listOf(
            read(1, "npm@registry.example", "Successfully published pkg-a@1.0.0"),
            read(2, "ci@registry.example", "Successfully published pkg-b@1.0.0"),
            read(3, "npm@registry.example", "Successfully published pkg-c@1.0.0"),
            read(4, "npm@registry.example", "Suspicious notice", failed = true),
            read(5, "alice@gmail.com", "Order note A"),
            read(6, "bob@gmail.com", "Order note B"),
            read(7, "", "Blank sender A"),
            read(8, "", "Blank sender B"),
        )
        ShopLook.applyReads(app, shopping, reads, now)
        val all = db.folders().mailsOnce(shopping)
        val waiting = all.filter { it.place == FolderMail.WAITS }
        assertEquals(6, waiting.size)
        assertEquals(1, waiting.count { it.why == app.caboose.folders.FolderFit.UNSURE && app.caboose.folders.FolderFit.sender(it.sender) == "registry.example" })
        assertEquals(1, waiting.count { it.why == app.caboose.folders.FolderFit.FAILED && app.caboose.folders.FolderFit.sender(it.sender) == "registry.example" })
        assertEquals(2, waiting.count { it.why == app.caboose.folders.FolderFit.UNSURE && it.sender.endsWith("@gmail.com") })
        assertEquals(2, waiting.count { it.why == app.caboose.folders.FolderFit.UNSURE && it.sender.isEmpty() })
        val grouped = all.filter { it.uid in listOf(2L, 3L) }
        assertEquals(2, grouped.size)
        assertTrue(grouped.all { it.place == FolderMail.OUT && it.why == "${app.caboose.folders.FolderFit.GROUPED}${app.caboose.folders.FolderFit.UNSURE}" && !it.byPerson })

        val linked = Linked("1", "me@example.test", MailStore(MapKv()), null) { StubBackend(emptyList()) }
        val work = FolderWork(db.folders(), { listOf(linked) }, { error("unused") }, isShopping = { it == shopping })
        val rep = waiting.single { it.uid == 1L }
        val oldYes = work.decide(shopping, rep.id, true)
        val afterYes = db.folders().mailsOnce(shopping)
        assertTrue(afterYes.filter { it.uid in listOf(1L, 2L, 3L) }.all { it.place == FolderMail.IN && it.byPerson && it.why.isEmpty() })
        assertEquals(FolderMail.WAITS, afterYes.single { it.uid == 4L }.place)
        assertEquals(FolderMail.WAITS, afterYes.single { it.uid == 5L }.place)
        work.undo(shopping, mails = oldYes)
        assertEquals(FolderMail.WAITS, db.folders().mailsOnce(shopping).single { it.uid == 1L }.place)
        assertTrue(db.folders().mailsOnce(shopping).filter { it.uid in listOf(2L, 3L) }.all { it.place == FolderMail.OUT && it.why == "${app.caboose.folders.FolderFit.GROUPED}${app.caboose.folders.FolderFit.UNSURE}" && !it.byPerson })

        val oldNo = work.decide(shopping, rep.id, false)
        assertTrue(db.folders().mailsOnce(shopping).filter { it.uid in listOf(1L, 2L, 3L) }.all { it.place == FolderMail.OUT && it.byPerson && it.why.isEmpty() })
        work.undo(shopping, mails = oldNo)

        val other = db.folders().insert(Folder(name = "Other", state = Folder.KEPT, createdAt = now, checkedAt = now))
        val receipt = work.move(from = shopping, mails = listOf(rep.id), to = other)
        assertNotNull(receipt)
        val afterMove = db.folders().mailsOnce(shopping)
        assertEquals(FolderMail.WAITS, afterMove.single { it.uid == 2L }.place)
        assertEquals(app.caboose.folders.FolderFit.UNSURE, afterMove.single { it.uid == 2L }.why)
        assertEquals(FolderMail.OUT, afterMove.single { it.uid == 3L }.place)
        assertEquals("${app.caboose.folders.FolderFit.GROUPED}${app.caboose.folders.FolderFit.UNSURE}", afterMove.single { it.uid == 3L }.why)

        work.undoMove(receipt!!)
        val afterUndoMove = db.folders().mailsOnce(shopping)
        val restoredRep = afterUndoMove.single { it.uid == 1L }
        assertEquals(FolderMail.WAITS, restoredRep.place)
        assertEquals(app.caboose.folders.FolderFit.UNSURE, restoredRep.why)
        assertTrue(!restoredRep.byPerson)
        assertTrue(afterUndoMove.filter { it.uid in listOf(2L, 3L) }.all { it.place == FolderMail.OUT && it.why == "${app.caboose.folders.FolderFit.GROUPED}${app.caboose.folders.FolderFit.UNSURE}" && !it.byPerson })
        assertTrue(db.folders().mailsOnce(other).isEmpty())

        val receipt2 = work.move(from = shopping, mails = listOf(rep.id), to = other)!!
        val oldPromoted = work.decide(shopping, afterUndoMove.single { it.uid == 2L }.id, true)
        work.undoMove(receipt2)
        val afterGuardedUndo = db.folders().mailsOnce(shopping)
        assertEquals(FolderMail.WAITS, afterGuardedUndo.single { it.uid == 1L }.place)
        assertEquals(FolderMail.IN, afterGuardedUndo.single { it.uid == 2L }.place)
        assertTrue(afterGuardedUndo.single { it.uid == 2L }.byPerson)
        work.undo(shopping, mails = oldPromoted)
        db.folders().updateMails(listOf(db.folders().mailsOnce(shopping).single { it.uid == 2L }.copy(place = FolderMail.OUT, why = "${app.caboose.folders.FolderFit.GROUPED}${app.caboose.folders.FolderFit.UNSURE}", byPerson = false)))

        val repFull = Full(
            Header(uid = 1, from = "npm@registry.example", fromName = "", subject = "Successfully published pkg-a@1.0.0", dateMs = now + 1, messageId = "<1@wait.example>"),
            "me@example.test",
            Parsed(emptyMap(), "Published.", emptyList(), emptyList()),
        )
        val added = work.addMail(shopping, "1", repFull)
        assertEquals(FolderWork.PutStatus.MOVED_FROM_WAITS, added.status)
        val afterAdd = db.folders().mailsOnce(shopping)
        assertEquals(FolderMail.IN, afterAdd.single { it.uid == 1L }.place)
        assertTrue(afterAdd.single { it.uid == 1L }.byPerson)
        assertEquals(FolderMail.WAITS, afterAdd.single { it.uid == 2L }.place)
        assertEquals(app.caboose.folders.FolderFit.UNSURE, afterAdd.single { it.uid == 2L }.why)
        assertTrue(!afterAdd.single { it.uid == 2L }.byPerson)
        assertEquals(FolderMail.OUT, afterAdd.single { it.uid == 3L }.place)
        assertEquals("${app.caboose.folders.FolderFit.GROUPED}${app.caboose.folders.FolderFit.UNSURE}", afterAdd.single { it.uid == 3L }.why)

        work.unadd(shopping, listOf(added.mail.id), listOfNotNull(added.oldMail), emptyList())
        val afterUnadd = db.folders().mailsOnce(shopping)
        assertEquals(FolderMail.WAITS, afterUnadd.single { it.uid == 1L }.place)
        assertEquals(app.caboose.folders.FolderFit.UNSURE, afterUnadd.single { it.uid == 1L }.why)
        assertTrue(!afterUnadd.single { it.uid == 1L }.byPerson)
        assertTrue(afterUnadd.filter { it.uid in listOf(2L, 3L) }.all { it.place == FolderMail.OUT && it.why == "${app.caboose.folders.FolderFit.GROUPED}${app.caboose.folders.FolderFit.UNSURE}" && !it.byPerson })

        // Regular folders keep separate waiting rows from the same sender intact on unadd().
        val regular = db.folders().insert(Folder(name = "Work", state = Folder.KEPT, createdAt = now, checkedAt = now))
        val reg1 = FolderMail(folderId = regular, account = "1", box = "all", uid = 11, messageId = "<11@acme.example>", sender = "info@acme.example", subject = "One", at = now + 11, text = "One", place = FolderMail.WAITS, why = app.caboose.folders.FolderFit.UNSURE)
        val reg2 = FolderMail(folderId = regular, account = "1", box = "all", uid = 12, messageId = "<12@acme.example>", sender = "info@acme.example", subject = "Two", at = now + 12, text = "Two", place = FolderMail.WAITS, why = app.caboose.folders.FolderFit.UNSURE)
        db.folders().insertMails(listOf(reg1, reg2))
        val regAdded = work.addMail(regular, "1", Full(Header(uid = 11, from = "info@acme.example", fromName = "", subject = "One", dateMs = now + 11, messageId = "<11@acme.example>"), "me@example.test", Parsed(emptyMap(), "One", emptyList(), emptyList())))
        work.unadd(regular, listOf(regAdded.mail.id), listOfNotNull(regAdded.oldMail), emptyList())
        val afterRegUnadd = db.folders().mailsOnce(regular)
        assertTrue(afterRegUnadd.size == 2 && afterRegUnadd.all { it.place == FolderMail.WAITS && it.why == app.caboose.folders.FolderFit.UNSURE })
    }
}
