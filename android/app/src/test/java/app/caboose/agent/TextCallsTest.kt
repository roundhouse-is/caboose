package app.caboose.agent

import app.caboose.net.Decide
import app.caboose.net.Scored
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test

class TextCallsTest {
    private val tools = Builtins.all + app.caboose.mail.MailTools.all + app.caboose.folders.FolderTool.def
    private fun one(text: String) = TextCalls.parse(text).single()

    @Test fun aBareCallWithKeywords() {
        val c = one("""search_emails(query="HP ZBook repair OR issue", since="2026-09-15", limit=10)""")
        assertEquals("search_emails", c.name)
        assertEquals("HP ZBook repair OR issue", c.args["query"]!!.jsonPrimitive.content)
        assertEquals(10, c.args["limit"]!!.jsonPrimitive.int)
    }
    @Test fun aBareCallWithJsonInACodeFence() =
        assertEquals("web_search" to "rain", one("```\nweb_search({\"query\": \"rain\"})\n```").let { it.name to it.args["query"]!!.jsonPrimitive.content })
    @Test fun jsonWithNameAndArguments() {
        assertEquals("email_search", one("""{"name": "email_search", "arguments": {"text": "ZBook"}}""").name)
        // Arguments as a string of JSON, and the shape of an OpenAI call.
        assertEquals("ZBook", one("""{"type":"function","function":{"name":"email_search","arguments":"{\"text\":\"ZBook\"}"}}""").args["text"]!!.jsonPrimitive.content)
    }
    @Test fun toolCallTags() {
        assertEquals("email_search", one("<tool_call>\n{\"name\": \"email_search\", \"arguments\": {\"text\": \"ZBook\"}}\n</tool_call>").name)
        val q = one("<tool_call>\n<function=email_search>\n<parameter=text>\nZBook\n</parameter>\n</function>\n</tool_call>")
        assertEquals("email_search", q.name); assertEquals("ZBook", q.args["text"]!!.jsonPrimitive.content)
    }
    @Test fun deepSeekMarkup() {
        val t = "<｜DSML｜function_calls>\n<｜DSML｜invoke name=\"email_search\">\n<｜DSML｜parameter name=\"text\" string=\"true\">ZBook</｜DSML｜parameter>\n" +
            "<｜DSML｜parameter name=\"limit\" string=\"false\">10</｜DSML｜parameter>\n</｜DSML｜invoke>\n</｜DSML｜function_calls>"
        val c = one(t)
        assertEquals("email_search", c.name); assertEquals("ZBook", c.args["text"]!!.jsonPrimitive.content); assertEquals(10, c.args["limit"]!!.jsonPrimitive.int)
    }
    @Test fun twoCallsOnTwoLines() = assertEquals(listOf("web_search", "web_fetch"), TextCalls.parse("web_search(query=\"a\")\nweb_fetch(url=\"https://example.org\")").map { it.name })
    @Test fun anAnswerWithWordsIsNoCall() {
        assertTrue(TextCalls.parse("Run print(\"hi\") to see it.").isEmpty())
        assertTrue(TextCalls.parse("I searched. search_emails(query=\"x\")").isEmpty())
        assertTrue(TextCalls.parse("{\"total\": 3}").isEmpty())
        assertTrue(TextCalls.parse("Here it is:\n<tool_call>{\"name\":\"a\",\"arguments\":{}}</tool_call>").isEmpty())
    }

    @Test fun aNameThatIsATool() = runTest {
        var asked = 0
        assertEquals("email_search", TextCalls.resolve(WrittenCall("email.search", JsonObject(emptyMap())), tools) { _, _ -> asked++; null }?.name)
        assertEquals(0, asked)
    }
    @Test fun aNearMissIsDecidedByTheDecisionModel() = runTest {
        var options = emptySet<String>()
        val said: suspend (JsonObject, JsonObject) -> Scored? = { q, _ ->
            options = q[Decide.ONE]!!.jsonObject["criteria"]!!.jsonObject.keys
            Scored.Of(buildJsonObject { put(Decide.ONE, buildJsonObject { put("probabilities", buildJsonObject { put("email_search", 0.9); put("none", 0.1) }) }) })
        }
        assertEquals("email_search", TextCalls.resolve(WrittenCall("search_emails", JsonObject(emptyMap())), tools, said)?.name)
        assertTrue("email_search" in options && "none" in options)
    }
    @Test fun aNearMissIsLeftWhenTheDecisionModelIsUnsureOrAbsent() = runTest {
        val unsure: suspend (JsonObject, JsonObject) -> Scored? = { _, _ -> Scored.Of(buildJsonObject { put(Decide.ONE, buildJsonObject { put("probabilities", buildJsonObject { put("email_search", 0.5); put("none", 0.5) }) }) }) }
        assertNull(TextCalls.resolve(WrittenCall("search_emails", JsonObject(emptyMap())), tools, unsure))
        assertNull(TextCalls.resolve(WrittenCall("search_emails", JsonObject(emptyMap())), tools) { _, _ -> Scored.Missing })
        // No tools in the turn: nothing to mean, and nobody is asked.
        assertNull(TextCalls.resolve(WrittenCall("email_search", JsonObject(emptyMap())), emptyList()) { _, _ -> error("asked") })
    }
}
