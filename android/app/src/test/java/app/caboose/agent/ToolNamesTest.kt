package app.caboose.agent

import app.caboose.net.McpTool
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolNamesTest {
    @Test fun everyBuiltInToolHasAPlainName() {
        val bare = Builtins.all.map { it.label }.filterNot(ToolNames::known)
        assertTrue("no plain name for $bare", bare.isEmpty()); assertTrue(ToolNames.known(MoreTools.LABEL)); assertEquals("", ToolNames.did(MoreTools.LABEL))
    }

    @Test fun aServersToolReadsAsWords() {
        assertEquals("Read wiki structure", ToolNames.plain("mcp.example.com/read_wiki_structure"))
        assertEquals("Get open issues", ToolNames.plain("acme/getOpenIssues"))
        assertEquals("List pull requests", ToolNames.plain("acme/list-pull-requests"))
        // A run keeps the name the model uses, also after the server is gone.
        assertEquals("Search pages", ToolNames.plain("notes__search_pages"))
    }

    @Test fun titlesAreKeptForTheNextRunAndOldOnesGo() {
        fun tool(name: String, title: String) = McpTool(name, "", JsonObject(emptyMap()), title = title)
        val sp = app.caboose.data.FakePrefs(mapOf("kept/find" to "Look for notes", "kept/gone" to "Old one"))
        ToolNames.attach(sp); assertEquals("Look for notes", ToolNames.plain("kept/find"))
        ToolNames.learn("kept", listOf(tool("find", "Find notes"), tool("new", "Write a note")))
        assertEquals(mapOf("kept/find" to "Find notes", "kept/new" to "Write a note"), sp.all.filterKeys { it.startsWith("kept/") }); assertEquals("Gone", ToolNames.plain("kept/gone"))
    }

    @Test fun aServersOwnTitleComesFirstAndStaysOnOneLine() {
        fun tool(name: String, title: String) = McpTool(name, "", JsonObject(emptyMap()), title = title)
        ToolNames.learn("titled", listOf(tool("find", "Search  your\nnotes"), tool("long", "x".repeat(90)), tool("bare", " ")))
        assertEquals("Search your notes", ToolNames.plain("titled/find")); assertEquals("Search your notes on titled", ToolNames.full("titled/find"))
        assertEquals(60, ToolNames.plain("titled/long").length); assertEquals("Bare", ToolNames.plain("titled/bare"))
        assertEquals("Search the web", ToolNames.full("web.search"))
        ToolNames.learn("titled", listOf(tool("find", ""))); assertEquals("Find", ToolNames.plain("titled/find"))
    }

    @Test fun anApprovalSaysWhatWhereAndWithWhichValues() {
        val a = Json.parseToJsonElement("""{"repoName":"square/okhttp","note":"a\nb","max_pages":3}""").jsonObject
        assertEquals("Read wiki structure on mcp.example.com\nRepo name: square/okhttp\nNote: a b\nMax pages: 3", ToolNames.ask("mcp.example.com/read_wiki_structure", a))
        assertEquals("Keep in About me", ToolNames.ask("memory.save", JsonObject(emptyMap())))
    }

    @Test fun aCallReadsWithoutItsJson() {
        assertEquals("title: Dinner, start: Sat 19 Dec, 19:30", ToolNames.args("""{"title":"Dinner","start":"2026-12-19T19:30"}"""))
        assertEquals("repo name: square/okhttp", ToolNames.args("""{"repoName":"square/okhttp"}"""))
        assertEquals("length: 20 minutes", ToolNames.args("""{"seconds_n":1200}""")); assertEquals("length: 1 hour, label: Tea", ToolNames.args("""{"seconds_n":3600,"label":"Tea"}"""))
        assertEquals("length: 90 seconds", ToolNames.args("""{"seconds_n":90}""")); assertEquals("length: 1 minute", ToolNames.args("""{"seconds_n":"60"}"""))
        assertEquals("hour: 7, minute: 5", ToolNames.args("""{"hour_n":7,"minute_n":5}""")); assertEquals("number: 3", ToolNames.args("""{"index_n":3}""")); assertEquals("top n: 5", ToolNames.args("""{"top_n":5}"""))
        assertEquals("", ToolNames.args("{}")); assertEquals("cut off", ToolNames.args("cut off"))
    }

    @Test fun onlyArgumentsWithAValueAreShown() {
        assertEquals("id: 1-i12345", ToolNames.args("""{"id":"1-i12345","attachment":"","pages":" ","search":null}"""))
        assertEquals("action: add, mail: 1-i12345", ToolNames.args("""{"action":"add","name":"","words":"","mail":"1-i12345","to":"","all":false,"ids":[],"more":{}}"""))
        assertEquals("all: true, count: 0", ToolNames.args("""{"all":true,"count":0}"""))
        assertEquals("Use a folder\nAction: read", ToolNames.ask("folder", Json.parseToJsonElement("""{"action":"read","name":"","all":false}""").jsonObject))
    }

    @Test fun timesReadLikeTheRestOfTheApp() {
        assertEquals("Sat 19 Dec, 19:30", ToolNames.time("2026-12-19T19:30"))
        assertEquals("tomorrow", ToolNames.time("tomorrow")); assertEquals("", ToolNames.time(null))
        assertEquals("20 minute", ToolNames.duration(1200)); assertEquals("90 second", ToolNames.duration(90)); assertEquals("1 hour", ToolNames.duration(3600))
    }
}
