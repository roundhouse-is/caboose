package app.caboose.agent

import app.caboose.MockWebServer
import app.caboose.data.*
import app.caboose.net.*
import app.caboose.ui.ServerLogic
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import java.util.Collections

/** Some image models only change a picture. The case is shared with the iPhone app. */
class DrawsFromWordsTest {
    private val file = Json.parseToJsonElement(javaClass.getResource("/servers/openrouter/pictures.json")!!.readText()).jsonObject
    private val listed = file["list"].toString(); private val pictures = file["pictures"].toString()
    private fun JsonObject.ids(k: String) = getValue(k).jsonArray.map { it.jsonPrimitive.content }
    private fun JsonObject.said(k: String) = getValue(k).jsonPrimitive.content
    private val images = ModelJob.Images
    private val edit = "krea/k3-edit"; private val words = "krea/krea-2-large"; private val other = "recraft/recraft-v2"

    private val srv = MockWebServer()
    private val asked = Collections.synchronizedList(mutableListOf<String>())
    /** The models that were sent something to draw. */
    private val drew = Collections.synchronizedList(mutableListOf<String>())
    private var second = MockResponse().setBody(pictures)
    private var refuses = setOf(edit)
    @Before fun start() {
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path!!.removePrefix("/openrouter"); asked += path
                return when {
                    path.startsWith("/v1/models") -> MockResponse().setBody(listed)
                    path == "/v1/images/models" -> second.clone()
                    path == "/v1/images" -> Json.parseToJsonElement(request.body.readUtf8()).jsonObject.said("model").let { m -> drew += m
                        if (m in refuses) MockResponse().setResponseCode(400).setBody("""{"error":{"message":"No.","code":400}}""") else MockResponse().setBody("""{"data":[{"b64_json":"AQI="}]}""") }
                    path == "/v1/key" -> MockResponse().setBody("""{"data":{"limit":10}}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        srv.start(); ServiceBuild.base = srv.url("/").toString().trimEnd('/'); Decide.memory = Decide.InMemory()
    }
    @After fun stop() { srv.shutdown(); ServiceBuild.base = ""; Decide.memory = Decide.InMemory(); Catalog.lists.value.keys.forEach { Catalog.forget(it) } }

    private val router get() = ModelServer("or", Service.OpenRouter.api, "OpenRouter", "k")
    private fun settings(chosen: String = "") = Settings(servers = listOf(router)).choose(images, chosen, "or")
    private fun list(known: Boolean) = parseList(listed)!!.let { if (known) it.needing(needPicture(pictures)) else it }.copy(url = router.url, roundhouse = false)
    private fun draw(chosen: String = "", r: Redraw? = null): Drawn = runBlocking { ImageMaker(settings(chosen)).let { m -> m.one(r ?: m.plan(ImageAsk("a small red train at dusk"), "chat"), "chat") } }

    @Test fun theSharedCase() {
        val l = list(true); assertEquals(file.ids("draw"), l.forJob(images).map { it.id }); assertEquals(file.ids("draw"), ServerLogic.options(router, l, images))
        assertEquals(file.ids("draw").first(), Jobs.use(settings(), images, mapOf("or" to l))!!.model)
        assertEquals("nothing is hidden while nobody knows", edit, Jobs.use(settings(), images, mapOf("or" to list(false)))!!.model)
        assertEquals(4, ServerLogic.options(router, list(false), images).size)
    }
    @Test fun aChosenModelStaysAndSettingsSayWhatItCannotDo() {
        val lists = mapOf("or" to list(true)); fun use(m: String) = Jobs.use(settings(m), images, lists)!!
        use(edit).let { assertEquals(edit, it.model); assertEquals("", it.gone); assertEquals("krea/k3-edit only changes pictures. To draw from words, choose another image model.", ServerLogic.onlyChanges(images, it, lists)) }
        assertEquals("", ServerLogic.onlyChanges(images, use(other), lists)); assertEquals("", ServerLogic.onlyChanges(images, use(edit), mapOf("or" to list(false))))
        assertEquals(edit, ServerLogic.modelOn(settings(edit), router, list(true), images))
    }

    @Test fun theSecondListIsReadWithTheFirstAndNothingIsHiddenWithoutIt() {
        fun look() = runBlocking { (Rh(router).look() as Checked.Listed).list }
        assertEquals(words, Jobs.usual(images, look()))
        listOf(MockResponse().setResponseCode(500), MockResponse().setBody("<html>"), MockResponse().setBody("""{"data":[]}""")).forEach { second = it; assertEquals(4, look().forJob(images).size) }
    }
    @Test fun whatWasKnownStaysWhenTheSecondListIsMissingOnce() {
        val next = list(false).after(list(true)); assertEquals(words, Jobs.usual(images, next)); assertFalse(next.draws(edit))
        assertTrue("another address", list(false).copy(url = "x").after(list(true)).draws(edit))
    }
    @Test fun aServerWithOnlySuchModelsDoesNotDraw() {
        val l = list(true).let { it.copy(models = it.models.filter { m -> m.needsPicture == true }) }
        assertNull(Jobs.use(settings(), images, mapOf("or" to l))); assertEquals(edit, Jobs.use(settings(edit), images, mapOf("or" to l))!!.model)
    }

    @Test fun aModelThatIsKnownToNeedAPictureIsNotAsked() { Catalog.put("or", list(true)); assertEquals(words, draw().model); assertEquals(listOf(words), drew) }
    @Test fun aRefusalIsLookedUpAndTheNextOneDraws() {
        Catalog.put("or", list(false)); assertEquals(words, draw().model); assertEquals(listOf(edit, words), drew)
        draw(); assertEquals("it is known now", listOf(edit, words, words), drew)
    }
    @Test fun theNextOneIsTheLast() {
        refuses = setOf(edit, words); Catalog.put("or", list(false))
        assertThrows(RhException::class.java) { draw() }; assertEquals(listOf(edit, words), drew)
    }
    @Test fun aRefusalNobodyCanExplainStaysAsItIs() {
        second = MockResponse().setResponseCode(500); Catalog.put("or", list(false))
        assertEquals("No.", assertThrows(RhException::class.java) { draw() }.message); assertEquals(listOf(edit), drew)
    }
    @Test fun aChosenModelIsNotAskedForWhatItCannotDo() {
        val why = "krea/k3-edit only changes pictures. To draw from words, choose another image model in Settings."
        Catalog.put("or", list(true)); assertEquals(why, assertThrows(NeedsPicture::class.java) { draw(edit) }.message); assertEquals(emptyList<String>(), drew)
        assertEquals("a test says so too", why, runBlocking { Rh(router).test(images, edit) }); assertEquals(emptyList<String>(), drew)
        Catalog.forget("or"); Catalog.put("or", list(false)); assertThrows(NeedsPicture::class.java) { draw(edit) }; assertEquals("also when it was not known", listOf(edit), drew)
    }
    @Test fun itStillChangesAPicture() = runBlocking {
        Catalog.put("or", list(true)); assertEquals(edit, ImageMaker(settings()).editor(edit)!!.id)
        assertNotNull(ImageMaker(settings()).editor(null))
    }
    @Test fun whatItChangedIsDrawnAgainByAnother() {
        Catalog.put("or", list(true)); val r = Redraw("a red hat", edit, 1, Made(how = Made.REDRAWN))
        assertEquals(words, draw(r = r).model)
        val m = ImageMaker(settings()); assertEquals(words, m.instead(r)!!.model); assertNull(m.instead(r.copy(model = words))); assertNull(ImageMaker(settings(edit)).instead(r))
        assertEquals("the chosen one", other, ImageMaker(settings(other)).instead(r)!!.model)
    }
}
