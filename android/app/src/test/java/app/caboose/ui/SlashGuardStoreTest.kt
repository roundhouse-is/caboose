package app.caboose.ui

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.agent.AnswerTag
import app.caboose.agent.Catalog
import app.caboose.agent.Fault
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.net.Decide
import app.caboose.net.parseModels
import app.caboose.turns.Away
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Collections

/** The same-sign turn through the real chat view model, so the answer and the fault row are stored by Collect.store. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class SlashGuardStoreTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(app)
    private val db = AppDb.get(app)
    private val server = MockWebServer()
    private lateinit var url: String
    private lateinit var saved: Settings
    private val savedLists = Catalog.lists.value
    private val chats = Collections.synchronizedList(mutableListOf<JsonObject>())
    private val sessions = Collections.synchronizedList(mutableListOf<String>())
    @Volatile private var chat: (JsonObject, Int) -> MockResponse = { _, _ -> MockResponse().setResponseCode(500).setBody("The test has no answer for this.") }
    private val store = ViewModelStore()
    private val slashes = "/".repeat(200)
    private val words = "The model on the server sent only the same sign, again and again. Try again, or pick another model."

    @Before fun up() {
        TestKeyStore.install()
        Decide.memory = Decide.InMemory()
        Away.attach(app)
        saved = prefs.value
        runBlocking { db.dao().clearMessages(); db.dao().clearConversations() }
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = runCatching { Json.parseToJsonElement(request.body.readUtf8()).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                return if (request.path?.substringBefore('?') == "/v1/chat/completions") {
                    val n = synchronized(chats) { chats += body; sessions += request.getHeader("x-roundhouse-session").orEmpty(); chats.size - 1 }
                    chat(body, n)
                } else MockResponse().setResponseCode(404)
            }
        }
        server.start()
        url = server.url("/").toString().trimEnd('/')
    }

    @After fun down() {
        store.clear()
        runBlocking { db.dao().clearMessages(); db.dao().clearConversations() }
        prefs.update { saved }
        savedLists[ModelServer.FIRST]?.let { Catalog.put(ModelServer.FIRST, it, keep = false) } ?: Catalog.forget(ModelServer.FIRST)
        app.getSharedPreferences("learned", android.content.Context.MODE_PRIVATE).let { sp -> sp.edit().apply { sp.all.keys.filter { url in it }.forEach(::remove) }.commit() }
        server.shutdown()
    }

    private fun serve() {
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "deepseek")), onboarded = true, restored = false, autoMode = false, memOn = false, instructions = "", toolPerm = emptyMap(), toolOn = emptyMap()) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[${TurnModel.DEEPSEEK}]}"""), url = url, at = System.currentTimeMillis()), keep = false)
    }

    private fun vm(): ChatVm = ViewModelProvider(store, object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
    }).get(ChatVm::class.java)

    private fun turn(text: String): String {
        val vm = vm()
        assertTrue("the message is sent", vm.send(text, emptyList(), "Text"))
        waitTurn(vm)
        val id = vm.convId.value
        assertNotNull("the chat was made", id)
        return id!!
    }

    private fun waitTurn(vm: ChatVm) {
        val job = vm.turn.value.job
        assertNotNull("the turn started", job)
        runBlocking { job!!.join() }
    }

    private fun rows(id: String) = runBlocking { db.dao().messagesOnce(id) }

    @Test fun oneTrippingReplyStoresOnlyTheGoodAnswer() {
        serve()
        chat = { _, n ->
            when (n) {
                0 -> words(slashes)
                1 -> words("The kettle is on the counter.")
                else -> MockResponse().setResponseCode(500).setBody("unexpected request $n")
            }
        }
        val id = turn("Where is the kettle?")
        val all = rows(id)
        assertEquals(listOf("user", "assistant"), all.map { it.role })
        assertEquals("The kettle is on the counter.", all.last().content)
        assertTrue("no slash reply reached the chat", all.none { "/" in it.content })
        assertEquals("tried once by itself", 2, chats.size)
        assertEquals("a new routing session for the retry", sessions[0] + ".retry", sessions[1])
    }

    @Test fun twoTrippingRepliesStoreTheDidNotRunRowAndNothingElse() {
        serve()
        chat = { _, n -> if (n < 2) words(slashes) else MockResponse().setResponseCode(500).setBody("unexpected request $n") }
        val id = turn("Where is the kettle?")
        val all = rows(id)
        assertEquals("only the question and the row", 2, all.size)
        assertEquals("user", all[0].role)
        val row = all[1]
        assertEquals("error", row.kind)
        assertEquals(words, row.content)
        assertEquals("Did not run", Fault.title(row))
        assertFalse("no Go on", Fault.canGoOn(all, row))
        assertTrue("no answer was stored", all.none { it.role == "assistant" && it.kind != "error" })
        assertEquals("tried once, then stopped", 2, chats.size)
    }

    @Test fun anAddedAnswerThatTripsTwiceAfterAToolStepIsDidNotRunAndTryAgainDropsItsPart() {
        serve()
        val tag = AnswerTag.also("deepseek", ModelServer.FIRST)
        chat = { _, n ->
            when (n) {
                0 -> words("The kettle is on the counter.")
                1 -> call("call_1", "device_info", "{}")
                2, 3 -> words(slashes)
                4 -> words("It is on the counter, by the window.")
                else -> MockResponse().setResponseCode(500).setBody("unexpected request $n")
            }
        }
        val vm = vm()
        assertTrue("the message is sent", vm.send("Where is the kettle?", emptyList(), "Text"))
        waitTurn(vm)
        val id = vm.convId.value!!
        val offer = AskAnother.offer(rows(id), JobPick(ModelServer.FIRST, "deepseek"))
        assertNotNull("the first answer can be asked elsewhere", offer)
        vm.askAnother(offer!!, AskAnother.Choice(ModelServer.FIRST, "deepseek"))
        waitTurn(vm)
        val before = rows(id)
        val card = before.last()
        assertEquals("error", card.kind)
        assertEquals("Did not run", Fault.title(card))
        assertTrue("the exact words", card.content.startsWith(words))
        val part = before.single { it.role == "assistant" && it.kind != "error" && AnswerTag.added(it.mediaPath) == "deepseek" }
        assertTrue("the tool step is on the partial answer", part.toolJson.orEmpty().contains("device_info"))
        assertEquals("tried once, then stopped", 4, chats.size)
        vm.regenerateFrom(card)
        waitTurn(vm)
        val after = rows(id)
        assertFalse("the partial added answer was removed", after.any { it.id == part.id })
        assertFalse("the old card was removed", after.any { it.id == card.id })
        assertTrue("the new added answer is kept", after.any { it.role == "assistant" && it.kind != "error" && it.content == "It is on the counter, by the window." && AnswerTag.added(it.mediaPath) == "deepseek" })
        assertEquals("the retry was asked", 5, chats.size)
    }

    private object TurnModel {
        const val DEEPSEEK = """{"id":"deepseek","owned_by":"roundhouse-alias","modality":"text","context_length":128000,"supported_parameters":["max_tokens","temperature","top_p","stop","seed","reasoning","include_reasoning"],"roundhouse":{"kind":"alias","target":{"kind":"cloud","model":"go/deepseek"},"runs":"cloud","caps":{"vision":true,"reasoning":true}}}"""
    }

    private fun words(text: String): MockResponse {
        val esc = kotlinx.serialization.json.JsonPrimitive(text).toString()
        return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"model\":\"stand-in\",\"choices\":[{\"index\":0,\"delta\":{\"content\":$esc}}]}\n\ndata: {\"model\":\"stand-in\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
    }

    private fun call(id: String, name: String, args: String): MockResponse {
        val a = kotlinx.serialization.json.JsonPrimitive(args).toString()
        return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"model\":\"stand-in\",\"choices\":[{\"index\":0,\"delta\":{\"tool_calls\":[{\"index\":0,\"id\":\"$id\",\"type\":\"function\",\"function\":{\"name\":\"$name\",\"arguments\":$a}}]}}]}\n\ndata: {\"model\":\"stand-in\",\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"tool_calls\"}]}\n\ndata: [DONE]\n\n")
    }
}
