package app.caboose.mail

import app.caboose.MockWebServer
import app.caboose.agent.ContextEngine
import app.caboose.agent.Tier
import app.caboose.agent.ToolRegistry
import app.caboose.data.one
import app.caboose.net.ChatEvent
import app.caboose.net.Rh
import app.caboose.net.ToolCall
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test

/** A stand-in model server checks that the fixed prompt and mail tool words send reads straight out, without a second ask. */
class OrderQuestionTest {
    private val system = ContextEngine.head(Tier.Full)
    private val tools = ToolRegistry.render(MailTools.all, Tier.Full)

    private fun sseTool(name: String, args: String = "{}"): MockResponse = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: " + buildJsonObject {
            putJsonArray("choices") { addJsonObject { putJsonObject("delta") { putJsonArray("tool_calls") { addJsonObject { put("index", 0); put("id", "c1"); putJsonObject("function") { put("name", name); put("arguments", args) } } } }; put("finish_reason", "tool_calls") } }
        } + "\n\ndata: [DONE]\n\n")
    private fun sseWords(text: String): MockResponse = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        "data: " + buildJsonObject {
            putJsonArray("choices") { addJsonObject { putJsonObject("delta") { put("content", text) }; put("finish_reason", "stop") } }
        } + "\n\ndata: [DONE]\n\n")

    @Test fun thePromptAndToolBlockAreFixedAndSayReadsNeedNoAsk() {
        assertTrue("system says reads need no permission", "Reading mail, calendars, web pages or files needs no permission" in system)
        val mail = MailTools.all.joinToString("\n") { it.description }
        assertTrue("search runs without asking", "Search the user's mailbox without asking" in mail)
        assertTrue("read runs without asking", "Read one message by id from email.search without asking" in mail)
        assertEquals(system, ContextEngine.head(Tier.Full))
        assertEquals(tools, ToolRegistry.render(MailTools.all, Tier.Full))
        val folder = app.caboose.folders.FolderTool.def.description
        assertTrue("folder does not catch a general question", "If no folder clearly matches the matter, do not use this tool; search mail directly." in folder)
    }

    @Test(timeout = 20_000) fun aStandInModelReadsMailDirectlyInsteadOfAsking() = MockWebServer().use { s ->
        val seen = mutableListOf<JsonObject>()
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                seen += body
                val sys = body["messages"]!!.jsonArray.first().jsonObject["content"]!!.jsonPrimitive.content
                val defs = body["tools"]!!.jsonArray.joinToString("\n") { it.jsonObject["function"]!!.jsonObject["description"]!!.jsonPrimitive.content }
                val noAsk = "never ask whether to look" in sys && "Search the user's mailbox without asking" in defs && "Read one message by id from email.search without asking" in defs
                return if (noAsk) sseTool("email_search") else sseWords("Do you want me to search your emails for that order?")
            }
        }
        val messages = JsonArray(listOf(
            buildJsonObject { put("role", "system"); put("content", system) },
            buildJsonObject { put("role", "user"); put("content", "What's the latest update on my purchase of the RTX Pro 2000?") },
        ))
        val calls = mutableListOf<ToolCall>(); val words = StringBuilder()
        runBlocking {
            Rh(one(url = s.url("/").toString(), key = "k")).chat("m", messages, tools, "s", maxTokens = 1024) {
                when (it) {
                    is ChatEvent.Calls -> calls += it.calls
                    is ChatEvent.Delta -> words.append(it.text)
                    else -> {}
                }
            }
        }
        assertEquals("the model reads mail at once and does not ask", listOf("email_search"), calls.map { it.name })
        assertTrue("no second ask", words.isEmpty())
        assertEquals(1, seen.size)
        assertEquals("the system prompt is byte-stable", system, seen[0]["messages"]!!.jsonArray.first().jsonObject["content"]!!.jsonPrimitive.content)
        assertEquals(tools, seen[0]["tools"])
    }

    @Test(timeout = 20_000) fun orderFactsAndCarrierLinkReachTheModelFromInventedMail() = MockWebServer().use { s ->
        val doc = Json.parseToJsonElement(javaClass.getResource("/orders.json")!!.readText()).jsonObject
        val c = doc["orders"]!!.jsonArray.map { it.jsonObject }.first()
        val full = Full(Header(1, "shop@shop.example", "Shop", "Your order 2000", 1_800_000_000_000L), "me@example.test",
            Parsed(emptyMap(), c["text"]!!.jsonPrimitive.content, c["links"]!!.jsonArray.map { it.jsonPrimitive.content }, emptyList()))
        val ops = MailOps({ listOf(linked(FakeBackend(listOf(full)))) })
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val last = body["messages"]!!.jsonArray.last().jsonObject
                val content = last["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                val role = last["role"]!!.jsonPrimitive.content
                return when {
                    role == "user" -> sseTool("email_search", """{"from":"shop.example"}""")
                    "order facts:" in content && "tracking:" in content -> {
                        val lines = content.lines()
                        val status = lines.first { it.startsWith("Status: ") }
                        val ships = lines.first { it.startsWith("Ships to: ") }
                        val track = lines.first { it.startsWith("- DPD ") }
                        val shop = lines.first { it.startsWith("- shop.example/") }
                        val url = track.substringAfter(": ", "")
                        sseWords("$status\n$ships\nShop: https://${shop.removePrefix("- ")}\nTrack: $url")
                    }
                    "Found 1." in content -> sseTool("email_read", """{"id":"1-i1"}""")
                    else -> sseWords("No order mail.")
                }
            }
        }
        val messages = mutableListOf<JsonElement>(
            buildJsonObject { put("role", "system"); put("content", system) },
            buildJsonObject { put("role", "user"); put("content", "What's the latest update on my Proshop purchase of the RTX Pro 2000?") },
        )
        var answer = ""
        val called = mutableListOf<String>()
        runBlocking {
            while (true) {
                val calls = mutableListOf<ToolCall>(); val words = StringBuilder()
                Rh(one(url = s.url("/").toString(), key = "k")).chat("m", JsonArray(messages), tools, "s", maxTokens = 1024) {
                    when (it) {
                        is ChatEvent.Calls -> calls += it.calls
                        is ChatEvent.Delta -> words.append(it.text)
                        else -> {}
                    }
                }
                if (calls.isEmpty()) { answer = words.toString(); break }
                assertEquals(1, calls.size); val call = calls.single(); called += call.name
                messages += buildJsonObject {
                    put("role", "assistant")
                    putJsonArray("tool_calls") { addJsonObject { put("id", call.id); put("type", "function"); putJsonObject("function") { put("name", call.name); put("arguments", call.args) } } }
                }
                val result = when (call.name) {
                    "email_search" -> ops.search(Json.parseToJsonElement(call.args).jsonObject)
                    "email_read" -> ops.read(Json.parseToJsonElement(call.args).jsonObject)
                    else -> error("unexpected call ${call.name}")
                }
                messages += buildJsonObject { put("role", "tool"); put("tool_call_id", call.id); put("content", result) }
                if (messages.size > 8) error("loop did not end")
            }
        }
        assertEquals("both reads ran, with no ask", listOf("email_search", "email_read"), called)
        assertTrue(answer, "Status: Shipped" in answer && "Ships to: Jane Example, 1 Sample Street, 12345 Exampletown" in answer)
        assertFalse("never calls a delivery address delivered", "Delivered to:" in answer)
        assertTrue(answer, "https://tracking.dpd.de/status/en_US/parcel/01234567890123" in answer && "https://shop.example/orders/2000/track" in answer)
    }
}
