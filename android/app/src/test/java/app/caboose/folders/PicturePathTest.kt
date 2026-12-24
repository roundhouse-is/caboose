package app.caboose.folders

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.pdf.PdfDocument
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.parseModels
import app.caboose.scan.PictureLook
import app.caboose.scan.PictureRest
import app.caboose.scan.Reader
import app.caboose.ui.GatewayLink
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream

/**
 * The picture cases through the real path the app already had: a picture of a mail kept as a paper, the server reader, the words of
 * [app.caboose.scan.PaperRead] and [FolderPapers.ready]. It compiles on main too, so the proof of the fix is an assertion there.
 */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PicturePathTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val dao = FolderDesk.dao(ctx)
    private val server = MockWebServer()
    private lateinit var url: String
    private lateinit var saved: Settings
    private val requests = ArrayList<String>()
    private val paths = ArrayList<String>()

    private val seeing = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}},{"id":"decide-a","name":"decide-a","architecture":{"input_modalities":["text"],"output_modalities":["decisions"]}}]}"""
    private val seeingOnly = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}]}"""
    private val thingAnswer = "thing\nA chair with a broken leg on a wooden table.\nre. m.> Al"

    @Volatile private var answer: String = thingAnswer
    @Volatile private var decision: String = """{"answers":{"answer":{"type":"noul","noul":0.9}}}"""
    @Volatile private var fail: Boolean = false
    @Volatile private var refuse: Boolean = false
    @Volatile private var refuseFirst: Int = 0
    @Volatile private var wordAnswer: String = "yes"
    @Volatile private var entriesBody: String = """{"entries":[]}"""
    @Volatile private var healthBody: String = "{}"

    @Before fun up() {
        app.caboose.TestKeyStore.install()
        requests.clear(); paths.clear(); answer = thingAnswer; decision = """{"answers":{"answer":{"type":"noul","noul":0.9}}}"""; fail = false; refuse = false; refuseFirst = 0; wordAnswer = "yes"; entriesBody = """{"entries":[]}"""; healthBody = "{}"
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8(); requests += body; paths += request.path.orEmpty()
                if (fail) return MockResponse().setResponseCode(500).setBody("{}")
                if (body.contains("Look at the picture") && (refuse || refuseFirst > 0)) {
                    if (refuseFirst > 0) refuseFirst--
                    return MockResponse().setResponseCode(400).setBody("{\"error\":{\"message\":\"bad image\"}}")
                }
                if (request.path!!.startsWith("/v1/systemone")) return MockResponse().setBody(decision)
                if (body.contains("Do these words come from a printed document")) return sse(wordAnswer)
                if (body.contains("health folder")) return sse(healthBody)
                val text = if (body.contains("Look at the picture") || body.contains("Return the text in reading order")) answer else entriesBody
                return sse(text)
            }
        }
        server.start()
        url = server.url("/").toString().trimEnd('/')
        saved = prefs.value
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")),
            jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"), ModelJob.Decisions to JobPick("", "decide-a")), onboarded = true, restored = false) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(seeing), url = url, at = System.currentTimeMillis()), keep = false)
        GatewayLink.forget(ModelServer.FIRST)
        runBlocking { dao.clear() }
    }

    @After fun down() {
        runBlocking { FolderDesk.idle() }
        prefs.update { saved }
        Catalog.forget(ModelServer.FIRST)
        GatewayLink.forget(ModelServer.FIRST)
        server.shutdown()
        runBlocking { dao.clear() }
    }

    private fun escape(t: String) = t.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
    private fun sse(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        buildJsonObject {
            put("model", "stand-in")
            putJsonArray("choices") {
                addJsonObject {
                    put("index", 0)
                    putJsonObject("delta") { put("content", text) }
                    put("finish_reason", "stop")
                }
            }
        }.let { "data: $it\n\ndata: [DONE]\n\n" })

    private fun picture(seed: Int = 0): ByteArray {
        val b = Bitmap.createBitmap(480, 360, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        c.drawColor(Color.rgb((170 + seed * 17) % 250, (125 + seed * 11) % 250, (80 + seed * 7) % 250))
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.rgb(80, 55, 35) }
        c.drawRect(180f + seed, 160f, 300f + seed, 280f, p)
        return ByteArrayOutputStream().also { b.compress(Bitmap.CompressFormat.JPEG, 90, it) }.toByteArray()
    }

    private fun scannedPdf(): ByteArray {
        val stream = "0.2 0.2 0.3 rg 40 40 200 80 re f"
        val objects = listOf(
            "<< /Type /Catalog /Pages 2 0 R >>",
            "<< /Type /Pages /Kids [3 0 R] /Count 1 >>",
            "<< /Type /Page /Parent 2 0 R /MediaBox [0 0 300 400] /Contents 4 0 R /Resources << >> >>",
            "<< /Length ${stream.length} >>\nstream\n$stream\nendstream",
        )
        val sb = StringBuilder("%PDF-1.4\n")
        val offsets = ArrayList<Int>()
        for ((i, o) in objects.withIndex()) {
            offsets += sb.length
            sb.append("${i + 1} 0 obj\n$o\nendobj\n")
        }
        val xref = sb.length
        sb.append("xref\n0 ${objects.size + 1}\n0000000000 65535 f \n")
        offsets.forEach { sb.append(it.toString().padStart(10, '0') + " 00000 n \n") }
        sb.append("trailer\n<< /Size ${objects.size + 1} /Root 1 0 R >>\nstartxref\n$xref\n%%EOF\n")
        return sb.toString().toByteArray(Charsets.ISO_8859_1)
    }

    private suspend fun folder(name: String = "Repair", kind: String = ""): Long = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = 1, checkedAt = 1, kind = kind))

    private suspend fun addPicture(id: Long, bytes: ByteArray = picture(), added: Boolean = false, paper: String = FolderMail.CAMERA): Pair<Long, Long> {
        val parent = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo@example>",
            sender = "office@kestrel-laptops.example", senderName = "Kestrel Laptops", subject = "A photo of the chair", at = 1,
            text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val fileId = dao.insertFile(FolderFile(folderId = id, mailId = parent, name = "IMG_4471.jpg", mime = "image/jpeg", size = bytes.size.toLong()))
        val file = FolderFile(id = fileId, folderId = id, mailId = parent, name = "IMG_4471.jpg", mime = "image/jpeg", size = bytes.size.toLong())
        FolderFiles.file(ctx, file).also { it.parentFile?.mkdirs(); it.writeBytes(bytes) }
        val row = if (added) FolderPapers.added(id, paper, "IMG_4471.jpg", 1).copy(paper = paper, file = fileId)
            else FolderPapers.of(dao.mailsOnce(id).first { it.id == parent }, "IMG_4471.jpg", fileId, "", 1)
        val paperId = dao.insertMail(row)
        return paperId to fileId
    }

    private suspend fun addPictureInMail(id: Long, uid: Long, bytes: ByteArray = picture(), name: String = "IMG_4471.jpg", sender: String = "office@kestrel-laptops.example"): Pair<Long, Long> {
        val parent = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = uid, messageId = "<photo-$uid@example>",
            sender = sender, senderName = "Kestrel Laptops", subject = "Mail $uid", at = uid, text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val fileId = dao.insertFile(FolderFile(folderId = id, mailId = parent, name = name, mime = "image/jpeg", size = bytes.size.toLong()))
        val stored = FolderFile(id = fileId, folderId = id, mailId = parent, name = name, mime = "image/jpeg", size = bytes.size.toLong())
        FolderFiles.file(ctx, stored).also { it.parentFile?.mkdirs(); it.writeBytes(bytes) }
        val paperId = dao.insertMail(FolderPapers.of(dao.mailsOnce(id).first { it.id == parent }, name, fileId, "", uid))
        return paperId to fileId
    }

    private fun lookRequests() = requests.count { "Look at the picture" in it }

    @Test fun aThingKeptAsAPaperKeepsNoWordsAndIsNotReadyForEntries() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("a thing keeps no words", "", after.text)
        assertFalse("a thing is not ready for entries", FolderPapers.ready(after, dao.mailsOnce(id)))
        assertEquals("A chair with a broken leg on a wooden table.", FolderPapers.title(after))
    }

    @Test fun aServerAwayLeavesANewPictureWaiting() = runBlocking {
        fail = true
        val id = folder()
        val (paperId, _) = addPicture(id)
        val before = dao.mailsOnce(id).first { it.id == paperId }
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("nothing is kept as words or entries, and it is not marked as read", before, after)
        assertEquals(0L, after.filesAt)
        assertTrue("the model was asked", requests.any { "Look at the picture" in it })
        // The server is back: the next read of the folder looks at it.
        fail = false
        FolderFiles.keep(ctx, id)
        val later = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals(PictureLook.THING, later.photoKind)
        assertEquals("A chair with a broken leg on a wooden table.", later.shows)
        assertTrue(later.filesAt > 0)
    }

    @Test fun aPlainTextAnswerOfAReadingModelKeepsTheServersWords() = runBlocking {
        answer = "Dear customer, your claim KL-4471902 is open.\nPlease reply within 14 days."
        val id = folder()
        val (paperId, _) = addPicture(id)
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertTrue(after.text, "Dear customer" in after.text && "14 days" in after.text)
        assertEquals(PictureLook.PAPER, after.photoKind)
        assertEquals(Reader.SERVER, after.reader)
        assertEquals("the look asked once and the decision model once", 2, requests.size)
        assertTrue("the decision model was asked whether the words come from a document", requests[1].contains("come from a printed document"))
    }

    @Test fun aLongReceiptKeepsItsTotal() = runBlocking {
        val lines = (1..150).joinToString("\n") { "Item $it   1,00 EUR" } + "\nTotal 150,00 EUR"
        answer = "paper\n\n$lines"
        val id = folder()
        val (paperId, _) = addPicture(id)
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertTrue(after.text, "Item 1 " in after.text && "Item 150 " in after.text && "Total 150,00 EUR" in after.text)
    }

    @Test fun aCutAnswerKeepsTheLinesThatArrived() = runBlocking {
        val lines = (1..40).joinToString("\n") { "Line $it" }
        answer = "paper\n\n$lines\nLine 41 2,00"
        val id = folder()
        val (paperId, _) = addPicture(id)
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals(41, after.text.lines().size)
        assertEquals("Line 41 2,00", after.text.lines().last())
    }

    @Test fun aPersonNamedPictureUsesMainsTextRequest() = runBlocking {
        answer = "Summe 5,90 EUR\nDanke"
        val id = folder("Lab", Folder.HEALTH)
        val (paperId, _) = addPicture(id, added = true, paper = FolderMail.CAMERA)
        FolderFiles.keep(ctx, id)
        val added = dao.mailsOnce(id).first { it.id == paperId }
        assertTrue("the named picture keeps the reading: ${added.text}", "Summe 5,90 EUR" in added.text)
        assertTrue(requests.any { "Return the text in reading order" in it })
        assertFalse("the named picture is not classified", requests.any { "Look at the picture" in it })
    }

    @Test fun aDamagedPictureIsUnsureAndTheNextOneIsRead() = runBlocking {
        val id = folder()
        val (badId, _) = addPicture(id, bytes = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 1, 2, 3))
        val (goodId, _) = addPicture(id)
        answer = "paper\n\nDear customer, your claim is open."
        FolderFiles.keep(ctx, id)
        val bad = dao.mailsOnce(id).first { it.id == badId }
        val good = dao.mailsOnce(id).first { it.id == goodId }
        assertEquals(PictureLook.UNSURE, bad.photoKind)
        assertEquals("", bad.text)
        assertTrue("a damaged new picture is marked as looked at", bad.lookedAt > 0)
        assertTrue("the next picture is reached", "Dear customer" in good.text)
    }

    @Test fun coveredCodesInALookedHealthPictureAreRecorded() = runBlocking {
        val id = folder("Health", Folder.HEALTH)
        val bytes = javaClass.getResourceAsStream("/health-printout.png")!!.readBytes()
        val (paperId, _) = addPicture(id, bytes = bytes)
        FolderFiles.keep(ctx, id)
        assertTrue("the look covered the code and recorded it", paperId in FolderTold.of(dao.one(id)!!).covered)
    }

    @Test fun aHealthPaperWhoseValuesWereReadKeepsThemWhenReadAsAPaper() = runBlocking {
        val id = folder("Health", Folder.HEALTH)
        val (paperId, _) = addPicture(id)
        val page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        healthBody = """{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"""
        val old = dao.mailsOnce(id).first { it.id == paperId }.copy(text = page, reader = Reader.SERVER, filesAt = 5, readAt = 5, photoKind = "", shows = "", lookedAt = 0)
        val parent = dao.mailsOnce(id).first { it.id == old.part }.copy(text = "")
        dao.updateMails(listOf(old, parent))
        val work = FolderDesk.work(ctx)
        work.healthRead(id)
        assertEquals("the first read asks for health values", 1, requests.count { "health folder" in it })
        assertEquals(1, dao.entriesOnce(id).count { it.kind == "diagnosis" })
        assertTrue("the paper is marked read for health", paperId in FolderTold.of(dao.one(id)!!).health)
        answer = "label\n\nSN-44017"
        FolderFiles.again(ctx, dao.mailsOnce(id).first { it.id == paperId })
        val labeled = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals(PictureLook.LABEL, labeled.photoKind)
        assertEquals("", labeled.shows)
        assertTrue("the label offers Read it as a paper", PictureLook.menuAsPaper(labeled))
        answer = page
        FolderFiles.readAsPaper(ctx, dao.mailsOnce(id).first { it.id == paperId })
        FolderDesk.rest(ctx, id).join()
        assertTrue("the paper keeps its health read mark", paperId in FolderTold.of(dao.one(id)!!).health)
        assertEquals("the new words are read for values once more", 2, requests.count { "health folder" in it })
        assertEquals("the first values stay once", 1, dao.entriesOnce(id).count { it.kind == "diagnosis" })
    }

    @Test fun aHealthPaperWithoutValuesGetsThemFromItsNewWords() = runBlocking {
        val id = folder("Health", Folder.HEALTH)
        val (paperId, _) = addPicture(id)
        val page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        healthBody = """{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G"}]}"""
        val row = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "Prxs Dr", reader = Reader.PHONE, filesAt = 5, readAt = 5, photoKind = PictureLook.PAPER, lookedAt = 5)
        dao.updateMails(listOf(row, dao.mailsOnce(id).first { it.id == row.part }.copy(text = "")))
        assertFalse(paperId in FolderTold.of(dao.one(id)!!).health)
        answer = page
        FolderFiles.again(ctx, row)
        FolderDesk.idle()
        assertEquals(page, dao.mailsOnce(id).first { it.id == paperId }.text)
        assertEquals("the values of the new words", 1, dao.entriesOnce(id).count { it.kind == "diagnosis" })
    }

    /** Leaving a page tidies the files. An order that is copied in that moment has a row before it has a file. */
    @Test fun aCopiedPaperKeepsItsRowAndFileWhileTheFilesAreTidied() = runBlocking {
        val id = folder(); val fileId = addPicture(id).second; val old = dao.allFiles().first { it.id == fileId }
        val copying = async(Dispatchers.IO) {
            (1..150).map { n ->
                val mail = dao.insertMail(FolderPapers.added(id, FolderMail.CAMERA, "Copy $n", 1))
                FolderFiles.duplicate(ctx, old, id, mail).also { dao.setPaper(mail, it) }
            }
        }
        while (copying.isActive) FolderFiles.tidy(ctx)
        val rows = dao.allFiles().associateBy { it.id }
        assertEquals("copies without their row or file", emptyList<Long>(), copying.await().filter { c -> rows[c]?.let { FolderFiles.file(ctx, it).isFile } != true })
    }

    /** The cases of health-again.json: Read it again brings better words, and what the person did with a value stays. */
    @Test fun aSecondReadingOfAHealthPaperNeitherDoublesNorBringsBack() = runBlocking {
        val doc = Json.parseToJsonElement(javaClass.getResource("/health-again.json")!!.readText()).jsonObject
        for ((n, c) in doc["cases"]!!.jsonArray.map { it.jsonObject }.withIndex()) {
            val pages = (c["pages"] ?: doc["pages"]!!).jsonArray.map { p -> p.jsonArray.joinToString("\n") { it.jsonPrimitive.content } }; val answers = (c["answers"] ?: doc["answers"]!!).jsonArray
            val name = c["name"]!!.jsonPrimitive.content; val id = folder("Health", Folder.HEALTH)
            val (paperId, _) = addPicture(id, picture(n))
            val row = dao.mailsOnce(id).first { it.id == paperId }.copy(text = pages[0], reader = Reader.PHONE, filesAt = 5, readAt = 5, photoKind = PictureLook.PAPER, lookedAt = 5)
            dao.updateMails(listOf(row, dao.mailsOnce(id).first { it.id == row.part }.copy(text = "")))
            c["own"]?.jsonPrimitive?.content?.let { dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "medicine", value = it, words = "10 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = 1, fix = FolderEntry.MINE))) }
            val work = FolderDesk.work(ctx)
            healthBody = answers[0].toString(); work.healthRead(id)
            val first = dao.entriesOnce(id).filter { it.sourceId == paperId }
            assertEquals("$name: the first reading", 3, first.size)
            when (c["person"]!!.jsonPrimitive.content) {
                "keep" -> first.forEach { work.keepEntry(id, it.id) }
                "remove" -> first.forEach { work.takeOut(id, it.id) }
                "rename" -> first.first { it.kind == "medicine" }.let { work.correct(id, it.copy(value = "Ramipril Beispiel")) }
            }
            healthBody = answers[1].toString(); answer = pages[1]
            val told = FolderFiles.again(ctx, dao.mailsOnce(id).first { it.id == paperId })
            assertEquals("$name: the second words, $told", pages[1], dao.mailsOnce(id).first { it.id == paperId }.text)
            FolderDesk.rest(ctx, id).join(); FolderDesk.idle()
            val now = dao.entriesOnce(id).map { "${it.kind}|${it.value}|${it.words}|${if (it.gone) "gone" else if (it.sure) "kept" else "waits"}" }
            assertEquals(name, c["want"]!!.jsonArray.map { it.jsonPrimitive.content }.sorted(), now.sorted())
        }
    }

    @Test fun aHealthLabelTurnedIntoAPaperIsReadForValuesOnce() = runBlocking {
        val id = folder("Health", Folder.HEALTH)
        val (paperId, _) = addPicture(id)
        val page = "Praxis Dr. Beispiel\nKöln, 03.11.2026\nDiagnosen:\nArterielle Hypertonie I10.90 G (Dauerdiagnose)"
        healthBody = """{"letter_date":"2026-11-03","date_quote":"Köln, 03.11.2026","diagnoses":[{"words":"Arterielle Hypertonie","translation":"High blood pressure","code":"I10.90","certainty":"G","chronic_quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)","quote":"Arterielle Hypertonie I10.90 G (Dauerdiagnose)"}]}"""
        val label = dao.mailsOnce(id).first { it.id == paperId }.copy(text = page, reader = Reader.SERVER, filesAt = 5, readAt = 5, photoKind = PictureLook.LABEL, shows = "", lookedAt = 5)
        val parent = dao.mailsOnce(id).first { it.id == label.part }.copy(text = "")
        dao.updateMails(listOf(label, parent))
        assertTrue("the label was never read for health", paperId !in FolderTold.of(dao.one(id)!!).health)
        assertTrue("the label offers Read it as a paper", PictureLook.menuAsPaper(label))
        answer = page
        FolderFiles.readAsPaper(ctx, dao.mailsOnce(id).first { it.id == paperId })
        FolderDesk.rest(ctx, id).join()
        assertEquals("the paper is read for its health values once", 1, requests.count { "health folder" in it })
        assertEquals("its values are stored once", 1, dao.entriesOnce(id).count { it.kind == "diagnosis" })
    }

    @Test fun aPaperReadByAnOlderBuildIsNotLookedAtByItself() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        val old = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "Old words", reader = Reader.SERVER, filesAt = 5, readAt = 5, photoKind = "", shows = "", lookedAt = 0)
        dao.updateMails(listOf(old))
        FolderFiles.keep(ctx, id)
        assertTrue("no look was sent for an old paper", requests.isEmpty())
        assertEquals("the old paper keeps its words and marks", old, dao.mailsOnce(id).first { it.id == paperId })
    }

    @Test fun aServerKnownAwayIsCouldNotLookNotUnsure() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        val before = dao.mailsOnce(id).first { it.id == paperId }
        GatewayLink.set(ModelServer.FIRST, app.caboose.ui.Link.Down, "away")
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("nothing is kept as words, kind or mark while the server is known away", before, after)
        assertEquals(0L, after.filesAt)
        assertEquals(0, server.requestCount)
    }

    @Test fun plainTextWithNoDecisionModelAsksTheSmallModelAndKeepsTheWords() = runBlocking {
        prefs.update { it.copy(jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"))) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(seeingOnly), url = url, at = System.currentTimeMillis()), keep = false)
        answer = "Dear customer, your claim KL-4471902 is open."
        wordAnswer = "yes"
        val id = folder()
        val (paperId, _) = addPicture(id)
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertTrue(after.text, "Dear customer" in after.text)
        assertEquals(PictureLook.PAPER, after.photoKind)
        assertEquals(Reader.SERVER, after.reader)
        assertTrue("the small chat model was asked the document question", requests.any { "Do these words come from a printed document" in it })
        assertTrue("no decision API was called: $paths", paths.none { it.contains("systemone") })
    }

    @Test fun plainTextWithNoClearYesFromTheSmallModelIsUnsureNotCouldNotLook() = runBlocking {
        prefs.update { it.copy(jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"))) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(seeingOnly), url = url, at = System.currentTimeMillis()), keep = false)
        answer = "Dear customer, your claim KL-4471902 is open."
        wordAnswer = "maybe"
        val id = folder()
        val (paperId, _) = addPicture(id)
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("no clear yes is unsure, not paper", PictureLook.UNSURE, after.photoKind)
        assertEquals("", after.text)
        assertEquals(PictureLook.defaultSentence(PictureLook.UNSURE), after.shows)
        assertTrue("it is marked as looked at", after.lookedAt > 0)
        assertTrue("no decision API was called: $paths", paths.none { it.contains("systemone") })
    }

    @Test fun plainTextWithNoClearYesFromAReaderModelKeepsItsWordsAsALabel() = runBlocking {
        val readerOnly = """{"data":[{"id":"chat-a","name":"chat-a","architecture":{"input_modalities":["text"],"output_modalities":["text"]}},{"id":"ocr-a","name":"ocr-a","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}]}"""
        prefs.update { it.copy(jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"))) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(readerOnly), url = url, at = System.currentTimeMillis()), keep = false)
        answer = "Dear customer, your claim KL-4471902 is open."
        wordAnswer = "maybe"
        val id = folder()
        val (paperId, _) = addPicture(id)
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("no clear yes from a reader is no document, so the words are kept as a label", PictureLook.LABEL, after.photoKind)
        assertTrue("the reader's words are kept", "Dear customer" in after.text && "KL-4471902" in after.text)
        assertEquals(Reader.SERVER, after.reader)
        assertEquals("", after.shows)
        assertTrue("it is marked as looked at", after.lookedAt > 0)
        assertTrue("no decision API was called: $paths", paths.none { it.contains("systemone") })
    }

    @Test fun aChatModelThatIsAlsoATextReaderKeepsItsPlainWordsAsALabel() = runBlocking {
        val both = """{"data":[{"id":"chat-a","name":"Chat OCR","architecture":{"input_modalities":["text","image"],"output_modalities":["text"]}}]}"""
        prefs.update { it.copy(jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"))) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels(both), url = url, at = System.currentTimeMillis()), keep = false)
        answer = "TYPE 123\nSN-44017\n230V 50HZ"
        wordAnswer = "maybe"
        val id = folder()
        val (paperId, _) = addPicture(id)
        FolderFiles.keep(ctx, id)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("a chat model listed as a text reader counts as a reader", PictureLook.LABEL, after.photoKind)
        assertTrue("the reader's words are kept", "SN-44017" in after.text)
    }

    @Test fun aRefusedPictureRestsAndIsNotUploadedAtEveryFolderRead() = runBlocking {
        refuse = true
        val id = folder()
        val (paperId, fileId) = addPicture(id)
        val before = dao.mailsOnce(id).first { it.id == paperId }
        val key = fileId.toString()
        FolderFiles.keep(ctx, id)
        assertEquals("one upload for the refused picture", 1, server.requestCount)
        val first = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("nothing false is kept for a refused picture", before, first)
        val rest1 = FolderTold.of(dao.one(id)!!).pictureRests.getValue(key)
        assertEquals(1, rest1.tries)
        assertTrue("it rests after the first refusal", rest1.until > System.currentTimeMillis())
        FolderFiles.keep(ctx, id)
        assertEquals("the next folder read does not upload it again", 1, server.requestCount)
        // The rest has passed: the next folder read tries once more and the rest grows.
        dao.setTold(id, FolderTold.write(FolderTold.of(dao.one(id)!!).copy(pictureRests = mapOf(key to rest1.copy(until = System.currentTimeMillis() - 1)))))
        FolderFiles.keep(ctx, id)
        assertEquals(2, server.requestCount)
        val rest2 = FolderTold.of(dao.one(id)!!).pictureRests.getValue(key)
        assertEquals(2, rest2.tries)
        assertTrue("the rest grew to two minutes", rest2.until - System.currentTimeMillis() > 60_000L)
        assertEquals(before, dao.mailsOnce(id).first { it.id == paperId })
    }

    @Test fun aReaderThatThrowsAnErrorLeavesTheMarkSoItIsNotReadAgain() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        val thrown = runCatching { FolderFiles.words(ctx, dao, id, {}) { _, _ -> throw StackOverflowError("boom") } }
        assertTrue("the Error reaches the caller", thrown.exceptionOrNull() is StackOverflowError)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertTrue("the paper was marked as being read before the Error", after.filesAt > 0)
        assertEquals("an interrupted reading is marked as not finished", -1L, after.lookedAt)
        var reads = 0
        FolderFiles.words(ctx, dao, id, {}) { _, _ -> reads++; FolderFiles.Reading(app.caboose.scan.PaperRead.Words("x", Reader.SERVER)) }
        assertEquals("a reading cut off is read again at the next pass", 1, reads)
        assertEquals("x", dao.mailsOnce(id).first { it.id == paperId }.text)
    }

    @Test fun aReaderThatNeverReturnsLeavesTheMarkAndCancellingTakesItBack() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        val started = CompletableDeferred<Unit>()
        val job = CoroutineScope(Dispatchers.IO).launch {
            FolderFiles.words(ctx, dao, id, {}) { _, _ -> started.complete(Unit); awaitCancellation() }
        }
        withTimeout(10_000) { started.await() }
        val during = dao.mailsOnce(id).first { it.id == paperId }
        assertTrue("the paper is marked before the reader returns", during.filesAt > 0)
        assertEquals("while a reading runs lookedAt is -1", -1L, during.lookedAt)
        job.cancel(); job.join()
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("cancelling takes the mark back", 0L, after.filesAt)
        assertEquals("cancelling clears the reading mark", 0L, after.lookedAt)
    }

    @Test fun anInterruptedReadingIsTriedThreeTimesThenStaysWithoutWords() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        var reads = 0
        repeat(3) { n ->
            val thrown = runCatching { FolderFiles.words(ctx, dao, id, {}) { _, _ -> reads++; throw StackOverflowError("boom $n") } }
            assertTrue("the Error reaches the caller", thrown.exceptionOrNull() is StackOverflowError)
        }
        assertEquals("three tries, then no more", 3, reads)
        val cut = dao.mailsOnce(id).first { it.id == paperId }
        assertTrue("the row stays marked done", cut.filesAt > 0)
        assertTrue("the tries are counted in the mark", cut.lookedAt < 0)
        FolderFiles.words(ctx, dao, id, {}) { _, _ -> reads++; FolderFiles.Reading(app.caboose.scan.PaperRead.Words("late words", Reader.SERVER)) }
        assertEquals("a fourth pass does not read it again", 3, reads)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("the paper stays without words", "", after.text)
        assertEquals("", after.photoKind)
    }

    @Test fun aCancelledReadingDoesNotCountAsATry() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        val started = CompletableDeferred<Unit>()
        val job = CoroutineScope(Dispatchers.IO).launch {
            FolderFiles.words(ctx, dao, id, {}) { _, _ -> started.complete(Unit); awaitCancellation() }
        }
        withTimeout(10_000) { started.await() }
        job.cancel(); job.join()
        assertEquals("a cancelled reading is not counted", 0L, dao.mailsOnce(id).first { it.id == paperId }.lookedAt)
        repeat(3) { n ->
            runCatching { FolderFiles.words(ctx, dao, id, {}) { _, _ -> throw StackOverflowError("boom $n") } }
        }
        var reads = 0
        FolderFiles.words(ctx, dao, id, {}) { _, _ -> reads++; FolderFiles.Reading(app.caboose.scan.PaperRead.Words("late words", Reader.SERVER)) }
        assertEquals("the cancelled try left all three tries", 0, reads)
    }

    @Test fun readItAgainWritesOnlyOnAFreshRowInsideTheLock() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        val old = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "Old words", reader = Reader.SERVER, filesAt = 5, readAt = 5, photoKind = PictureLook.PAPER, shows = "", lookedAt = 5)
        dao.updateMails(listOf(old))
        val seen = java.util.concurrent.CountDownLatch(1); val release = java.util.concurrent.CountDownLatch(1)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8(); requests += body; paths += request.path.orEmpty()
                seen.countDown(); release.await(5, java.util.concurrent.TimeUnit.SECONDS)
                return sse("New words")
            }
        }
        val job = async(Dispatchers.IO) { FolderFiles.again(ctx, old) }
        assertTrue(seen.await(5, java.util.concurrent.TimeUnit.SECONDS))
        // Taken out by the person while the look ran.
        dao.updateMails(listOf(old.copy(place = FolderMail.OUT, byPerson = true)))
        release.countDown()
        job.await()
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("the taken-out row is not written", "Old words", after.text)
        assertEquals(FolderMail.OUT, after.place)
    }

    @Test fun aNewTwinHoldsNoWordsOrLookAndIsDoneForFacts() = runBlocking {
        val id = folder()
        val (paperId, fileId) = addPicture(id)
        val first = dao.mailsOnce(id).first { it.id == paperId }.copy(photoKind = PictureLook.THING, shows = "A chair.", text = "", lookedAt = 42)
        dao.updateMails(listOf(first))
        val parent = dao.mailsOnce(id).first { it.id == first.part }
        val twin = FolderPapers.twin(parent, "IMG_4471.jpg", fileId, 1000)
        assertEquals("", twin.text)
        assertEquals("", twin.photoKind)
        assertEquals("", twin.shows)
        assertEquals(0L, twin.lookedAt)
        assertEquals("a copy is done for facts", 1000L, twin.readAt)
        assertEquals(1000L, twin.filesAt)
        assertEquals("a copy is not marked done for terms by hand", 0L, twin.termsAt)
    }

    @Test fun readItAsAPaperWritesOnlyTheSpeakerRow() = runBlocking {
        val id = folder()
        val (paperId, fileId) = addPicture(id)
        val first = dao.mailsOnce(id).first { it.id == paperId }.copy(photoKind = PictureLook.UNSURE, shows = "A blurry photo.", lookedAt = 10)
        dao.updateMails(listOf(first))
        val parent = dao.mailsOnce(id).first { it.id == first.part }
        val twinId = dao.insertMail(FolderPapers.twin(parent, "IMG_4471.jpg", fileId, 1000))
        answer = "Dear customer, your claim is open."
        // Tapping the newer copy works on the speaker row.
        FolderFiles.readAsPaper(ctx, dao.mailsOnce(id).first { it.id == twinId })
        val a = dao.mailsOnce(id).first { it.id == paperId }
        val b = dao.mailsOnce(id).first { it.id == twinId }
        assertEquals(PictureLook.PAPER, a.photoKind)
        assertTrue("Dear customer" in a.text)
        assertTrue("the speaker is opened for facts and terms", a.readAt == 0L && a.termsAt == 0L)
        assertEquals("the copy holds no look or words", "", b.photoKind)
        assertEquals("", b.shows)
        assertEquals("", b.text)
        assertEquals(0L, b.lookedAt)
        assertTrue("the copy stays done for facts", b.readAt > 0)
    }

    @Test fun aLabelFromAReaderPlainAnswerIsReadAsAPaper() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        val first = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "TYPE 123\nSN-44017", reader = Reader.SERVER,
            filesAt = 5, readAt = 5, photoKind = PictureLook.LABEL, shows = "", lookedAt = 5)
        dao.updateMails(listOf(first))
        assertTrue("a label from a reader's plain words offers Read it as a paper", PictureLook.menuAsPaper(first))
        assertFalse("a stated label does not", PictureLook.menuAsPaper(first.copy(shows = "A medicine box.")))
        answer = "Dear customer, your claim is open."
        FolderFiles.readAsPaper(ctx, dao.mailsOnce(id).first { it.id == paperId })
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals(PictureLook.PAPER, after.photoKind)
        assertTrue("Dear customer" in after.text)
        assertTrue("it is open for facts and terms again", after.readAt == 0L && after.termsAt == 0L)
    }

    @Test fun twoMailsWithDifferentFilesOfOneNameEachRestByTheirOwnFile() = runBlocking {
        refuseFirst = 1
        val id = folder()
        val (firstId, firstFile) = addPictureInMail(id, 2, picture(1), "IMG_4471.jpg", "first@example")
        val (secondId, _) = addPictureInMail(id, 1, picture(2), "IMG_4471.jpg", "second@example")
        FolderFiles.keep(ctx, id)
        assertEquals("both pictures were looked at", 2, lookRequests())
        val first = dao.mailsOnce(id).first { it.id == firstId }
        val second = dao.mailsOnce(id).first { it.id == secondId }
        assertEquals("the refused first keeps nothing", 0L, first.filesAt)
        assertEquals("the second is not blocked by the first rest", PictureLook.THING, second.photoKind)
        assertTrue("the rest is kept by the file id", firstFile.toString() in FolderTold.of(dao.one(id)!!).pictureRests)
        assertFalse("no rest is kept under the file name", "IMG_4471.jpg" in FolderTold.of(dao.one(id)!!).pictureRests)
    }

    @Test fun anOldRestUnderAFileNameIsDropped() = runBlocking {
        val id = folder()
        val (paperId, _) = addPictureInMail(id, 1)
        val old = FolderTold.of(dao.one(id)!!).copy(pictureRests = mapOf("IMG_4471.jpg" to PictureRest(1, System.currentTimeMillis() + 60_000)))
        dao.setTold(id, FolderTold.write(old))
        FolderFiles.keep(ctx, id)
        assertEquals("the old name rest did not block the look", 1, lookRequests())
        assertEquals(PictureLook.THING, dao.mailsOnce(id).first { it.id == paperId }.photoKind)
        assertFalse("the old name rest is dropped", "IMG_4471.jpg" in FolderTold.of(dao.one(id)!!).pictureRests)
    }

    @Test fun openingAHealthFolderTwiceSkipsARefusedPictureAndLookNowEndsTheRest() = runBlocking {
        refuse = true
        val id = folder("Health", Folder.HEALTH)
        val (paperId, fileId) = addPictureInMail(id, 1)
        FolderFiles.readOne(ctx, dao, id, paperId)
        assertEquals(1, lookRequests())
        assertTrue("the refusal rests by file id", fileId.toString() in FolderTold.of(dao.one(id)!!).pictureRests)
        FolderFiles.readOne(ctx, dao, id, paperId)
        assertEquals("the second opening respects the rest", 1, lookRequests())
        refuse = false
        FolderDesk.look(ctx, id, now = true).join()
        assertEquals("Look now ends the rest", 2, lookRequests())
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals(PictureLook.THING, after.photoKind)
        assertFalse("the rest is cleared by Look now", fileId.toString() in FolderTold.of(dao.one(id)!!).pictureRests)
    }

    @Test fun openingAHealthFolderDoesNotLookAtAnOldPaperWithoutWords() = runBlocking {
        val id = folder("Health", Folder.HEALTH)
        val (paperId, _) = addPictureInMail(id, 1)
        val old = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "", reader = Reader.SERVER, filesAt = 5, readAt = 5, photoKind = "", shows = "", lookedAt = 0)
        dao.updateMails(listOf(old))
        FolderFiles.readOne(ctx, dao, id, paperId)
        assertEquals("no look for a paper an older build read", 0, lookRequests())
        assertEquals(old, dao.mailsOnce(id).first { it.id == paperId })
    }

    @Test fun m4ACutOffReadingInAHealthFolderIsLookedAtAgainAtTheNextPass() = runBlocking {
        val id = folder("Health", Folder.HEALTH)
        val (paperId, _) = addPictureInMail(id, 1)
        // A process that ended while reading left filesAt and lookedAt -1 with no words.
        val cut = dao.mailsOnce(id).first { it.id == paperId }.copy(filesAt = 5, lookedAt = -1)
        dao.updateMails(listOf(cut))
        answer = "paper\n\nA lab report of 3 November."
        FolderFiles.readOne(ctx, dao, id, paperId)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        assertTrue("the interrupted row is read again in a health folder: ${after.text}", "A lab report" in after.text)
        assertTrue("and marked done", after.lookedAt > 0)
    }

    @Test fun aSamePassCopyStaysEmptyAndReadItAsAPaperReadsOnce() = runBlocking {
        val id = folder()
        val (paperId, fileId) = addPictureInMail(id, 2, picture(1), "IMG_4471.jpg", "first@example")
        val parent2 = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo-1@example>",
            sender = "second@example", senderName = "Second", subject = "Mail 1", at = 1, text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val twinId = dao.insertMail(FolderPapers.twin(dao.mailsOnce(id).first { it.id == parent2 }, "IMG_4471.jpg", fileId, 1000))
        answer = "unsure\nA blurry receipt."
        FolderFiles.keep(ctx, id)
        val first = dao.mailsOnce(id).first { it.id == paperId }
        val twin = dao.mailsOnce(id).first { it.id == twinId }
        assertEquals(PictureLook.UNSURE, first.photoKind)
        assertEquals("A blurry receipt.", first.shows)
        assertEquals("the copy keeps no look", "", twin.photoKind)
        assertEquals("", twin.shows)
        assertEquals("", twin.text)
        answer = "Dear customer, your claim KL-4471902 is open."
        entriesBody = """{"entries":[{"mail":"1","kind":"event","words":"The claim is open","quote":"your claim KL-4471902 is open."}]}"""
        val textsBefore = requests.count { "Return the text in reading order" in it }
        val calls = listOf(
            async(Dispatchers.IO) { FolderFiles.readAsPaper(ctx, dao.mailsOnce(id).first { it.id == paperId }) },
            async(Dispatchers.IO) { FolderFiles.readAsPaper(ctx, dao.mailsOnce(id).first { it.id == paperId }) },
        )
        calls.forEach { it.await() }
        assertEquals("Read it as a paper ran once for two taps", 1, requests.count { "Return the text in reading order" in it } - textsBefore)
        val after = dao.mailsOnce(id).first { it.id == paperId }
        val copy = dao.mailsOnce(id).first { it.id == twinId }
        assertEquals(PictureLook.PAPER, after.photoKind)
        assertEquals("the copy keeps no look", "", copy.photoKind)
        assertEquals("", copy.text)
        assertEquals("only the speaker row is unread for facts", 0L, after.readAt)
        assertTrue("the copy stays done for facts", copy.readAt > 0L)
        assertEquals("only the speaker row is open for terms", 0L, after.termsAt)
        val again = FolderFiles.readAsPaper(ctx, dao.mailsOnce(id).first { it.id == paperId })
        assertEquals(null, again)
        assertEquals("a row no longer unsure is not read again", 1, requests.count { "Return the text in reading order" in it } - textsBefore)
        decision = """{"answers":{"answer":{"type":"noul","noul":0.1}}}"""
        FolderDesk.rest(ctx, id).join()
        assertEquals("facts stand once", 1, dao.entriesOnce(id).count { it.kind == "event" && it.value == "" && it.words == "The claim is open" })
        assertEquals("the folder read one batch", 1, requests.count { "You read mails for a folder" in it })
    }

    @Test fun m1ReadItAgainOnACopyLeavesUnreadRowUnreadAndRechecksEveryEntryOfTheFile() = runBlocking {
        val id = folder()
        val (paperId, fileId) = addPictureInMail(id, 2, picture(1), "IMG_4471.jpg", "first@example")
        val parent2 = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo-1@example>",
            sender = "second@example", senderName = "Second", subject = "Mail 1", at = 3, text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val copyId = dao.insertMail(FolderPapers.twin(dao.mailsOnce(id).first { it.id == parent2 }, "IMG_4471.jpg", fileId, 1000))
        val old = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "Old claim is open.", reader = Reader.SERVER, filesAt = 5, readAt = 0, photoKind = PictureLook.PAPER, shows = "", lookedAt = 5)
        dao.updateMails(listOf(old))
        val speakerEntry = FolderEntry(folderId = id, kind = "event", words = "Old event", quote = "Old claim is open.", source = FolderEntry.MAIL, sourceId = paperId, at = 5)
        val copyEntry = FolderEntry(folderId = id, kind = "event", words = "Old copy event", quote = "Old claim is open.", source = FolderEntry.MAIL, sourceId = copyId, at = 1000)
        val ids = dao.insertEntries(listOf(speakerEntry, copyEntry))
        answer = "New paper words."
        // The menu gives the newer copy; the action still runs on the speaker row.
        FolderFiles.again(ctx, dao.mailsOnce(id).first { it.id == copyId })
        val speaker = dao.mailsOnce(id).first { it.id == paperId }
        val copy = dao.mailsOnce(id).first { it.id == copyId }
        assertEquals("New paper words.", speaker.text)
        assertEquals("Read it again leaves the unread mark", 0L, speaker.readAt)
        assertEquals("Read it again leaves terms open", 0L, speaker.termsAt)
        assertEquals("the copy is not written", "", copy.text)
        assertEquals("", copy.photoKind)
        assertEquals(1000L, copy.readAt)
        val entries = dao.entriesOnce(id).associateBy { it.id }
        assertEquals("the speaker entry is rechecked", FolderEntry.COMPARE, entries[ids[0]]!!.doubt)
        assertEquals("the copy entry of the same file is rechecked too", FolderEntry.COMPARE, entries[ids[1]]!!.doubt)
    }

    @Test fun aCopyKeptWhenTheFirstMailIsTakenOutStillShowsItsWords() = runBlocking {
        answer = "paper\n\nDear customer, your claim KL-4471902 is open."
        val id = folder()
        val (paperId, fileId) = addPictureInMail(id, 2, picture(1), "IMG_4471.jpg", "first@example")
        val parent2 = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo-1@example>",
            sender = "second@example", senderName = "Second", subject = "Mail 1", at = 3, text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val twinId = dao.insertMail(FolderPapers.twin(dao.mailsOnce(id).first { it.id == parent2 }, "IMG_4471.jpg", fileId, 1000))
        FolderFiles.keep(ctx, id)
        val work = FolderDesk.work(ctx)
        val parent1 = dao.mailsOnce(id).first { it.id == paperId }.part
        val old = work.decide(id, parent1, false)
        val copy = dao.mailsOnce(id).first { it.id == twinId }
        assertEquals(FolderMail.IN, copy.place)
        assertTrue("the kept copy still has its words", "Dear customer" in copy.text)
        val shown = FolderState(dao.mailsOnce(id), dao.entriesOnce(id)).papers
        assertTrue("the kept copy is the paper shown", shown.any { it.id == twinId })
        assertEquals("Dear customer", shown.first { it.id == twinId }.text.substringBefore(','))
        work.undo(id, mails = old)
        val restored = dao.mailsOnce(id).first { it.id == paperId }
        val copyBack = dao.mailsOnce(id).first { it.id == twinId }
        assertTrue("Undo puts the speaker back", FolderMail.IN == restored.place && "Dear customer" in restored.text)
        assertEquals("and clears the copy again", "", copyBack.text)
        assertEquals("", copyBack.photoKind)
    }

    @Test fun readItAgainWritesTheLookToTheSpeakerRowOnly() = runBlocking {
        val id = folder()
        val (paperId, fileId) = addPictureInMail(id, 2, picture(1), "IMG_4471.jpg", "first@example")
        val parent2 = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo-1@example>",
            sender = "second@example", senderName = "Second", subject = "Mail 1", at = 3, text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val first = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "Old words", reader = Reader.SERVER, filesAt = 5, readAt = 5, photoKind = PictureLook.PAPER, lookedAt = 5)
        dao.updateMails(listOf(first))
        val twinId = dao.insertMail(FolderPapers.twin(dao.mailsOnce(id).first { it.id == parent2 }, "IMG_4471.jpg", fileId, 1000))
        answer = "New words of the paper."
        FolderFiles.again(ctx, dao.mailsOnce(id).first { it.id == paperId })
        val speaker = dao.mailsOnce(id).first { it.id == paperId }
        val copy = dao.mailsOnce(id).first { it.id == twinId }
        assertEquals("New words of the paper.", speaker.text)
        assertEquals("the copy is not written", "", copy.text)
        assertEquals("", copy.photoKind)
    }

    @Test fun handOffMovesWordsLookReaderAndDoneMarksAndUndoPutsBothBack() = runBlocking {
        val id = folder()
        val (paperId, fileId) = addPictureInMail(id, 2, picture(1), "IMG_4471.jpg", "first@example")
        val parent2 = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo-1@example>",
            sender = "second@example", senderName = "Second", subject = "Mail 1", at = 3, text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val copyId = dao.insertMail(FolderPapers.twin(dao.mailsOnce(id).first { it.id == parent2 }, "IMG_4471.jpg", fileId, 1000))
        val old = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "The letter words.", reader = Reader.SERVER, title = "Claim letter", filesAt = 50, readAt = 60, termsAt = 70, termsWhy = "",
            photoKind = PictureLook.PAPER, shows = "A claim letter.", lookedAt = 80)
        dao.updateMails(listOf(old))
        val work = FolderDesk.work(ctx)
        val parent1 = old.part
        val before = dao.mailsOnce(id)
        val changed = work.decide(id, parent1, false)
        val leaving = dao.mailsOnce(id).first { it.id == paperId }
        val copy = dao.mailsOnce(id).first { it.id == copyId }
        assertEquals(FolderMail.IN, copy.place)
        assertEquals("The letter words.", copy.text)
        assertEquals("Claim letter", copy.title)
        assertEquals(PictureLook.PAPER, copy.photoKind)
        assertEquals("A claim letter.", copy.shows)
        assertEquals(Reader.SERVER, copy.reader)
        assertEquals(80L, copy.lookedAt)
        assertTrue("done marks are handed on", copy.readAt >= 60L && copy.filesAt >= 50L && copy.termsAt >= 70L)
        assertEquals("the leaving row gives up its words", "", leaving.text)
        assertEquals("", leaving.photoKind)
        assertEquals("", leaving.shows)
        assertEquals(0L, leaving.lookedAt)
        assertTrue("the leaving row keeps its done marks", leaving.filesAt >= 50L && leaving.readAt >= 60L && leaving.termsAt >= 70L)
        val looks = lookRequests()
        FolderFiles.keep(ctx, id)
        assertEquals("the taken-out row is not looked at again", looks, lookRequests())
        val all = dao.mailsOnce(id)
        assertEquals("the copy that stayed is the speaker", copyId, FolderPapers.speaker(all.first { it.id == copyId }, all).id)
        work.undo(id, mails = changed)
        val back = dao.mailsOnce(id).first { it.id == paperId }
        val copyBack = dao.mailsOnce(id).first { it.id == copyId }
        assertEquals("Undo restores the speaker row", before.first { it.id == paperId }, back)
        assertEquals("Undo restores the copy row", before.first { it.id == copyId }, copyBack)
    }

    @Test fun handOffOfAPaperWithUnreadFactsLeavesItsCopyUnreadSoFactsCome() = runBlocking {
        val id = folder()
        val (paperId, fileId) = addPictureInMail(id, 2, picture(1), "IMG_4471.jpg", "first@example")
        val parent2 = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 1, messageId = "<photo-1@example>",
            sender = "second@example", senderName = "Second", subject = "Mail 1", at = 3, text = "Here is the photo.", place = FolderMail.IN, readAt = 1, filesAt = 1))
        val copyId = dao.insertMail(FolderPapers.twin(dao.mailsOnce(id).first { it.id == parent2 }, "IMG_4471.jpg", fileId, 1000))
        val old = dao.mailsOnce(id).first { it.id == paperId }.copy(text = "Dear customer, your claim KL-4471902 is open.", reader = Reader.SERVER, title = "Claim letter",
            filesAt = 50, readAt = 0, termsAt = 0, photoKind = PictureLook.PAPER, shows = "A claim letter.", lookedAt = 80)
        dao.updateMails(listOf(old))
        val work = FolderDesk.work(ctx)
        work.decide(id, old.part, false)
        val copy = dao.mailsOnce(id).first { it.id == copyId }
        assertEquals("the words move to the copy", old.text, copy.text)
        assertEquals("unread facts stay unread on the copy", 0L, copy.readAt)
        val reader = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, _ ->
            """{"entries":[{"mail":"1","kind":"event","words":"The claim is open","quote":"your claim KL-4471902 is open."}]}"""
        } }, { 5_000 }, java.time.ZoneId.of("UTC"), "English")
        reader.read(id)
        assertTrue("facts now come for the copy", dao.entriesOnce(id).any { it.sourceId == copyId && it.words == "The claim is open" })
    }

    @Test fun aCancelInBeginReadingOrAfterTheReadDoesNotCountAsATry() = runBlocking {
        val id = folder()
        val (paperId, _) = addPicture(id)
        val thrownAtBegin = runCatching {
            FolderFiles.words(ctx, CancelInBegin(dao), id, {}) { _, _ -> FolderFiles.Reading(app.caboose.scan.PaperRead.Words("x", Reader.SERVER)) }
        }
        assertTrue("the cancel in beginReading reaches the caller", thrownAtBegin.exceptionOrNull() is CancellationException)
        val afterBegin = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("a cancel in beginReading leaves no try", 0L, afterBegin.lookedAt)
        assertEquals("and no done mark", 0L, afterBegin.filesAt)
        val afterRead = CancelAfterRead(dao)
        val thrownAfter = runCatching {
            FolderFiles.words(ctx, afterRead, id, {}) { _, _ -> afterRead.cancelNext = true; FolderFiles.Reading(app.caboose.scan.PaperRead.Words("x", Reader.SERVER)) }
        }
        assertTrue("the cancel after the read reaches the caller", thrownAfter.exceptionOrNull() is CancellationException)
        val row = dao.mailsOnce(id).first { it.id == paperId }
        assertEquals("a cancel in the steps after the read leaves no try", 0L, row.lookedAt)
        assertEquals("and no done mark", 0L, row.filesAt)
    }
}

private class CancelInBegin(private val base: FolderDao) : FolderDao by base {
    override suspend fun beginReading(paper: Long, at: Long) {
        base.beginReading(paper, at)
        throw CancellationException("cancel in beginReading")
    }
}

private class CancelAfterRead(private val base: FolderDao) : FolderDao by base {
    @Volatile var cancelNext = false
    override suspend fun one(id: Long): Folder? {
        if (cancelNext) throw CancellationException("cancel after the read")
        return base.one(id)
    }
}
