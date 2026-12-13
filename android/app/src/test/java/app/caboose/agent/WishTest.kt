package app.caboose.agent

import app.caboose.data.Message
import app.caboose.net.Scored
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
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
    @Test fun aDoubtIsLeftToTheModel() { assertNull(of("Can you make pictures?", said(Wish.Picture to 0.55))); assertNull(of("x", said(Wish.Report to 0.6))) }
    @Test fun whatTheChatCannotDoIsNotWished() = assertEquals(Wish.Search, of("x", said(Wish.Picture to 0.9, Wish.Search to 0.9), listOf(Wish.Search)))
    @Test fun withoutItOnlyAPlainWishCounts() = listOf(Scored.Missing, Scored.Silent).forEach { none ->
        assertEquals("nothing is taken for another wish", emptyList<String>(), lines.filter { of(it.text, none) !in listOf(null, it.wish) }.map { it.text })
        fun missed(w: String) = lines.filter { it.want == w && of(it.text, none) == null }.map { it.lang to it.text }
        assertEquals("the languages the words do not know", listOf("el", "vi"), missed("web").map { it.first })
        assertEquals("a thing that is only named, and a change that does not say picture", listOf("en", "en", "el", "en", "en", "de", "fr", "ja"), missed("picture").map { it.first })
        assertEquals(listOf("el"), missed("report").map { it.first })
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
    private fun first(wish: Wish?, picked: Wish? = null, ask: Boolean = true) = FirstTool(picked, if (ask) CompletableDeferred(wish) else null) { kept++ }
    @Test fun anAnswerWaitsForTheSearchTheMessageNeeds() = runBlocking {
        val f = first(Wish.Search); assertFalse("a blank says nothing yet", f.holds("\n")); assertEquals(0, kept)
        assertTrue(f.holds("Paris")); assertTrue(f.holds(" won")); assertEquals("marked once", 1, kept)
        assertEquals(Wish.Search, f.release()); assertFalse("the second answer is shown", f.holds("Found it"))
    }
    @Test fun onlyASearchIsChecked() = runBlocking { val f = first(Wish.Picture); assertTrue(f.holds("I cannot")); assertEquals(Wish.Picture, f.release()); assertEquals(0, kept) }
    @Test fun anyOtherAnswerIsShownAsItComes() = runBlocking { val f = first(null); assertFalse(f.holds("Because")); assertNull(f.release()); assertEquals(0, kept) }
    @Test fun aPickNeedsNoQuestion() = runBlocking { val f = first(null, Wish.Search, ask = false); assertTrue(f.owed); assertTrue(f.holds("x")); assertEquals(Wish.Search, f.release()); assertEquals(0, kept) }
    @Test fun aModelThatUsesAToolByItselfIsNotHeld() = runBlocking { val f = first(Wish.Report); assertNull(f.release()); assertFalse(f.holds("It is open until nine")); assertEquals(0, kept) }
    @Test fun theCallHasThePersonsOwnWords() = runBlocking {
        val c = FirstTool.call(Wish.Picture, app.caboose.data.Settings(), listOf("Hi", "Draw a fox"), "s")
        assertEquals("image_generate", c.name); assertEquals("Draw a fox", Json.parseToJsonElement(c.args).jsonObject["prompt"]!!.jsonPrimitive.content)
        assertEquals("research", FirstTool.call(Wish.Report, app.caboose.data.Settings(), listOf("Research tea"), "s").name)
    }
}
