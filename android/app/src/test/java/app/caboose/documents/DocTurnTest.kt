package app.caboose.documents

import app.caboose.agent.Budget
import app.caboose.data.*
import app.caboose.net.Json
import app.caboose.net.ToolCall
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The tables in memory, with the rules the database keeps. */
open class FakeDocuments : DocumentDao {
    val docs = LinkedHashMap<Long, Document>(); val texts = LinkedHashMap<Long, DocVersion>(); private var id = 0L
    override suspend fun of(chat: String) = docs.values.filter { it.conversationId == chat }
    override fun flowOf(chat: String): Flow<List<Document>> = flowOf(docs.values.filter { it.conversationId == chat })
    override fun items(): Flow<List<app.caboose.data.DocItem>> = flowOf(emptyList())
    override suspend fun search(q: String, words: String) = emptyList<app.caboose.data.DocHit>()
    override suspend fun showing(file: String) = emptyList<String>()
    override suspend fun past(from: Long, to: Long) = emptyList<app.caboose.data.DocPast>()
    override suspend fun withPictures() = texts.values.map { it.text }.filter { "picture:" in it }
    override suspend fun one(id: Long) = docs[id]
    override fun flow(id: Long): Flow<Document?> = flowOf(docs[id])
    override suspend fun count(chat: String) = docs.values.count { it.conversationId == chat }
    override suspend fun insert(d: Document) = (++id).also { docs[it] = d.copy(id = it) }
    override suspend fun update(d: Document) { docs[d.id] = d }
    override suspend fun delete(id: Long) { docs.remove(id); texts.values.removeAll { it.documentId == id } }
    override suspend fun deleteOf(chat: String) { of(chat).forEach { delete(it.id) } }
    override suspend fun newest(id: Long) = versions(id).lastOrNull()
    override fun newestFlow(id: Long): Flow<DocVersion?> = flowOf(null)
    override suspend fun version(id: Long, number: Int) = versions(id).firstOrNull { it.number == number }
    override fun heads(id: Long): Flow<List<VersionHead>> = flowOf(emptyList())
    override suspend fun versions(id: Long) = texts.values.filter { it.documentId == id }.sortedBy { it.number }
    override suspend fun allOnce() = docs.values.toList()
    override suspend fun allVersions() = texts.values.toList()
    override suspend fun clear() { docs.clear(); texts.clear() }
    override suspend fun insert(v: DocVersion): Long { check(versions(v.documentId).none { it.number == v.number }); return (++id).also { texts[it] = v.copy(id = it) } }
    override suspend fun update(v: DocVersion) { texts[v.id] = v }
    override suspend fun dropUpTo(id: Long, upTo: Int) { texts.values.removeAll { it.documentId == id && it.number <= upTo } }
}

class DocTurnTest {
    private val dao = FakeDocuments()
    private var now = 1_000L
    private fun turn(again: List<Long> = emptyList()) = DocTurn(dao, "c", again, { listOf("a.jpg", "b.png") }) { now }
    private fun call(name: String, text: String? = null, vararg change: Pair<String, String>) = buildJsonObject {
        put("name", name); text?.let { put("text", it) }
        if (change.isNotEmpty()) put("change", JsonArray(change.map { (f, p) -> buildJsonObject { if (f.isNotEmpty()) put("find", f); put("put", p) } }))
    }.toString()
    private fun top(name: String) = runBlocking { dao.newest(DocTurn.find(dao.of("c"), name)!!.id)!! }

    @Test fun aNewDocumentIsStoredAndHasACard() = runBlocking {
        val t = turn(); val o = t.handle(0, call("Balcony plants", "# Plants"))
        assertTrue(o.ok); assertTrue(o.result, o.result.startsWith("Saved \"Balcony plants\", version 1"))
        assertEquals("# Plants", top("balcony  plants").text)
        assertEquals(listOf(DocCard(1, "Balcony plants")), t.cards()); assertEquals("handed out once", emptyList<DocCard>(), t.cards())
    }

    @Test fun allChangesOfOneAnswerAreOneVersion() = runBlocking {
        turn().handle(0, call("A", "one two"))
        val t = turn(); t.handle(0, call("A", null, "one" to "1")); t.round(); t.handle(0, call("a", null, "two" to "2"))
        assertEquals(2, top("A").number); assertEquals("1 2", top("A").text); assertEquals(2, t.cards().single().version)
        assertEquals("one two", dao.version(1, 1)!!.text)
    }

    /** A text that failed twice goes into the chat, and there its addresses are those of an answer. */
    @Test fun aTextThatStandsInTheChatInsteadIsJudged() = runBlocking {
        val t = turn(); t.judge = { _, text, _ -> app.caboose.agent.AnswerLinks.of(text) { app.caboose.agent.FoundLinks.Known(emptyList()) } }
        val step = app.caboose.agent.ToolStep("1", DocWrite.LABEL); val said = StringBuilder()
        repeat(2) { t.run(0, app.caboose.net.ToolCall("c", DocWrite.NAME, """{"name":"","kind":"text","text":"See https://a.example/1"}"""), step) {} }
        t.spill { said.append((it as app.caboose.agent.AgentEvent.Text).delta) }
        assertEquals("\n\nSee a.example/1", said.toString())
    }

    @Test fun anAddressThatNothingGaveIsPlainInADocument() = runBlocking {
        suspend fun of(kind: String, text: String, had: String) = app.caboose.agent.AnswerLinks.of(text) { app.caboose.agent.FoundLinks.Known((app.caboose.agent.Addresses.all(had) + "https://a.example/1").map { app.caboose.agent.FoundLinks.Found(it, app.caboose.agent.FoundLinks.From.PAGE) }) }
        // The person's own words in the document count for its next version.
        turn().handle(0, call("Shops", "[Own](https://own.example/9)"))
        val t = turn(); t.judge = ::of
        val o = t.handle(0, call("Shops", null, "[Own](https://own.example/9)" to "[Own](https://own.example/9), [One](https://a.example/1), [Two](https://b.example/2)"))
        assertEquals("[Own](https://own.example/9), [One](https://a.example/1), Two", top("Shops").text); assertTrue(o.result, DocTurn.PLAIN_LINKS in o.result)
        // The model looks for the words that it sent.
        t.handle(1, call("Shops", null, "[Two](https://b.example/2)" to "Three")); assertTrue(top("Shops").text.endsWith(", Three"))
        assertFalse(DocTurn.PLAIN_LINKS in t.handle(2, call("Shops", null, "Three" to "Four")).result)
    }

    @Test fun aChangeThatDoesNotFitChangesNothing() = runBlocking {
        turn().handle(0, call("A", "one two"))
        val t = turn(); val o = t.handle(0, call("A", null, "one" to "1", "zwei" to "2"))
        assertFalse(o.ok); assertNull("one more try", o.spill); assertTrue(o.result, o.result.startsWith("Error: change 2:") && "Nothing was changed" in o.result)
        assertEquals(1, top("A").number); assertEquals("one two", top("A").text); assertTrue(t.cards().isEmpty())
        val two = t.handle(1, call("A", null, "zwei" to "2")); assertNull("the document is still there", two.spill); assertTrue(two.result, "part and put" in two.result)
    }

    @Test fun whatWasPutInTheChatGoesOnceItIsStored() = runBlocking {
        val bad = """{"name":"A","kind":"docx","text":"The words"}"""; val step = app.caboose.agent.ToolStep("1", DocWrite.LABEL, "", "running")
        suspend fun said(vararg raw: String): List<String> { val t = turn(); val out = mutableListOf<String>(); raw.forEachIndexed { i, r -> t.run(i, ToolCall("$i", DocWrite.NAME, r), step) {} }; t.spill { out += (it as app.caboose.agent.AgentEvent.Text).delta.trim() }; return out }
        assertEquals(listOf("The words"), said(bad, bad, bad)); assertEquals(emptyList<String>(), said(bad, bad, call("A", "The words")))
    }

    @Test fun theOnlyDocumentIsMeantWhenItsNameIsNotQuiteRight() = runBlocking {
        turn().handle(0, call("Balcony plants", "one"))
        assertTrue(turn().handle(0, call("the plants", null, "one" to "two")).ok); assertEquals("two", top("Balcony plants").text)
        turn().handle(0, call("B", "b"))
        val o = turn().handle(0, call("C", null, "b" to "c")); assertTrue(o.result, "\"Balcony plants\", \"B\"" in o.result)
    }

    @Test fun afterASecondFaultTheTextStandsInTheChat() = runBlocking {
        val t = turn(); val bad = """{"name":"A","kind":"docx","text":"The words"}"""
        assertNull(t.handle(0, bad).spill); t.round()
        val o = t.handle(0, bad); assertEquals("The words", o.spill); assertTrue("stands in the chat" in o.result); assertTrue(dao.docs.isEmpty())
    }

    @Test fun anAnswerMakesAtMostThree() = runBlocking {
        val t = turn(); repeat(3) { assertTrue(t.handle(it, call("D$it", "x")).ok) }
        assertFalse(t.handle(3, call("D3", "x")).ok); assertEquals(3, dao.docs.size)
        assertTrue("a change is not a new one", t.handle(4, call("D1", "y")).ok)
    }

    @Test fun aCallThatWasCutOffIsKeptAndGoesOn() = runBlocking {
        val t = turn(); val raw = """{"name":"A","text":"# A\n\n- one\n- tw"""
        val o = t.handle(0, raw)
        assertTrue(o.ok); assertTrue(o.result, "cut off" in o.result && "- one\"" in o.result); assertEquals(DocLive.State.Cut, o.live.state); assertFalse(top("A").whole)
        t.round(); t.handle(0, call("A", null, "" to "- two\n- three"))
        assertEquals("# A\n\n- one\n- two\n- three", top("A").text); assertTrue(top("A").whole); assertEquals(1, top("A").number)
        assertEquals("what goes back to the server is JSON", "# A\n\n- one\n- tw", Json.parseToJsonElement(DocWrite.sent(ToolCall("1", DocWrite.NAME, raw)).args).jsonObject["text"]!!.jsonPrimitive.content)
        val right = ToolCall("1", DocWrite.NAME, call("A", "b")); assertSame(right, DocWrite.sent(right))
        val other = ToolCall("1", "web_search", "{"); assertSame(other, DocWrite.sent(other))
    }

    @Test fun aStoppedAnswerKeepsANewDocumentAndLeavesAnOldOneAlone() = runBlocking {
        turn().handle(0, call("Old", "old"))
        val t = turn(); t.round(); t.write(0, """{"name":"New","text":"First line.\n""" + "word ".repeat(60) + "\\nhal"); t.write(1, """{"name":"Old","text":"""" + "word ".repeat(60))
        t.stop(); assertEquals(1, t.cards().size)
        assertFalse(top("New").whole); assertTrue(top("New").text.endsWith("word")); assertEquals("old", top("Old").text)
        val small = turn(); small.write(0, """{"name":"Tiny","text":"a few"""); small.stop(); assertTrue(small.cards().isEmpty())
    }

    @Test fun whatIsWrittenShowsAsItGrows() = runBlocking {
        val t = turn(); t.round()
        assertNull(t.write(0, """{"name":"A","te""")); now += 300
        val a = t.write(0, """xt":"# A\nHel""")!!; assertEquals("# A\nHel", a.text); assertTrue(a.busy); assertNull(a.doc)
        assertNull("not faster than one can read", t.write(0, "lo")); now += 300
        assertEquals("# A\nHello you", t.write(0, " you")!!.text)
        assertEquals("the same card goes on", a.key, t.handle(0, call("A", "# A\nHello you")).live.key)
    }

    @Test fun tryAgainWritesTheNextVersion() = runBlocking {
        turn().handle(0, call("Plants for a balcony", "one"))
        val t = turn(again = listOf(1)); t.handle(0, call("Balcony plants", "two"))
        assertEquals(1, dao.docs.size); assertEquals(2, top("Balcony plants").number); assertEquals("Balcony plants", t.cards().single().name)
    }

    @Test fun goingBackAddsAVersionAndTheOldestGo() = runBlocking {
        turn().handle(0, call("A", "t1")); for (i in 2..10) turn().handle(0, call("A", "t$i"))
        assertEquals((1..10).toList(), dao.versions(1).map { it.number })
        val v = Versions.back(dao, 1, 3, 5)!!; assertEquals("t3", v.text); assertEquals(11, v.number); assertTrue(v.byUser)
        assertEquals((2..11).toList(), dao.versions(1).map { it.number }); assertNull(Versions.back(dao, 1, 11)); assertNull(Versions.back(dao, 1, 1))
        turn().handle(0, call("A", null, "t3" to "t12")); assertEquals(12, top("A").number); assertFalse(top("A").byUser)
    }

    @Test fun aTickIsNoVersion() = runBlocking {
        turn().handle(0, call("A", "- [ ] a\n- [ ] b")); Versions.tick(dao, 1, 1)
        assertEquals("- [ ] a\n- [x] b", top("A").text); assertEquals(1, top("A").number)
    }

    @Test fun aSmallWindowGetsRoundsToGoOn() {
        assertTrue(DocWrite.rounds(DocWrite.NAME, Budget.forCtx(8_192)) >= 4); assertEquals(0, DocWrite.rounds("web_search", Budget.forCtx(8_192)))
    }

    @Test fun aCardIsReadBack() { val c = DocCard(4, "A", "b", 2, false, DocKind.CSV); assertEquals(c, DocCard.of(c.row("c", 1))); assertNull(DocCard.of(Message(conversationId = "c", role = "system", content = "{}", createdAt = 1, kind = DocCard.KIND))) }
}
