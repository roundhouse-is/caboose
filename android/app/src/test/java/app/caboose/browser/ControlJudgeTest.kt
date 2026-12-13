package app.caboose.browser

import app.caboose.data.one
import app.caboose.net.Decide
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import app.caboose.MockWebServer
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class ControlJudgeTest {
    private val srv = MockWebServer()
    private var odds = mapOf("plain" to 0.1, "send" to 0.8, "post" to 0.1)
    private var code = 200
    private val bodies = mutableListOf<String>()
    private val judge = ControlJudge { c -> ControlJudge.ask(one(url = srv.url("/").toString(), key = "k"), "d", c) }

    @Before fun start() {
        Decide.memory = Decide.InMemory()
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when ("${request.method} ${request.path}") {
                "POST /v1/systemone" -> { bodies += request.body.readUtf8()
                    MockResponse().setResponseCode(code).setBody("""{"answers":{"answer":{"type":"choice","choice":"x","probabilities":${JsonObject(odds.mapValues { JsonPrimitive(it.value) })}}}}""") }
                else -> MockResponse().setResponseCode(404)
            }
        }
        srv.start()
    }
    @After fun stop() { srv.shutdown(); Decide.memory = Decide.InMemory() }

    private val senden = Control("Chat", "Anna", "button", "Senden", "Nachricht")
    private fun act(c: Control = senden, listed: Act? = null, link: Boolean = false) = runBlocking { judge.act(c, listed, link) }

    @Test fun aSendButtonInGermanIsASend() {
        assertNull(BrowserPolicy.classify(El(0, "button", text = "Senden")))
        assertEquals(Act.Send, act())
        val b = Json.parseToJsonElement(bodies.single()).jsonObject
        val q = b["questions"]!!.jsonObject[Decide.ONE]!!.jsonObject
        assertEquals("choice", q["type"]!!.jsonPrimitive.content); assertEquals(6, q["criteria"]!!.jsonObject.size)
        assertEquals("Senden", b["state"]!!.jsonObject["control"]!!.jsonObject["label"]!!.jsonPrimitive.content)
    }

    @Test fun aPlainControlIsFreeAndAskedAboutOnce() {
        odds = mapOf("plain" to 0.9, "send" to 0.1)
        assertNull(act(senden.copy(label = "Zurück", near = "Seite 2"))); assertNull(act(senden.copy(label = "Zurück", near = "Seite 3")))
        assertEquals(1, bodies.size)
        act(senden.copy(label = "Zurück", near = "Alles löschen?")); assertEquals(2, bodies.size)
    }

    @Test fun anUnsureModelAsks() {
        odds = mapOf("plain" to 0.4, "send" to 0.3, "buy" to 0.3); assertEquals(Act.Unsure, act())
        odds = mapOf("plain" to 0.3, "send" to 0.4, "buy" to 0.3); assertEquals(Act.Send, act(senden.copy(label = "x")))
    }

    @Test fun anIconWithoutALabelNextToTypedTextAlwaysAsks() {
        odds = mapOf("plain" to 0.9, "send" to 0.1)
        assertEquals(Act.Unsure, act(senden.copy(label = "", typed = true))); assertNull(act(senden.copy(label = "")))
    }

    @Test fun withoutAnAnswerTheListsDecideAndTheRestAsks() {
        code = 500
        assertEquals(Act.Unsure, act()); assertEquals(Act.Buy, act(listed = Act.Buy)); assertNull(act(link = true))
        code = 200; assertEquals("a failure is not remembered", Act.Send, act())
    }

    @Test fun aServerWithoutTheApiAsksTheUser() {
        code = 404
        assertEquals(Act.Unsure, act()); assertEquals(Act.Send, act(listed = Act.Send)); assertEquals(Act.Unsure, act(senden.copy(label = "Weiter")))
        assertEquals(1, bodies.size)
    }

    private fun page(e: El, raw: String) = PageControl.control(e, "shop.example", "Kasse", raw)
    private val raw = JsonPrimitive("""{"near":"Summe 9 EUR","hint":"icon-send","typed":true}""").toString()

    @Test fun aPageElementBecomesAControl() {
        assertEquals(Control("shop.example", "Kasse", "button", "Jetzt kaufen", "Summe 9 EUR", true), page(El(1, "button", text = "Jetzt kaufen"), raw))
        assertEquals("icon-send", page(El(1, "button", name = "b1"), raw).label)
        assertEquals("b1", page(El(1, "button", name = "b1"), "null").label)
        assertEquals("link", page(El(1, "a", text = "Mehr"), raw).kind)
    }

    @Test fun fieldsAreFreeAndLinksStayFreeWithoutAModel() = runBlocking {
        code = 500
        suspend fun on(e: El) = PageControl.act(judge, e, "shop.example", "Kasse") { raw }
        assertNull(on(El(1, "input", "checkbox"))); assertEquals(0, bodies.size)
        assertNull(on(El(1, "a", text = "Mehr lesen", href = "https://shop.example/x")))
        assertEquals(Act.Unsure, on(El(1, "a", text = "Mehr lesen", href = "https://shop.example/#")))
        assertEquals(Act.Unsure, on(El(1, "button", text = "Weiter")))
        assertEquals(Act.Delete, on(El(1, "a", text = "Delete this", href = "https://shop.example/d")))
    }
}
