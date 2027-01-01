package app.caboose.folders

import android.app.Application
import android.app.KeyguardManager
import android.graphics.Bitmap
import android.graphics.Color
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.PastChat
import app.caboose.agent.PastChats
import app.caboose.agent.PastLine
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Backup
import app.caboose.data.BackupCodec
import app.caboose.data.ChatFiles
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.MediaItem
import app.caboose.data.Prefs
import app.caboose.data.SearchTexts
import app.caboose.data.Settings
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.vision.Photo
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/** What the person makes private: the shared rule of lock.json, and the word on a file wherever that file is. Every name is invented. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PrivatePapersTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = FolderDesk.dao(ctx)
    private lateinit var saved: Settings
    private val dir = File(ctx.filesDir, "media")
    private val doc = Json.parseToJsonElement(javaClass.getResource("/lock.json")!!.readText()).jsonObject.getValue("private").jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.n(k: String) = this[k]?.jsonPrimitive?.long ?: 0L
    private fun JsonObject.b(k: String) = getValue(k).jsonPrimitive.boolean
    private fun JsonObject.cases(k: String) = getValue(k).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }

    @Before fun up() {
        app.caboose.TestKeyStore.install(); saved = Prefs.get(ctx).value
        Prefs.get(ctx).update { it.copy(servers = emptyList(), onboarded = true, restored = false, lockOn = true, backupMedia = true, backupEncrypt = true) }
        dir.deleteRecursively(); dir.mkdirs(); runBlocking { dao.clear(); PrivatePapers.replace(ctx, emptyList()) }
    }
    @After fun down() { Prefs.get(ctx).update { saved }; runBlocking { dao.clear(); PrivatePapers.replace(ctx, emptyList()) } }

    private fun file(name: String, text: String) = File(dir, name).apply { writeText(text) }
    private fun photo(name: String, w: Int = 48, h: Int = 36, color: Int = Color.RED) = File(dir, name).also { f ->
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888); b.eraseColor(color); b.setPixel(3, 5, Color.BLUE); f.outputStream().use { b.compress(if (name.endsWith(".jpg")) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 100, it) } }
    private fun asks(f: File) = PrivatePapers.asks(ctx, f)
    private suspend fun make(f: File, on: Boolean = true) = PrivatePapers.say(ctx, listOf(PrivatePapers.key(f)), on)
    private suspend fun folder(name: String) = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))

    @Test fun whatAsksFollowsTheSharedCases() {
        for (c in doc.getValue("asks").jsonArray.map { it.jsonObject }) assertEquals(c.s("name"), c.b("asks"), PaperLock.asks(c["word"]?.jsonPrimitive?.boolean, c.b("medical")))
        for (c in doc.cases("mails")) assertEquals(c.s("name"), c.b("asks"), PaperLock.mailAsks(c.getValue("papers").jsonArray.map { it.jsonPrimitive.booleanOrNull }))
    }

    @Test fun whatARestoreLeavesFollowsTheSharedCases() {
        fun rows(o: JsonObject, k: String) = o.getValue(k).jsonArray.map { it.jsonObject }.map { PrivatePaper(it.s("file"), 1, it.s("of").ifEmpty { it.s("file") }, it["word"]?.jsonPrimitive?.booleanOrNull) }
        for (c in doc.cases("restores")) {
            val all = PaperLock.merge(rows(c, "here"), rows(c, "came"), c.getValue("filed").jsonArray.map { it.jsonPrimitive.content }.toSet()); val by = all.associateBy { it.hash }
            assertEquals(c.s("name"), c.getValue("words").jsonObject.mapValues { it.value.jsonPrimitive.booleanOrNull }, all.associate { it.hash to by.getValue(it.first).word })
            assertEquals(c.s("name"), by.size, all.size)
        }
    }

    @Test fun theRowsOfYourBillsFollowTheSharedCases() {
        val zone = ZoneOffset.UTC; val today = LocalDate.parse("2026-12-19")
        for (o in doc.cases("folders")) {
            val rows = o.getValue("mails").jsonArray.map { it.jsonObject }
            val mails = rows.map { m -> val id = m.n("id"); val paper = m.s("file").isNotEmpty(); FolderMail(id = id, folderId = 1, account = "", box = "", uid = 0, sender = "", subject = m.s("subject"), at = id * 1_000, text = "Bill",
                place = FolderMail.IN, messageId = if (paper) "" else "<$id@x.example>", refs = m.s("refs"), paper = if (paper) FolderMail.ATTACHED else "", part = m.n("part"), file = if (paper) id * 10 else 0, readAt = 1) }
            val files = rows.filter { it.s("file").isNotEmpty() }.map { m -> FolderFile(id = m.n("id") * 10, folderId = 1, mailId = m.n("part"), name = m.s("subject"), mime = "application/pdf", size = m.s("file").length.toLong()) }
            val steps = o.getValue("bills").jsonArray.map { it.jsonObject }.map { b -> val id = b.n("id"); val i = FolderBill.Info("Payee $id", "$id.00", "EUR", "2026-12-28", section = b.s("section"), how = "model").let { if ("ask" in b) it.copy(join = BillJoin.ASK, ask = b.n("ask"), rule = 1) else it }
                FolderEntry(id = id, folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = b.n("mail"), at = b.n("mail") * 1_000, plan = FolderBill.write(i)) }
            val paid = o["proofs"]?.jsonObject.orEmpty().map { (k, v) -> val step = steps.single { it.id == k.toLong() }; step.copy(id = step.id + 90, kind = "event", label = FolderEntry.DONE, words = FolderState.did(step.words), at = 10_000,
                plan = BillMail.writePaid(BillMail.PaidProof(how = BillMail.HOW_MAIL, day = "2026-12-18", mail = v.jsonPrimitive.long, step = step.id))) }
            val said = o.getValue("said").jsonObject.map { (k, v) -> k.toLong() to v.jsonPrimitive.boolean }.toMap(); val state = FolderState(mails, steps + paid, zone); val cases = BillCases.of(state, zone, today)
            val under = PaperLock.rows(state, BillCases.medical(state, files, zone, today, said), said); val papers = BillCases.papers(state, files, cases)
            assertEquals(o.s("name"), o.getValue("under").jsonObject.map { (k, v) -> k.toLong() to v.jsonPrimitive.content }.toMap(), under)
            assertEquals(o.s("name"), o.getValue("papers").jsonObject.map { (k, v) -> k.toLong() to v.jsonArray.map { it.jsonPrimitive.long }.toSet() }.toMap(), papers)
            assertEquals(o.s("name"), o.getValue("hidden").jsonArray.map { it.jsonPrimitive.long }, cases.filter { BillCases.hidden(it, under.keys) }.map { it.id }.sorted())
            // One word on the page of a bill, and nothing of it asks by itself any more.
            for ((id, l) in papers) { val open = said + l.associateWith { false }; assertEquals("${o.s("name")}: bill $id", emptySet<Long>(), l intersect PaperLock.rows(state, BillCases.medical(state, files, zone, today, open), open).keys) }
        }
    }

    @Test fun thePageOfABillFollowsTheSharedCases() {
        fun ids(c: JsonObject, k: String) = c.getValue(k).jsonArray.map { it.jsonPrimitive.long }
        for (c in doc.cases("pages")) {
            val p = PaperLock.page(ids(c, "papers"), ids(c, "under").toSet(), c.b("shut"))
            assertEquals(c.s("name"), Triple(ids(c, "hidden").toSet(), c.b("unlock"), c.b("words")), Triple(p.shut, p.unlock, p.words))
        }
    }

    @Test fun theCardsOfAnOldVersionFollowTheSharedCases() {
        val zone = ZoneOffset.UTC; val today = LocalDate.parse("2026-12-19")
        fun info(o: JsonObject) = FolderBill.Info(o.s("payee"), o.s("amount"), "EUR", o.s("due"), account = o.s("account"), reference = o.s("reference"), number = o.s("number"), section = o.s("section"), how = "model")
        for (c in doc.cases("cards")) {
            val o = c.getValue("card").jsonObject; val said = c["said"]?.jsonObject.orEmpty().map { (k, v) -> k.toLong() to v.jsonPrimitive.boolean }.toMap(); val place = o.s("in").ifEmpty { "bills" }
            val found = BillLink.among(listOf("bills" to "same", "closed" to "sameClosed").mapNotNull { (key, same) ->
                val bills = c[key]?.jsonArray?.map { it.jsonObject } ?: return@mapNotNull null
                val mails = bills.map { b -> FolderMail(id = b.n("mail"), folderId = 1, account = "", box = "", uid = 0, sender = "", subject = b.s("payee"), at = b.n("mail") * 1_000, text = "Bill of ${b.s("payee")}", place = FolderMail.IN, messageId = "", paper = FolderMail.ATTACHED, readAt = 1) }
                val steps = bills.map { b -> val i = info(b).let { if ("ask" in b) it.copy(join = BillJoin.ASK, ask = b.n("ask"), rule = 1) else it }
                    FolderEntry(id = b.n("id"), folderId = 1, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = b.n("mail"), at = b.n("mail") * 1_000, plan = FolderBill.write(i)).let { if ("sent" in b) BillSide.sent(it, i, by = true) else it } }
                val state = FolderState(mails, steps, zone); val cases = BillCases.of(state, zone, today)
                val card = BillLink.Card(info(o), if (place == key) o.n("paper") else 0, o["from"]?.jsonPrimitive?.boolean == true)
                BillLink.of(card, o[same]?.jsonArray.orEmpty().map { it.jsonPrimitive.long }.toSet(), cases, BillCases.medical(state, emptyList(), zone, today, said, cases).keys, BillCases.sent(state, zone, today)).copy(open = key == "bills")
            })
            assertEquals(c.s("name"), c.b("asks") to c.n("bill"), BillLink.asks(o["mark"]?.jsonPrimitive?.boolean, o["page"]?.jsonPrimitive?.boolean == true, found) to (found.bill?.id ?: 0L))
            assertEquals("${c.s("name")}: held", c["held"]?.jsonPrimitive?.boolean == true, found.held != null)
        }
    }

    /** The notes as version 0.19.0 wrote them: they say nothing of a medical bill, which is not the same as no. */
    @Test fun anOldCardAsksForTheMedicalBillInYourBillsItIsOf() = runBlocking {
        val bill = """{"bill":{"kind":"pay","payee":"Zahnarztpraxis Beispiel","account":"DE89370400440532013000","amount":"64.20","currency":"EUR","reference":"Z-1180","due":"2027-01-05"},"cuts":{},"strips":"","keepAsked":true,"keepDone":true}"""
        val old = app.caboose.bills.BillNote.of(Message(conversationId = "c", role = "system", content = bill, createdAt = 1, kind = "bill"))!!
        val letter = app.caboose.letters.LetterNote.of(Message(conversationId = "c", role = "system", content = """{"letter":{"sender":"Zahnarztpraxis Beispiel"},"files":["old.pdf"]}""", createdAt = 1, kind = "letter"))!!
        assertNull(old.medical); assertNull(letter.medical)
        assertEquals("a new one says no", false, app.caboose.bills.BillNote.of(old.madeFrom(app.caboose.scan.PaperSource(emptyList())).row("c", 1, null))!!.medical)
        val card = BillLink.card(old); val none = file("other.pdf", "%PDF another"); val same = file("old.pdf", "%PDF the bill")
        assertFalse("no Your bills", BillLink.medical(ctx, null, card, listOf(none)))
        val id = dao.insert(Folder(name = "Your bills", kind = Folder.BILLS, state = Folder.KEPT, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))
        val mail = dao.insertMail(FolderPapers.added(id, FolderMail.BILL, "Bill", 1, "Bill").copy(readAt = 1)); val row = FolderFile(folderId = id, mailId = mail, name = "Bill.pdf", mime = FolderFile.PDF, size = same.length()); val kept = dao.insertFile(row); dao.setPaper(mail, kept)
        FolderFiles.file(ctx, row.copy(id = kept)).let { it.parentFile!!.mkdirs(); same.copyTo(it, overwrite = true) }
        suspend fun section(s: String) { dao.entriesOnce(id).forEach { dao.dropEntries(listOf(it.id)) }; val i = FolderBill.Info("Zahnarztpraxis Beispiel", "64.20", "EUR", "2027-01-05", account = "DE89370400440532013000", number = "Z-1180", section = s, how = "model")
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "step", label = FolderBill.PAY, who = "person", words = FolderBill.pay(i), due = i.due, quote = "Bill", source = FolderEntry.MAIL, sourceId = mail, at = 1, plan = FolderBill.write(i)))) }
        section("one_off"); assertFalse(BillLink.medical(ctx, null, card, listOf(none))); assertFalse(BillLink.medical(ctx, null, BillLink.card(letter), listOf(same)))
        section("medical"); assertTrue("by its words, and live", BillLink.medical(ctx, null, card, listOf(none)))
        assertTrue("a letter card, by its file", BillLink.medical(ctx, null, BillLink.card(letter), listOf(same))); assertFalse("another letter", BillLink.medical(ctx, null, BillLink.card(letter), listOf(none)))
        assertFalse("a new card says it itself", BillLink.medical(ctx, false, card, listOf(none))); assertTrue("its paper is in Your bills", BillLink.medical(ctx, false, card, listOf(same)))
        assertTrue("a new letter card", BillLink.medical(ctx, false, BillLink.card(letter), listOf(same))); assertFalse("of another letter", BillLink.medical(ctx, false, BillLink.card(letter), listOf(none)))
        assertTrue("a scan that went into Your bills looks there", BillLink.page(old.copy(keepDone = false, keptIn = id, keptPaper = mail))); assertFalse("one that did not", BillLink.page(old.copy(keepDone = false)))
        dao.setState(id, Folder.CLOSED); assertTrue("Your bills is closed", BillLink.medical(ctx, null, card, listOf(none))); assertTrue("closed, a letter card", BillLink.medical(ctx, null, BillLink.card(letter), listOf(same)))
        val new = dao.insert(Folder(name = "Your bills", kind = Folder.BILLS, state = Folder.KEPT, createdAt = 2, checkedAt = 2, seenAt = 2, said = Folder.NONE)); assertTrue("and a new one was started", BillLink.medical(ctx, null, card, listOf(none)))
        dao.drop(new); dao.setState(id, Folder.KEPT)
        assertTrue("it notes a paper of a Your bills that is gone", BillLink.medical(ctx, null, card.copy(paper = mail, folder = id + 90), listOf(none)))
        make(same, false); assertFalse("taken back", BillLink.medical(ctx, null, card, listOf(none)))
    }

    @Test fun theQuestionAboutTwoPapersFollowsTheSharedCases() {
        fun paper(id: Long, account: String) = CasePaper(id, id, "Invoice", null, FolderBill.Info("Payee", "84.00", "EUR", account = account))
        for (c in doc.cases("questions")) {
            val q = Compare(c.n("rule").toInt(), c.s("why"), paper(2, if (c.b("accounts")) "FR1420041010050500013M02606" else "DE89370400440532013000"), paper(1, "DE89370400440532013000"), 1)
            assertEquals(c.s("name"), c.b("accounts") to c.s("says"), q.accounts to BillCases.why(q, c.getValue("under").jsonArray.map { it.jsonPrimitive.long }.toSet()))
        }
    }

    @Test fun theSameFileIsPrivateEverywhereAlsoLaterAndAnotherIsNot() = runBlocking {
        val f = file("up_1.pdf", "Work contract, Nordlicht Werke")
        assertFalse(asks(f)); make(f)
        assertTrue(asks(f))
        assertTrue("the same bytes under another name", asks(file("later.pdf", "Work contract, Nordlicht Werke")))
        assertFalse("another file of the same size", asks(file("other.pdf", "Work contract, Nordlicht Werkf")))
        make(file("later.pdf", "Work contract, Nordlicht Werke"), false)
        assertFalse("taken back everywhere", asks(f))
    }

    @Test fun undoBringsBackWhatWasSaidBefore() = runBlocking {
        val f = file("a.pdf", "Letter"); val back = make(f)
        assertTrue(asks(f)); back(); assertNull(PrivatePapers.word(ctx, f))
        make(f, false); val again = make(f); again()
        assertEquals("not private any more, as before", false, PrivatePapers.word(ctx, f))
    }

    @Test fun aTurnedPhotoAndACopyOfItStayPrivateWithTheWordComingLater() = runBlocking {
        val f = photo("up_2.png"); make(f)
        val was = PrivatePapers.key(f)
        assertTrue(Photo.turn(f) { next -> runBlocking { PrivatePapers.copied(ctx, was, PrivatePapers.key(next)) } })
        assertNotEquals(was.hash, PrivatePapers.key(f).hash)
        assertTrue("turned", asks(f))
        assertFalse("another photo", asks(photo("up_3.png", color = Color.GREEN)))
        val g = photo("up_4.png", 40, 30, Color.YELLOW); val small = photo("up_4b.png", 20, 15, Color.YELLOW)
        PrivatePapers.copied(ctx, listOf(g), small); assertFalse(asks(small))
        make(g); assertTrue("a word that comes later counts for the copy", asks(small))
        make(small, false); assertFalse("and taken back for one it is for both", asks(g))
    }

    @Test fun aPhotoPutIntoAFolderIsPrivateThereToo() = runBlocking {
        val f = photo("up_5.jpg", 64, 48); make(f)
        val id = folder("New job")
        FolderFiles.add(ctx, id, FolderMail.SHARED, listOf(Uri.fromFile(f)), "Work contract")
        val state = FolderState(dao.mailsOnce(id), dao.entriesOnce(id)); val files = dao.allFiles()
        val kept = FolderFiles.file(ctx, files.single()); assertNotEquals("Caboose made its own copy", PrivatePapers.key(f).hash, PrivatePapers.key(kept).hash)
        assertEquals(mapOf(state.papers.single().id to "Work contract"), PrivatePapers.covered(ctx, state, files, false, ZoneOffset.UTC, LocalDate.parse("2026-12-19")))
    }

    /** Only the screen asks: a chat answers from the words of a private paper and of Your health while the lock is shut, and changes nothing there. */
    @Test fun aChatAnswersFromAPrivatePaperAndYourHealthWhileLocked() = runBlocking {
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        val words = "The trial period ends on 30 June 2027"
        suspend fun tool(vararg a: Pair<String, String>) = FolderTool.def.run(buildJsonObject { a.forEach { (k, v) -> put(k, v) } }, ToolEnv(ctx, AppDb.get(ctx), Prefs.get(ctx), show = {}))
        suspend fun ask(folder: Long, name: String): String {
            val at = System.currentTimeMillis(); val bytes = "$words in $name"
            val row = FolderFile(folderId = folder, mailId = 0, name = "Work contract", mime = "application/pdf", size = bytes.length.toLong()); val id = dao.insertFile(row)
            val f = FolderFiles.file(ctx, row.copy(id = id)).apply { parentFile!!.mkdirs(); writeText(bytes) }; make(f); assertTrue(asks(f))
            dao.insertMail(FolderMail(folderId = folder, account = "", box = "", uid = 0, sender = "", subject = "Work contract", at = at, text = words, place = FolderMail.IN, messageId = "", paper = FolderMail.SHARED, file = id, readAt = at))
            return tool("action" to "read", "name" to name, "search" to "trial")
        }
        val job = folder("New job"); val health = dao.insert(Folder(name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))
        assertTrue("the lock is shut", AppLock.shut(ctx))
        for ((id, name) in listOf(job to "New job", health to "Your health")) { val said = ask(id, name); assertTrue(said, words in said) }
        assertTrue("it is one of the folders to choose from", "Your health" in tool("action" to "read"))
        val before = dao.entriesOnce(health)
        for (a in listOf("remove", "move")) assertEquals(a, HealthWords.LOCKED_TOOL, tool("action" to a, "name" to "Your health", "mail" to "1"))
        assertEquals(before, dao.entriesOnce(health))
    }

    /** A sent message holds the words of its files, so the search of the person must not find a chat by those of a private one. */
    @Test fun aSearchDoesNotFindAChatByTheWordsOfAPrivateFile() = runBlocking {
        val a = DocText.ofPages(listOf("Work contract\nProbezeit sechs Monate")); val b = DocText.ofPages(listOf("Timetable of the trams"))
        val one = file("doc-aaaa0001.txt", a.encode()); file("doc-aaaa0002.txt", b.encode())
        val sent = "What is the notice period?" + DocMessage.compose(listOf(Triple("Contract.pdf", one.name, a), Triple("Trams.pdf", "doc-aaaa0002.txt", b)), 131_072)
        assertTrue("the words are in the message", "Probezeit" in sent); assertEquals(sent, PrivatePapers.open(ctx, sent))
        make(one); val open = PrivatePapers.open(ctx, sent)
        assertFalse(open, "Probezeit" in open || "Work contract" in open)
        for (w in listOf("What is the notice period?", "Contract.pdf", "Trams.pdf", "Timetable of the trams")) assertTrue(w, w in open)
        assertTrue("both, the last one too", PrivatePapers.open(ctx, sent.replace("doc-aaaa0002", "doc-aaaa0001")).let { "Probezeit" !in it })
        make(one, false); assertEquals("taken back", sent, PrivatePapers.open(ctx, sent))
        // What Similar compares of a chat has the name of a file and none of its words, private or not.
        val alike = PastChats.texts(PastChat("c", "New job", 1), listOf(PastLine(1, "user", sent, 1)))
        assertEquals(mapOf(1L to "New job\nWhat is the notice period? (Contract.pdf) (Trams.pdf)\n"), alike)
    }
    /** Both ways of the one search: what the database finds at once, and the texts that are read once and kept. */
    @Test fun theTextsOfTheSearchHoldNoWordsOfAPrivateFile(): Unit = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ctx, AppDb::class.java).allowMainThreadQueries().build(); val dao = db.dao()
        val a = DocText.ofPages(listOf("Work contract\nProbezeit sechs Monate im Café")); val one = file("doc-aaaa0001.txt", a.encode())
        dao.upsert(Conversation("c", "New job", 1, 1)); dao.insert(Message(conversationId = "c", role = "user", content = "What is the notice period?" + DocMessage.compose(listOf(Triple("Contract.pdf", one.name, a)), 131_072), createdAt = 1))
        val texts = SearchTexts(dao, db.documents(), this) { PrivatePapers.open(ctx, it) }
        suspend fun found(q: String) = texts.find(q, emptyList()).toList().map { it.lines.keys }
        // One answer when the texts are read already, two when not: the number is a race, what each one holds is not.
        for (q in listOf("Probezeit", "cafe")) found(q).let { assertTrue("before $q", it.isNotEmpty() && it.all { k -> k == setOf("c") }) }
        make(one); texts.changed()
        for (q in listOf("Probezeit", "cafe")) found(q).let { assertTrue("after $q", it.isNotEmpty() && it.all { k -> k.isEmpty() }) }
        for (q in listOf("notice period", "Contract.pdf")) found(q).let { assertTrue(q, it.isNotEmpty() && it.all { k -> k == setOf("c") }) }
        texts.close(); db.close()
    }

    @Test fun twoScansWithoutWordsAreNotTheSamePaper() = runBlocking {
        val blank = DocText.ofPages(listOf("")).encode()
        val a = file("dA.txt", blank); val b = file("dB.txt", blank); file("dA.pdf", "%PDF one"); file("dB.pdf", "%PDF two")
        make(PrivatePapers.kept(a))
        assertTrue(asks(PrivatePapers.kept(a))); assertFalse(asks(PrivatePapers.kept(b)))
    }

    @Test fun aBackupBringsTheWordToANewPhoneAndAnOlderOneLeavesIt() = runBlocking {
        val f = file("up_6.jpg", "a private photo"); make(f); val key = PrivatePapers.key(f)
        AppDb.get(ctx).dao().upsert(Conversation("c", "New job", 1, 1)); AppDb.get(ctx).dao().insert(Message(conversationId = "c", role = "user", kind = "image", content = "", mediaPath = f.path, createdAt = 1))
        val out = File(ctx.cacheDir, "private.cbk"); Backup.build(ctx, "stand-in pass", out)
        val opened = BackupCodec.open(out, "stand-in pass", File(ctx.cacheDir, "private-media"))
        assertEquals(listOf(key.hash to true), opened.doc.privatePapers!!.map { it.hash to it.word })
        f.delete(); PrivatePapers.replace(ctx, emptyList())
        Backup.restore(ctx, out, "stand-in pass")
        assertTrue("private at once on the new phone", asks(f))
        // One of an earlier version has no such rows, and takes none away.
        val older = opened.doc.copy(privatePapers = null); val old = File(ctx.cacheDir, "older.cbk")
        old.outputStream().use { BackupCodec.pack(older, BackupCodec.headerOf(older, 0, 0, false, true), emptyList(), "stand-in pass", it) }
        assertNull(BackupCodec.open(old, "stand-in pass", File(ctx.cacheDir, "older-media")).doc.privatePapers)
        Backup.restore(ctx, old, "stand-in pass"); assertEquals(true, PrivatePapers.word(ctx, file("up_7.jpg", "a private photo")))
    }

    private suspend fun paper(folder: Long, text: String): File {
        val row = FolderFile(folderId = folder, mailId = 0, name = "Work contract", mime = "application/pdf", size = text.length.toLong()); val id = dao.insertFile(row)
        dao.insertMail(FolderMail(folderId = folder, account = "", box = "", uid = 0, sender = "", subject = "Work contract", at = 1, text = text, place = FolderMail.IN, messageId = "", paper = FolderMail.SHARED, file = id, readAt = 1))
        return FolderFiles.file(ctx, row.copy(id = id)).apply { parentFile!!.mkdirs(); writeText(text) }
    }
    /** Without a passphrase the folders are not in the file and stay on the phone, and with one they are replaced. */
    @Test fun aRestoreOpensNoPaper() = runBlocking {
        for (pass in listOf(null, "stand-in pass")) {
            dao.clear(); PrivatePapers.replace(ctx, emptyList()); Prefs.get(ctx).update { it.copy(backupEncrypt = pass != null) }
            val id = folder("New job")
            // What the backup says of each, and what the person said since.
            val since = paper(id, "made private since"); val taken = paper(id, "taken back since"); val open = paper(id, "open both times"); val none = paper(id, "nothing said on the phone"); val new = paper(id, "not said in the backup")
            make(since, false); make(taken); make(open, false); val back = make(none, false)
            val out = File(ctx.cacheDir, "opens-none.cbk"); Backup.build(ctx, pass, out)
            make(since); make(taken, false); back(); make(new)
            Backup.restore(ctx, out, pass)
            assertEquals(pass, 5, dao.allFiles().size)
            assertTrue("$pass: made private since", asks(since)); assertTrue("$pass: private in the backup", asks(taken)); assertTrue("$pass: not in the backup", asks(new))
            assertEquals("$pass", false, PrivatePapers.word(ctx, open))
            assertNull("$pass: a medical bill may ask for this one", PrivatePapers.word(ctx, none))
        }
    }
    /** A file that cannot be put in its place, as on a full phone, ends the restore in the middle. */
    @Test fun aRestoreThatFailsLeavesTheMarks() = runBlocking {
        Prefs.get(ctx).update { it.copy(backupEncrypt = false) }
        val f = photo("up_8.jpg"); AppDb.get(ctx).dao().upsert(Conversation("c", "New job", 1, 1)); AppDb.get(ctx).dao().insert(Message(conversationId = "c", role = "user", kind = "image", content = "", mediaPath = f.path, createdAt = 1))
        val out = File(ctx.cacheDir, "fails.cbk"); Backup.build(ctx, null, out)
        val kept = paper(folder("New job"), "a private paper"); make(kept)
        f.delete(); File(f, "in the way").mkdirs()
        assertTrue(runCatching { Backup.restore(ctx, out, null) }.isFailure)
        assertTrue(asks(kept)); assertEquals("in the store too", listOf(true), PrivatePapers.all(ctx).map { it.word })
    }

    // ---- the mark belongs to the paper, whatever part of it is there ----

    /** A paper with its file, that came with the mail [mail] or that the person put in. */
    private suspend fun paper(folder: Long, name: String, bytes: String, text: String, mail: Long = 0): Long {
        val p = dao.insertMail(FolderMail(folderId = folder, account = "", box = "", uid = 0, sender = "", subject = name, at = 1, text = text, place = FolderMail.IN, messageId = "", paper = if (mail == 0L) FolderMail.SHARED else FolderMail.ATTACHED, part = mail, readAt = 1, filesAt = 1))
        bring(p, bytes); return p
    }
    /** What a fetch of the mail does for a paper that is known already. */
    private suspend fun bring(paper: Long, bytes: String) {
        val p = dao.allMails().single { it.id == paper }; val row = FolderFile(folderId = p.folderId, mailId = p.part.takeIf { it != 0L } ?: p.id, name = p.subject, mime = FolderFile.PDF, size = bytes.toByteArray().size.toLong()); val id = dao.insertFile(row)
        FolderFiles.file(ctx, row.copy(id = id)).apply { parentFile!!.mkdirs(); writeText(bytes) }; dao.setPaper(paper, id)
    }
    private suspend fun mail(folder: Long) = dao.insertMail(FolderMail(folderId = folder, account = "a", box = "INBOX", uid = 7, sender = "post@haus.example", subject = "Your letter", at = 1, text = "See the letter.", place = FolderMail.IN, messageId = "<7@haus.example>", readAt = 1, filesAt = 1))
    private suspend fun said(paper: Long): Boolean? { val p = dao.allMails().single { it.id == paper }; return PrivatePapers.said(ctx, FolderState(dao.mailsOnce(p.folderId), dao.entriesOnce(p.folderId)), dao.allFiles())[paper] }
    /** As the menu of the paper does it. */
    private suspend fun say(paper: Long, on: Boolean) = PrivatePapers.say(ctx, listOf(PrivatePapers.key(ctx, dao.allMails().single { it.id == paper }, dao.allFiles())!!), on)
    private suspend fun lose(paper: Long) { dao.allMails().single { it.id == paper }.let { dao.dropFiles(listOf(it.file)) }; dao.setPaper(paper, 0); FolderFiles.tidy(ctx) }

    private val words = "Probezeit sechs Monate"
    /** A chat with a PDF of which one page is still a picture, so the PDF, its words and the words in the message are all kept. */
    private suspend fun chat(): String {
        val d = DocText(DocText.PAGE, listOf(words, ""), scan = emptyList()); file("doc-bbbb0001.txt", d.encode()); file("doc-bbbb0001.pdf", "%PDF contract")
        val sent = "What is the notice period?" + DocMessage.compose(listOf(Triple("Contract.pdf", "doc-bbbb0001.txt", d)), 131_072); assertTrue(words in sent)
        AppDb.get(ctx).dao().let { it.clearMessages(); it.upsert(Conversation("c", "New job", 1, 1)); it.insert(Message(conversationId = "c", role = "user", content = sent, createdAt = 1)) }
        return sent
    }
    private suspend fun found() = AppDb.get(ctx).dao().allMessages().single().content.let { it to PrivatePapers.open(ctx, it) }

    /** The way of a phone: with and without a passphrase, with and without pictures and files, on this phone and on a new one. */
    @Test fun aPaperKeepsItsWordInARestoreThatDoesNotBringItsFile() = runBlocking {
        for (pass in listOf(null, "stand-in pass")) for (files in listOf(true, false)) for (new in listOf(false, true)) {
            val way = "passphrase ${pass != null}, files $files, new phone $new"
            dao.clear(); PrivatePapers.replace(ctx, emptyList()); dir.deleteRecursively(); dir.mkdirs(); FolderFiles.tidy(ctx); Prefs.get(ctx).update { it.copy(backupEncrypt = pass != null, backupMedia = files) }
            val f = folder("New job"); val m = mail(f)
            val came = paper(f, "Letter.pdf", "%PDF letter", "The rent goes up in May", m); val put = paper(f, "Contract", "%PDF contract, signed", "The trial period ends in June")
            val back = paper(f, "Plan.pdf", "%PDF plan", "The plan of the house", m); val open = paper(f, "Trams.pdf", "%PDF trams", "The timetable", m)
            say(came, true); say(put, true); say(back, true); say(back, false)
            chat(); make(PrivatePapers.kept(File(dir, "doc-bbbb0001.txt")))
            val out = File(ctx.cacheDir, "round.cbk"); Backup.build(ctx, pass, out)
            if (new) { dao.clear(); PrivatePapers.replace(ctx, emptyList()); dir.deleteRecursively(); dir.mkdirs(); FolderFiles.tidy(ctx) }
            Backup.restore(ctx, out, pass)
            found().let { (all, line) -> assertTrue(way, words in all); assertFalse("$way: a search finds the chat by the words of a private file", words in line) }
            if (pass == null && new) { assertEquals(emptyList<FolderMail>(), dao.allMails()); continue }
            val row = dao.allMails().associateBy { it.id }; if (pass != null) assertEquals("$way: the file of a mail is in no backup", 0L, row.getValue(came).file)
            assertTrue(way, row.getValue(came).text.isNotEmpty())
            assertEquals("$way: a paper of a mail", true, said(came)); assertEquals("$way: a paper that was put in", true, said(put)); assertEquals("$way: taken back", false, said(back)); assertNull("$way: nothing said", said(open))
            // The mail is fetched again, and brings the same file.
            if (pass != null) { bring(came, "%PDF letter"); FolderFiles.tidy(ctx) }
            assertEquals("$way: with its file again", true, said(came))
            val undo = say(came, false); assertEquals("$way: taken back with its file", false, said(came))
            lose(came); assertEquals("$way: and without it", false, said(came))
            undo(); assertEquals("$way: Undo", true, said(came)); say(came, false)
            assertEquals("$way: the others stay", true, said(put))
        }
    }
    /** A word on what is left after a restore counts for the file that is fetched later, also when that has other bytes. */
    @Test fun aWordSaidWithoutTheFileHoldsWhenTheFileComes() = runBlocking {
        val f = folder("New job"); val m = mail(f)
        for (on in listOf(true, false)) for (bytes in listOf("%PDF letter $on", "%PDF letter $on, sent once more")) {
            val p = paper(f, "Letter.pdf", "%PDF letter $on", "The rent goes up in May, $on", m); lose(p); say(p, on)
            bring(p, bytes); if (on) assertEquals("at once", true, said(p)); FolderFiles.tidy(ctx); assertEquals(on, said(p))
            say(p, !on); lose(p); assertEquals("all parts of it", !on, said(p)); say(p, on); dao.dropMails(listOf(p))
        }
    }
    /** The words come after the word, and are read again later. */
    @Test fun wordsThatComeLaterAreOfThePaper() = runBlocking {
        val f = folder("New job"); val m = mail(f); val p = paper(f, "Scan.pdf", "%PDF scan", "", m); dao.setFiles(p, 0); say(p, true)
        suspend fun read(words: String) = FolderFiles.words(ctx, dao, f, {}) { _, _ -> FolderFiles.Reading(app.caboose.scan.PaperRead.Words(words, app.caboose.scan.Reader.PHONE)) }
        read("The rent gces up"); lose(p); assertEquals(true, said(p))
        bring(p, "%PDF scan"); dao.setFiles(p, 0); read("The rent goes up"); lose(p); assertEquals("read again", true, said(p))
        assertEquals("the words of before, as a backup may have them", true, PrivatePapers.word(ctx, "The rent gces up"))
        // Read twice before anybody said anything.
        val q = paper(f, "Plan.pdf", "%PDF plan", "The p1an", m); dao.setFiles(q, 0); read("The plan"); assertNull(said(q)); say(q, true)
        assertEquals(true, PrivatePapers.word(ctx, "The p1an")); say(q, false); assertEquals(false, PrivatePapers.word(ctx, "The p1an"))
    }
    /** What was said before the parts of a paper were tied: the row of the file alone. */
    @Test fun aMarkFromBeforeIsTiedOnce() = runBlocking {
        val f = folder("New job"); val p = paper(f, "Letter.pdf", "%PDF letter", "The rent goes up in May", mail(f))
        val k = PrivatePapers.key("%PDF letter"); PrivatePapers.replace(ctx, listOf(PrivatePaper(k.hash, k.size, word = true, at = 1)))
        FolderFiles.tidy(ctx); lose(p); assertEquals(true, said(p))
    }
    /** And by a backup, on the phone that makes it and on the one that it comes to. */
    @Test fun aMarkFromBeforeIsTiedByABackupAndByARestore() = runBlocking {
        val k = PrivatePapers.key("%PDF letter"); val old = listOf(PrivatePaper(k.hash, k.size, word = true, at = 1)); val out = File(ctx.cacheDir, "before.cbk")
        for (new in listOf(true, false)) {
            dao.clear(); val f = folder("New job"); val p = paper(f, "Letter.pdf", "%PDF letter", "The rent goes up in May", mail(f)); PrivatePapers.replace(ctx, if (new) old else emptyList())
            Backup.build(ctx, "stand-in pass", out)
            if (new) { dao.clear(); PrivatePapers.replace(ctx, emptyList()) } else PrivatePapers.replace(ctx, old)
            Backup.restore(ctx, out, "stand-in pass"); assertEquals("new phone $new", true, said(p))
        }
    }
    /** The backup's not private for the words of a paper that is here with its file, and may be of a medical bill. */
    @Test fun notPrivateFromABackupDoesNotCountForTheWordsOfAPaperHere() = runBlocking {
        val f = folder("Your bills"); val p = paper(f, "Invoice.pdf", "%PDF invoice", "Zahnarztpraxis, 84.30 EUR", mail(f)); val w = PrivatePapers.key("Zahnarztpraxis, 84.30 EUR")
        PrivatePapers.merge(ctx, listOf(PrivatePaper(w.hash, w.size, word = false, at = 1))); lose(p); assertNull(said(p))
    }
    /** The same for the file of a chat, whose words stand in the message too. It is found when the app starts. */
    @Test fun aMarkFromBeforeOnTheFileOfAChatIsTiedOnce() = runBlocking {
        chat(); val pdf = File(dir, "doc-bbbb0001.pdf"); val k = PrivatePapers.key(pdf); PrivatePapers.replace(ctx, listOf(PrivatePaper(k.hash, k.size, word = true, at = 1)))
        PrivatePapers.settle(ctx); dir.listFiles()!!.forEach { it.delete() }
        found().let { (_, line) -> assertFalse(words in line) }
        val f = app.caboose.ui.PanelLogic.files(AppDb.get(ctx).dao().allMessages()).single(); assertTrue("beside the chat", PrivatePapers.asks(ctx, File(dir, f.doc), f.said))
    }
    /** What one paper is kept as, and what a word on one part does. */
    @Test fun thePartsOfAPaperFollowTheSharedCases() {
        fun key(s: String) = PrivatePapers.Key(s, 1)
        for (c in doc.cases("parts")) {
            val rows = c.getValue("rows").jsonArray.map { it.jsonObject }.map { PrivatePaper(it.s("file"), 1, it.s("of").ifEmpty { it.s("file") }, it["word"]?.jsonPrimitive?.booleanOrNull) }
            val papers = c.getValue("papers").jsonArray.map { it.jsonObject }.map { p -> PaperLock.Parts(p.s("file").ifEmpty { null }?.let(::key), p.getValue("words").jsonArray.map { key(it.jsonPrimitive.content) }) }
            val want = c.getValue("after").jsonObject.mapValues { it.value.jsonPrimitive.booleanOrNull }
            fun words(l: List<PrivatePaper>) = l.associateBy { it.hash }.let { by -> assertEquals(c.s("name"), by.size, l.size); l.associate { it.hash to by.getValue(it.first).word } }
            val say = c["say"]?.jsonObject; if (say == null) { assertEquals(c.s("name"), want, words(PaperLock.tie(rows, papers))); continue }
            val (after, before) = PaperLock.say(rows, papers, listOf(key(say.s("file"))), say.b("word")); assertEquals(c.s("name"), want, words(after))
            val was = PaperLock.tie(rows, papers).associateBy { it.hash }; val back = before.associateBy { it.hash }
            assertEquals("${c.s("name")}, Undo", words(was.values.toList()), words(after.map { back[it.hash]?.let { b -> it.copy(word = b.word) } ?: it }))
        }
    }
    /** The cut-outs of a bill are of all its pages, so they close when any of these is private. */
    @Test fun aBillOfSeveralPagesIsPrivateWhenAnyPageIs() = runBlocking {
        fun page(text: String) = app.caboose.scan.PaperPage(text.lines().map { app.caboose.scan.Piece(it, app.caboose.scan.PaperPages.NOWHERE) }, emptyList(), false) { null }
        val pay = "Stadtwerke Beispiel GmbH\nIBAN DE89 3704 0044 0532 0130 00\nAmount due 84.30 EUR\nPlease pay by 10 January 2027"
        suspend fun bill(vararg f: File) = app.caboose.bills.BillRun.make(ctx, f.mapIndexed { i, x -> app.caboose.scan.Sheet(x, page(if (i == 0) pay else "Meter readings")) }, Prefs.get(ctx).value, AppDb.get(ctx).bills(), dir)!!.file!!
        val a = photo("p1.jpg", 200, 100); val b = photo("p2.jpg", 200, 100, Color.GREEN); val open = bill(a, b); assertFalse(asks(open)); make(a); assertTrue("a word that comes later on its main page", asks(open)); make(a, false)
        val c = photo("p3.jpg", 200, 100, Color.CYAN); make(b); val shut = bill(c, b); assertTrue("another page", asks(shut)); assertFalse(asks(c))
    }
    /** The card that Pay on a medical bill made is in a chat, where nobody knows the bill: it says itself whose paper it has. */
    @Test fun theCardOfAMedicalBillAsksInItsChat() = runBlocking {
        val f = photo("bill.jpg", 200, 100); val pay = "Zahnarztpraxis Beispiel\nIBAN DE89 3704 0044 0532 0130 00\nAmount due 84.30 EUR\nPlease pay by 10 January 2027"
        val sheet = app.caboose.scan.Sheet(f, app.caboose.scan.PaperPage(pay.lines().map { app.caboose.scan.Piece(it, app.caboose.scan.PaperPages.NOWHERE) }, emptyList(), false) { null })
        val made = app.caboose.bills.BillRun.make(ctx, listOf(sheet), Prefs.get(ctx).value, AppDb.get(ctx).bills(), dir)!!; val kept = made.file!!
        val note = app.caboose.bills.BillNote.of(made.note.madeFrom(app.caboose.scan.PaperSource(listOf(f), medical = true)).row("c", 1, kept.path))!!
        assertEquals(true, note.medical); assertEquals("another bill", false, made.note.madeFrom(app.caboose.scan.PaperSource(listOf(f))).medical)
        assertTrue("nothing said", PrivatePapers.asks(ctx, kept, note.medical == true)); assertFalse(PrivatePapers.asks(ctx, kept))
        make(f, false); assertFalse("taken back on its page", PrivatePapers.asks(ctx, kept, note.medical == true))
        // The letter card made from it, and the bill card made from that one again.
        val m = Message(conversationId = "c", role = "system", content = "", createdAt = 1, kind = "letter", mediaPath = kept.path)
        assertEquals(true, app.caboose.letters.LetterRun.source(m, app.caboose.letters.LetterNote(app.caboose.letters.Letter(""), listOf(kept.name), medical = true)).medical)
    }
    /** A document shows the pictures of its chat, and takes them along when it leaves the app. */
    @Test fun aDocumentWithAPrivatePictureAsksBeforeItIsShared() = runBlocking {
        val a = photo("up_9.jpg"); val b = photo("up_10.jpg", color = Color.GREEN); val text = "# Offer\n\n![the contract](picture:up_9.jpg)\n\n![the house](picture:up_10.jpg)"
        assertFalse(PrivatePapers.shows(ctx, text, dir)); make(b); assertTrue("one of two", PrivatePapers.shows(ctx, text, dir)); assertTrue(PrivatePapers.shows(ctx, "<img src=\"picture:up_10.jpg\">", dir))
        assertFalse("the other alone", PrivatePapers.shows(ctx, "![the contract](picture:up_9.jpg)", dir)); make(b, false); assertFalse(PrivatePapers.shows(ctx, text, dir))
    }
    /** A row to unlock is no page under the lock, so nobody leaves one after it. */
    @Test fun theFiveMinutesAfterAnUnlockFollowTheSharedCases() {
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true); val was = AppLock.clock; var now = 1_000L
        try { for (c in Json.parseToJsonElement(javaClass.getResource("/lock.json")!!.readText()).jsonObject.cases("opens")) {
            AppLock.forgetOpen(); now = 1_000L; AppLock.clock = { now }
            repeat(c.n("screens").toInt()) { AppLock.enterScreen(ctx) }; AppLock.unlock(ctx)
            c["shows"]?.let { now = 1_000L + it.jsonPrimitive.long; AppLock.enterScreen(ctx) }
            now = 1_000L + c.n("after"); assertEquals(c.s("name"), c.b("shut"), AppLock.shut(ctx))
        } } finally { AppLock.clock = was; AppLock.forgetOpen() }
    }
    /** Two files with the same words, such as two copies of a form: the word on one is none on the other. */
    @Test fun twoFilesWithTheSameWordsKeepTheirOwnWord() = runBlocking {
        val f = folder("New job"); val m = mail(f); val a = paper(f, "A.pdf", "%PDF a", "Form 7", m); val b = paper(f, "B.pdf", "%PDF b", "Form 7", m)
        say(a, true); say(b, false); FolderFiles.tidy(ctx); assertEquals(true, said(a)); assertEquals(false, said(b))
        lose(a); assertEquals("the words alone are those of a private paper", true, said(a)); assertEquals(false, said(b))
    }

    // ---- cleanup of orphaned rows without a word (#501) ----

    @Test fun unneededFollowsTheSharedCases() {
        for (c in doc.cases("unneeded")) {
            val rows = c.getValue("rows").jsonArray.map { it.jsonObject }.map { r ->
                val f = r.s("file")
                PrivatePaper(f, 1, r.s("of").ifEmpty { f }, r["word"]?.jsonPrimitive?.booleanOrNull, r["at"]?.jsonPrimitive?.long ?: 10L)
            }
            val live = c.getValue("live").jsonArray.map { it.jsonPrimitive.content }.toSet()
            val candidates = c["candidates"]?.jsonArray?.map { it.jsonPrimitive.content }?.toSet()
            val before = c["before"]?.jsonPrimitive?.longOrNull
            val want = c.getValue("drop").jsonArray.map { it.jsonPrimitive.content }.toSet()
            assertEquals(c.s("name"), want, PaperLock.unneeded(rows, live, candidates, before))
        }
    }

    @Test fun deletingAChatRemovesUnmarkedCopiesAndKeepsLiveOrMarkedOnes() = runBlocking {
        val db = AppDb.get(ctx); val chatDao = db.dao()
        try {
            chatDao.clearMessages(); chatDao.clearConversations(); chatDao.clearMemories(); chatDao.clearFiles()
            val aSrc = photo("del_a_src.png", 32, 24, Color.RED); val aCopy = photo("del_a_copy.png", 16, 12, Color.RED)
            val aSrcKey = PrivatePapers.key(aSrc); val aCopyKey = PrivatePapers.key(aCopy)
            PrivatePapers.copied(ctx, aSrcKey, aCopyKey)
            val aDocText = DocText.ofPages(listOf("Lease summary alpha")); val aPdf = file("doc-del0001.pdf", "%PDF alpha")
            val aTxt = file("doc-del0001.txt", aDocText.encode())
            val aSent = "Read this" + DocMessage.compose(listOf(Triple("Alpha.pdf", aTxt.name, aDocText)), 131_072)
            val aBody = DocMessage.bodies(aSent).getValue(aTxt.name)
            val aPdfKey = PrivatePapers.key(aPdf); val aBodyKey = PrivatePapers.key(aBody)
            PrivatePapers.copied(ctx, aPdfKey, aBodyKey)
            aSrc.delete(); aPdf.delete()

            val sharedFrom = photo("del_shared_from.png", 32, 24, Color.GREEN); val sharedTo = photo("del_shared_to.png", 16, 12, Color.GREEN)
            val sharedFromKey = PrivatePapers.key(sharedFrom); val sharedToKey = PrivatePapers.key(sharedTo)
            PrivatePapers.copied(ctx, sharedFromKey, sharedToKey)

            val privFrom = photo("del_priv_from.png", 32, 24, Color.BLUE); val privTo = photo("del_priv_to.png", 16, 12, Color.BLUE)
            val privFromKey = PrivatePapers.key(privFrom); val privToKey = PrivatePapers.key(privTo)
            PrivatePapers.copied(ctx, privFromKey, privToKey); make(privFrom, true)

            val openFile = photo("del_open.png", 32, 24, Color.YELLOW)
            val openKey = PrivatePapers.key(openFile); make(openFile, false)

            chatDao.upsert(Conversation("a", "Chat A", 1, 1))
            chatDao.insert(Message(conversationId = "a", role = "user", kind = "image", content = "", mediaPath = aCopy.path, createdAt = 1))
            chatDao.insert(Message(conversationId = "a", role = "user", content = aSent, createdAt = 2))
            chatDao.insert(Message(conversationId = "a", role = "user", kind = "image", content = "", mediaPath = sharedFrom.path, createdAt = 3))
            chatDao.insert(Message(conversationId = "a", role = "user", kind = "image", content = "", mediaPath = privFrom.path, createdAt = 4))
            chatDao.insert(Message(conversationId = "a", role = "user", kind = "image", content = "", mediaPath = openFile.path, createdAt = 5))

            chatDao.upsert(Conversation("b", "Chat B", 2, 2))
            chatDao.insert(Message(conversationId = "b", role = "user", kind = "image", content = "", mediaPath = sharedTo.path, createdAt = 1))

            ChatFiles.deleteChat(ctx, db, "a")
            var left = PrivatePapers.all(ctx).map { it.hash }.toSet()
            assertFalse(aSrcKey.hash in left || aCopyKey.hash in left)
            assertFalse(aPdfKey.hash in left || aBodyKey.hash in left)
            assertTrue("shared tie stays while Chat B lives", sharedFromKey.hash in left && sharedToKey.hash in left)
            assertTrue("marked private group stays", privFromKey.hash in left && privToKey.hash in left)
            assertTrue("marked not-private row stays", openKey.hash in left)

            ChatFiles.deleteChat(ctx, db, "b")
            left = PrivatePapers.all(ctx).map { it.hash }.toSet()
            assertFalse("shared tie goes once Chat B is gone", sharedFromKey.hash in left || sharedToKey.hash in left)
            assertTrue(privFromKey.hash in left && privToKey.hash in left && openKey.hash in left)
        } finally {
            chatDao.clearMessages(); chatDao.clearConversations(); chatDao.clearMemories(); chatDao.clearFiles()
        }
    }

    @Test fun deletingAMessageRemovesOnlyItsUnmarkedRows() = runBlocking {
        val db = AppDb.get(ctx); val chatDao = db.dao()
        try {
            chatDao.clearMessages(); chatDao.clearConversations()
            val one = photo("msg_one.png", 32, 24, Color.RED); val oneCopy = photo("msg_one_b.png", 16, 12, Color.RED)
            val two = photo("msg_two.png", 32, 24, Color.GREEN); val twoCopy = photo("msg_two_b.png", 16, 12, Color.GREEN)
            val oneKey = PrivatePapers.key(one); val oneCopyKey = PrivatePapers.key(oneCopy)
            val twoKey = PrivatePapers.key(two); val twoCopyKey = PrivatePapers.key(twoCopy)
            PrivatePapers.copied(ctx, oneKey, oneCopyKey); PrivatePapers.copied(ctx, twoKey, twoCopyKey)
            one.delete(); two.delete()
            chatDao.upsert(Conversation("m", "Messages", 1, 1))
            val m1 = chatDao.insert(Message(conversationId = "m", role = "user", kind = "image", content = "", mediaPath = oneCopy.path, createdAt = 1))
            chatDao.insert(Message(conversationId = "m", role = "user", kind = "image", content = "", mediaPath = twoCopy.path, createdAt = 2))

            ChatFiles.deleteMessage(ctx, db, chatDao.message(m1)!!)
            val left = PrivatePapers.all(ctx).map { it.hash }.toSet()
            assertFalse(oneKey.hash in left || oneCopyKey.hash in left)
            assertTrue(twoKey.hash in left && twoCopyKey.hash in left)
        } finally {
            chatDao.clearMessages(); chatDao.clearConversations()
        }
    }

    @Test fun deletingLibraryItemsRemovesUnmarkedRowsAndKeepsLiveOrMarkedOnes() = runBlocking {
        val db = AppDb.get(ctx); val chatDao = db.dao()
        try {
            chatDao.clearMessages(); chatDao.clearConversations(); chatDao.clearFiles()
            val docText = DocText.ofPages(listOf("Library lease text"))
            val docTxt = file("doc-lib0001.txt", docText.encode())
            val docPdf = file(app.caboose.docs.DocScan.pdf(docTxt.name), "%PDF lib doc")
            val docSent = "Check this" + DocMessage.compose(listOf(Triple("Lib.pdf", docTxt.name, docText)), 131_072)
            val docBody = DocMessage.bodies(docSent).getValue(docTxt.name)
            val docPdfKey = PrivatePapers.key(docPdf); val docBodyKey = PrivatePapers.key(docBody)
            PrivatePapers.copied(ctx, docPdfKey, docBodyKey)

            val picSrc = photo("lib_pic_src.png", 32, 24, Color.RED); val picCopy = photo("lib_pic_copy.png", 16, 12, Color.RED)
            val picSrcKey = PrivatePapers.key(picSrc); val picCopyKey = PrivatePapers.key(picCopy)
            PrivatePapers.copied(ctx, picSrcKey, picCopyKey); picSrc.delete()

            val storedSrc = file("lib_stored_src.pdf", "%PDF stored orig"); val stored = file("lib_stored.pdf", "%PDF stored copy")
            val storedSrcKey = PrivatePapers.key(storedSrc); val storedKey = PrivatePapers.key(stored)
            PrivatePapers.copied(ctx, storedSrcKey, storedKey); storedSrc.delete()

            val liveSrc = photo("lib_live_src.png", 32, 24, Color.GREEN); val liveCopy = photo("lib_live_copy.png", 16, 12, Color.GREEN)
            val liveSrcKey = PrivatePapers.key(liveSrc); val liveCopyKey = PrivatePapers.key(liveCopy)
            PrivatePapers.copied(ctx, liveSrcKey, liveCopyKey); liveSrc.delete()

            val privFrom = photo("lib_priv_src.png", 32, 24, Color.BLUE); val privCopy = photo("lib_priv_copy.png", 16, 12, Color.BLUE)
            val privFromKey = PrivatePapers.key(privFrom); val privCopyKey = PrivatePapers.key(privCopy)
            PrivatePapers.copied(ctx, privFromKey, privCopyKey); make(privFrom, true); privFrom.delete()

            val openFile = photo("lib_open.png", 32, 24, Color.YELLOW)
            val openKey = PrivatePapers.key(openFile); make(openFile, false)

            chatDao.upsert(Conversation("lib", "Library", 1, 1))
            val docMsgId = chatDao.insert(Message(conversationId = "lib", role = "user", content = docSent, createdAt = 1))
            val picMsgId = chatDao.insert(Message(conversationId = "lib", role = "user", kind = "image", content = "", mediaPath = picCopy.path, createdAt = 2))
            chatDao.insert(Message(conversationId = "lib", role = "user", kind = "image", content = "", mediaPath = liveCopy.path, createdAt = 3))
            val privMsgId = chatDao.insert(Message(conversationId = "lib", role = "user", kind = "image", content = "", mediaPath = privCopy.path, createdAt = 4))
            val openMsgId = chatDao.insert(Message(conversationId = "lib", role = "user", kind = "image", content = "", mediaPath = openFile.path, createdAt = 5))
            val storedId = chatDao.insert(app.caboose.data.StoredFile(path = stored.path, name = stored.name, mime = "application/pdf", size = stored.length(), createdAt = 6))

            val docItem = MediaItem("d$docMsgId.${docTxt.name}", docTxt.path, "Lib.pdf", "text/plain", docTxt.length(), 1, chat = "lib", message = docMsgId)
            val picItem = MediaItem("m$picMsgId", picCopy.path, picCopy.name, "image/*", picCopy.length(), 2, chat = "lib", message = picMsgId)
            val privItem = MediaItem("m$privMsgId", privCopy.path, privCopy.name, "image/*", privCopy.length(), 4, chat = "lib", message = privMsgId)
            val openItem = MediaItem("m$openMsgId", openFile.path, openFile.name, "image/*", openFile.length(), 5, chat = "lib", message = openMsgId)
            val storedItem = MediaItem("f$storedId", stored.path, stored.name, "application/pdf", stored.length(), 6)

            ChatFiles.delete(ctx, db, listOf(docItem))
            var left = PrivatePapers.all(ctx).map { it.hash }.toSet()
            assertFalse("attached doc pdf and body rows go", docPdfKey.hash in left || docBodyKey.hash in left)
            assertFalse("scan pdf file is released", docPdf.exists())
            assertTrue("unrelated photo and stored file stay", picSrcKey.hash in left && picCopyKey.hash in left && storedSrcKey.hash in left && storedKey.hash in left)

            ChatFiles.delete(ctx, db, listOf(picItem, storedItem, privItem, openItem))
            left = PrivatePapers.all(ctx).map { it.hash }.toSet()
            assertFalse("deleted photo rows go", picSrcKey.hash in left || picCopyKey.hash in left)
            assertFalse("deleted stored file rows go", storedSrcKey.hash in left || storedKey.hash in left)
            assertTrue("live unmarked group stays", liveSrcKey.hash in left && liveCopyKey.hash in left)
            assertTrue("marked private group stays", privFromKey.hash in left && privCopyKey.hash in left)
            assertTrue("marked not-private row stays", openKey.hash in left)
        } finally {
            chatDao.clearMessages(); chatDao.clearConversations(); chatDao.clearFiles()
        }
    }

    @Test fun deletingAFolderAndRemovingAPaperPreserveUndoThenPrune() = runBlocking {
        val id = folder("Temp folder")
        val p = photo("fold_p.jpg", 64, 48, Color.RED)
        val q = photo("fold_q.jpg", 64, 48, Color.CYAN)
        val pSrcKey = PrivatePapers.key(p); val qSrcKey = PrivatePapers.key(q)
        FolderFiles.add(ctx, id, FolderMail.SHARED, listOf(Uri.fromFile(p)), "Contract P")
        FolderFiles.add(ctx, id, FolderMail.SHARED, listOf(Uri.fromFile(q)), "Receipt Q")
        val pRow = dao.mailsOnce(id).single { it.subject == "Contract P" }
        val qRow = dao.mailsOnce(id).single { it.subject == "Receipt Q" }
        val pKeptKey = PrivatePapers.key(FolderFiles.file(ctx, dao.allFiles().single { it.id == pRow.file }))
        val qKeptKey = PrivatePapers.key(FolderFiles.file(ctx, dao.allFiles().single { it.id == qRow.file }))

        // Undo window on a removed paper keeps rows until left = true.
        dao.updateMails(listOf(qRow.copy(place = FolderMail.OUT, byPerson = true)))
        FolderFiles.tidy(ctx, left = false)
        var left = PrivatePapers.all(ctx).map { it.hash }.toSet()
        assertTrue("Undo window keeps removed paper", qSrcKey.hash in left && qKeptKey.hash in left)
        FolderFiles.tidy(ctx, left = true)
        left = PrivatePapers.all(ctx).map { it.hash }.toSet()
        assertFalse("left = true drops removed paper", qSrcKey.hash in left || qKeptKey.hash in left)
        assertTrue(pSrcKey.hash in left && pKeptKey.hash in left)

        // Undo window on a removed folder keeps rows until purge runs.
        dao.setState(id, Folder.REMOVED)
        FolderFiles.tidy(ctx, left = true)
        left = PrivatePapers.all(ctx).map { it.hash }.toSet()
        assertTrue("Undo window keeps removed folder", pSrcKey.hash in left && pKeptKey.hash in left)

        FolderDesk.purge(ctx, id)
        val deadline = System.currentTimeMillis() + 5_000L
        while (System.currentTimeMillis() < deadline && PrivatePapers.all(ctx).any { it.hash == pKeptKey.hash }) {
            kotlinx.coroutines.delay(25)
        }
        left = PrivatePapers.all(ctx).map { it.hash }.toSet()
        assertFalse("purge drops folder rows", pSrcKey.hash in left || pKeptKey.hash in left)
    }

    @Test fun clearingHistoryAndSweepingRespectGracePeriodAndKeepMarks() = runBlocking {
        val db = AppDb.get(ctx); val chatDao = db.dao()
        try {
            val now = System.currentTimeMillis()
            val freshA = PrivatePapers.key("fresh-a"); val freshB = PrivatePapers.key("fresh-b")
            val oldA = PrivatePapers.key("old-a"); val oldB = PrivatePapers.key("old-b")
            val privKey = PrivatePapers.key("marked-true"); val openKey = PrivatePapers.key("marked-false")
            PrivatePapers.replace(ctx, listOf(
                PrivatePaper(freshA.hash, freshA.size, freshA.hash, null, now),
                PrivatePaper(freshB.hash, freshB.size, freshA.hash, null, now),
                PrivatePaper(oldA.hash, oldA.size, oldA.hash, null, now - 2 * ChatFiles.DAY_MS),
                PrivatePaper(oldB.hash, oldB.size, oldA.hash, null, now - 2 * ChatFiles.DAY_MS),
                PrivatePaper(privKey.hash, privKey.size, privKey.hash, true, now - 2 * ChatFiles.DAY_MS),
                PrivatePaper(openKey.hash, openKey.size, openKey.hash, false, now - 2 * ChatFiles.DAY_MS),
            ))
            chatDao.upsert(Conversation("h", "History", 1, 1))
            chatDao.insert(app.caboose.data.Memory(text = "Invented preference", createdAt = now))
            folder("History folder")

            // Clear chats, folders and memories.
            chatDao.clearMessages(); chatDao.clearConversations(); chatDao.clearMemories(); dao.clear()

            ChatFiles.sweep(ctx)
            var left = PrivatePapers.all(ctx).map { it.hash }.toSet()
            assertFalse("old unmarked rows are swept", oldA.hash in left || oldB.hash in left)
            assertTrue("fresh unmarked rows wait for grace period", freshA.hash in left && freshB.hash in left)
            assertTrue("explicit marks stay", privKey.hash in left && openKey.hash in left)

            PrivatePapers.prune(ctx)
            left = PrivatePapers.all(ctx).map { it.hash }.toSet()
            assertEquals("only explicit marks remain after full prune", setOf(privKey.hash, openKey.hash), left)
        } finally {
            chatDao.clearMessages(); chatDao.clearConversations(); chatDao.clearMemories()
        }
    }
}
