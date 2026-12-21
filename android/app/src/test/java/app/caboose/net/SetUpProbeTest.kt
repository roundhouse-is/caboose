package app.caboose.net

import app.caboose.MockWebServer
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test

/** The probe of set up from a link, against a stand-in. SetUpLinkTests runs the same on iPhone. */
class SetUpProbeTest {
    private val srv = MockWebServer().apply {
        dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                if (path.startsWith("/locked")) return MockResponse().setResponseCode(401)
                if (path.startsWith("/page")) return MockResponse().setHeader("Content-Type", "text/html").setBody("<p>Hello</p>")
                val o = Json.parseToJsonElement(request.body.readUtf8()).jsonObject
                val id = o["id"] ?: return MockResponse().setResponseCode(202)
                if (path.startsWith("/newer")) return MockResponse().setResponseCode(400)
                    .setBody("""{"jsonrpc":"2.0","id":$id,"error":{"code":-32022,"message":"Unsupported protocol version","data":{"supported":["2099-01-01"]}}}""")
                val result = when (o["method"]!!.jsonPrimitive.content) {
                    "initialize" -> """{"protocolVersion":"2025-03-26","serverInfo":{"name":"com.korbwerk/shop","title":"Korbwerk","description":"Finds products in many shops."}}"""
                    "tools/list" -> """{"tools":[{"name":"search","inputSchema":{"type":"object"}},{"name":"orders","inputSchema":{"type":"object"}}]}"""
                    else -> "{}"
                }
                return MockResponse().setHeader("Content-Type", "application/json").setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
            }
        }
        start()
    }
    @After fun down() = srv.shutdown()
    /** The client remembers what each address speaks while the app runs, so each look has an address of its own. */
    private fun at(path: String) = srv.url("$path/" + java.util.UUID.randomUUID()).toString()

    @Test fun theProbeReadsWhatTheServiceSaysOfItself() = runBlocking {
        assertEquals(SetUpProbe.Result.Ready("Korbwerk", "Finds products in many shops.", 2), SetUpProbe.probe(at("/mcp")))
    }

    @Test fun onlyNewerVersionsMeansNewerAndA401MeansSignIn() = runBlocking {
        val host = app.caboose.skills.SetUpLink.nameOf("", "", srv.url("/").toString())
        assertEquals(SetUpProbe.Result.Newer(host), SetUpProbe.probe(at("/newer")))
        assertEquals(SetUpProbe.Result.SignIn(host), SetUpProbe.probe(at("/locked")))
        assertEquals(SetUpProbe.Result.None, SetUpProbe.probe(at("/page")))
    }
}
