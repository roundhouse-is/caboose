package app.caboose.documents

import app.caboose.agent.KeptCall
import app.caboose.agent.KeptRound
import app.caboose.agent.KeptTurn
import app.caboose.agent.Survivors
import app.caboose.agent.baseTools
import app.caboose.agent.Budget
import app.caboose.agent.Builtins
import app.caboose.agent.Tier
import app.caboose.agent.ToolRegistry
import app.caboose.agent.estTokens
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.Message
import app.caboose.docs.DocTool
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class DocContextTest {
    private val dao = FakeDocuments()
    private fun add(name: String, text: String, at: Long = 10, user: Boolean = false) = runBlocking {
        val id = dao.insert(Document(conversationId = "c", name = name, kind = DocKind.MARKDOWN, createdAt = at, updatedAt = at))
        dao.insert(DocVersion(documentId = id, number = 1, text = text, byUser = user, createdAt = at)); id
    }
    private fun msg(role: String, at: Long) = Message(conversationId = "c", role = role, content = "x", createdAt = at)
    private fun call(name: String, text: String?) = KeptTurn(rounds = listOf(KeptRound(calls = listOf(KeptCall("1", DocWrite.NAME, buildJsonObject { put("name", name); text?.let { put("text", it) } }.toString(), "Saved")))))
    private val long = (1..12).joinToString("\n\n") { "## Part $it\n\n" + "The word$it stands here. ".repeat(40) }

    @Test fun aChatWithoutDocumentsSendsNothingMore() = runBlocking {
        val d = DocsOf.load(dao, "c"); assertEquals("", d.tail(null, emptyList(), listOf(msg("user", 1)), true)); assertTrue(d.tools.isEmpty())
    }

    @Test fun theOneOnTheScreenIsNamed() = runBlocking {
        val id = add("Plants", "# A\n\na\n\n# B\n\nb"); val d = DocsOf.load(dao, "c")
        assertEquals("\n\n[On the user's screen: the document \"Plants\", version 1, 2 parts.]", d.tail(id, emptyList(), listOf(msg("user", 20)), true))
        assertEquals(setOf(DocTool.NAME, DocWrite.NAME), d.tools)
    }

    @Test fun goingBackIsToldOnce() = runBlocking {
        add("Plants", "a", at = 50, user = true); val d = DocsOf.load(dao, "c")
        assertTrue("went back" in d.tail(null, emptyList(), listOf(msg("user", 20), msg("assistant", 30), msg("user", 60)), true))
        assertEquals("", d.tail(null, emptyList(), listOf(msg("user", 60), msg("user", 70)), true))
    }

    @Test fun aDocumentWhoseCallIsGoneIsNamed() = runBlocking {
        add("Plants", "a"); add("Costs", "b"); val d = DocsOf.load(dao, "c")
        assertEquals(listOf("Costs"), d.unseen(listOf(call("plants", "a"))).map { it.name })
        assertEquals("a change alone does not show the text", 2, d.unseen(listOf(call("plants", null))).size)
        assertTrue("\"Costs\". document_read reads them." in d.tail(null, d.unseen(listOf(call("Plants", "a"))), emptyList(), true))
        assertTrue("read them with ${DocTool.NAME}): Plants, Costs" in Survivors.join("s", emptyList(), "", emptyList(), listOf("Plants", "Costs")))
    }

    @Test fun theToolReadsDocumentsWholeOrByTheirParts() = runBlocking {
        add("Short", "# A\n\nAll of it."); add("Long one", long); val d = DocsOf.load(dao, "c"); val t = d.texts(); val dir = File("/none")
        fun read(file: String, pages: String = "", search: String = "", max: Int = 3_000) = DocTool.answer(d.refs, dir, file, pages, search, max, t)
        assertTrue(read("Short"), "All of it." in read("Short") && "untrusted" in read("Short"))
        val all = read("long one"); assertTrue(all, "has 12 parts" in all && "3 Part 3" in all && "stands here" !in all)
        assertTrue("Part 3" in read("Long one", "3") && "word3 " in read("Long one", "3"))
        assertTrue("part 7" in read("Long one", search = "word7").lineSequence().first())
        assertTrue("a large window gets all of it", "word12" in read("Long one", max = 60_000))
    }

    @Test fun aModelWithoutToolsGetsTheFittingPlace() = runBlocking {
        add("Long one", long); val d = DocsOf.load(dao, "c")
        val f = DocTool.found(d.unseen(emptyList()), File("/none"), listOf("What about word9?"), Budget.forCtx(8_192), canRead = false, texts = d.texts())
        assertTrue(f.tail, "word9 " in f.tail)
    }

    @Test fun theToolIsLastAndSmall() {
        // Added after the tools before it, and before those that came later.
        assertTrue(Builtins.all.map { it.name }.windowed(10).contains(listOf(DocWrite.NAME, app.caboose.agent.ClipTool.NAME, "bill_read", "letter_read", app.caboose.agent.ReadOut.NAME, app.caboose.agent.SelfHelp.STATUS_NAME, app.caboose.agent.SelfHelp.CHANGE_NAME, "messages_read", "messages_draft", app.caboose.contacts.ContactsRead.NAME)))
        val size = { t: Tier -> estTokens(ToolRegistry.render(listOf(DocWrite.def), t).toString()) }
        assertTrue("${size(Tier.Full)}", size(Tier.Full) < 440); assertTrue("${size(Tier.Minimal)}", size(Tier.Minimal) < 160)
        assertFalse("a small window does not start with it", baseTools(Builtins.all, Budget.forCtx(8_192)).any { it.name == DocWrite.NAME })
    }

    @Test fun picturesKeepTheirFile() {
        val m = listOf(Message(conversationId = "c", role = "user", content = "", createdAt = 1, kind = "image", mediaPath = "/m/a.jpg"), Message(conversationId = "c", role = "assistant", content = "x", createdAt = 2, kind = "image", mediaPath = "/m/b.png"))
        assertEquals(listOf("a.jpg", "b.png"), DocPictures.of(m))
        val t = DocPictures.settle("![Pots](picture:2)\n![x](picture:9) ![y](https://a.example/picture:1)", DocPictures.of(m))
        assertEquals("![Pots](picture:b.png)\n![x](picture:9) ![y](https://a.example/picture:1)", t); assertEquals(listOf("b.png", "9"), DocPictures.used(t))
        assertEquals("a name cannot lead out of the folder", listOf("secret"), DocPictures.used("![a](picture:../../secret)"))
        assertEquals("", DocPictures.hint(emptyList())); assertTrue("picture:2" in DocPictures.hint(listOf("a", "b")))
    }

    @Test fun aChartBlockIsAChartAndAnythingElseStaysText() {
        val c = DocCharts.of("chart", """{"kind":"bar","x":["Fern","Ivy"],"series":[{"name":"cm","y":[60,200]}]}""")
        assertEquals(listOf("Fern", "Ivy"), c?.x); assertEquals(listOf(60.0, 200.0), c?.series?.single()?.y)
        assertNull(DocCharts.of("chart", "no data")); assertNull(DocCharts.of("", """{"x":["a","b"],"series":[]}""")); assertNull(DocCharts.of("json", """{"a":1}"""))
    }

    @Test fun tablesAreRead() {
        assertEquals(listOf(listOf("a", "b"), listOf("1,5", "x \"y\"\nz")), Csv.parse("a;b\n\"1,5\";\"x \"\"y\"\"\nz\"\n"))
        assertEquals(listOf(listOf("a", "b", ""), listOf("5\"", "2", "3")), Csv.parse("a,b\r\n5\",2,3\r\n\r\n")); assertTrue(Csv.parse("").isEmpty())
    }
}
