package app.caboose.net

import app.caboose.NO_LOOK
import app.caboose.agent.*
import app.caboose.data.*
import app.caboose.mail.PlainBox
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import java.time.ZonedDateTime

/**
 * `chat-bodies.txt` was written by this same turn on the last version with a single server. An update, and anything done to the servers
 * afterwards, must send the same bytes, or every open chat is read again from the start. Two things changed since: on a server that
 * gives names only, a photo in the chat is sent and not left out, because nobody knows that its model cannot read it.
 * And the newest message names the next days. What went with earlier messages is stored with them and stays as it was.
 */
class ChatBodyTest {
    @After fun reset() { Catalog.lists.value.keys.forEach { Catalog.forget(it) }; Catalog.chat.value = ModelServer.FIRST }
    /** The bodies were written down before calendar_change, and one more tool says nothing about a server. */
    private val tools = Fixtures.builtins.filter { it.name != "calendar_change" }.map { Fixtures.tool(it.name, description = "Does ${it.name}. More words.") }
    private val history = listOf(
        Message(1, "c", "user", "Draw a red train, then tell me what is on my calendar today", 1),
        Message(2, "c", "assistant", "Here it is. Nothing is planned.", 2, kind = "text", mediaPath = "by:auto"),
        Message(3, "c", "user", "", 3, kind = "image", mediaPath = "/p.jpg"),
        Message(4, "c", "user", "And tomorrow?", 4),
    )
    private fun body(s: Settings): String {
        val pick = Router.pick(Action.Main, s, "")
        val model = pick.model
        val caps = Caps.of(s)
        val support = Router.toolSupport(Tri.Unknown, model)
        val b = Budget.forCtx(Catalog.find(model)?.ctx ?: 0, toolsUnknown = support == Tri.Unknown)
        val offered = tools.filter { (it.name != "image_generate" || caps.image) && (it.name !in Caps.researchTools || caps.research) && (it.name !in Caps.cardTools || caps.tools) }
        val texts = history.filter { it.role == "user" }.map { it.content }
        val spec = if (support == Tri.No) null else ToolKit(offered, b, texts.flatMap { ruleHits(offered, it) }) { ToolRegistry.render(it, b.tier) }.next()
        val msgs = mutableListOf<JsonElement>(buildJsonObject { put("role", "system"); put("content", "You are Caboose.\nChat started Friday.") })
        msgs += replayMessages(history, Router.vision(model) != Tri.No) { "QUJD" }
        msgs[msgs.lastIndex] = withTail(msgs.last().jsonObject, buildTail("And tomorrow?", "", emptyList(), ZonedDateTime.parse("2026-12-11T10:00:00Z")))
        MockWebServer().use { srv ->
            srv.enqueue(MockResponse().setBody("data: [DONE]\n\n"))
            runBlocking { Rh(s.of(ModelJob.Chat).copy(url = srv.url("/").toString()), quietMs = NO_LOOK).chat(model, JsonArray(msgs), spec, "c", pick.intent, b.maxOut) { } }
            return srv.takeRequest().body.readUtf8()
        }
    }

    private val names = Fixtures.models().map { RhModel(it.id, "text", it.id, false) }
    private val lists = mapOf("full" to SavedList(Fixtures.models()), "no image" to SavedList(Fixtures.models().filter { it.modality != "image_generation" }), "names" to SavedList(names, ListState.Names), "not loaded" to null)
    private val golden = javaClass.classLoader!!.getResourceAsStream("chat-bodies.txt")!!.bufferedReader().readLines().associate { it.substringBefore('\t') to it.substringAfter('\t') }

    private fun each(change: (Settings) -> Settings = { it }) {
        assertEquals(8, golden.size)
        golden.forEach { (name, was) ->
            val (list, model) = name.split(", ")
            reset(); lists.getValue(list)?.let { Catalog.put(ModelServer.FIRST, it, keep = false) }
            val updated = Prefs(FakePrefs(mapOf("url" to "http://rh", "key" to PlainBox().seal("k"), "chatModel" to model, "imageModel" to "image", "sttModel" to "transcribe", "ttsModel" to "tts")), PlainBox()).value
            assertEquals(name, was, body(change(updated)))
        }
    }

    @Test fun anUpdateSendsTheSameBytes() = each()
    @Test fun aRenameAndANewKeySendTheSameBytes() = each { it.put(it.of(ModelJob.Chat).copy(name = "Home", key = "other")) }
    @Test fun anAddedServerSendsTheSameBytes() = each {
        Catalog.put("b", SavedList(listOf(RhModel("draw", "image_generation", "draw", false), RhModel("auto", "text", "auto", false))), keep = false)
        it.put(ModelServer("b", "http://b", "Studio", "k2")).choose(ModelJob.Tts, "", "b").choose(ModelJob.Stt, "", "b")
    }
    /** A chat that moves keeps its text. Only its server and session are new. */
    @Test fun movedChatsSendTheSameBytes() = each {
        Catalog.lists.value["first"]?.let { l -> Catalog.put("b", l, keep = false) }; Catalog.chat.value = "b"
        it.put(ModelServer("b", "http://b")).let { s -> s.choose(ModelJob.Chat, s.chatModel, "b").choose(ModelJob.Images, "", "b") }
    }
    @Test fun aServerThatIsAwaySendsTheSameBytes() = each { app.caboose.ui.GatewayLink.set("b", app.caboose.ui.Link.Down); it.put(ModelServer("b", "http://b")) }
}
