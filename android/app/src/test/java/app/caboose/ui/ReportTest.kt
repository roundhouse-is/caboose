package app.caboose.ui

import app.caboose.data.Message
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class ReportTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/reports.json")!!.readText()).jsonObject
    private fun cases(name: String) = doc.getValue(name).jsonArray.map { it.jsonObject }.also { assertTrue("$name has cases", it.isNotEmpty()) }
    private fun JsonObject.text(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()
    private fun JsonObject.yes(k: String) = this[k]?.jsonPrimitive?.boolean == true
    private fun JsonObject.list(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun place(id: String) = ReportPlace.entries.firstOrNull { it.id == id }

    private fun m(role: String = "assistant", kind: String = "text", text: String = "bad words") = Message(conversationId = "c", role = role, content = text, createdAt = 0, kind = kind)

    @Test fun onlyWhatAModelMadeCanBeReported() {
        assertTrue(Report.offered(m())); assertTrue(Report.offered(m(kind = "image")))
        assertFalse(Report.offered(m(role = "user"))); assertFalse(Report.offered(m(kind = "error"))); assertFalse(Report.offered(m(text = " ")))
    }

    @Test fun aPageIsOneOfTheFixedNames() {
        assertEquals(cases("pages").filter { it.text("only") != "iphone" }.map { it.text("id") to it.text("name") }, ReportPlace.entries.map { it.id to it.label })
        cases("folders").forEach { assertEquals("$it", place(it.text("page")), ReportPlace.ofFolder(it.text("kind"), it.text("shop"))) }
        cases("titles").forEach { assertEquals("$it", place(it.text("page")), ReportPlace.titled(it.text("title"))) }
    }

    @Test fun theLastPagesAreKeptOnceEach() = cases("visits").forEach {
        assertEquals("$it", it.list("after").map(::place), LastPages.visited(it.list("before").map { p -> place(p)!! }, place(it.text("now"))!!))
    }

    @Test fun theServerIsItsKindAndTheNameOfTheModel() {
        cases("models").forEach { assertEquals("$it", it.text("goes"), Report.model(it.text("given"))) }
        cases("servers").forEach { assertEquals("$it", it.text("line"), Report.server(it.text("kind"), it.text("model"))) }
    }

    @Test fun keysAndPasswordsAreTakenOutUntilPutBack() = cases("secrets").forEach {
        val got = Report.clean(it.text("words"), it.list("back").toSet())
        assertEquals(it.text("id"), it.text("text"), got.text)
        assertEquals(it.text("id"), it.list("taken"), got.taken)
        assertEquals(it.text("id"), it.text("words"), Report.clean(it.text("words"), it.list("back").toSet() + got.taken).text)
    }

    @Test fun theMailHoldsWhatThePageShowed() = cases("reports").forEach { c ->
        val i = c.getValue("in").jsonObject
        val answer = i["answer"]?.let { Report.Answer(it.jsonPrimitive.content, i.yes("picture"), i["attached"]?.jsonPrimitive?.int ?: 0) }
        val d = Report.Draft(wish = i.yes("wish"), words = i.text("words"), onlyWords = i.yes("onlyWords"), back = i.list("back").toSet(),
            app = i.text("app"), place = place(i.text("page")), server = i.text("server"), answer = answer, most = i["most"]?.jsonPrimitive?.int ?: Report.MAX, mostWords = i["mostWords"]?.jsonPrimitive?.int ?: Report.WORDS)
        val id = c.text("id")
        assertEquals(id, c.getValue("rows").jsonArray.map { r -> r.jsonArray.map { it.jsonPrimitive.content } }, d.rows.map { listOf(it.label, it.value) })
        assertEquals(id, c.yes("ready"), d.ready)
        assertEquals(id, c.yes("long"), d.long)
        assertEquals(id, c.text("subject"), d.subject)
        assertEquals(id, c.text("mail"), d.mail)
    }

    @Test fun theLineNamesWhoeverTheBuildWritesTo() {
        assertEquals("Goes to the makers of Caboose. It is not public.", Report.who(Report.MAKERS))
        assertEquals("Goes to reports@example.org, the people who made this build. It is not public.", Report.who("reports@example.org"))
        assertEquals("You pick the app it goes with, and who gets it.", Report.who(""))
        assertEquals(listOf("Send by mail", "Send by mail", "Share"), listOf(Report.MAKERS, "reports@example.org", "").map(Report::button))
    }

    @Test fun draftsPersistPerTargetUntilSentOrDiscarded() {
        val dir = kotlin.io.path.createTempDirectory("report-drafts-").toFile()
        val file = dir.resolve("report-drafts.json")
        try {
            val k1 = ReportDrafts.key(null)
            val k2 = ReportDrafts.key(m().copy(id = 7))
            val k3 = ReportDrafts.key(m().copy(id = 8))
            assertEquals(ReportDrafts.GENERAL, k1)
            assertNotEquals(k1, k2); assertNotEquals(k2, k3)

            val first = ReportDrafts(file)
            assertNull(first.load(k1))
            val general = Report.SavedDraft(wish = true, words = "The Save button does nothing.", onlyWords = true, back = listOf("Lantern77"), placeId = "bills")
            val answer = Report.SavedDraft(wish = false, words = "Wrong figure.", onlyWords = false, back = emptyList(), placeId = "chat")
            first.save(k1, general)
            first.save(k2, answer)
            assertTrue(file.isFile)

            val restarted = ReportDrafts(file)
            assertEquals(general, restarted.load(k1))
            assertEquals(answer, restarted.load(k2))
            assertNull(restarted.load(k3))

            restarted.clear(k1)
            val afterClear = ReportDrafts(file)
            assertNull(afterClear.load(k1))
            assertEquals(answer, afterClear.load(k2))

            afterClear.save(k2, Report.SavedDraft(placeId = "chat"))
            assertFalse(file.exists())
            assertNull(ReportDrafts(file).load(k2))

            file.writeText("{not json")
            val recovered = ReportDrafts(file)
            assertNull(recovered.load(k1))
            recovered.save(k1, answer)
            assertEquals(answer, ReportDrafts(file).load(k1))
        } finally {
            dir.deleteRecursively()
        }
    }
}
