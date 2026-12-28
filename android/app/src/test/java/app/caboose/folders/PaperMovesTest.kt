package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.scan.PaperRead
import app.caboose.scan.PictureLook
import app.caboose.scan.Reader
import app.caboose.ui.FolderWords
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.time.ZoneId

/** The cases of paper-moves.json, which the iPhone app runs too: the words, the facts and the marks of a paper follow its file, whatever way its rows go. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PaperMovesTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = FolderDesk.dao(ctx)
    private val zone = ZoneId.of("UTC")
    private val doc = Json.parseToJsonElement(javaClass.getResource("/paper-moves.json")!!.readText()).jsonObject
    private fun lines(key: String) = doc[key]!!.jsonArray.joinToString("\n") { it.jsonPrimitive.content }

    @Before fun up() = runBlocking { dao.clear() }
    @After fun down() = runBlocking { dao.clear() }

    private inner class Case(val c: JsonObject) {
        var asked = 0; var clock = 5_000L
        var whileAsked: (suspend () -> Unit)? = null
        var old: List<FolderMail> = emptyList()
        var here = 0L; var other = 0L; var file = 0L
        val mails = HashMap<Int, Long>(); val papers = HashMap<Int, Long>()
        val work = FolderWork(dao, { emptyList() }, { FolderModel(8_000) { _, input ->
            if ("KL-4471902" !in input) return@FolderModel "{}"
            asked++
            val said = JsonArray(doc["entries"]!!.jsonArray.filter { it.jsonObject["quote"]!!.jsonPrimitive.content in input }
                .map { e -> buildJsonObject { put("mail", "1"); e.jsonObject.forEach { (k, v) -> put(k, v) } } })
            whileAsked?.also { whileAsked = null }?.invoke()
            JsonObject(mapOf("entries" to said)).toString()
        } }, { clock++ }, zone, "English", copied = { f, folder, mail -> FolderFiles.duplicate(ctx, f, folder, mail) })
        var moved: FolderMoveReceipt? = null

        private suspend fun mail(n: Int): FolderMail {
            val id = dao.insertMail(FolderMail(folderId = here, account = "1", box = "INBOX", uid = n.toLong(), messageId = "<claim-$n@example>", sender = "office$n@example.test", senderName = "Office $n",
                subject = "Mail $n", at = n * 1_000L, text = "The paper is attached.", place = FolderMail.IN, readAt = 1, filesAt = 1))
            mails[n] = id
            return dao.mailsOnce(here).first { it.id == id }
        }
        private suspend fun copy() { papers[2] = dao.insertMail(FolderPapers.twin(mail(2), "claim.jpg", file, clock++)) }

        suspend fun start() {
            here = dao.insert(Folder(name = "Repair", state = Folder.KEPT, createdAt = 1)); other = dao.insert(Folder(name = "Other", state = Folder.KEPT, createdAt = 2))
            val first = mail(1); val row = FolderFile(folderId = here, mailId = first.id, name = "claim.jpg", mime = "image/jpeg", size = 4)
            file = dao.insertFile(row)
            FolderFiles.file(ctx, row.copy(id = file)).also { it.parentFile?.mkdirs(); it.writeBytes(byteArrayOf(1, 2, 3, 4)) }
            papers[1] = dao.insertMail(FolderPapers.of(first, "claim.jpg", file, "", 0))
            if (c["late"]?.jsonPrimitive?.boolean != true) copy()
        }

        suspend fun step(s: String) {
            val n = s.last().digitToIntOrNull() ?: 0
            when {
                s.startsWith("facts while ") -> { whileAsked = { step(s.removePrefix("facts while ")) }; work.read(here) }
                s.startsWith("words while ") -> words { step(s.removePrefix("words while ")) }
                s == "words" -> words {}
                s == "new words" -> {
                    val all = dao.mailsOnce(here); val m = FolderPapers.speaker(all.first { it.id == papers[1] }, all)
                    dao.updateMails(listOf(m.copy(text = lines("newWords"), filesAt = clock++, lookedAt = clock++, readAt = 0, termsAt = 0)))
                }
                s == "facts" -> work.read(here)
                s == "facts elsewhere" -> work.read(other)
                s == "correct" -> fact(0).let { work.correct(here, it.copy(words = doc["corrected"]!!.jsonPrimitive.content)) }
                s == "remove" -> work.takeOut(here, fact(1).id)
                s.startsWith("again") -> work.readAgain(here, papers.getValue(n))
                s.startsWith("paper out") -> old = work.decide(here, papers.getValue(n), false)
                s.startsWith("out") -> old = work.decide(here, mails.getValue(n), false)
                s.startsWith("keep") -> work.decide(here, mails.getValue(n), true)
                s.startsWith("move") -> { moved = work.move(here, mails = listOf(mails.getValue(n)), to = other); assertTrue(moved != null) }
                s == "undo move" -> work.undoMove(moved!!)
                s == "delete elsewhere" -> { dao.setState(other, Folder.REMOVED); dao.purge(other); FolderFiles.tidy(ctx, left = true) }
                s == "undo" -> work.undo(here, mails = old)
                s == "leave" -> FolderFiles.tidy(ctx, left = true)
                s == "copy" -> copy()
                else -> error("no step $s")
            }
        }
        private suspend fun words(meanwhile: suspend () -> Unit) { var once = false; FolderFiles.words(ctx, dao, here, {}) { _, _ -> if (!once) { once = true; meanwhile() }; FolderFiles.Reading(PaperRead.Words(lines("words"), Reader.SERVER, PictureLook.PAPER)) } }
        private suspend fun fact(i: Int): FolderEntry { val w = doc["entries"]!!.jsonArray[i].jsonObject["words"]!!.jsonPrimitive.content; return dao.entriesOnce(here).first { it.words == w } }

        suspend fun check() {
            val name = c["name"]!!.jsonPrimitive.content
            fun want(key: String) = c[key]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }.sorted()
            suspend fun shown(id: Long) = FolderState(dao.mailsOnce(id), dao.entriesOnce(id), zone).given.map { it.words }.sorted()
            assertEquals(name, want("facts"), shown(here)); assertEquals("$name: elsewhere", want("elsewhere"), shown(other))
            assertEquals("$name: read for facts", c["asked"]!!.jsonPrimitive.int, asked)
            for (id in listOf(here, other)) {
                val all = dao.mailsOnce(id)
                assertEquals("$name: every sentence is in the paper", emptyList<String>(), FolderState(all, dao.entriesOnce(id), zone).given.filter { it.doubt == FolderEntry.COMPARE }.map { it.words })
                assertEquals("$name: no row is marked as being read", emptyList<String>(), all.filter { it.why == FolderMail.READING || it.why == FolderMail.UNREADABLE }.map { it.subject })
                val inside = FolderState(all, emptyList(), zone).papers
                for (p in inside) assertTrue("$name: the paper has its words", FolderPapers.words(p, all).startsWith("Dear customer"))
                for (p in inside) assertTrue("$name: the paper can be opened", opens(id, p))
                assertTrue("$name: one row has them", inside.count { it.text.isNotBlank() } <= 1)
                assertEquals("$name: nothing is left to read", emptyList<FolderMail>(), all.filter { it.place == FolderMail.IN && it.readAt == 0L })
            }
            c["files"]?.jsonPrimitive?.int?.let { FolderFiles.tidy(ctx); assertEquals("$name: files on the phone", it, onPhone()) }
        }
    }
    /** The page of a folder has the files of that folder, see [FolderDao.files]. */
    private suspend fun opens(folder: Long, p: FolderMail) = dao.files(folder).first().any { it.id == p.file && FolderFiles.file(ctx, it).isFile }
    private fun onPhone() = FolderFiles.dir(ctx).listFiles().orEmpty().count { FolderFiles.managedName(it.name) }

    @Test fun thePaperKeepsItsWordsAndFactsWhateverWayItsRowsGo() = runBlocking {
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            dao.clear()
            val case = Case(c); case.start()
            for (s in c["do"]!!.jsonArray) case.step(s.jsonPrimitive.content)
            case.check()
        }
    }

    /** What an earlier version left: the first mail is out with the words and the facts, and the copy that stayed has none. */
    @Test fun aFolderOfAnEarlierVersionGetsItsFactsBack() = runBlocking {
        val case = Case(doc["cases"]!!.jsonArray[0].jsonObject); case.start()
        case.step("words"); case.step("facts")
        val all = dao.mailsOnce(case.here)
        dao.updateMails(listOf(all.first { it.id == case.mails[1] }.copy(place = FolderMail.OUT, byPerson = true)))
        case.step("facts")
        val rows = dao.mailsOnce(case.here); val copy = rows.first { it.id == case.papers[2] }
        assertTrue("the words are on the copy", copy.text.startsWith("Dear customer"))
        assertEquals("and the facts", 2, dao.entriesOnce(case.here).count { it.sourceId == copy.id })
        assertEquals("without reading them again", 1, case.asked)
    }

    /** What Undo of an earlier version left: the copy has no words and counts as unread, which kept what depends on a read folder silent. */
    @Test fun aBlankCopyThatAnEarlierVersionLeftUnreadIsDone() = runBlocking {
        val case = Case(doc["cases"]!!.jsonArray[0].jsonObject); case.start()
        case.step("words"); case.step("facts")
        dao.updateMails(listOf(dao.mailsOnce(case.here).first { it.id == case.papers[2] }.copy(readAt = 0)))
        case.step("facts")
        assertEquals("nothing is left to read", emptyList<Long>(), dao.mailsOnce(case.here).filter { it.readAt == 0L }.map { it.id })
        assertEquals("the facts stay as they were", 2, dao.entriesOnce(case.here).count { it.sourceId == case.papers[1] })
        assertEquals("without reading them again", 1, case.asked)
    }

    /** What a move of an earlier version left: the file is in the other folder, or gone with it. */
    @Test fun aFileThatAnEarlierVersionTookAlongComesBack() = runBlocking {
        val case = Case(doc["cases"]!!.jsonArray[0].jsonObject); case.start()
        case.step("words"); case.step("facts")
        dao.updateFiles(dao.allFiles().map { it.copy(folderId = case.other) })
        FolderFiles.own(ctx, dao, case.here)
        for (p in dao.mailsOnce(case.here).filter { it.isPaper }) assertTrue("the file is here again", opens(case.here, p))
        assertEquals("and stays in the other folder", 1, dao.files(case.other).first().size)

        dao.dropFiles(dao.allFiles().map { it.id })
        FolderFiles.own(ctx, dao, case.here)
        val rows = dao.mailsOnce(case.here)
        assertEquals("the mails are fetched with their files again", rows.filter { !it.isPaper }.map { it.id }, FolderFiles.missing(rows).map { it.id })
        assertTrue("and the words stay", rows.any { it.isPaper && it.text.startsWith("Dear customer") })
    }

    @Test fun aFolderThatWasPutIntoAnotherLeavesItsFilesThere() = runBlocking {
        val case = Case(doc["cases"]!!.jsonArray[0].jsonObject); case.start()
        case.step("words"); case.step("facts")
        val r = case.work.join(case.other, case.here)!!
        suspend fun papers() = dao.mailsOnce(case.other).filter { it.isPaper }
        assertEquals("both papers name one file", 1, papers().also { assertEquals(2, it.size) }.map { it.file }.distinct().size)
        dao.purge(case.here); FolderFiles.tidy(ctx, left = true)
        for (p in papers()) assertTrue("the paper can be opened", opens(case.other, p))
        assertEquals(1, onPhone()); assertTrue(r.removedTo)
    }

    /** The code of a pass is looked for in a folder that is no trip, and not in Your bills or a health folder. */
    @Test fun aPassInAPlainFolderIsLookedAtForItsCode() = runBlocking {
        val code = "M1LIND/MARA           EAB12CD BERVIENV 0210 362Y012A0001 100"
        for ((kind, looks) in listOf("" to true, Folder.BILLS to false, Folder.HEALTH to false)) {
            val f = dao.insert(Folder(name = "Papers", state = Folder.KEPT, createdAt = 1, kind = kind))
            val p = dao.insertMail(FolderPapers.added(f, FolderMail.SHARED, "pass.pkpass", 1, "NV 210").copy(readAt = 1, filesAt = 1))
            val row = FolderFile(folderId = f, mailId = p, name = "pass.pkpass", mime = FolderFile.PASS, size = 4); val file = row.copy(id = dao.insertFile(row)); dao.setPaper(p, file.id)
            java.util.zip.ZipOutputStream(FolderFiles.file(ctx, file).also { it.parentFile?.mkdirs() }.outputStream()).use { z ->
                z.putNextEntry(java.util.zip.ZipEntry("pass.json")); z.write("""{"boardingPass":{},"barcodes":[{"format":"PKBarcodeFormatAztec","message":"$code"}]}""".toByteArray()); z.closeEntry()
            }
            FolderFiles.passes(ctx, f)
            assertEquals("a paper without a flight is left", "", dao.mailsOf(listOf(p)).single().codes)
            dao.insertEntries(listOf(FolderEntry(folderId = f, kind = Leg.KIND, words = "Flight", value = "2026-12-28", quote = "NV 210", source = FolderEntry.MAIL, sourceId = p, at = 1, plan = Leg(Leg.FLIGHT, "NV 210").text)))
            FolderFiles.passes(ctx, f)
            assertEquals(kind, looks, BoardingCode.has(dao.mailsOf(listOf(p)).single()))
        }
    }

    @Test fun theCodesGoWithTheWords() = runBlocking {
        val case = Case(doc["cases"]!!.jsonArray[0].jsonObject); case.start()
        val p = dao.mailsOnce(case.here).first { it.isPaper }; dao.setWords(p.id, "BOARDING PASS", 1, ""); dao.setCodes(p.id, "[\"an invented code\"]")
        dao.setWords(p.id, "BOARDING PASS NV 210", 1, "")
        assertEquals("other words keep them", "[\"an invented code\"]", dao.mailsOf(listOf(p.id)).single().codes)
        dao.setWords(p.id, "", 1, "")
        assertEquals("", dao.mailsOf(listOf(p.id)).single().codes)
    }

    @Test fun aLockedPdfThatAnEarlierVersionTriedIsNotShownAsNotLookedAt() {
        val row = FolderMail(folderId = 1, account = "", box = FolderPapers.BOX, uid = 0, sender = "office@example.test", subject = "locked.pdf", at = 1, text = "", place = FolderMail.IN, paper = FolderMail.ATTACHED, file = 1)
        assertEquals("Not looked at yet.", FolderWords.paperText(row))
        assertEquals("No words were found in it.", FolderWords.paperText(row.copy(filesAt = 5, readAt = 5)))
    }
}
