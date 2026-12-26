package app.caboose.eval

import android.Manifest
import android.app.Application
import android.location.LocationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.place.Fix
import app.caboose.place.Spot
import app.caboose.place.TownNow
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
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.util.Collections

/** The end of a message with all that can stand in it: the time, the town, a person and Your health. What was sent before stays byte for byte, or the server reads the whole chat again. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class TailMeetTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val server = MockWebServer()
    private val asked = Collections.synchronizedList(mutableListOf<JsonObject>())
    private val was = TownNow.look to TownNow.fix
    private val towns = ArrayDeque(listOf("Selvhaven", "Kornmark", "Tindvik"))
    private lateinit var entry: EvalEntry

    @Before fun up() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                if (request.path != "/v1/chat/completions") return MockResponse().setResponseCode(404)
                asked += Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Fine.\"},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
            }
        }
        server.start(); entry = EvalEntry()
        shadowOf(app).grantPermissions(Manifest.permission.ACCESS_COARSE_LOCATION)
        shadowOf(app.getSystemService(LocationManager::class.java)).setLocationEnabled(true)
        // The phone moves far with every message.
        var lat = 10.0
        TownNow.forget(); TownNow.fix = { lat += 5; Fix(Spot(lat, 6.15), 40f, 60_000L) }; TownNow.look = { _, _ -> TownNow.Town(towns.removeFirst(), "Norway") }
    }
    @After fun down() { TownNow.look = was.first; TownNow.fix = was.second; TownNow.forget(); entry.close(); server.shutdown() }

    @Test fun `a move of the phone changes only the end of the newest message`() {
        val says = listOf("I love it here.", "What is Nele allergic to?", "Which medicines do I take?")
        entry.answer(buildJsonObject {
            put("task", "tail"); put("kind", "chat"); put("server", server.url("/").toString().trimEnd('/')); put("models", """{"data":[{"id":"chat","context_length":200000}]}""")
            put("setup", Json.parseToJsonElement("""{"folders":[{"name":"Your people","kind":"people","entries":[{"kind":"person","words":"Nele","value":"Nele","ref":"n"},{"kind":"note","words":"allergic to nuts","value":"allergic to nuts","about":"n"}]},
                {"name":"Your health","kind":"health","entries":[{"kind":"medicine","words":"5 mg","value":"Ramipril"}]}]}"""))
            putJsonObject("input") { putJsonArray("say") { says.forEach { add(it) } } }
        }).let { assertTrue("$it", "turns" in it) }
        val turns = asked.filter { "tools" in it }.map { it["messages"]!!.jsonArray }.filter { m -> m.last().toString().let { l -> says.any { it in l } } }
        assertEquals(3, turns.size)
        assertEquals(listOf("Selvhaven", "Kornmark", "Tindvik"), turns.map { m -> Regex("in or near (\\w+), Norway").find(m.last().toString())!!.groupValues[1] })
        for ((a, b) in turns.zipWithNext()) assertEquals(a.toString(), JsonArray(b.take(a.size)).toString())
        assertEquals("the tools stay too", 1, asked.filter { "tools" in it }.map { it["tools"].toString() }.toSet().size)
        assertTrue("the start knows no town", turns.none { m -> listOf("Selvhaven", "Kornmark", "Tindvik").any { it in m.first().toString() } })
    }
}
