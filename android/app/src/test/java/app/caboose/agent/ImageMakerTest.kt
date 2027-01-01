package app.caboose.agent

import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.JobPick
import app.caboose.data.Settings
import app.caboose.data.one
import app.caboose.net.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import app.caboose.MockWebServer
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.Collections

/** The whole way from a request to a picture, against a local server. */
class ImageMakerTest {
    @get:Rule val tmp = TemporaryFolder()
    private val srv = MockWebServer()
    private val seen = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
    private val seenHeaders = Collections.synchronizedList(mutableListOf<Pair<String, Map<String, String?>>>())
    private var change = 0.9
    private var edits = 404
    /** What the model that is named for changes answers, 0 for the same as the others. */
    private var refuses = 0
    private var reply = "a cat with a red hat"
    private val image = """{"data":[{"b64_json":"AQI="}]}"""
    private val flux = RhModel("flux", "image_generation", "flux", false, seed = true)
    private val small = RhModel("fast", "text", "fast", false, vision = true)
    private val models = listOf(flux, small, RhModel("decision", "text", "decision", false, decision = true))

    @Before fun start() {
        Decide.memory = Decide.InMemory(); Catalog.models = models
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val what = "${request.method} ${request.path}"
                seen += what to request.body.readString(Charsets.ISO_8859_1)
                seenHeaders += what to mapOf(
                    "Cache-Control" to request.getHeader("Cache-Control"),
                    "Pragma" to request.getHeader("Pragma"),
                    "DNT" to request.getHeader("DNT"),
                    "Sec-GPC" to request.getHeader("Sec-GPC"),
                    PrivacyHeaders.ROUNDHOUSE_EPHEMERAL to request.getHeader(PrivacyHeaders.ROUNDHOUSE_EPHEMERAL),
                )
                return when (what) {
                    "POST /v1/systemone" -> MockResponse().setBody("""{"answers":{"answer":{"type":"noul","noul":$change}}}""")
                    "POST /v1/chat/completions" -> MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(reply)}}}]}\n\ndata: [DONE]\n\n")
                    "POST /v1/images/generations" -> MockResponse().setBody(image)
                    "POST /v1/images/edits" -> if (refuses != 0 && "\r\n\r\nimage-edit\r\n" in seen.last().second) MockResponse().setResponseCode(refuses) else if (edits == 200) MockResponse().setBody(image) else MockResponse().setResponseCode(edits)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        srv.start()
    }
    @After fun stop() { srv.shutdown(); Decide.memory = Decide.InMemory(); Catalog.models = emptyList() }

    private fun maker(m: List<RhModel> = models) = ImageMaker(one(url = srv.url("/").toString(), key = "k", chatModel = "fast").choose(ModelJob.Images, "flux"), m, random = { 555 }, note = { notes += it to seen.count { r -> r.first.endsWith("/chat/completions") || r.first.endsWith("/generations") } })
    /** What was said, and how many answers and pictures had been asked for by then. */
    private val notes = mutableListOf<Pair<String, Int>>()
    private fun file() = tmp.newFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }.path
    private fun cat() = Source(4, null, file(), "a cat with a blue hat", 42, "flux")
    private fun run(a: ImageAsk, m: List<RhModel> = models) = runBlocking { maker(m).let { it.one(it.plan(a, "fast"), "fast") } }
    private fun sent(path: String) = seen.filter { it.first == "POST $path" }.map { it.second }
    private fun drawn() = Json.parseToJsonElement(sent("/v1/images/generations").single()).jsonObject

    @Test fun aChangeIsTheWholeNewPromptWithTheSameSeed() {
        val d = run(ImageAsk("make the hat red", source = cat()))
        assertEquals("a cat with a red hat", drawn()["prompt"]!!.jsonPrimitive.content); assertEquals(42L, drawn()["seed"]!!.jsonPrimitive.long)
        assertEquals("a cat with a red hat", d.prompt); assertEquals(Made(42, Made.REDRAWN, 4, null, "make the hat red"), d.made)
        assertTrue(sent("/v1/chat/completions").single().contains("a cat with a blue hat"))
    }
    @Test fun theModelThatRewritesSeesThePicture() {
        run(ImageAsk("make the hat red", source = cat())); assertTrue(sent("/v1/chat/completions").single().contains("base64,AQID"))
    }
    @Test fun withoutAModelThatSeesThePromptAloneIsRewritten() {
        val blind = models.map { if (it.id == "fast") it.copy(vision = false) else it }; Catalog.models = blind
        run(ImageAsk("make the hat red", source = cat()), blind)
        assertFalse(sent("/v1/chat/completions").single().contains("base64")); assertEquals("a cat with a red hat", drawn()["prompt"]!!.jsonPrimitive.content)
    }
    @Test fun aPictureThatIsGoneIsStillChangedFromItsPrompt() {
        run(ImageAsk("make the hat red", source = cat().copy(path = "/gone.png"))); assertEquals("a cat with a red hat", drawn()["prompt"]!!.jsonPrimitive.content)
    }
    @Test fun aNewPictureIsDrawnFromItsOwnWords() {
        change = 0.1; val d = run(ImageAsk("a lighthouse", source = cat()))
        assertEquals("a lighthouse", drawn()["prompt"]!!.jsonPrimitive.content); assertEquals(Made(555), d.made); assertTrue(sent("/v1/chat/completions").isEmpty())
    }
    @Test fun anUnsureAnswerIsAChangeThatOffersANewPicture() { change = 0.4; val d = run(ImageAsk("a dog", source = cat())); assertTrue(d.made.unsure); assertEquals(Made.REDRAWN, d.made.how) }
    @Test fun aPickedImageIsChangedWithoutAsking() { change = 0.0; val d = run(ImageAsk("a dog", source = cat(), sure = true)); assertEquals(Made.REDRAWN, d.made.how); assertFalse(d.made.unsure); assertTrue(sent("/v1/systemone").isEmpty()) }
    @Test fun withoutARewriteTheChangeIsStillDrawn() { reply = ""; run(ImageAsk("make the hat red", source = cat())); assertEquals("a cat with a blue hat. make the hat red", drawn()["prompt"]!!.jsonPrimitive.content) }

    @Test fun aServerThatCanEditGetsThePicture() {
        edits = 200; val d = run(ImageAsk("make the hat red", source = cat()), listOf(flux.copy(vision = true)) + models.drop(1))
        assertEquals(Made.EDITED, d.made.how); assertEquals(1, sent("/v1/images/edits").size); assertTrue(sent("/v1/images/generations").isEmpty())
        assertTrue(sent("/v1/images/edits").single().contains("make the hat red")); assertEquals("the full text is kept for the next change", "a cat with a red hat", d.prompt)
    }
    @Test fun eachStepGoesToTheServerWithThatJob() {
        fun at(id: String) = ModelServer(id, srv.url("/$id").toString(), id)
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += "${request.method} ${request.path}" to request.body.readString(Charsets.ISO_8859_1)
                return when (request.path) {
                    "/talk/own/chat" -> MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":\"yes\"}}]}\n\ndata: [DONE]\n\n")
                    "/draw/v1/images/generations" -> MockResponse().setBody(image)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        val s = Settings(servers = listOf(at("talk").at(ModelJob.Chat, "/own/chat"), at("draw").editsAt("/own/edits"), at("judge")),
            jobs = mapOf(ModelJob.Chat to JobPick("talk", "fast"), ModelJob.Images to JobPick("draw", "flux"), ModelJob.Decisions to JobPick("judge", "d")))
        Catalog.chat.value = "talk"; Catalog.put("talk", SavedList(listOf(small)), keep = false); Catalog.put("draw", SavedList(listOf(flux), roundhouse = false), keep = false)
        try { runBlocking { ImageMaker(s).let { it.one(it.plan(ImageAsk("make the hat red", source = cat()), "fast"), "fast") } } }
        finally { Catalog.chat.value = ModelServer.FIRST; Catalog.forget("talk"); Catalog.forget("draw") }
        assertEquals(listOf("/judge/v1/systemone", "/talk/own/chat", "/draw/own/edits", "/talk/own/chat", "/draw/v1/images/generations"), seen.map { it.first.removePrefix("POST ") }.filter { it.startsWith("/") && !it.startsWith("GET") })
    }
    @Test fun anotherModelEditsWhenTheOneThatDrewItCannot() {
        val m = runBlocking { maker(models + RhModel("inpaint", "image_generation", "inpaint", false, vision = true)).editor("flux") }
        assertEquals("inpaint", m!!.id)
    }
    /** The one chosen to draw takes pictures too, but gave a photo back as it was. */
    @Test fun theModelThatTheServerNamesForChangesComesFirst() {
        edits = 200
        val all = listOf(flux.copy(vision = true), RhModel("a-inpaint", "image_generation", "a", false, vision = true), RhModel("image-edit", "image_generation", "Image-edit", true, vision = true)) + models.drop(1)
        val photo = run(ImageAsk("riding on an aeroplane", source = Source(3, null, file()), sure = true), all); val own = run(ImageAsk("make the hat red", source = cat()), all)
        assertEquals(listOf("image-edit", "image-edit"), listOf(photo.model, own.model))
        assertTrue(sent("/v1/images/edits").let { l -> l.size == 2 && l.all { "\r\n\r\nimage-edit\r\n" in it } })
        // Words alone still go to the chosen one, and a name without image input says nothing.
        assertEquals("flux", run(ImageAsk("a fox"), all).model)
        assertEquals("flux", runBlocking { maker(all.map { if (it.id == "image-edit") it.copy(vision = false) else it }).editor("flux") }!!.id)
    }
    /** It is listed and cannot after all, so the model that did it before still does. Only a missing one is remembered. */
    @Test fun whenTheNamedModelFailsTheChosenOneChangesThePicture() {
        val all = listOf(flux.copy(vision = true), RhModel("image-edit", "image_generation", "Image-edit", true, vision = true)) + models.drop(1)
        for ((code, asked) in listOf(400 to 2, 500 to 2, 503 to 2, 404 to 2, 404 to 1)) {
            seen.clear(); notes.clear(); edits = 200; refuses = code
            val d = run(ImageAsk("riding on an aeroplane", source = Source(3, null, file()), sure = true), all)
            assertEquals("$code", listOf("flux", Made.EDITED, asked), listOf(d.model, d.made.how, sent("/v1/images/edits").size)); assertTrue(notes.isEmpty())
        }
        // One that image-edit changed before goes to the chosen model too, not to the first in the list.
        Decide.memory = Decide.InMemory(); refuses = 500
        assertEquals("flux", run(ImageAsk("make the hat red", source = cat().copy(model = "image-edit")), listOf(RhModel("a-inpaint", "image_generation", "a", false, vision = true)) + all).model)
        // The words are drawn by the chosen one when no model can.
        edits = 404; refuses = 404; val none = run(ImageAsk("make the hat red", source = cat().copy(model = "image-edit")), all)
        assertEquals(listOf("flux", Made.REDRAWN), listOf(none.model, none.made.how))
    }
    @Test fun aLimitOrAnOnlyEditorThatFailsIsSaidAndNothingIsDrawn() {
        edits = 200; val all = listOf(flux.copy(vision = true), RhModel("image-edit", "image_generation", "Image-edit", true, vision = true)) + models.drop(1)
        fun fails(code: Int, m: List<RhModel>) { refuses = code; assertEquals(code, assertThrows(RhException::class.java) { run(ImageAsk("make the hat red", source = cat()), m) }.code) }
        fails(429, all); fails(401, all); fails(500, all.map { if (it.id == "flux") flux else it })
        assertEquals(3, sent("/v1/images/edits").size); assertTrue(sent("/v1/images/generations").isEmpty())
    }
    @Test fun anEditTurnedDownIsDrawnAgainInstead() {
        val d = run(ImageAsk("make the hat red", source = cat()), listOf(flux.copy(vision = true)) + models.drop(1))
        assertEquals(1, sent("/v1/images/edits").size); assertEquals(Made.REDRAWN, d.made.how); assertEquals("a cat with a red hat", drawn()["prompt"]!!.jsonPrimitive.content); assertEquals(42L, drawn()["seed"]!!.jsonPrimitive.long)
    }
    @Test fun aRoundhouseThatListsNoEditorIsNotSentThePhoto() {
        edits = 400; val d = run(ImageAsk("as a watercolour", source = Source(3, null, file()), sure = true))
        assertEquals(Made.DESCRIBED, d.made.how); assertTrue(sent("/v1/images/edits").isEmpty()); assertEquals(listOf(ImageChange.NO_PHOTO_EDITS to 0), notes)
    }
    @Test fun aPhotoIsDescribedWhereNothingCanEdit() {
        Catalog.put(Catalog.chat.value, SavedList(models, roundhouse = false), keep = false)
        reply = "a watercolour of a man"; val d = run(ImageAsk("as a watercolour", source = Source(3, null, file()), sure = true))
        assertTrue(sent("/v1/chat/completions").single().contains("data:image/jpeg;base64,AQID")); assertEquals("a watercolour of a man", drawn()["prompt"]!!.jsonPrimitive.content)
        assertEquals(Made(555, Made.DESCRIBED, 3, null, "as a watercolour", photo = true), d.made)
        assertEquals("said before anything is made", listOf(ImageChange.NO_PHOTO_EDITS to 0), notes)
        assertFalse("the probe holds no picture", sent("/v1/images/edits").single().contains("filename"))
    }
    @Test fun aPhotoNobodyCouldDescribeIsAFaultAndNotADrawing() { reply = " "; assertThrows(RhException::class.java) { run(ImageAsk("as a watercolour", source = Source(3, null, file()), sure = true)) }; assertTrue(sent("/v1/images/generations").isEmpty()) }
    @Test fun aPhotoIsEditedWhereTheServerCan() { edits = 200; val d = run(ImageAsk("as a watercolour", source = Source(3, null, file()), sure = true), listOf(flux.copy(vision = true)) + models.drop(1)); assertEquals(Made.EDITED, d.made.how); assertTrue(d.made.photo); assertTrue(notes.isEmpty()) }
    @Test fun aPhotoWhoseEditIsTurnedDownSaysSoBeforeItIsDescribed() {
        val d = run(ImageAsk("as a watercolour", source = Source(3, null, file()), sure = true), listOf(flux.copy(vision = true)) + models.drop(1))
        assertEquals(Made.DESCRIBED, d.made.how); assertEquals(listOf(ImageChange.NO_PHOTO_EDITS to 0), notes)
    }
    @Test fun aPhotoNoModelCanSeeIsDrawnFromTheWordsAndSaysSo() {
        val blind = models.map { if (it.id == "fast") it.copy(vision = false) else it }; Catalog.models = blind
        val d = run(ImageAsk("a watercolour", source = Source(3, null, file()), sure = true), blind)
        assertEquals("a watercolour", drawn()["prompt"]!!.jsonPrimitive.content); assertEquals(listOf(ImageChange.WORDS_ONLY to 0), notes); assertEquals(ImageChange.WORDS_ONLY, ImageChange.note(d.made))
    }
    @Test fun aFrameOfLiveIsDrawnFromTheWordsOfTheChatModelAndSaysSo() {
        val all = listOf(said(5, app.caboose.vision.Look.stored("draw me as a cartoon", true)))
        val d = run(meant(all, "a cartoon of a man")); assertEquals("a cartoon of a man", drawn()["prompt"]!!.jsonPrimitive.content)
        assertEquals(Made.DESCRIBED, d.made.how); assertFalse(d.made.photo); assertEquals(listOf(ImageChange.NO_PHOTO_EDITS to 0), notes)
        assertFalse("the marker is not the user's", sent("/v1/systemone").single().contains("Looked at"))
        change = 0.4; assertFalse("only a clear answer counts", meant(all, "a cat").frame)
    }

    private fun said(id: Long, text: String, photo: String? = null) = Message(id, "c", "user", text, id, if (photo != null) "image" else "text", photo)
    private val chat = listOf(Message(4, "c", "assistant", "a cat", 4, "image", "/cat.png", model = "flux", made = ImageChange.encode(Made(42))))
    private fun meant(all: List<Message>, prompt: String) = runBlocking { maker().meant(all, prompt)!! }
    @Test fun theDrawToolMeansTheNewestImage() {
        val a = meant(chat + said(5, "make its hat red"), "red hat"); assertEquals(ImageAsk("red hat", source = Source(4, null, "/cat.png", "a cat", 42, "flux"), said = "make its hat red"), a); assertTrue(sent("/v1/systemone").isEmpty())
        run(a); assertTrue("the user is judged by their own words", sent("/v1/systemone").single().contains("make its hat red"))
        assertNull(meant(listOf(said(1, "draw a cat")), "a cat").source)
    }
    @Test fun theDrawToolMeansThePhotoJustSentWhenItIsAboutThat() {
        val all = chat + said(5, "draw me as a cartoon", "/me.jpg")
        assertEquals(ImageAsk("draw me as a cartoon", source = Source(5, null, "/me.jpg"), sure = true), meant(all, "a man")); change = 0.1; assertEquals(4L, meant(all, "a man").source!!.message)
        assertEquals(4L, meant(all + said(6, "thanks"), "a man").source!!.message)
        change = 0.4; assertNull("when in doubt the photo is not changed", runBlocking { maker().meant(all, "a man") })
    }
    @Test fun aPhotoFromBeforeIsChangedWhenThePersonAsksForThat() {
        val all = chat + said(5, "What is this?", "/bike.jpg") + Message(6, "c", "assistant", "A bicycle by a door.", 6) + said(7, "Nimm das Fahrrad raus")
        change = 0.4; assertEquals(4L, meant(all, "Remove the bicycle").source!!.message)
        change = 0.9; assertEquals(ImageAsk("Nimm das Fahrrad raus", source = Source(5, null, "/bike.jpg"), sure = true), meant(all, "Remove the bicycle"))
        val sent = sent("/v1/systemone").last(); assertTrue("what the model asks for and the answer to the photo both tell", "Remove the bicycle" in sent && "A bicycle by a door." in sent)
        val newer = all + Message(8, "c", "assistant", "a cat", 8, "image", "/new.png", model = "flux")
        assertEquals("a picture that was made after it is newer", 8L, meant(newer + said(9, "make it red"), "red").source!!.message)
    }
    @Test fun aPoolThatMayNotSeeGivesWayToTheVisionModel() {
        Catalog.models = models + RhModel("auto", "text", "auto", true, pool = true) + RhModel("vision", "text", "vision", true, vision = true, pool = true)
        runBlocking { maker(Catalog.models).let { it.plan(ImageAsk("x", source = Source(3, null, file()), sure = true), "auto") } }
        assertTrue(sent("/v1/chat/completions").single().contains("\"model\":\"vision\""))
    }
    @Test fun anEditWhoseSourceIsGoneIsNeverDrawnAsOne() {
        assertEquals(NoEdits.GONE, assertThrows(NoEdits::class.java) { runBlocking { maker().bytes(Redraw("p", "flux", 2, Made(how = Made.EDITED, from = 9)), null) } }.message)
        assertTrue(sent("/v1/images/generations").isEmpty())
    }
    @Test fun onlyTheFirstOfSeveralKeepsTheSeed() {
        var n = 0L; val k = ImageMaker(one(url = "http://x", key = "").choose(ModelJob.Images, "flux"), models, random = { ++n })
        assertEquals(listOf(42L, 1L, 2L), k.seeds(Redraw("p", "flux", 3, Made(42)))); assertEquals(listOf(3L), k.seeds(Redraw("p", "flux", 1)))
        assertEquals(listOf(null, null), ImageMaker(one(url = "http://x"), listOf(flux.copy(seed = false))).seeds(Redraw("p", "flux", 2, Made(42))))
    }

    @Test fun ephemeralMakerSendsPrivacyHeadersAndRejectsInvalidProxy() {
        val expected = mapOf(
            "Cache-Control" to "no-store",
            "Pragma" to "no-cache",
            "DNT" to "1",
            "Sec-GPC" to "1",
            PrivacyHeaders.ROUNDHOUSE_EPHEMERAL to "1",
        )
        val settings = one(url = srv.url("/").toString(), key = "k", chatModel = "fast").choose(ModelJob.Images, "flux")
        val drawMaker = ImageMaker(settings, models, ephemeral = true, random = { 555 })
        runBlocking { drawMaker.one(drawMaker.plan(ImageAsk("a cat"), "fast"), "fast") }
        assertEquals(expected, seenHeaders.single { it.first == "POST /v1/images/generations" }.second)

        seenHeaders.clear()
        edits = 200
        val editModels = listOf(flux.copy(vision = true)) + models.drop(1)
        val editMaker = ImageMaker(settings, editModels, ephemeral = true, random = { 555 })
        runBlocking { editMaker.one(editMaker.plan(ImageAsk("make the hat red", source = cat(), sure = true), "fast"), "fast") }
        assertEquals(expected, seenHeaders.single { it.first == "POST /v1/chat/completions" }.second)
        assertEquals(expected, seenHeaders.single { it.first == "POST /v1/images/edits" }.second)

        seen.clear()
        val badProxy = ImageMaker(settings, models, ephemeral = true, proxyUrl = "ftp://bad", random = { 555 })
        assertThrows(RhException::class.java) {
            runBlocking { badProxy.one(badProxy.plan(ImageAsk("a cat"), "fast"), "fast") }
        }
        assertTrue(seen.isEmpty())
    }
}
