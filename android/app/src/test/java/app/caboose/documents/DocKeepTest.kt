package app.caboose.documents

import app.caboose.data.*
import app.caboose.turns.Journal
import app.caboose.ui.LiveTurn
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Documents in a backup, and one that was being written when the process ended. */
@OptIn(ExperimentalCoroutinesApi::class)
class DocKeepTest {
    @get:Rule val tmp = TemporaryFolder()
    private val dao = FakeDocuments()
    private fun doc(id: Long, chat: String, name: String = "D$id") = Document(id, chat, name, "one line", DocKind.MARKDOWN, 5, 6)
    private fun msg(role: String, at: Long, kind: String = "text", text: String = "x") = Message(conversationId = "c", role = role, content = text, createdAt = at, kind = kind)
    private fun backup(documents: List<Document>, versions: List<DocVersion>, chats: List<Conversation> = listOf(Conversation("c", "Chat", 1, 1))) = BackupDoc(createdAt = 1, conversations = chats, messages = emptyList(), memories = emptyList(), automations = emptyList(), servers = emptyList(),
        chatModel = "", imageModel = "", sttModel = "", ttsModel = "", ttsVoice = "", theme = "", instructions = "", toolOn = emptyMap(), toolPerm = emptyMap(), documents = documents, documentVersions = versions)

    @Test fun documentsAndAllTheirVersionsGoThroughABackup() = runBlocking {
        val versions = listOf(DocVersion(1, 7, 2, "# \u00C4pfel\n\n- [x] a", createdAt = 8), DocVersion(2, 7, 3, "half", whole = false, createdAt = 9), DocVersion(3, 7, 4, "old", byUser = true, createdAt = 10))
        val d = backup(listOf(doc(7, "c")), versions)
        for (pass in listOf(null, "a good passphrase")) {
            val bytes = BackupFiles.pack(d, BackupCodec.headerOf(d, 0, 0, true, pass != null), emptyList(), pass)
            assertEquals("the card can say so before it is opened", 1, BackupFiles.header(bytes)!!.documents)
            val back = BackupFiles.open(bytes, pass).doc
            assertEquals(d.documents, back.documents); assertEquals(versions, back.documentVersions)
        }
    }

    @Test fun aBackupFromBeforeThereWereDocumentsOpens() {
        val d = backup(emptyList(), emptyList()); val json = kotlinx.serialization.json.Json { encodeDefaults = true }
        val old = kotlinx.serialization.json.JsonObject((json.encodeToJsonElement(BackupDoc.serializer(), d) as kotlinx.serialization.json.JsonObject).filterKeys { it != "documents" && it != "documentVersions" }).toString()
        val zip = java.io.ByteArrayOutputStream().also { o -> java.util.zip.ZipOutputStream(o).use { z -> z.putNextEntry(java.util.zip.ZipEntry("backup.json")); z.write(old.toByteArray()); z.closeEntry() } }.toByteArray()
        val back = BackupFiles.open(zip, null).doc
        assertEquals(1, back.conversations.size); assertTrue(back.documents.isEmpty() && back.documentVersions.isEmpty())
        assertEquals("1 chat, 0 things about you, 0 scheduled runs", BackupFiles.header(zip)!!.counts())
    }

    @Test fun onlyDocumentsOfChatsThatExistAreCarried() {
        val (d, v) = DocKeep.belonging(listOf(Conversation("c", "Chat", 1, 1)), listOf(doc(1, "c"), doc(2, "gone"), doc(3, "c")), listOf(DocVersion(1, 1, 1, "a", createdAt = 1), DocVersion(2, 2, 1, "b", createdAt = 1), DocVersion(3, 9, 1, "c", createdAt = 1)))
        assertEquals("one without a text could not be opened", listOf(1L), d.map { it.id }); assertEquals(listOf("a"), v.map { it.text })
    }

    @Test fun theCountsNameDocumentsWhereThereAreSome() {
        assertEquals("2 chats, 1 thing about you, 0 scheduled runs", countsLine(2, 1, 0)); assertEquals("2 chats, 3 documents, 1 thing about you, 0 scheduled runs", countsLine(2, 1, 0, 3))
    }

    // ----- a killed process -----

    private val long = "# Owls\n\n" + "They fly at night. ".repeat(40) + "\n\nThe last wor"
    /** What a process that was killed while it showed [live] leaves to the next one. */
    private fun killed(live: LiveTurn) = java.io.File(tmp.root, "j").let { dir ->
        runTest { val j = backgroundScope.launch { Journal(dir, "one").follow("c", MutableStateFlow(live)) }; runCurrent(); advanceTimeBy(10); j.cancel() }
        Journal(dir, "two").left().single()
    }

    @Test fun aDocumentThatWasBeingWrittenIsKeptAsAfterAStop() = runBlocking {
        val a = killed(LiveTurn("I write it.").wrote(DocLive("1.0", "Owls", "On owls", text = long)))
        val cards = DocKeep.rescue(dao, "c", a.drafts, listOf(msg("user", 1)), 50) { emptyList() }
        assertEquals(listOf(DocCard(1, "Owls", "On owls", 1, whole = false)), cards)
        val v = dao.newest(1)!!; assertFalse(v.whole); assertTrue(v.text, v.text.endsWith("They fly at night."))
        val rows = Journal.rows(a, 60, cards = cards)
        assertEquals(listOf("text", DocCard.KIND, "error"), rows.map { it.kind }); assertEquals(cards[0], DocCard.of(rows[1]))
    }

    @Test fun anAnswerThatHadOnlyADocumentSaysItWasCutAndNotThatItDidNotBegin() = runBlocking {
        val a = killed(LiveTurn().wrote(DocLive("1.0", "Owls", text = long))); val cards = DocKeep.rescue(dao, "c", a.drafts, listOf(msg("user", 1)), 50) { emptyList() }
        val rows = Journal.rows(a, 60, cards = cards); assertEquals(listOf(DocCard.KIND, "error"), rows.map { it.kind }); assertEquals(Journal.WHY, rows[1].content)
    }

    @Test fun theStepOfADocumentIsNotListedBesideItsCard() {
        val step = app.caboose.agent.ToolStep("1", DocWrite.LABEL, status = "done"); val card = DocCard(1, "Owls")
        assertEquals(listOf(DocCard.KIND, "error"), Journal.rows(app.caboose.turns.OpenAnswer("c", steps = listOf(step)), 60, cards = listOf(card)).map { it.kind })
        val r = Journal.rows(app.caboose.turns.OpenAnswer("c", "Saved", listOf(step)), 60, cards = listOf(card)); assertFalse(r[0].toolJson.orEmpty().contains(DocWrite.LABEL))
    }

    @Test fun aDocumentThatWasAlreadyStoredGetsItsCard() = runBlocking {
        val id = dao.insert(doc(0, "c", "Owls")); dao.insert(DocVersion(documentId = id, number = 1, text = "a", createdAt = 5)); dao.insert(DocVersion(documentId = id, number = 2, text = "b", createdAt = 25))
        val before = listOf(msg("user", 1), DocCard(id, "Owls").row("c", 6), msg("user", 20))
        assertEquals(listOf(2), DocKeep.rescue(dao, "c", emptyList(), before, 50) { emptyList() }.map { it.version })
        assertTrue("it has one", DocKeep.rescue(dao, "c", emptyList(), before + DocCard(id, "Owls", version = 2).row("c", 26), 50) { emptyList() }.isEmpty())
        assertTrue("it is from an earlier answer", DocKeep.rescue(dao, "c", emptyList(), listOf(msg("user", 30)), 50) { emptyList() }.isEmpty())
    }

    @Test fun anUnfinishedChangeLeavesTheDocumentAsItWas() = runBlocking {
        val id = dao.insert(doc(0, "c", "Owls")); dao.insert(DocVersion(documentId = id, number = 1, text = "a", createdAt = 5))
        val a = killed(LiveTurn().wrote(DocLive("1.0", "Owls", text = long, doc = id)).wrote(DocLive("1.1", "Small", text = "a few")))
        assertEquals(listOf("Small"), a.drafts.map { it.name })
        assertTrue(DocKeep.rescue(dao, "c", a.drafts, listOf(msg("user", 20)), 50) { emptyList() }.isEmpty())
        assertEquals("a", dao.newest(id)!!.text); assertEquals(1, dao.docs.size)
    }

    @Test fun picturesOfAnUnfinishedDocumentKeepTheirFile() = runBlocking {
        val text = "# Owls\n\n![One](picture:1)\n\n" + "word ".repeat(60) + "\n\nhal"
        DocKeep.rescue(dao, "c", killed(LiveTurn().wrote(DocLive("1.0", "Owls", text = text))).drafts, listOf(msg("user", 1)), 50) { listOf("owl.png") }
        assertTrue("(picture:owl.png)" in dao.newest(1)!!.text)
        val t = DocTurn(dao, "c", pictures = { listOf("owl.png") }); t.write(0, """{"name":"Stopped","text":"![One](picture:1)\\n""" + "word ".repeat(60)); t.stop()
        assertTrue("after a stop too", "(picture:owl.png)" in dao.newest(dao.of("c").last().id)!!.text)
    }

    @Test fun goingOnIsOfferedAndTheModelIsToldWhereTheTextEnds() = runBlocking {
        val a = killed(LiveTurn().wrote(DocLive("1.0", "Owls", text = long))); val asked = msg("user", 10).copy(id = 1)
        val rows = Journal.rows(a, 60, cards = DocKeep.rescue(dao, "c", a.drafts, listOf(asked), 50) { emptyList() }).mapIndexed { i, m -> m.copy(id = 2L + i) }
        val chat = listOf(asked) + rows
        assertTrue(app.caboose.agent.Fault.canGoOn(chat, rows.last()))
        suspend fun told(history: List<Message>, write: Boolean = true) = DocsOf.load(dao, "c").tail(null, emptyList(), history, true, canWrite = write)
        val next = chat + msg("user", 70)
        assertTrue(told(next), "\"Owls\" is not finished" in told(next) && "fly at night.\"" in told(next))
        assertEquals("without the tool it could not", "", told(next, write = false)); assertEquals("said once", "", told(next + msg("user", 90)))
        dao.update(dao.newest(1)!!.copy(whole = true)); assertEquals("", told(next))
    }

    @Test fun aJournalFromBeforeIsStillRead() {
        java.io.File(tmp.root, "c.one").writeText("{\"chat\":\"c\",\"text\":\"Half\"}"); assertTrue(Journal(tmp.root, "two").left().single().drafts.isEmpty())
    }
}
