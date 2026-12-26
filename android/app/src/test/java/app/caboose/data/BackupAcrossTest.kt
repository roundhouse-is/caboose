package app.caboose.data

import app.caboose.agent.AnswerTag
import app.caboose.agent.Fault
import app.caboose.agent.Modes
import app.caboose.agent.Tile
import app.caboose.agent.Tiles
import app.caboose.agent.ToolStep
import app.caboose.agent.UiShow
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.documents.DocCard
import app.caboose.documents.DocPictures
import app.caboose.folders.*
import app.caboose.net.ServiceFault
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.*
import org.junit.Test

/** The two apps open each other's backups. `android.cbk` is opened by BackupTests of the iPhone app, and `iphone.cbk` was made by it. */
class BackupAcrossTest {
    private val lease = DocText("page", listOf("Two rooms and a bath."))
    private val doc = BackupDoc(
        createdAt = 1_700_000_000_000,
        conversations = listOf(
            Conversation("0f3c1f1e-6a5c-4b0f-9d8a-3a1f6f1d2c11", "The flat", 1_000, 9_000, true, "You are Caboose on a Pixel.", "They look at a flat.", 4, "big", 1),
            // A question asked from the page of the folder below, and closed: both travel, so it comes back on that page.
            Conversation("0f3c1f1e-6a5c-4b0f-9d8a-3a1f6f1d2c12", "Research", 2_000, 8_000, folder = 5, closedAt = 8_500),
        ),
        messages = listOf(
            m(1, "user", "", "image", "/data/user/0/app/files/media/img_1.png"),
            m(2, "user", "What is on these?", "image", "/data/user/0/app/files/media/img_2.png"),
            m(3, "assistant", "Two rooms.", ref = "by:auto", model = "big", cost = 0.01, steps = listOf(
                ToolStep("1", "web.search", """{"query":"rooms"}""", "done", "Found", 1_500), ToolStep("2", "My Notes/find_page", "{}", "denied", "You said no.", decision = "skipped"), ToolStep("3", "device.info", "{}", "done", "Battery and network read. Not kept."))),
            m(4, "assistant", "Three rooms.", ref = "also:first|small", model = "small"),
            m(5, "user", "About this part of the answer:\n> Two rooms.\n\nIs that in the lease?" + DocMessage.compose(listOf(Triple("lease.pdf", "doc-1a2b.txt", lease)), 32_000), ref = "mode:search"),
            m(6, "assistant", "A plan", "image", model = "image", tiles = Tiles.encode(listOf(Tile(Tile.READY, "/data/user/0/app/files/media/img_3.png"), Tile(Tile.FAILED, why = "No room."), Tile(Tile.DELETED)))),
            m(7, "system", Json.encodeToString(DocCard(7, "Plan", "What to ask", 2)), "document"),
            m(8, "system", """{"v":1,"type":"departures","title":"Viewings","rows":[{"label":"Monday"},{"label":"Tuesday"}]}""", "ui"),
            m(9, "user", "Picked: Tuesday", ref = "ui:8:1"),
            m(10, "assistant", "No credit.", "error", "service:Credit:first"),
            m(11, "system", "Likes trains", "memory"),
            m(12, "user", "Look into trams").copy(conversationId = "0f3c1f1e-6a5c-4b0f-9d8a-3a1f6f1d2c12"),
            m(13, "system", "{\"question\":\"trams\"}", "research").copy(conversationId = "0f3c1f1e-6a5c-4b0f-9d8a-3a1f6f1d2c12"),
            m(14, "assistant", "Trams are back.").copy(conversationId = "0f3c1f1e-6a5c-4b0f-9d8a-3a1f6f1d2c12"),
            m(15, "system", "5 1500 12", "folder"),
        ),
        memories = listOf(Memory(1, "Likes trains", "learned", false, 1), Memory(2, "Lives in Bern", "you", false, 2)),
        automations = listOf(Automation(1, "Morning", "Say good morning", "daily", 7, 0)),
        servers = listOf(McpServer(1, "My Notes", "https://notes.example/mcp", "note-key"), McpServer(2, "Papers", "https://papers.example/mcp")),
        chatModel = "big", imageModel = "image", sttModel = "transcribe", ttsModel = "say", ttsVoice = "v", theme = "dark", instructions = "Be brief.",
        toolOn = mapOf("web_search" to false), toolPerm = mapOf("calendar_add" to "auto"),
        modelServers = listOf(ServerCopy("first", "One", "https://one.example", true), ServerCopy("two", "Two", "https://two.example", true)),
        jobs = mapOf("chat" to JobPick("", "big"), "images" to JobPick("two", "draw"), "tts" to JobPick("first", "say")),
        searchBy = "kagi", documents = listOf(Document(7, "0f3c1f1e-6a5c-4b0f-9d8a-3a1f6f1d2c11", "Plan", "What to ask", "markdown", 7_000, 7_500), Document(8, "0f3c1f1e-6a5c-4b0f-9d8a-3a1f6f1d2c12", "Report", "", "markdown", 14_000, 14_000)),
        documentVersions = listOf(DocVersion(1, 7, 1, "# Plan", createdAt = 7_000), DocVersion(2, 7, 2, "# Plan\n![](picture:img_3.png)", createdAt = 7_500), DocVersion(3, 8, 1, "# Trams", createdAt = 14_000)),
        folders = FolderCopy(listOf(Folder(5, "Laptop repair", Folder.CLOSED, 1_500, 2_500, "It is ready.", 2_000)),
            listOf(FolderMail(8, 5, "1", "all", 7, "<a@shop.example>", "<b@shop.example> <c@shop.example>", "help@shop.example", "The shop", "Your laptop", 1_000, "It is ready on 11 January.", "shop.example", fits = "yes", number = "R-12", place = FolderMail.IN, byPerson = true, readAt = 2_000),
                FolderMail(9, 5, "1", "all", 8, "<d@shop.example>", sender = "news@shop.example", subject = "News", at = 1_200, text = "Buy more.", why = "unsure", foundAt = 2_400)),
            listOf(FolderEntry(11, 5, "deadline", "ready", "Ready", "2027-01-12", quote = "It is ready on 11 January.", sourceId = 8, at = 1_000, replacedBy = 12, fix = FolderEntry.MINE, fixedAt = 2_200, was = "2027-01-11"),
                FolderEntry(12, 5, "step", "", "Ask again", who = "person", due = "2027-01-20", quote = "What is on these?", source = FolderEntry.SAID, sourceId = 2, at = 2_000, doubt = FolderEntry.ASKS))),
    )
    private fun m(id: Long, role: String, text: String, kind: String = "text", ref: String? = null, model: String? = null, cost: Double? = null, steps: List<ToolStep> = emptyList(), tiles: String? = null) =
        Message(id, "0f3c1f1e-6a5c-4b0f-9d8a-3a1f6f1d2c11", role, text, id * 1_000, kind, ref, if (steps.isEmpty()) null else Json.encodeToString(steps), model, tiles, null, cost)

    private fun file(name: String) = javaClass.getResource("/backups/$name")!!.readBytes()

    /** When this fails after a change of the format, write the file again with [BackupFiles.pack], this [doc] and [media]. */
    @Test fun theFileOfTheOtherTestHoldsThis() {
        val o = BackupFiles.open(file("android.cbk"), PASS)
        assertEquals(doc.copy(folders = null), o.doc.copy(folders = null)); assertEquals(rows(doc), rows(o.doc)); assertEquals(media.map { it.name }.toSet(), o.media.keys)
        assertEquals(BackupCodec.headerOf(doc, media.size, media.sumOf { it.size }, true, true, "Pixel 9"), BackupFiles.header(file("android.cbk")))
    }
    /** What the last release with Memory read of a memory and wrote of it. */
    @kotlinx.serialization.Serializable private data class OldMemory(val id: Long = 0, val text: String, val source: String, val pinned: Boolean = false, val createdAt: Long)

    @Test fun memoriesOfAnOlderBackupComeBackAsTheyWere() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val old = listOf(OldMemory(1, "Eats no meat", "you", true, 1), OldMemory(2, "Lives in Bern", "learned", false, 2))
        assertEquals(listOf(Memory(1, "Eats no meat", "you", true, 1), Memory(2, "Lives in Bern", "learned", false, 2)), json.decodeFromString<List<Memory>>(json.encodeToString(old)))
    }
    /** Version 48 had About me, and neither what was counted nor whom an entry is about. */
    @Test fun aBackupOfVersion48ComesBackAsItWas() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        fun <T> old(s: kotlinx.serialization.KSerializer<T>, v: T, vararg new: String) = json.encodeToJsonElement(s, v).jsonObject.let { o -> assertTrue(o.keys.containsAll(new.toList())); kotlinx.serialization.json.JsonObject(o - new.toSet()) }
        val m = Memory(2, "Lives in Bern", "learned", true, 2, topic = "home", chat = "c", said = true)
        assertEquals(m, json.decodeFromJsonElement(Memory.serializer(), old(Memory.serializer(), m, "key", "counted", "fresh")))
        val e = app.caboose.folders.FolderEntry(id = 4, folderId = 1, kind = "event", words = "The boiler was repaired", quote = "q")
        assertEquals(e, json.decodeFromJsonElement(app.caboose.folders.FolderEntry.serializer(), old(app.caboose.folders.FolderEntry.serializer(), e, "about")))
    }
    @Test fun anOlderVersionReadsAllOfANewBackupAndPutsAlwaysFirst() {
        val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }
        val now = listOf(Memory(1, "Eats no meat", "you", true, 1, topic = "food"), Memory(2, "Lives in Bern", "learned", false, 2, chat = "c", said = true), Memory(3, "Likes hostels", "learned", false, 3, never = true, neverAt = 9))
        assertEquals(listOf(OldMemory(1, "Eats no meat", "you", true, 1), OldMemory(2, "Lives in Bern", "learned", false, 2), OldMemory(3, "Likes hostels", "learned", false, 3)), json.decodeFromString<List<OldMemory>>(json.encodeToString(now)))
        assertEquals("and this version reads its own again", now, json.decodeFromString<List<Memory>>(json.encodeToString(now)))
    }
    private fun rows(d: BackupDoc) = d.folders!!.let { it.folders + it.mails + it.entries }
    private val media get() = listOf(1, 2, 3).map { n -> BackupCodec.Media("img_$n.png", 4) { byteArrayOf(1, 2, 3, 4).inputStream() } } + lease.encode().toByteArray().let { b -> BackupCodec.Media("doc-1a2b.txt", b.size.toLong()) { b.inputStream() } }

    /** A picture the look classified keeps its kind, sentence and time through a backup; one from before them loads with defaults. */
    @Test fun pictureLookTravelsInABackupAndAnOlderBackupLoads() {
        val json = Json { ignoreUnknownKeys = true }
        val doc = json.parseToJsonElement(javaClass.getResource("/picture-backup.json")!!.readText())
        val now = json.decodeFromString<FolderCopy>(doc.jsonObject["current"]!!.toString())
        val m = now.mails.first { it.isPaper }
        assertEquals("thing", m.photoKind)
        assertEquals("A chair with a broken leg.", m.shows)
        assertEquals(99L, m.lookedAt)
        assertEquals("old", m.photoBy)
        val encoded = json.encodeToString<FolderCopy>(now)
        assertTrue("photoKind" in encoded && "shows" in encoded && "lookedAt" in encoded && "photoBy" in encoded)
        val old = json.decodeFromString<FolderCopy>(doc.jsonObject["older"]!!.toString())
        val o = old.mails.single()
        assertEquals("", o.photoKind)
        assertEquals("", o.shows)
        assertEquals(0L, o.lookedAt)
        assertEquals("", o.photoBy)
    }

    /** A question of a folder keeps its folder and its end through a backup. One from a file without them restores as a chat of Chats. */
    @Test fun aQuestionKeepsItsFolder() {
        val c = BackupFiles.open(file("android.cbk"), PASS).doc.conversations.single { it.title == "Research" }
        assertEquals(5L, c.folder); assertEquals(8_500L, c.closedAt)
        assertTrue(BackupFiles.open(file("iphone.cbk"), PASS).doc.conversations.all { it.folder == 0L && it.closedAt == 0L })
    }

    /** A file that holds no folders, or not that one, gives the question back as a chat of Chats, as the iPhone does. */
    @Test fun aQuestionWithoutItsFolderIsAChat() {
        val d = BackupFiles.open(file("android.cbk"), PASS).doc
        assertEquals(listOf(0L, 5L), d.homed().map { it.folder })
        assertTrue(d.copy(folders = null).homed().all { it.folder == 0L })
        assertTrue(d.copy(folders = FolderCopy(emptyList(), emptyList(), emptyList())).homed().all { it.folder == 0L })
        assertEquals(8_500L, d.copy(folders = null).homed()[1].closedAt)
    }

    @Test fun aBackupOfAnIPhoneOpens() {
        assertEquals("1 chat, 1 document, 2 things about you, 0 scheduled runs", BackupFiles.header(file("iphone.cbk"))!!.counts()); assertEquals("iPhone", BackupFiles.header(file("iphone.cbk"))!!.device)
        val o = BackupFiles.open(file("iphone.cbk"), PASS)
        val chat = o.doc.conversations.single(); assertEquals("The flat", chat.title); assertEquals("a new prompt is written here", "", chat.sys); assertEquals("They look at a flat.", chat.summary); assertEquals(3L, chat.summaryUpTo)
        val m = o.doc.messages.map { Backup.here(it, "/here", o.media.keys) }
        assertEquals(listOf("image", "image", "text", "text", "text", "image", "document", "ui", "text", "error", "folder"), m.map { it.kind })
        val names = m.mapNotNull { it.mediaPath?.takeIf { p -> it.kind == "image" && p.startsWith("/here/") }?.substringAfterLast('/') }
        assertEquals(3, names.size); assertEquals("two", String(o.media.getValue(names[1])))
        assertEquals(listOf("web.search"), Json.decodeFromString<List<ToolStep>>(m[2].toolJson!!).map { it.name }); assertEquals("auto", AnswerTag.model(m[2].mediaPath))
        assertEquals("small", AnswerTag.added(m[3].mediaPath)); assertTrue(Modes.searches(m[4].mediaPath))
        val ref = DocMessage.refs(m[4].content).single(); assertEquals("lease.pdf", ref.name); assertTrue(ref.whole)
        assertEquals(listOf("Two rooms and a bath.", ""), DocText.decode(String(o.media.getValue(ref.id)))!!.pages); assertTrue(m[4].content.startsWith("About this part of the answer:\n> Two rooms.\n\nIs that in the lease?\n\n[attached: "))
        val card = DocCard.of(m[6])!!; assertEquals("markdown", o.doc.documents.single { it.id == card.doc }.kind)
        assertEquals(names[2], DocPictures.used(o.doc.documentVersions.last { it.documentId == card.doc }.text).single())
        assertEquals(m[7].id to listOf(1), UiShow.picksOf(m[8].mediaPath)); assertEquals(ServiceFault.Why.Credit, Fault.service(m[9])!!.first)
        assertEquals("note-key", o.doc.servers.single().token); assertEquals("https://one.example", o.doc.modelServers.single().url); assertEquals("draw", o.doc.jobs["images"]!!.model)
        assertEquals(mapOf("web_search" to false, "calendar_add" to true), o.doc.toolOn); assertEquals("dark", o.doc.theme); assertEquals(listOf("learned", "you"), o.doc.memories.map { it.source })
    }

    @Test fun theFoldersOfAnIPhoneOpen() {
        val d = BackupFiles.open(file("iphone.cbk"), PASS).doc; val c = d.folders!!; val f = c.folders.single(); val (a, b) = c.mails; val (ready, step) = c.entries
        assertEquals(Folder(f.id, "Laptop repair", Folder.CLOSED, 1_700_000_000_000, f.checkedAt, "It is ready.", 1_700_000_100_000), f); assertEquals(4_711L, f.id)
        val late = listOf(a, b).single { it.foundAt > 0 }; val mail = listOf(a, b).single { it != late }
        assertEquals(FolderMail(mail.id, f.id, "1", "all", 7, "<a@shop.example>", "<b@shop.example> <c@shop.example>", "help@shop.example", "The shop", "Your laptop", 1_700_000_000_000, "It is ready on 11 January.", "shop.example",
            place = FolderMail.IN, byPerson = true, readAt = 1_700_000_100_000), mail)
        assertEquals(listOf("unsure", "unsure", FolderMail.WAITS), listOf(late.fits, late.why, late.place))
        assertEquals(FolderEntry(ready.id, f.id, "deadline", "ready", "Ready", "2027-01-12", quote = "It is ready on 11 January.", sourceId = mail.id, at = 1_700_000_000_000, replacedBy = step.id, fix = FolderEntry.MINE, fixedAt = 1_700_000_300_000, was = "2027-01-11"), ready)
        assertEquals(FolderEntry(step.id, f.id, "step", "", "Ask again", who = "person", due = "2027-01-20", quote = "What is on these?", source = FolderEntry.SAID, sourceId = d.messages[1].id, at = 1_700_000_400_000, doubt = FolderEntry.ASKS), step)
        val card = d.messages.single { it.kind == FolderTool.KIND }.content
        assertTrue(FolderTool.of(card, f)); assertEquals(listOf(step.id), FolderTool.noted(card))
    }

    @Test fun picturesAreFoundInTheFolderOfThisPhone() {
        assertEquals("/new/a.png", Backup.here("/old/media/a.png", "/new", setOf("a.png")))
        listOf("/old/media/b.png", "deleted", "mode:search", "by:a.png").forEach { assertEquals(it, Backup.here(it, "/new", setOf("a.png"))) }
        val drawn = Backup.here(Message(1, "c", "assistant", "", 1, "image", tiles = Tiles.encode(listOf(Tile(Tile.READY, "/old/a.png"), Tile(Tile.DELETED)))), "/new", setOf("a.png"))
        assertEquals(listOf("/new/a.png"), Tiles.paths(drawn.tiles)); assertEquals(2, Tiles.decode(drawn.tiles).size)
    }

    private companion object { const val PASS = "a good passphrase" }
}
