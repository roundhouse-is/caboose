package app.caboose.agent

import app.caboose.NO_LOOK
import app.caboose.MockWebServer
import app.caboose.data.*
import app.caboose.net.*
import app.caboose.ui.ServerLogic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.After
import org.junit.Assert.*
import org.junit.Test

/** `auto` is a habit of some servers. Where it is missing and nobody chose it, it is not a model that is gone. The cases are there for the iPhone app too. */
class ChatModelTest {
    private val chat = ModelJob.Chat
    private val cases = Json.parseToJsonElement(javaClass.getResource("/chat-models.json")!!.readText()).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.said(k: String) = getValue(k).jsonPrimitive.content
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) } }

    private fun list(e: JsonElement): SavedList? = when (e) { JsonNull -> null; is JsonPrimitive -> SavedList(state = ListState.None); else -> parseList(e.toString())!! }
    private fun settings(url: String, chosen: String = "", typed: List<String> = emptyList()) =
        Settings().at(url, "k").let { s -> s.put(typed.fold(s.main) { sv, m -> sv.type(m, chat) }) }.choose(chat, chosen)
    private val two = parseList("""{"data":[{"id":"b","type":"llm"},{"id":"a","type":"llm"}]}""")!!
    private val one = two.copy(models = two.models.take(1))

    @Test fun theSharedCases() = cases.forEach { c ->
        val name = c.said("name"); val l = list(c.getValue("list")); val s = settings(c.said("address"), c.said("chosen"), c.getValue("typed").jsonArray.map { it.jsonPrimitive.content })
        val lists = if (l == null) emptyMap() else mapOf(s.main.id to l)
        val use = Jobs.use(s, chat, lists)!!
        assertEquals(name, c.said("model"), use.model); assertEquals(name, c.said("shown"), ServerLogic.shows(chat, use))
        assertEquals(name, when (c.said("says")) { "choose" -> "Choose a chat model for your server."; "gone" -> "Your server does not list ${c.said("chosen")}."; else -> null }, ServerLogic.chatGone(s, lists))
        assertEquals(name, c.said("asks") == "true", ServerLogic.asksChat(s.named(chat), s.main, l))
        Catalog.forget(s.main.id); l?.let { Catalog.put(s.main.id, it.copy(url = s.url)) }
        assertEquals("$name, everywhere else", c.said("model").ifEmpty { "auto" }, s.chatModel)
    }

    @Test fun whatNobodyChoseIsNeverSent() = MockWebServer().use { srv ->
        val s = settings(srv.url("/").toString().trimEnd('/')); Catalog.put(s.main.id, two.copy(url = s.url))
        val e = assertThrows(RhException::class.java) { runBlocking { Rh(s).chat(s.chatModel, JsonArray(emptyList()), null, "t") {} } }
        assertEquals("No model for chat is chosen. Choose one in Settings, Chat model.", e.message); assertEquals(0, srv.requestCount)
        srv.enqueue(MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Hi\"}}]}\n\ndata: [DONE]\n\n"))
        Catalog.put(s.main.id, one.copy(url = s.url)); runBlocking { Rh(s, quietMs = NO_LOOK).chat(s.chatModel, JsonArray(emptyList()), null, "t") {} }
        assertEquals("b", Json.parseToJsonElement(srv.takeRequest().body.readUtf8()).jsonObject.said("model"))
    }

    @Test fun theOnlyModelIsNotKeptAsAChoice() {
        val s = settings("http://home.example"); val l = mapOf(s.main.id to one)
        assertEquals("b", Jobs.use(s, chat, l)!!.model); assertEquals("", s.pick(chat).model)
        assertEquals("", ServerLogic.modelOn(s, s.main, one, chat)); assertNull(ServerLogic.modelOn(s, s.main, two, chat))
        assertEquals("a second one came", "", Jobs.use(s, chat, mapOf(s.main.id to two))!!.model)
    }

    @Test fun anotherAddressAndARestoreEndUpTheSame() {
        val s = settings("http://home.example"); val lists = mapOf(s.main.id to two)
        assertEquals("", Jobs.use(s.at("http://new.example"), chat, lists)!!.model)
        assertEquals("a choice stays a choice", "mine", Jobs.use(s.choose(chat, "mine").at("http://new.example"), chat, lists)!!.gone)
        assertEquals("typed for the old address", "", Jobs.use(settings("http://home.example", "auto", listOf("auto")).at("http://new.example"), chat, lists)!!.model)
        // A backup without servers writes the usual name down, one with servers what was stored.
        Catalog.put(s.main.id, one.copy(url = s.url)); assertEquals("b", s.chatModel); assertEquals("what a backup writes", "auto", s.named(chat))
        assertEquals("", Jobs.use(Settings().at("http://home.example").choose(chat, s.named(chat)), chat, lists)!!.model)
    }
}
