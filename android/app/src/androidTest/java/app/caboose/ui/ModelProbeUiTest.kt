package app.caboose.ui

import android.app.Application
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import app.caboose.data.ModelServer
import app.caboose.net.Rh
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A names-only server is tried with one word per model and the green card says which one chats. */
class ModelProbeUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun namesOnlyServerSaysWhichModelChats() {
        var order = emptyList<String>()
        MockWebServer().use { s ->
            s.dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse {
                    if (request.method == "GET") return okJson("""{"data":[{"id":"a"},{"id":"b"}]}""")
                    return if (request.body.readUtf8().contains("\"model\":\"a\"")) MockResponse400() else MockResponseWords("OK")
                }
            }
            runBlocking {
                val f = ServerForm(null); f.url = s.url("/").toString()
                f.check(app.caboose.data.Prefs.get(ctx).value, null)
                val run = ModelProbe.first(Rh(ModelServer("", f.at, key = "")), ModelProbe.candidates(f.list!!), onTry = { m, _, _ -> order = order + m })
                assertEquals(listOf("a", "b"), order)
                assertEquals("b", run.kept)
                f.chat = run.kept.orEmpty()
                val card = serverCard(f)!!
                assertEquals("Connected, 2 models", card.title)
                assertEquals("Chats now use b.", card.body)
                page.setContent { CabooseTheme("light") { CheckCard(card) } }
                page.waitUntil(5_000) { page.onAllNodesWithText("Chats now use b.").fetchSemanticsNodes().isNotEmpty() }
                page.onNodeWithText("Chats now use b.").assertExists()
            }
        }
    }

    private fun okJson(body: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "application/json").setBody(body)
    private fun MockResponse400() = MockResponse().setResponseCode(400).setBody("""{"error":{"message":"no chat"}}""")
    private fun MockResponseWords(text: String) = MockResponse().setResponseCode(200).setHeader("Content-Type", "text/event-stream")
        .setBody("data: {\"choices\":[{\"delta\":{\"content\":\"$text\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
}
