package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Scored
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The table in docs/design/no-modes.md comes from this list and these rules. */
class WishTest {
    private class Line(val lang: String, val want: String, val text: String, val tool: String?) {
        val wish get() = when (want) { "web", "fact" -> Wish.Search; "picture" -> Wish.Picture; "report" -> Wish.Report; else -> null }
    }
    private val lines = Json.parseToJsonElement(WishTest::class.java.getResource("/mode-sentences.json")!!.readText()).jsonArray.map { it.jsonObject }
        .map { Line(it.s("lang")!!, it.s("want")!!, it.s("text")!!, it.s("tool")) }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content
    private fun said(vararg p: Pair<Wish, Double>) = Scored.Of(buildJsonObject { p.forEach { (w, v) -> put(w.name, buildJsonObject { put("noul", v) }) } })
    private fun of(text: String, s: Scored, which: List<Wish> = Wish.entries) = Wishes.of(text, which, s)

    @Test fun theListIsLongAndHasManyLanguages() { assertTrue(lines.size >= 120); assertTrue(lines.map { it.lang }.distinct().size >= 18) }

    @Test fun theDecisionModelDecidesInAnyLanguage() = lines.forEach {
        assertEquals(it.text, it.wish, of(it.text, it.wish?.let { w -> said(w to 0.9) } ?: said()))
        assertNull("its no counts, whatever the words are: ${it.text}", of(it.text, said(Wish.Picture to 0.3, Wish.Report to 0.3, Wish.Search to 0.3)))
    }
    @Test fun aReportAlsoNeedsTheWebAndIsStillAReport() = assertEquals(Wish.Report, of("x", said(Wish.Search to 0.95, Wish.Report to 0.8)))
    @Test fun aDoubtIsLeftToTheModel() { assertNull(of("Can you make pictures?", said(Wish.Picture to 0.55))); assertNull(of("x", said(Wish.Report to 0.45))) }
    @Test fun whatTheChatCannotDoIsNotWished() = assertEquals(Wish.Search, of("x", said(Wish.Picture to 0.9, Wish.Search to 0.9), listOf(Wish.Search)))
    @Test fun withoutItOnlyAPlainWishCounts() = listOf(Scored.Missing, Scored.Silent).forEach { none ->
        assertEquals("nothing is taken for another wish", emptyList<String>(), lines.filter { of(it.text, none) !in listOf(null, it.wish) }.map { it.text })
        fun missed(w: String) = lines.filter { it.want == w && of(it.text, none) == null }.map { it.lang to it.text }
        assertEquals("the languages the words do not know", listOf("el", "vi"), missed("web").map { it.first })
        assertEquals("a thing that is only named, and a change that does not say picture", listOf("en", "en", "el", "en", "en", "de", "fr", "ja", "en", "de", "es", "en"), missed("picture").map { it.first })
        assertEquals(listOf("el"), missed("report").map { it.first })
    }
    @Test fun thePhotosOfTheChatAreSaid() {
        fun m(id: Long, role: String, kind: String = "text", path: String? = null) = Message(id = id, conversationId = "c", role = role, content = "x", kind = kind, mediaPath = path, createdAt = id)
        val photo = m(1, "user", "image", "p.jpg"); val answer = m(2, "assistant"); val next = m(3, "user"); val drawn = m(4, "assistant", "image", "d.png")
        assertEquals(emptyList<String>(), Wishes.seen(listOf(next, answer)))
        assertEquals(listOf("the message has a photo attached"), Wishes.seen(listOf(photo)))
        assertEquals("another one before it", listOf("the message has a photo attached"), Wishes.seen(listOf(photo, answer, photo.copy(id = 5))))
        assertEquals(listOf("the chat has a photo"), Wishes.seen(listOf(photo, answer, next)))
        assertEquals(listOf("the chat has a photo", "the chat has a picture"), Wishes.seen(listOf(photo, drawn, next)))
        assertEquals(listOf("the chat has a picture"), Wishes.seen(listOf(next, drawn)))
    }
    @Test fun anUnreadableAnswerForcesNothing() = assertNull(of("Search the web for tea", Scored.Of(JsonObject(emptyMap()))))

    @Test fun aLargeWindowHasEveryPhoneToolWithoutBeingTold() {
        val all = Fixtures.builtins; val have = planTools(all, Budget.forCtx(131_072)).map { it.name }
        assertTrue(have.containsAll(Modes.phoneTools)); assertTrue(SearchCheck.TOOL in have)
    }
    @Test fun aSmallWindowWithoutADecisionModelKnowsFewOrders() {
        val all = Fixtures.builtins; val b = Budget.forCtx(8_192); val orders = lines.filter { it.tool != null }; assertEquals(10, orders.size)
        fun missed(extra: Set<String>) = orders.filter { it.tool !in Fixtures.byWords(all, listOf(it.text), b, extra).map { t -> t.name } }.map { it.lang }
        assertEquals(listOf("de", "fr", "pt", "sv", "ru", "ja", "hi"), missed(emptySet()))
        val picked = Modes.extra(listOf(Message(conversationId = "c", role = "user", content = "", createdAt = 0, mediaPath = Modes.ref(Modes.PHONE))))
        assertEquals("a pick brings it", emptyList<String>(), missed(picked))
    }

    // ---- one turn ----
    private var kept = 0
    private fun first(wish: Wish?, picked: Wish? = null, ask: Boolean = true) = FirstTool(picked, if (ask) CompletableDeferred(Heard(wish)) else null) { kept++ }
    @Test fun anAnswerWaitsForTheSearchTheMessageNeeds() = runBlocking {
        val f = first(Wish.Search); assertFalse("a blank says nothing yet", f.holds("\n")); assertEquals(0, kept)
        assertTrue(f.holds("Paris")); assertTrue(f.holds(" won")); assertEquals("marked once", 1, kept)
        assertEquals(Wish.Search, f.release()); assertFalse("the second answer is shown", f.holds("Found it"))
    }
    @Test fun onlyASearchIsChecked() = runBlocking { val f = first(Wish.Picture); assertTrue(f.holds("I cannot")); assertEquals(Wish.Picture, f.release()); assertEquals(0, kept) }
    @Test fun anyOtherAnswerIsShownAsItComes() = runBlocking { val f = first(null); assertFalse(f.holds("Because")); assertNull(f.release()); assertEquals(0, kept) }
    @Test fun aPickNeedsNoQuestion() = runBlocking { val f = first(null, Wish.Search, ask = false); assertTrue(f.owed); assertTrue(f.holds("x")); assertEquals(Wish.Search, f.release()); assertEquals(0, kept) }
    @Test fun aDocumentThatWasAskedForIsSaid() = runBlocking {
        fun doc(p: Double) = Wishes.document(Scored.Of(buildJsonObject { put(Heard.DOCUMENT, buildJsonObject { put("noul", p) }) }))
        assertTrue(doc(0.6)); assertFalse(doc(0.4)); assertFalse("only the decision model can tell", Wishes.document(Scored.Missing) || Wishes.document(Scored.Silent) || Wishes.document(said()))
        val f = FirstTool(null, CompletableDeferred(Heard(null, document = true))) { kept++ }
        assertEquals(Heard.WAITING, f.line()); assertFalse("the answer is never held back for it", f.holds("Here")); assertNull("said once", f.line())
        assertNull("another tool comes first", Heard(Wish.Search, document = true).line); assertNull(first(null).line())
    }
    @Test fun aModelThatUsesAToolByItselfIsNotHeld() = runBlocking { val f = first(Wish.Report); assertNull(f.release()); assertFalse(f.holds("It is open until nine")); assertEquals(0, kept) }
    @Test fun aReportIsNotSplit() = runBlocking {
        fun calls(n: String) = listOf(app.caboose.net.ToolCall("1", n, "{}"))
        first(Wish.Report).let { assertTrue(it.reports(calls("delegate"))); it.release(); assertTrue("also after a search", it.reports(calls("delegate"))) }
        first(Wish.Report).let { it.holds("I will split this"); assertTrue("also after words", it.reports(calls("delegate"))) }
        assertFalse("research was called already", first(Wish.Report).reports(calls("delegate"), tried = true))
        assertFalse("a search for it is fine", first(Wish.Report).reports(calls("web_search")))
        assertFalse(first(Wish.Search).reports(calls("delegate"))); assertFalse(first(null).reports(calls("delegate"))); assertFalse(first(null, ask = false).reports(calls("delegate")))
    }
    @Test fun theCallHasThePersonsOwnWords() = runBlocking {
        val c = FirstTool.call(Wish.Picture, app.caboose.data.Settings(), listOf("Hi", "Draw a fox"), "s")
        assertEquals("image_generate", c.name); assertEquals("Draw a fox", Json.parseToJsonElement(c.args).jsonObject["prompt"]!!.jsonPrimitive.content)
        assertEquals("research", FirstTool.call(Wish.Report, app.caboose.data.Settings(), listOf("Research tea"), "s").name)
    }
    @Test fun whereThePersonIsComesBeforeASearch() = runBlocking {
        assertEquals("what is open near them is looked for once it is known where they are", Wish.Place, of("x", said(Wish.Search to 0.9, Wish.Place to 0.8)))
        assertEquals("the weather reads the position itself", Wish.Weather, of("x", said(Wish.Weather to 0.9, Wish.Place to 0.9)))
        assertNull("a tax return that somebody stands at got 0.73", of("x", said(Wish.Place to 0.73)))
        val f = first(Wish.Place); assertTrue("a place that is guessed is not shown", f.holds("You are in Berlin")); assertEquals(Wish.Place, f.release()); assertFalse(f.holds("You are in Kornmark"))
        val c = FirstTool.call(Wish.Place, app.caboose.data.Settings(), listOf("Where am I?"), "s"); assertEquals("location_read", c.name); assertEquals("{}", c.args)
    }
    @Test fun whereThePersonIsIsNotOnTheWeb() = runBlocking {
        fun calls(vararg n: String) = n.map { app.caboose.net.ToolCall("1", it, "{}") }
        assertTrue(first(Wish.Place).locates(calls("web_search"), tried = false)); assertTrue(first(Wish.Place).locates(calls("device_info", "weather"), tried = false))
        assertTrue("also after words", first(Wish.Place).let { it.holds("Let me look"); it.locates(calls("web_search"), tried = false) })
        assertFalse("read already, or it could not be", first(Wish.Place).locates(calls("web_search"), tried = true))
        assertFalse(first(Wish.Place).locates(calls("location_read", "web_search"), tried = false)); assertFalse(first(Wish.Place).locates(emptyList(), tried = false))
        assertFalse(first(Wish.Search).locates(calls("web_search"), tried = false)); assertFalse(first(null).locates(calls("web_search"), tried = false))
    }
    @Test fun withoutADecisionModelOnlyThePlainQuestionReadsThePosition() {
        for (t in PLACE) assertEquals(t, Wish.Place, of(t, Scored.Missing))
        for (t in ELSEWHERE) assertNull(t, of(t, Scored.Silent))
    }
    private val PLACE = listOf("Where am I?", "where am I right now", "Get my phone location", "Get my phone's location.", "Tell me where I am", "What is my current location?", "Wo bin ich gerade?", "Weißt du, wo ich bin?", "Wo ist mein Handy gerade?", "Zeig mir meinen Standort", "Où suis-je ?", "¿Dónde estoy?", "Dove mi trovo?")
    private val ELSEWHERE = listOf("weather tomorrow in Vienna", "how far is Kornmark from Selvhaven", "Translate \"where am I\" into Spanish", "Where am I going wrong with this recipe?", "Wo bin ich falsch abgebogen in dieser Rechnung?", "Where is my parcel?", "Turn off my phone location", "Wo ist mein Handyvertrag?", "Bin ich zu dick?", "Where am I in the book?")

    @Test fun releaseDoesNotWaitWhenReadIsImpossible() = runBlocking {
        val f = FirstTool(null, CompletableDeferred<Heard>(), mayRead = false) { kept++ }
        assertNull(withTimeout(500) { f.release() })
    }

    @Test fun readMeThePageCallsReadOutWithTheAddress() = runBlocking {
        val text = "Read me the page at <https://example.org/harbour>."
        val said = Scored.Of(buildJsonObject { put("Read", buildJsonObject { put("noul", 0.9) }) })
        val w = Wishes.of(text, Wish.entries, said)
        assertNotNull("the decision model finds the wish", w)
        assertEquals("read_out", w!!.tool)
        val c = FirstTool.call(w, app.caboose.data.Settings(), listOf(text), "s")
        assertEquals("read_out", c.name)
        assertEquals("https://example.org/harbour", Json.parseToJsonElement(c.args).jsonObject["source"]!!.jsonPrimitive.content)
        assertNull("no words decide it", Wishes.of(text, Wish.entries, Scored.Missing))
    }
    @Test fun readMeKeepsTheClosingBracketOfTheAddress() = runBlocking {
        val text = "Read me https://example.org/wiki/Mercury_(planet)"
        val said = Scored.Of(buildJsonObject { put("Read", buildJsonObject { put("noul", 0.9) }) })
        val w = Wishes.of(text, Wish.entries, said)
        val c = FirstTool.call(w!!, app.caboose.data.Settings(), listOf(text), "s")
        assertEquals("read_out", c.name)
        assertEquals("https://example.org/wiki/Mercury_(planet)", Json.parseToJsonElement(c.args).jsonObject["source"]!!.jsonPrimitive.content)
    }
}
