package app.caboose.agent

import app.caboose.NO_LOOK
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.TurnLog
import app.caboose.data.TurnLogDao
import app.caboose.net.*
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** A warm-up is worth something only if the next request starts with the same bytes. Both are sent here, and what arrived is compared. */
class FrontTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) } }
    private class Store : TurnLogDao {
        val rows = sortedMapOf<Long, TurnLog>(); var writes = 0
        override suspend fun of(id: String) = rows.values.filter { it.conversationId == id }
        override suspend fun put(l: TurnLog) { writes++; rows[l.messageId] = l }
        override suspend fun drop(ids: List<Long>) { writes++; ids.forEach(rows::remove) }
        override suspend fun dropUpTo(id: String, upTo: Long) { writes++ }
        override fun end(id: String, before: Long) = kotlinx.coroutines.flow.flowOf<String?>(null)
        override fun size(id: String, upTo: Long) = flowOf(0)
    }
    private val b = Budget.forCtx(32_768)
    private val tools = Json.parseToJsonElement("""[{"type":"function","function":{"name":"web_fetch","parameters":{}}}]""").jsonArray
    private fun m(id: Long, role: String, text: String) = Message(id = id, conversationId = "c", role = role, content = text, createdAt = 0)
    /** Turns 1, 3 and 5 asked, 2, 4 and 6 answered. */
    private val chat = (1L..6L).map { m(it, if (it % 2 == 1L) "user" else "assistant", "words $it") }
    private fun kept(words: Int, vararg ids: Long) = Store().also { s -> ids.forEach { s.rows[it] = TurnLog(it, "c", " [tail $it]", KeptTurn(rounds = listOf(KeptRound("", listOf(KeptCall("k$it", "web_fetch", "{\"b\":1,\"a\":2}", "RESULT$it " + "page ".repeat(words)))))).encode()) } }

    private class Sent(val warm: String, val real: String, val cut: Boolean)
    private fun send(history: List<Message>, store: Store = Store(), summary: String = "", upTo: Long = 0, plain: Boolean = false, program: HomeProgram?): Sent = app.caboose.MockWebServer().use { s ->
        repeat(2) { s.enqueue(MockResponse().setBody(if (program == HomeProgram.Ollama) "{\"done\":true}\n" else "data: [DONE]\n")) }
        val sv = ModelServer("first", s.url("/").toString().trimEnd('/')); val rh = Rh(sv, quietMs = NO_LOOK)
        Catalog.put("first", SavedList(listOf(RhModel("m", "text", "m", false, ctx = 32_768, loaded = true)), url = sv.url, program = program))
        fun front(h: List<Message>, log: KeptLog) = Front(composeSystem("SYSTEM", summary), liveWindow(h, upTo), false, log, !plain) { null }
        runBlocking {
            val before = store.rows.toMap(); val a = Front.log(store, "c", history, b, keeps = true, warm = true); val cut = a.load(upTo)
            WarmUp.read(rh, "m", front(history, a).messages(), tools, "s")
            assertEquals("a warm-up writes nothing", 0, store.writes); assertEquals(before, store.rows.toMap())
            val next = history + m(99, "user", "And now?"); val r = Front.log(store, "c", next, b, keeps = true, warm = false); r.load(upTo)
            rh.chat("m", JsonArray(front(next, r).request(null) { " [Now]" }), tools, "s", maxTokens = 900) {}
            Sent(s.takeRequest().body.readUtf8(), s.takeRequest().body.readUtf8(), cut)
        }
    }
    /** Both ways to ask. [look] gets the text that both have. */
    private fun same(history: List<Message>, store: () -> Store = ::Store, summary: String = "", upTo: Long = 0, plain: Boolean = false, look: (String, Sent) -> Unit = { _, _ -> }) = listOf(null, HomeProgram.Ollama).forEach { p ->
        val s = send(history, store(), summary, upTo, plain, p)
        fun part(body: String, k: String) = Json.parseToJsonElement(body).jsonObject.getValue(k).toString()
        val stand = """{"role":"user","content":"."}]"""
        val w = part(s.warm, "messages"); val begin = if (history.isEmpty()) w.dropLast(1) else { assertTrue(w, w.endsWith(stand)); w.removeSuffix(stand) }
        assertTrue("$p\n$begin\n${part(s.real, "messages")}", part(s.real, "messages").startsWith(begin)); assertEquals(part(s.warm, "tools"), part(s.real, "tools"))
        assertTrue("as bytes", s.real.startsWith(s.warm.substring(0, s.warm.indexOf(begin) + begin.length)))
        assertTrue(part(s.real, "messages").substring(begin.length).let { "And now? [Now]" in it && it.count { c -> c == '{' } == 1 })
        look(begin, s)
    }

    @Test fun aNewChat() = same(emptyList()) { t, _ -> assertTrue("SYSTEM" in t) }
    @Test fun aChatWithWhatToolsSaid() = same(chat, { kept(5, 1, 5) }) { t, _ -> assertTrue("the newest answer too: $t", listOf("RESULT1", "RESULT5", "[tail 5]", "words 6").all { it in t }) }
    @Test fun aChatWhoseResultsWereCut() = same(chat, { kept(9_000, 1, 3, 5) }) { t, s -> assertTrue(s.cut); assertFalse("RESULT1" in t) }
    @Test fun aChatWithASummary() = same(chat, { kept(5, 1, 5) }, "They spoke of trains.", 2) { t, _ -> assertTrue("They spoke of trains." in t && "words 3" in t && "RESULT5" in t); assertFalse("words 1" in t || "RESULT1" in t) }
    @Test fun aServerThatTakesWordsOnly() = same(chat, { kept(5, 1, 5) }, plain = true) { t, _ -> assertTrue("[tail 5]" in t); assertFalse("RESULT" in t) }
    /** An answer that was stopped after its tools ran has no words in the thread. */
    @Test fun aChatThatWasStopped() = same(chat.dropLast(1), { kept(5, 5) }) { t, _ -> assertTrue(KeptTurn.CUT in t) }

    /** The card line rides at the tail of the newest user message; the system prompt, tool block and every earlier message keep their bytes. */
    @Test fun theCardLineKeepsEveryByteBeforeTheNewestMessage() = runBlocking {
        val card = app.caboose.letters.LetterNote(app.caboose.letters.Letter(sender = "Amt Beispielstadt", items = emptyList())).row("c", 2, null).copy(id = 2)
        val history = listOf(m(1, "user", "Scan this"), card, m(3, "user", "Show me the payment link"))
        val line = PaperTail.line(history)
        assertEquals(PaperTail.LETTER, line)
        val store = Store(); val log = Front.log(store, "c", history, b, keeps = true, warm = false); log.load(0)
        val now = java.time.ZonedDateTime.parse("2026-12-17T10:00:00Z")
        suspend fun request(withCard: Boolean): List<JsonElement> = Front("SYSTEM", liveWindow(history, 0), false, log, true)
            .request(null) { buildTail("Show me the payment link", "SYSTEM", emptyList(), now) + if (withCard) "\n\n$line" else "" }
        val plain = request(false)
        val withCard = request(true)
        assertEquals(plain.first().toString(), withCard.first().toString())
        assertEquals(plain.dropLast(1).map { it.toString() }, withCard.dropLast(1).map { it.toString() })
        assertFalse(plain.last().toString().contains(line))
        assertTrue(withCard.last().jsonObject.getValue("content").jsonPrimitive.content.endsWith("\n\n$line"))
        assertFalse(withCard.first().toString().contains("Amt Beispielstadt"))
    }

    /** The system prompt and the history before the newest message keep their bytes; the Live line rides at the tail only. */
    @Test fun theSystemPromptIsTheSameBytesForATypedAndASpokenTurnInOneChat() = runBlocking {
        val history = listOf(m(1, "user", "hello"), m(2, "assistant", "hi"), m(3, "user", "Can you hear me right now?"))
        val store = Store(); val log = Front.log(store, "c", history, b, keeps = true, warm = false); log.load(0)
        val now = java.time.ZonedDateTime.parse("2026-12-17T10:00:00Z")
        suspend fun request(spoken: Boolean) = Front("SYSTEM", liveWindow(history, 0), false, log, true)
            .request(null) { buildTail("Can you hear me right now?", "SYSTEM", emptyList(), now, spoken = spoken) }
        val typed = request(false); val spoken = request(true)
        assertEquals(typed.first().toString(), spoken.first().toString())
        assertEquals(typed.dropLast(1).map { it.toString() }, spoken.dropLast(1).map { it.toString() })
        assertFalse(typed.last().toString().contains(LiveText.TAIL))
        assertTrue(spoken.last().toString().contains(LiveText.TAIL))
    }

    @Test fun notOnMobileData() {
        val wifi = 1; val cell = 0; val vpn = 4; val wire = 3
        assertTrue(WarmUp.free(setOf(wifi)::contains)); assertTrue(WarmUp.free(setOf(wire)::contains)); assertTrue("a VPN over Wi-Fi", WarmUp.free(setOf(vpn, wifi)::contains))
        assertFalse(WarmUp.free(setOf(cell)::contains)); assertFalse("a VPN over mobile data", WarmUp.free(setOf(vpn, cell)::contains))
    }
}
