package app.caboose.folders

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.Configuration
import androidx.work.WorkManager
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.parseModels
import app.caboose.scan.PaperServer
import app.caboose.scan.PictureLook
import app.caboose.scan.Reader
import app.caboose.ui.GatewayLink
import app.caboose.work.Notif
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Old pictures kept as papers: looked at again, one rule for their words and entries, protected cases, rests and Undo. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OldPictureTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val dao = FolderDesk.dao(ctx)
    private lateinit var saved: Settings
    private val seeing = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}]}"""
    private val seeingDecide = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}},{"id":"decide-a","name":"decide-a","architecture":{"input_modalities":["text"],"output_modalities":["decisions"]}}]}"""
    private val noVision = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text"],"output_modalities":["text"]}}]}"""
    private val readerOnly = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text"],"output_modalities":["text"]}},{"id":"ocr-a","name":"Page OCR","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}},{"id":"decide-a","name":"decide-a","architecture":{"input_modalities":["text"],"output_modalities":["decisions"]}}]}"""

    private fun escape(t: String) = t.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
    private fun sse(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"${escape(text)}\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")

    private fun serve(list: String, reply: (RecordedRequest, String) -> MockResponse): MockWebServer {
        val srv = MockWebServer()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = reply(request, request.body.readUtf8())
        }
        srv.start()
        val url = srv.url("/").toString().trimEnd('/')
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")),
            jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"), ModelJob.Decisions to JobPick("", "decide-a")),
            onboarded = true, restored = false, lockOn = false) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(list), url = url, at = System.currentTimeMillis()), keep = false)
        GatewayLink.forget(ModelServer.FIRST)
        return srv
    }

    @Before fun up() {
        app.caboose.TestKeyStore.install()
        saved = prefs.value
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", key = "stand-in")),
            jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true, restored = false, lockOn = false) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(seeing), url = "http://127.0.0.1:1/", at = 1L), keep = false)
        GatewayLink.forget(ModelServer.FIRST)
        runBlocking { dao.clear() }
    }

    @After fun down() {
        prefs.update { saved }
        Catalog.forget(ModelServer.FIRST)
        GatewayLink.forget(ModelServer.FIRST)
        runBlocking { dao.clear() }
    }

    private fun picture(seed: Int = 0): ByteArray {
        val b = Bitmap.createBitmap(48, 36, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb((170 + seed * 17) % 250, (125 + seed * 11) % 250, 80))
        c.drawRect(10f, 10f, 30f, 28f, Paint().apply { color = Color.rgb(80, 55, 35) })
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private suspend fun folder(name: String = "Repair", kind: String = ""): Long =
        dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE, kind = kind))

    private class Old(val paper: Long, val parent: Long, val file: Long, val row: FolderMail)

    private suspend fun oldPic(id: Long, name: String = "IMG.jpg", seed: Int = 0, text: String = "re. m. > Al", paper: String = FolderMail.ATTACHED, part: Long = 0, bytes: ByteArray? = null): Old {
        val data = bytes ?: picture(seed)
        val parentId = if (part == 0L) dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo-${seed}@example>",
            sender = "office@kestrel.example", senderName = "Kestrel Laptops", subject = "Mail $name", at = 1, text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1)) else part
        val fileId = dao.insertFile(FolderFile(folderId = id, mailId = parentId, name = name, mime = "image/jpeg", size = data.size.toLong()))
        val f = FolderFile(id = fileId, folderId = id, mailId = parentId, name = name, mime = "image/jpeg", size = data.size.toLong())
        FolderFiles.file(ctx, f).also { it.parentFile?.mkdirs(); it.writeBytes(data) }
        val parent = dao.mailsOnce(id).first { it.id == parentId }
        val row = FolderPapers.of(parent, name, fileId, "", 1).copy(text = text, reader = Reader.SERVER, filesAt = 1, readAt = 1, lookedAt = 0, photoKind = "", photoBy = "")
        val pid = dao.insertMail(row)
        return Old(pid, parentId, fileId, row.copy(id = pid))
    }

    private fun entry(id: Long, paper: Long, kind: String = "event", words: String = "Chair broke", value: String = "", fix: String = "", confirmed: Boolean = false, quote: String = "re. m. > Al") =
        FolderEntry(folderId = id, kind = kind, words = words, value = value, quote = quote, source = FolderEntry.MAIL, sourceId = paper, at = 1, fix = fix, confirmed = confirmed)

    private fun outcomes(vararg list: PictureLook.Outcome): Pair<MutableList<String>, suspend (Settings, ByteArray) -> PictureLook.Outcome> {
        val calls = ArrayList<String>(); val rest = ArrayDeque(list.toList())
        return calls to { _, _ -> calls += "look"; rest.removeFirstOrNull() ?: PictureLook.Outcome.CouldNotLook }
    }

    @Test fun oldChairIsLookedAtOnceHidesItsWordsAndEntriesAndUndoBringsThemBack() = runBlocking {
        val id = folder()
        val old = oldPic(id, text = "re. m. > Al\nChair 404")
        dao.insertEntries(listOf(entry(id, old.paper, "event", "Chair broke"), entry(id, old.paper, "number", "Chair number", "404")))
        suspend fun state() = FolderState(dao.mailsOnce(id), dao.entriesOnce(id))
        assertEquals(2, state().timeline.size + state().numbers.size)
        val (calls, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals(1, FolderFiles.relook(ctx, id, look = look).tries)
        val after = dao.mailsOnce(id).single { it.id == old.paper }
        assertEquals("only the kind changed", old.row.text, after.text)
        assertEquals(PictureLook.THING, after.photoKind); assertEquals(PictureLook.BY_OLD, after.photoBy); assertTrue(after.lookedAt > 0)
        assertEquals(2, dao.entriesOnce(id).size)
        assertTrue(state().timeline.isEmpty() && state().numbers.isEmpty())
        val whole = FolderWhole(dao.one(id)!!, dao.mailsOnce(id), dao.entriesOnce(id))
        val page = FolderAsk.page(whole, 4000)
        assertFalse("no hidden entry or words in the model page: $page", "Chair broke" in page || "404" in page || "re. m." in page)
        assertFalse("no hidden words in search", "re. m." in FolderAsk.found(whole, listOf("re"), 2000))
        assertEquals("a second pass has nothing to look at", 0, FolderFiles.relook(ctx, id, look = look).tries)
        assertEquals(1, calls.size)
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } })
        assertEquals(1, w.undoOldLook(id))
        val back = dao.mailsOnce(id).single { it.id == old.paper }
        assertEquals("", back.photoKind); assertEquals(PictureLook.BY_PERSON, back.photoBy)
        assertEquals(2, state().timeline.size + state().numbers.size)
        val (calls2, look2) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals("the person's kind is never changed again", 0, FolderFiles.relook(ctx, id, look = look2).tries)
        assertEquals(0, calls2.size)
    }

    @Test fun aLabelOldPictureKeepsOnlyItsNumbersAndAProtectedOneIsNotLooked() = runBlocking {
        val id = folder()
        val label = oldPic(id, name = "type.jpg", text = "SN-44017\nTYPE 123", seed = 1)
        dao.insertEntries(listOf(entry(id, label.paper, "number", "Serial number", "SN-44017"), entry(id, label.paper, "event", "Type plate")))
        val letter = oldPic(id, name = "letter.jpg", text = "Your claim is open.", seed = 2)
        dao.insertEntries(listOf(entry(id, letter.paper, "step", "Pay", "20.00 EUR", fix = FolderEntry.MINE)))
        val (calls, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.LABEL, "A sticker.")))
        assertEquals(1, FolderFiles.relook(ctx, id, look = look).tries)
        assertEquals(1, calls.size)
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id))
        assertEquals(listOf("SN-44017"), state.numbers.filter { it.sourceId == label.paper }.map { it.value })
        assertTrue(state.timeline.none { it.sourceId == label.paper })
        val protected = dao.mailsOnce(id).single { it.id == letter.paper }
        assertEquals("a picture with a person's step is not looked at again", "step", protected.let { p -> dao.entriesOnce(id).single { it.sourceId == p.id }.kind })
        assertEquals("", protected.photoKind); assertEquals("", protected.photoBy)
    }

    @Test fun aRefusedOldPictureRestsAndDoesNotBlockTheNextAndTheServerAwayChangesNothing() = runBlocking {
        val id = folder()
        val first = oldPic(id, name = "a.jpg", text = "First words", seed = 3)
        val second = oldPic(id, name = "b.jpg", text = "Second words", seed = 4)
        val (calls, look) = outcomes(PictureLook.Outcome.Refused(400), PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        val r = FolderFiles.relook(ctx, id, look = look)
        assertEquals(2, r.tries); assertFalse(r.stopped)
        assertEquals(2, calls.size)
        val a = dao.mailsOnce(id).single { it.id == first.paper }
        val b = dao.mailsOnce(id).single { it.id == second.paper }
        assertEquals("", a.photoKind); assertEquals("", a.photoBy); assertEquals(0L, a.lookedAt)
        assertEquals(PictureLook.THING, b.photoKind); assertEquals(PictureLook.BY_OLD, b.photoBy)
        val told = FolderTold.of(dao.one(id)!!)
        assertEquals(1, told.pictureRests[first.file.toString()]?.tries)
        val (calls2, look2) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals(0, FolderFiles.relook(ctx, id, look = look2).tries); assertEquals(0, calls2.size)
        // The server is simply away before the pass: nothing is marked, rested or changed.
        val third = oldPic(id, name = "c.jpg", text = "Third words", seed = 5)
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(noVision), url = "http://127.0.0.1:1/", at = 1L), keep = false)
        val (callsAway, lookAway) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals(0, FolderFiles.relook(ctx, id, look = lookAway).tries); assertEquals(0, callsAway.size)
        val c0 = dao.mailsOnce(id).single { it.id == third.paper }
        assertEquals("", c0.photoKind); assertEquals("", c0.photoBy); assertEquals(0L, c0.lookedAt)
        assertTrue(FolderTold.of(dao.one(id)!!).pictureRests[third.file.toString()] == null)
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(seeing), url = "http://127.0.0.1:1/", at = 1L), keep = false)
        // A look that could not happen rests the picture and ends this pass; the next pass gets the next one's turn.
        val (calls3, look3) = outcomes(PictureLook.Outcome.CouldNotLook, PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        val r3 = FolderFiles.relook(ctx, id, look = look3)
        assertEquals(1, r3.tries); assertTrue(r3.stopped); assertEquals(1, calls3.size)
        val c = dao.mailsOnce(id).single { it.id == third.paper }
        assertEquals("", c.photoKind); assertEquals("", c.photoBy); assertEquals(0L, c.lookedAt)
        assertEquals(1, FolderTold.of(dao.one(id)!!).pictureRests[third.file.toString()]?.tries)
        val fourth = oldPic(id, name = "d.jpg", text = "Fourth words", seed = 7)
        val r4 = FolderFiles.relook(ctx, id, look = look3)
        assertEquals(1, r4.tries); assertFalse(r4.stopped); assertEquals(2, calls3.size)
        assertEquals(PictureLook.THING, dao.mailsOnce(id).single { it.id == fourth.paper }.photoKind)
        // Once its rest passes it is tried again.
        val toldNow = FolderTold.of(dao.one(id)!!)
        val thirdKey = third.file.toString()
        dao.setTold(id, FolderTold.write(toldNow.copy(pictureRests = toldNow.pictureRests.mapValues { if (it.key == thirdKey) it.value.copy(until = 0) else it.value })))
        val (calls4, look4) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals(1, FolderFiles.relook(ctx, id, most = 1, look = look4).tries); assertEquals(1, calls4.size)
        assertEquals(PictureLook.THING, dao.mailsOnce(id).single { it.id == third.paper }.photoKind)
    }

    @Test fun aLookThatEndsTheAppIsNotTriedAgain() = runBlocking {
        val id = folder()
        val old = oldPic(id, name = "crash.jpg", text = "Old words", seed = 6)
        var calls = 0
        val boom = object : Error("app ended") {}
        val r = runCatching { FolderFiles.relook(ctx, id, look = { _, _ -> calls++; throw boom }) }
        assertTrue(r.isFailure)
        assertEquals(1, calls)
        val after = dao.mailsOnce(id).single { it.id == old.paper }
        assertEquals("", after.photoKind); assertTrue("the mark stays before the request", after.lookedAt > 0)
        val (calls2, look2) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals(0, FolderFiles.relook(ctx, id, look = look2).tries); assertEquals(0, calls2.size)
        assertEquals("", dao.mailsOnce(id).single { it.id == old.paper }.photoKind)
    }

    @Test fun onlyASeeingServerLooksAndTwoHundredOldPicturesTakeAFewPerPass() = runBlocking {
        val id = folder()
        repeat(200) { i ->
            val o = oldPic(id, name = "p$i.jpg", text = "Old words $i", seed = i)
            dao.insertEntries(listOf(entry(id, o.paper, "event", "Fact $i")))
        }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(noVision), url = "http://127.0.0.1:1/", at = 1L), keep = false)
        val (calls, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals("without a seeing model nothing is looked at", 0, FolderFiles.relook(ctx, id, look = look).tries)
        assertEquals(0, calls.size)
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(seeing), url = "http://127.0.0.1:1/", at = 1L), keep = false)
        val (calls2, look2) = outcomes(*Array(6) { PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")) })
        assertEquals(3, FolderFiles.relook(ctx, id, look = look2).tries); assertEquals(3, calls2.size)
        assertEquals(3, dao.mailsOnce(id).count { it.photoBy == PictureLook.BY_OLD })
        assertEquals(3, FolderFiles.relook(ctx, id, look = look2).tries); assertEquals(6, calls2.size)
        assertEquals(6, dao.mailsOnce(id).count { it.photoBy == PictureLook.BY_OLD })
        assertEquals(200, dao.mailsOnce(id).count { it.isPaper })
    }

    @Test fun severalFoldersInOneRunShareOneBoundOfTries() = runBlocking {
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        val count = java.util.concurrent.atomic.AtomicInteger(0)
        val srv = serve(seeing) { _, _ ->
            count.incrementAndGet()
            MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"bad image\"}}")
        }
        try {
            val one = folder("One"); val two = folder("Two")
            repeat(2) { oldPic(one, name = "a$it.jpg", text = "Words $it", seed = 20 + it) }
            repeat(2) { oldPic(two, name = "b$it.jpg", text = "Words $it", seed = 30 + it) }
            FolderWatch.pass(ctx, last = true)
            assertEquals("the whole run tries at most three old pictures", 3, count.get())
            assertEquals("nothing is looked when every try is refused", 0, dao.allMails().count { it.photoBy == PictureLook.BY_OLD })
        } finally { srv.shutdown() }
    }

    @Test fun theWholePassEndsAtTheFirstCouldNotLook() = runBlocking {
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        val count = java.util.concurrent.atomic.AtomicInteger(0)
        val srv = serve(seeing) { _, _ ->
            val n = count.incrementAndGet()
            if (n == 1) MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"bad image\"}}")
            else MockResponse().setResponseCode(500).setBody("{}")
        }
        try {
            val one = folder("One"); val two = folder("Two")
            repeat(2) { oldPic(one, name = "a$it.jpg", text = "Words $it", seed = 40 + it) }
            val later = oldPic(two, name = "b.jpg", text = "Later words", seed = 50)
            FolderWatch.pass(ctx, last = true)
            assertEquals("the pass stops after the first look that could not happen", 2, count.get())
            assertEquals("the next folder is not tried in this pass", "", dao.mailsOnce(two).single { it.id == later.paper }.photoKind)
        } finally { srv.shutdown() }
    }

    @Test fun aTextReadersUncertainAnswerLeavesAnOldLetterAPaper() = runBlocking {
        val srv = serve(readerOnly) { request, body ->
            when {
                request.path.orEmpty().startsWith("/v1/systemone") -> MockResponse().setBody("""{"answers":{"answer":{"type":"noul","noul":0.2}}}""")
                body.contains("Look at the picture") -> sse("Dear customer, your claim KL-4471902 is open.")
                body.contains("Do these words come from a printed document") -> sse("no")
                else -> sse("no")
            }
        }
        try {
            val id = folder()
            val old = oldPic(id, name = "letter.jpg", text = "Dear customer, your claim KL-4471902 is open.")
            dao.insertEntries(listOf(entry(id, old.paper, "event", "Claim is open"), entry(id, old.paper, "number", "Claim number", "KL-4471902")))
            val r = FolderFiles.relook(ctx, id)
            assertEquals(1, r.tries)
            val after = dao.mailsOnce(id).single { it.id == old.paper }
            assertEquals("a text reader's uncertain answer stays a paper", PictureLook.PAPER, after.photoKind)
            assertEquals("", after.photoBy)
            val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id))
            assertTrue("the letter's event still counts", state.timeline.any { it.words == "Claim is open" })
            assertEquals(listOf("KL-4471902"), state.numbers.map { it.value })
        } finally { srv.shutdown() }
    }

    @Test fun readItAgainAfterUndoReadsAsAPaperAndNeverHidesItAgain() = runBlocking {
        val srv = serve(seeing) { _, body ->
            if (body.contains("Look at the picture")) sse("label\nA sticker.\nSN-44017")
            else sse("Dear customer, your claim KL-4471902 is open.")
        }
        try {
            val id = folder()
            val old = oldPic(id, name = "letter.jpg", text = "Dear customer, your claim KL-4471902 is open.")
            dao.insertEntries(listOf(entry(id, old.paper, "event", "Claim is open", quote = "Dear customer, your claim KL-4471902 is open.")))
            val (_, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
            assertEquals(1, FolderFiles.relook(ctx, id, look = look).tries)
            val work = FolderDesk.work(ctx)
            assertEquals(1, work.undoOldLook(id))
            assertEquals("", dao.mailsOnce(id).single { it.id == old.paper }.photoKind)
            val said = FolderFiles.again(ctx, dao.mailsOnce(id).single { it.id == old.paper })
            assertNull("the words are read as a paper without an error: $said", said)
            val after = dao.mailsOnce(id).single { it.id == old.paper }
            assertEquals("Read it again after Undo keeps it a paper", PictureLook.PAPER, after.photoKind)
            assertEquals(PictureLook.BY_PERSON, after.photoBy)
            assertTrue("its words are not hidden again", FolderState(dao.mailsOnce(id), dao.entriesOnce(id)).timeline.any { it.words == "Claim is open" })
        } finally { srv.shutdown() }
    }

    @Test fun undoAfterARestoreFromTheOtherPhoneBringsTheWordsBack() = runBlocking {
        val json = Json { ignoreUnknownKeys = true }
        val doc = json.parseToJsonElement(javaClass.getResource("/picture-backup.json")!!.readText()).jsonObject
        val current = json.decodeFromString<FolderCopy>(doc.getValue("current").toString())
        FolderDesk.replace(ctx, current)
        val before = FolderState(dao.mailsOnce(1), dao.entriesOnce(1))
        assertTrue("the restored thing hides its words and entries", before.timeline.isEmpty() && before.numbers.isEmpty())
        assertEquals(1, FolderDesk.work(ctx).undoOldLook(1))
        val after = dao.mailsOnce(1).single { it.id == 7L }
        assertEquals("", after.photoKind); assertEquals(PictureLook.BY_PERSON, after.photoBy)
        val state = FolderState(dao.mailsOnce(1), dao.entriesOnce(1))
        assertTrue(state.timeline.any { it.words == "Chair broke" })
        assertEquals(listOf("404"), state.numbers.map { it.value })
        val (calls, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals(0, FolderFiles.relook(ctx, 1, look = look).tries); assertEquals(0, calls.size)
    }

    @Test fun aDueReminderSpeaksBeforeASlowOldPictureLook() = runBlocking {
        if (!WorkManager.isInitialized()) WorkManager.initialize(ctx, Configuration.Builder().build())
        shadowOf(ctx).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        Notif.channels(ctx)
        val nm = ctx.getSystemService(NotificationManager::class.java)
        val zone = TimeZone.getDefault(); val offset = 12 - java.time.ZonedDateTime.now(ZoneOffset.UTC).hour
        TimeZone.setDefault(TimeZone.getTimeZone(ZoneId.ofOffset("UTC", ZoneOffset.ofHours(offset))))
        val seen = CountDownLatch(1); val release = CountDownLatch(1)
        val srv = serve(seeing) { _, body ->
            if (body.contains("Look at the picture")) {
                seen.countDown()
                release.await(5, TimeUnit.SECONDS)
                MockResponse().setResponseCode(500).setBody("{}")
            } else MockResponse().setResponseCode(500).setBody("{}")
        }
        try {
            val now = System.currentTimeMillis(); val today = java.time.LocalDate.now()
            val id = dao.insert(Folder(name = "Reminder", state = Folder.KEPT, createdAt = now - 60_000, checkedAt = now, seenAt = now - 60_000, said = Folder.NONE))
            oldPic(id, name = "old.jpg", text = "Old words", seed = 60)
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", words = "Send the form", who = "person", due = today.toString(),
                quote = "Please send the form today.", source = FolderEntry.SAID, sourceId = -1L, at = now, fix = FolderEntry.MINE, fixedAt = now)))
            val job = launch(Dispatchers.IO) { FolderWatch.pass(ctx, last = true) }
            withContext(Dispatchers.IO) { assertTrue("the slow look reached the server", seen.await(5, TimeUnit.SECONDS)) }
            val shown = nm.activeNotifications.filter { it.notification.flags and Notification.FLAG_GROUP_SUMMARY == 0 }.map { s ->
                val e = s.notification.extras
                listOf(e.getCharSequence(Notification.EXTRA_TITLE), e.getCharSequence(Notification.EXTRA_TEXT), e.getCharSequence(Notification.EXTRA_BIG_TEXT)).joinToString("\n")
            }
            assertTrue("the due reminder is out while the look still waits: $shown", shown.any { "Send the form" in it })
            release.countDown()
            withTimeout(5000) { job.join() }
        } finally {
            release.countDown()
            srv.shutdown()
            TimeZone.setDefault(zone)
            nm.cancelAll()
        }
    }

    @Test fun aScreenStaysAPaperWithoutTheRelookLine() = runBlocking {
        val id = folder()
        val old = oldPic(id, name = "screen.jpg", text = "Your booking is confirmed.")
        dao.insertEntries(listOf(entry(id, old.paper, "event", "Booking on screen")))
        val (_, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.SCREEN, "A phone screen.")))
        assertEquals(1, FolderFiles.relook(ctx, id, look = look).tries)
        val after = dao.mailsOnce(id).single { it.id == old.paper }
        assertEquals(PictureLook.SCREEN, after.photoKind)
        assertEquals("a screen still counts all its words, so no relook line", "", after.photoBy)
        assertTrue(FolderState(dao.mailsOnce(id), dao.entriesOnce(id)).timeline.any { it.words == "Booking on screen" })
    }

    @Test fun coveredAndHealthPaperIdsProtectTheirPictures() = runBlocking {
        val id = folder()
        val covered = oldPic(id, name = "covered.jpg", text = "Covered words", seed = 70)
        val health = oldPic(id, name = "health.jpg", text = "Health words", seed = 71)
        dao.insertEntries(listOf(entry(id, covered.paper, "event", "Covered fact"), entry(id, health.paper, "event", "Health fact")))
        dao.setTold(id, FolderTold.write(FolderTold(covered = listOf(covered.paper), health = listOf(health.paper))))
        val (calls, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")), PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals(0, FolderFiles.relook(ctx, id, look = look).tries)
        assertEquals(0, calls.size)
        assertEquals("", dao.mailsOnce(id).single { it.id == covered.paper }.photoKind)
        assertEquals("", dao.mailsOnce(id).single { it.id == health.paper }.photoKind)
    }

    @Test fun twoCopiesShowAndUndoAsOneAndMoveKeepsTheKind() = runBlocking {
        val id = folder(); val other = dao.insert(Folder(name = "Other", state = Folder.KEPT, createdAt = 2, checkedAt = 2, said = Folder.NONE))
        val first = oldPic(id, name = "shared.jpg", text = "Old words", seed = 9)
        val parent = dao.mailsOnce(id).first { it.id == first.parent }
        val copy = dao.insertMail(FolderPapers.twin(parent, "shared.jpg", first.file, 2))
        dao.insertEntries(listOf(entry(id, copy, "event", "Copy fact")))
        val (_, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals(1, FolderFiles.relook(ctx, id, look = look).tries)
        assertEquals(PictureLook.THING, dao.mailsOnce(id).single { it.id == first.paper }.photoKind)
        assertEquals("", dao.mailsOnce(id).single { it.id == copy }.photoKind)
        assertTrue(FolderState(dao.mailsOnce(id), dao.entriesOnce(id)).timeline.isEmpty())
        val w = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ -> "{}" } })
        assertNotNull(w.move(id, listOf(first.paper), emptyList(), other))
        assertTrue(FolderState(dao.mailsOnce(other), dao.entriesOnce(other)).timeline.isEmpty())
        assertEquals(1, w.undoOldLook(other))
        assertTrue(FolderState(dao.mailsOnce(other), dao.entriesOnce(other)).timeline.any { it.words == "Copy fact" })
    }

    @Test fun aFailedLookAtACoveredHealthPictureDoesNotMarkItCovered() = runBlocking {
        val id = folder("Health", Folder.HEALTH)
        val bytes = javaClass.classLoader!!.getResourceAsStream("health-printout.png")!!.readBytes()
        val old = oldPic(id, name = "printout.jpg", text = "Health words", bytes = bytes)
        dao.insertEntries(listOf(entry(id, old.paper, "event", "Health fact")))
        val (calls, look) = outcomes(PictureLook.Outcome.CouldNotLook)
        val r = FolderFiles.relook(ctx, id, look = look)
        assertEquals(1, r.tries); assertEquals(1, calls.size)
        assertFalse("a failed look must not record the code as covered", old.paper in FolderTold.of(dao.one(id)!!).covered)
        assertEquals("", dao.mailsOnce(id).single { it.id == old.paper }.photoKind)
        val told = FolderTold.of(dao.one(id)!!)
        dao.setTold(id, FolderTold.write(told.copy(pictureRests = emptyMap())))
        val (_, look2) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        assertEquals("without a covered mark the picture is tried again", 1, FolderFiles.relook(ctx, id, look = look2).tries)
        assertTrue("a finished look records the covered code", old.paper in FolderTold.of(dao.one(id)!!).covered)
    }

    @Test fun anUnreadableOldPictureCostsNoTrySoTheNextIsLooked() = runBlocking {
        val id = folder()
        val missing = (0..2).map { oldPic(id, name = "missing$it.jpg", text = "Missing words $it", seed = 80 + it) }
        missing.forEach { old -> FolderFiles.file(ctx, dao.allFiles().first { it.id == old.file }).delete() }
        val next = oldPic(id, name = "next.jpg", text = "Next words", seed = 90)
        val (calls, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.THING, "A chair.")))
        val r = FolderFiles.relook(ctx, id, look = look)
        assertEquals("an unreadable file costs no try", 1, r.tries)
        assertEquals(1, calls.size)
        assertEquals(PictureLook.THING, dao.mailsOnce(id).single { it.id == next.paper }.photoKind)
        missing.forEach { old ->
            val after = dao.mailsOnce(id).single { it.id == old.paper }
            assertEquals("", after.photoKind); assertEquals(0L, after.lookedAt)
        }
        assertTrue(FolderTold.of(dao.one(id)!!).pictureRests.isEmpty())
    }

    @Test fun readItAgainOnAnOldLabelClearsPhotoByAndTheLine() = runBlocking {
        val srv = serve(seeing) { _, body ->
            if (body.contains("Look at the picture")) sse("paper\nDear customer, your claim KL-4471902 is open.")
            else sse("no")
        }
        try {
            val id = folder()
            val old = oldPic(id, name = "label.jpg", text = "SN-44017\nTYPE 123")
            val (_, look) = outcomes(PictureLook.Outcome.Stated(PictureLook.Look(PictureLook.LABEL, "A sticker.", listOf("SN-44017"))))
            assertEquals(1, FolderFiles.relook(ctx, id, look = look).tries)
            assertEquals(PictureLook.BY_OLD, dao.mailsOnce(id).single { it.id == old.paper }.photoBy)
            val said = FolderFiles.again(ctx, dao.mailsOnce(id).single { it.id == old.paper })
            assertNull("Read it again reads it as a paper: $said", said)
            val after = dao.mailsOnce(id).single { it.id == old.paper }
            assertEquals(PictureLook.PAPER, after.photoKind)
            assertEquals("Read it again clears the old mark so the line goes", "", after.photoBy)
            assertEquals(0, dao.mailsOnce(id).count { it.isPaper && it.photoBy == PictureLook.BY_OLD })
        } finally { srv.shutdown() }
    }
}
