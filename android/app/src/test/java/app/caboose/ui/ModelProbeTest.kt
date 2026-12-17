package app.caboose.ui

import app.caboose.MockWebServer
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.ModelServer
import app.caboose.net.Rh
import app.caboose.net.parseList
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.Assert.*
import org.junit.Test

/** When the list gives names only, a one-word message on each model finds the one that chats. */
class ModelProbeTest {
    private val words = "data: {\"choices\":[{\"delta\":{\"content\":\"OK\"}}]}\n\ndata: [DONE]\n\n"
    private fun list(state: ListState = ListState.Names) = SavedList(models = parseList("""{"data":[{"id":"first"},{"id":"second"}]}""")!!.models, state = state)

    @Test fun theProbeIsOnlyForNamesOnlyLists() {
        assertTrue(ModelProbe.needed("auto", null, list()))
        assertFalse(ModelProbe.needed("auto", null, list(ListState.Full)))
        assertFalse(ModelProbe.needed("first", null, list()))
        assertFalse(ModelProbe.needed("auto", null, SavedList(state = ListState.None)))
    }

    @Test fun theFirstModelThatAnswersIsKept() = MockWebServer().use { s ->
        val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
        val bodies = java.util.Collections.synchronizedList(mutableListOf<String>())
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readUtf8()
                bodies += body
                val model = Json.parseToJsonElement(body).jsonObject["model"]!!.jsonPrimitive.content
                asked += model
                if (model == "first") return MockResponse().setResponseCode(400).setBody("""{"error":{"message":"no chat"}}""")
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody(words)
            }
        }
        val got = runBlocking { ModelProbe.first(Rh(ModelServer("x", s.url("/").toString(), key = "k")), list()) }
        assertEquals("second", got)
        assertEquals(listOf("first", "second"), asked)
        val request = Json.parseToJsonElement(bodies.first()).jsonObject
        val content = request["messages"]!!.jsonArray.first().jsonObject["content"]!!.jsonPrimitive.content
        assertEquals("OK", content)
    }

    @Test fun noAnswerKeepsNoModel() = MockWebServer().use { s ->
        s.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(400).setBody("{}")
        }
        assertNull(runBlocking { ModelProbe.first(Rh(ModelServer("x", s.url("/").toString(), key = "k")), list()) })
        assertEquals(2, s.requestCount)
        repeat(2) { s.takeRequest() }
    }
}
