package app.caboose.agent

import app.caboose.browser.ReadPageCard
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

/** The cases of `found-links.json`, which the iPhone reads too. */
class FoundLinksTest {
    private val v = Json.parseToJsonElement(javaClass.getResource("/found-links.json")!!.readText()).jsonObject
    private fun list(k: String) = v.getValue(k).jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.content.orEmpty()

    private fun steps(l: List<JsonObject>) = l.mapIndexed { i, s -> ToolStep("$i", "web", s.s("args"), status = s.s("state"), sources = s["sources"]?.jsonArray.orEmpty().map { SearchSource("A page", it.jsonPrimitive.content) },
        readPage = s["read"]?.let { ReadPageCard(s.s("read"), "", failed = s["readFailed"]?.jsonPrimitive?.boolean ?: false) },
        finds = s["finds"]?.let { app.caboose.net.Json.decodeFromJsonElement<List<FoundLinks.Found>>(it) }.orEmpty()) }
    private fun calls(l: List<JsonObject>) = l.mapIndexed { i, c -> KeptCall("$i", c.s("name"), c.s("args"), c.s("result")) }

    @Test fun anAddressCountsOnlyWhenARealSourceGaveIt() {
        val known = FoundLinks.Known(FoundLinks.of(steps(list("steps")), calls(list("calls")), v.getValue("person").jsonArray.map { it.jsonPrimitive.content },
            list("papers").map { FoundLinks.Paper(it.s("name"), it.s("text")) }, v.getValue("research").jsonArray.map { it.jsonPrimitive.content }))
        val wrong = list("cases").filter { c -> known.pick(c.s("link")).let { f ->
            (f?.url.orEmpty() to f?.from?.word.orEmpty()) != c.s("expect") to c.s("from") || c["priced"]?.let { it.jsonPrimitive.boolean != f?.priced } == true ||
            c["kept"]?.let { it.jsonPrimitive.boolean != (app.caboose.shop.ShopLinks.given(c.s("link"), known) != null) } == true } }
        assertEquals("", wrong.joinToString("\n") { "${it.s("name")}: ${known.pick(it.s("link"))}" })
        assertNull("nothing remembered", FoundLinks.Known(emptyList()).pick("https://teehaus-nord.example/alma"))
    }

    @Test fun aHelperLeavesWhatItFoundAndNotWhatItWrote() = v.getValue("helper").jsonObject.let { h ->
        val left = FoundLinks.left(steps(h.getValue("steps").jsonArray.map { it.jsonObject }), calls(h.getValue("calls").jsonArray.map { it.jsonObject }), h.s("said"))
        assertEquals(h.getValue("expect").jsonArray.map { it.jsonPrimitive.content }, left.map { it.url })
    }

    /** The finds stay on the step that a chat keeps, and one from before has none. */
    @Test fun findsAreKeptWithTheStep() {
        val s = ToolStep("1", "delegate", status = "done", parts = listOf(Part("Shop", Part.DONE)), finds = listOf(FoundLinks.Found("https://teehaus-nord.example/alma", FoundLinks.From.SEARCH, true)))
        val raw = app.caboose.data.SavedSteps.encode(listOf(s))!!
        assertTrue(raw, "\"from\":\"search\"" in raw); assertEquals(s.finds, app.caboose.net.Json.decodeFromString<List<ToolStep>>(raw).single().finds)
        assertEquals(emptyList<FoundLinks.Found>(), app.caboose.net.Json.decodeFromString<ToolStep>("""{"id":"1","name":"delegate"}""").finds)
    }

    /** A scheduled run saves few of its steps. What the others found goes with them. */
    @Test fun aRunKeepsWhatItsStepsFound() {
        val search = ToolStep("1", "web.search", status = "done", sources = listOf(SearchSource("Tea", "https://teehaus-nord.example/alma"))); val parts = ToolStep("2", "delegate", status = "done", parts = listOf(Part("Shop", Part.DONE)))
        fun urls(l: List<ToolStep>) = FoundLinks.of(l, emptyList(), emptyList(), emptyList()).map { it.url }
        assertEquals(listOf("2"), FoundLinks.carried(listOf(search, parts), listOf(parts)).map { it.id })
        assertEquals(listOf("https://teehaus-nord.example/alma"), urls(FoundLinks.carried(listOf(search, parts), listOf(parts))))
        assertEquals("a step that is not shown", listOf(""), FoundLinks.carried(listOf(search), emptyList()).map { it.name })
        assertEquals(emptyList<ToolStep>(), FoundLinks.carried(listOf(search.copy(status = "failed")), emptyList()))
    }

    /** A step goes into the chat without the finds that may not stay there. */
    @Test fun aFindThatMayNotStayGoesWhenTheStepIsSaved() {
        val s = ToolStep("1", "delegate", status = "done", finds = listOf("https://desk.example/reset?token=ab12", "https://desk.example/hotpot").map { FoundLinks.Found(it, FoundLinks.From.TOOL) })
        assertEquals(listOf("https://desk.example/hotpot"), KeepRules.saved(s).finds.map { it.url })
        val told = s.copy(finds = s.finds.map { it.copy(answered = true) }); val back = app.caboose.net.Json.decodeFromString<List<ToolStep>>(app.caboose.data.SavedSteps.encode(listOf(told))!!).single()
        assertEquals("an answer has the link, so it stays one", told.finds, back.finds)
    }

    /** Each call of a part is heard with what the tool said of it: a page it opened, and one that failed. */
    @Test fun aPartsCallsAreHeard() = kotlinx.coroutines.runBlocking {
        val f = PartFinds(); val fetch = Builtins.all.first { it.name == WebPages.NAME }
        suspend fun read(url: String, failed: Boolean) = f.of(fetch, buildJsonObject { put("url", url) }) { f.change { it.copy(readPage = ReadPageCard(url, "", failed = failed)) }; if (failed) "Error: Nothing at $url" else "A page" }
        read("https://teehaus-nord.example/alma", false); read("https://teehaus-nord.example/gone", true)
        assertEquals(listOf("https://teehaus-nord.example/alma"), f.left("See https://teehaus-nord.example/gone").map { it.url })
    }
}
