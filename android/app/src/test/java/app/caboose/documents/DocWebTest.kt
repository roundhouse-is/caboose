package app.caboose.documents

import app.caboose.data.DocHit
import app.caboose.data.DocItem
import app.caboose.data.DocPast
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class DocWebTest {
    private val page = "<!doctype html><html><head><title>Plan</title><style>.x{color:red}</style></head>\n<body><h1>Ferns &amp; ivy</h1><p>Water on\nMonday,&nbsp;<b>not</b> Sunday.</p><table><tr><td>Pot</td><td>9&#8364;</td></tr></table><script>go()</script><!-- no --></body></html>"
    private val dao = FakeDocuments(); private val turn = DocTurn(dao, "c", pictures = { listOf("up_1.jpg") }, clock = { 5 })
    private fun call(text: String, more: String = "") = """{"name":"Plan","kind":"html","text":${kotlinx.serialization.json.JsonPrimitive(text)}$more}"""

    @Test fun theWordsAreWhatAPersonReads() = assertEquals("Ferns & ivy\nWater on Monday, not Sunday.\nPot, 9\u20ac", DocWeb.words(page))
    @Test fun aHalfPageHasWordsToo() { assertEquals("Hello", DocWeb.words("<style>p{color:red}</style><p>Hello</p><p clas")); assertEquals("", DocWeb.words("<style>p{col")); assertEquals("1 < 2 & 3", DocWeb.words("<p>1 < 2 & 3</p>")) }

    @Test fun aPageIsStoredWithTheFilesOfItsPictures() = runBlocking {
        val o = turn.handle(0, call("<h1>Fern</h1><img src='picture:1'><i style=\"background:url(picture:1)\">a</i>"))
        assertTrue(o.result, o.ok); assertEquals(DocKind.WEB, o.live.kind)
        assertEquals("<h1>Fern</h1><img src='picture:up_1.jpg'><i style=\"background:url(picture:up_1.jpg)\">a</i>", o.live.text); assertEquals(listOf("up_1.jpg", "up_1.jpg"), DocPictures.used(o.live.text))
    }
    @Test fun aPageThatCannotBeShownIsNotStored() = runBlocking {
        assertTrue("picture named 7" in turn.handle(0, call("<img src='picture:7'>")).result)
        assertTrue("shows nothing" in turn.handle(1, call("<style>p{}</style>")).result); assertEquals(emptyList<Any>(), dao.allOnce())
    }
    @Test fun aChangeThatBreaksItChangesNothing() = runBlocking {
        turn.handle(0, call("<p>Fern</p><img src='picture:1'>"))
        val o = turn.handle(1, """{"name":"Plan","change":[{"find":"<p>Fern</p>","put":"<img src='picture:9'>"}]}""")
        assertFalse(o.ok); assertTrue(o.result, "Nothing was changed" in o.result); assertTrue("<p>Fern</p>" in dao.newest(1)!!.text)
        assertTrue(turn.handle(2, """{"name":"Plan","change":[{"find":"Fern","put":"Ivy"}]}""").ok)
    }
    @Test fun theModelIsToldWhatDoesNotWork() = runBlocking {
        val r = turn.handle(0, call("<p onclick='a()'>Fern</p><img src='https://example.org/a.png'>")).result
        assertTrue(r, "Script does not run" in r && "1 thing from the web" in r)
        assertFalse("Script" in turn.handle(1, call("<p>Fern</p>")).result)
        for (t in listOf("<form action='https://example.org/'><input name='a'></form>", "<button>Send</button>", "<input type='submit'>", "<INPUT name=a TYPE=button>"))
            assertTrue(t, "forms and buttons do nothing" in DocWeb.missing(t, 0))
        assertEquals("", DocWeb.missing("<p class='button'>Form</p><input type='checkbox'><a href='mailto:a@example.org'>Write</a>", 0))
    }

    @Test fun aSearchFindsWordsAndNotTags() = runBlocking {
        fun d(id: Long, kind: String) = DocItem(id, "c", "Plan", "", 1, 1, "Chat", kind)
        val store = object : FakeDocuments() {
            override suspend fun search(q: String, words: String) = listOf(DocHit(1, "some color text"), DocHit(2, "x color x"))
            override suspend fun newest(id: Long) = app.caboose.data.DocVersion(documentId = id, number = 1, text = page, createdAt = 1)
        }
        val all = listOf(d(1, DocKind.WEB), d(2, DocKind.MARKDOWN))
        assertEquals(listOf(2L), store.find("color", all).map { it.id })
        assertEquals("Ferns & ivy\nWater on Monday, not Sunday.\nPot, 9\u20ac", store.find("monday", all).first { it.id == 1L }.near)
        assertEquals("a question about past chats reads the same words", "Ferns & ivy", DocPast("c", "Plan", page, 1, DocKind.WEB).words.lines()[0])
    }
    @Test fun itsFormsAreThoseThatCanHoldIt() { assertEquals(listOf(DocForm.Pdf, DocForm.Web, DocForm.Text), DocForm.of(DocKind.WEB)); assertEquals("Ferns & ivy", DocExport.text("Plan", DocKind.WEB, page).lines()[0]) }
}
