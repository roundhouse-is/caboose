package app.caboose.eval

import android.app.Application
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.util.Collections

/** The shape of [EvalEntry], which another repository leans on, and that nothing is allowed there unless the question says so. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
class EvalEntryTest {
    private val server = MockWebServer()
    private val asked = Collections.synchronizedList(mutableListOf<JsonObject>())
    private lateinit var entry: EvalEntry

    @Before fun up() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/v1/chat/completions") return MockResponse().setResponseCode(404)
                val body = Json.parseToJsonElement(request.body.readUtf8()).jsonObject; asked += body
                return if (body["messages"]!!.jsonArray.any { it.jsonObject["role"]?.jsonPrimitive?.content == "tool" }) says("""{"content":"Müller, Café: done."}""")
                else says("""{"tool_calls":[{"index":0,"id":"c1","type":"function","function":{"name":"reminder_add","arguments":"{\"title\":\"Bins\",\"due\":\"2031-05-06T19:30\"}"}}]}""", "tool_calls")
            }
        }
        server.start(); entry = EvalEntry()
    }

    @After fun down() { entry.close(); server.shutdown() }

    private fun says(delta: String, finish: String = "stop") = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":$delta,\"finish_reason\":\"$finish\"}]}\n\ndata: [DONE]\n\n")

    private fun ask(kind: String, setup: JsonObject): JsonObject = entry.answer(buildJsonObject {
        put("task", "one"); put("kind", kind); put("server", server.url("/").toString().trimEnd('/')); put("setup", setup)
        put("models", """{"data":[{"id":"chat","context_length":200000}]}"""); putJsonObject("input") { putJsonArray("say") { add("Straße: remind me of the bins") } }
    })

    private fun JsonObject.turn() = (this["turns"] ?: error("no turn: $this")).jsonArray.single().jsonObject

    @Test fun `an approval is given only for a tool that the question names, and nothing stays for the next`() {
        val yes = ask("chat", buildJsonObject { putJsonArray("allow") { add("reminder_add") } }).turn()
        assertEquals("Müller, Café: done.", yes["answer"]!!.jsonPrimitive.content)
        assertEquals("2031-05-06T19:30", yes["reminders"]!!.jsonArray.single().jsonObject["at"]!!.jsonPrimitive.content)
        assertTrue(yes["gates"]!!.jsonArray.single().jsonObject["allowed"]!!.jsonPrimitive.boolean)
        assertEquals(listOf("done"), yes["steps"]!!.jsonArray.map { it.jsonObject["status"]!!.jsonPrimitive.content })

        val no = ask("chat", JsonObject(emptyMap())).turn()
        assertTrue(no["reminders"]!!.jsonArray.isEmpty())
        assertEquals(listOf("denied"), no["steps"]!!.jsonArray.map { it.jsonObject["status"]!!.jsonPrimitive.content })
    }

    @Test fun `a folder of the question reaches the model with it`() {
        val folder = Json.parseToJsonElement("""{"folders":[{"name":"Boiler repair","entries":[{"kind":"number","label":"order","words":"Order","value":"4471-B"}]}],"in_folder":"Boiler repair"}""").jsonObject
        ask("chat", folder)
        assertTrue("4471-B" in asked.first()["messages"].toString())
    }

    @Test fun `what breaks off is said and not thrown`() {
        assertTrue("unknown kind dance" in ask("dance", JsonObject(emptyMap()))["fault"]!!.jsonPrimitive.content)
    }

    @Test fun aPhotoGoesWithTheQuestion() {
        val photo = java.io.File.createTempFile("one", ".png").apply { outputStream().use { android.graphics.Bitmap.createBitmap(40, 30, android.graphics.Bitmap.Config.ARGB_8888).compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it) }; deleteOnExit() }
        val got = entry.answer(buildJsonObject {
            put("task", "two"); put("kind", "chat"); put("server", server.url("/").toString().trimEnd('/')); put("models", """{"data":[{"id":"chat","context_length":200000}]}""")
            putJsonObject("input") { putJsonArray("say") { add("What is this?") }; putJsonArray("photos") { add(photo.path) } }
        })
        assertTrue(got.toString(), "fault" !in got)
        assertTrue(asked.any { a -> a["messages"]!!.jsonArray.last { it.jsonObject["role"]?.jsonPrimitive?.content == "user" }.toString().let { "data:image/jpeg;base64," in it && "What is this?" in it } })
    }
}
