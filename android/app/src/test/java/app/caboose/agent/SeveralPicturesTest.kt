package app.caboose.agent

import app.caboose.MockWebServer
import app.caboose.data.JobPick
import app.caboose.data.ChatFiles
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.one
import app.caboose.net.*
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.Collections

/** A picture that is changed with others used for it, from the message to the request. */
class SeveralPicturesTest {
    @get:Rule val tmp = TemporaryFolder()
    private val doc = Json.parseToJsonElement(File("src/test/resources/picture-roles.json").readText()).jsonObject
    private fun rows(name: String) = doc[name]!!.jsonArray.map { it.jsonObject }
    private fun JsonObject.int(k: String) = this[k]?.jsonPrimitive?.intOrNull
    private fun JsonObject.yes(k: String) = this[k]!!.jsonPrimitive.boolean

    private val srv = MockWebServer()
    private val seen = Collections.synchronizedList(mutableListOf<Pair<String, String>>())
    /** What the place for changes answers: by the model, and whether it got more than one picture. */
    private var answer: (String, Boolean) -> Int = { _, _ -> 200 }
    private var earlier = 0.9
    private var change = 0.9
    private var decides = 200
    private val flux = RhModel("flux", "image_generation", "flux", false, vision = true)
    private val named = RhModel("image-edit", "image_generation", "Image-edit", true, vision = true)
    private val other = listOf(RhModel("fast", "text", "fast", false, vision = true), RhModel("decision", "text", "decision", false, decision = true))
    private val models = listOf(flux, named) + other

    @Before fun start() {
        Decide.memory = Decide.InMemory(); Catalog.models = models
        srv.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val body = request.body.readString(Charsets.ISO_8859_1); seen += request.path.orEmpty() to body
                return when (request.path) {
                    "/v1/systemone" -> if (decides != 200) MockResponse().setResponseCode(decides) else MockResponse().setBody(if ("criteria" in body) """{"answers":{"answer":{"type":"choice","probabilities":{"earlier":$earlier,"photo":${1 - earlier}}}}}""" else """{"answers":{"answer":{"type":"noul","noul":$change}}}""")
                    "/v1/chat/completions" -> MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"two people, one with red hair\"}}]}\n\ndata: [DONE]\n\n")
                    "/v1/images/edits" -> answer(if ("\r\n\r\nimage-edit\r\n" in body) "image-edit" else "flux", body.split("filename=").size > 2).let { if (it == 200) MockResponse().setBody("""{"data":[{"b64_json":"AQI="}]}""") else MockResponse().setResponseCode(it) }
                    "/v1/images/generations" -> MockResponse().setBody("""{"data":[{"b64_json":"AQI="}]}""")
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        srv.start()
    }
    @After fun stop() { srv.shutdown(); Decide.memory = Decide.InMemory(); Catalog.models = emptyList() }

    private fun maker(m: List<RhModel> = models) = ImageMaker(one(url = srv.url("/").toString(), key = "k", chatModel = "fast").choose(ModelJob.Images, "flux"), m, random = { 555 })
    private fun file(words: String) = tmp.newFile().apply { writeText(words) }.path
    private val made by lazy { Source(4, null, file("BENCH"), "two people on a bench", 42, "flux") }
    private val face by lazy { Source(5, null, file("FACE")) }
    private val hat by lazy { Source(6, null, file("HAT")) }
    private fun run(a: ImageAsk, m: List<RhModel> = models) = runBlocking { maker(m).let { it.one(it.plan(a, "fast"), "fast") } }
    private fun edits() = seen.filter { it.first == "/v1/images/edits" }.map { it.second }
    private fun order(body: String) = Regex("BENCH|FACE|HAT").findAll(body).map { it.value }.toList()
    private val both get() = ImageAsk("put this face on the woman", source = made, sure = true, with = listOf(face))

    @Test fun whatIsSaidUnderEachPicture() = rows("roles").forEach { r ->
        val roles = Role.of(r.yes("made"), r.int("photos")!!, r.int("turned"), r.int("most")!!)
        val id = r["id"]!!.jsonPrimitive.content
        assertEquals(id, r["words"]!!.jsonArray.map { it.jsonPrimitive.content }, roles.map { it.words })
        assertEquals(id, r["hint"]!!.jsonPrimitive.content, Role.hint(roles.size, r.int("most")!!))
        // The same order goes out, also when the message is asked again.
        val chat = listOf(Message(4, "c", "assistant", "a bench", 4, "image", "/0")) + List(r.int("photos")!!) { Message(10L + it, "c", "user", "", 9, "image", "/${it + if (r.yes("made")) 1 else 0}") }
        val src = if (r.yes("made")) ImageChange.latest(chat) else null
        val a = ImageChange.asked(chat + Message(20, "c", "user", "x", 9, mediaPath = ImageChange.ref(2, src, true, r.int("turned"))), chat.size)!!
        assertEquals(id, r["sent"]!!.jsonArray.map { "/${it.jsonPrimitive.int}" }, (listOf(a.source!!) + a.with).take(r.int("most")!!).map { it.path })
        assertTrue(a.sure); assertEquals(2, a.n)
    }
    @Test fun theLineUnderTheResultNamesThemAll() {
        for (r in rows("labels")) assertEquals(r["label"]!!.jsonPrimitive.content, ImageChange.label(Made(how = Made.EDITED, photo = r.yes("photo"), with = r["with"]!!.jsonArray.map { Used(1, photo = it.jsonPrimitive.boolean) })))
        assertEquals("Edited from image 2, with your photo", ImageChange.label(Made(how = Made.EDITED, take = 1, with = listOf(Used(1, photo = true)))))
    }
    @Test fun theTagOfTheMessageKeepsWhichOneWasPicked() = rows("tags").forEach { r ->
        assertEquals(r["tag"]!!.jsonPrimitive.content, ImageChange.ref(1, r.int("from")?.let { made.copy(message = it.toLong()) }, true, r.int("turned")))
    }
    @Test fun onlyAClearAnswerTurnsToTheEarlierPicture() = rows("which").forEach { r -> assertEquals(r["says"]!!.jsonPrimitive.content, ImageChange.which(r["earlier"]!!.jsonPrimitive.doubleOrNull).name.lowercase()) }

    @Test fun theOneToChangeGoesFirstToTheModelForChanges() {
        val d = run(both)
        assertEquals("image-edit", d.model); assertEquals(Made(42, Made.EDITED, 4, null, "put this face on the woman", with = listOf(Used(5, photo = true))), d.made.copy(seed = 42))
        assertEquals(listOf("BENCH", "FACE"), order(edits().single())); assertEquals(3, edits().single().split("name=\"image[]\"").size)
        val turned = run(ImageAsk("sit there", source = face, sure = true, with = listOf(made, hat)))
        assertEquals(listOf("FACE", "BENCH", "HAT"), order(edits().last())); assertTrue(turned.made.photo); assertEquals(listOf(Used(4), Used(6, photo = true)), turned.made.with)
    }
    @Test fun theModelIsToldWhichOneToChange() {
        for (r in rows("orders")) assertEquals(r["sent"]!!.jsonPrimitive.content, ImageChange.order(r["words"]!!.jsonPrimitive.content, r.int("pictures")!!))
        assertEquals("the words of the person are kept", "put this face on the woman", run(both).made.words); assertTrue("Image 2 is only used for it. put this face on the woman" in edits().single())
    }
    @Test fun aModelThatSaidNothingGetsOnePicture() {
        val d = run(both, listOf(flux) + other)
        assertEquals("flux", d.model); assertEquals(listOf("BENCH"), order(edits().single())); assertTrue("the result says what was used", d.made.with.isEmpty()); assertEquals(1, runBlocking { maker(listOf(flux) + other).most("flux") })
    }
    @Test fun theNumberOfTheServerCounts() {
        val three = listOf(flux.copy(pictures = 3)) + other
        assertEquals(3, runBlocking { maker(three).most(null) })
        val d = run(ImageAsk("all of them", source = made, sure = true, with = listOf(face, hat, face)), three)
        assertEquals(listOf("BENCH", "FACE", "HAT"), order(edits().single())); assertEquals(2, d.made.with.size)
        assertEquals(1, runBlocking { maker(listOf(named.copy(pictures = 1)) + other).most(null) }); assertEquals(0, runBlocking { maker(other).most(null) })
        // A refusal says nothing about the number then.
        answer = { _, _ -> 400 }; assertThrows(RhException::class.java) { run(both, three) }; assertEquals(3, runBlocking { maker(three).most(null) })
    }
    @Test fun aRefusalOfSeveralIsSaidAndKeptAndNothingIsDrawn() {
        for (code in listOf(400, 415, 422)) {
            Decide.memory = Decide.InMemory(); seen.clear(); answer = { _, several -> if (several) code else 200 }
            val e = assertThrows(NoSeveral::class.java) { run(both) }
            assertEquals("The server did not take these pictures together. Both are kept.", e.message); assertEquals("the photo", e.without); assertEquals(1, edits().size)
            val row = Fault.row("c", e, false); assertEquals("the photo", Fault.several(row)); assertEquals("The picture was not changed", Fault.title(row)); assertNull(Fault.service(row))
            // It can also be about the words or the photo, so the next change goes out with both.
            assertEquals(5, runBlocking { maker().most("flux") }); val d = run(both.copy(with = emptyList()))
            assertEquals(listOf("BENCH"), order(edits().last())); assertEquals("Edited from the earlier image", ImageChange.label(d.made))
        }
        assertTrue(seen.none { it.first == "/v1/images/generations" })
        assertEquals("The server did not take these pictures together. All are kept." to "the photos", NoSeveral(3, "the photos").let { it.message to it.without })
    }
    @Test fun anotherFaultNeverLeavesAPictureOut() {
        for (code in listOf(500, 503, 429)) { answer = { _, _ -> code }; assertEquals(code, assertThrows(RhException::class.java) { run(both) }.code); assertEquals(5, runBlocking { maker().most(null) }) }
        answer = { m, _ -> if (m == "image-edit") 404 else 200 }; assertThrows(NoSeveral::class.java) { run(both) }
        assertTrue("no other model gets only one of them", edits().all { order(it).size == 2 })
    }
    @Test fun aPictureThatIsGoneIsSaidAndNothingIsDrawn() {
        for (a in listOf(both.copy(with = listOf(face.copy(path = "/gone.jpg"))), both.copy(source = made.copy(path = "/gone.png")), both.copy(gone = true)))
            assertEquals(ImageChange.GONE, assertThrows(RhException::class.java) { run(a) }.message)
        assertTrue(seen.none { it.first.startsWith("/v1/images/") })
        fun chat(photo: String?, tag: String) = listOf(Message(5, "c", "user", "", 5, "image", photo), Message(6, "c", "user", "x", 5, mediaPath = tag))
        assertTrue(ImageChange.asked(chat(ChatFiles.DELETED, Tiles.ref(1)), 1)!!.gone); assertTrue("the picture of the chat was deleted", ImageChange.asked(chat("/5", "mode:image:1:4:-:1"), 1)!!.gone); assertFalse(ImageChange.asked(chat("/5", Tiles.ref(1)), 1)!!.gone)
    }
    @Test fun whereNothingCanBeChangedThePhotoIsDescribedAsBefore() {
        val d = run(both, listOf(flux.copy(vision = false)) + other)
        assertEquals(Made.DESCRIBED, d.made.how); assertEquals(5L, d.made.from); assertTrue(edits().isEmpty())
    }

    private fun said(id: Long, text: String, photo: String? = null, at: Long = id) = Message(id, "c", "user", text, at, if (photo != null) "image" else "text", photo)
    private val chat by lazy { listOf(Message(4, "c", "assistant", "two people on a bench", 4, "image", made.path, model = "flux", made = ImageChange.encode(Made(42)))) }
    private fun meant(all: List<Message>, m: List<RhModel> = models) = runBlocking { maker(m).meant(all, "a woman with that face") }!!
    @Test fun theWordsDecideInAnOrdinaryChat() {
        val all = chat + said(5, "", hat.path, 7) + said(7, "put this face on the woman", face.path)
        assertEquals(ImageAsk("put this face on the woman", source = made, sure = true, with = listOf(hat.copy(message = 5), face.copy(message = 7))), meant(all))
        assertTrue(seen.single().second.let { "two people on a bench" in it && "put this face on the woman" in it && "a woman with that face" in it })
        earlier = 0.1; assertEquals("the photo is changed", 5L, meant(all).source!!.message)
        earlier = 0.4; val unsure = meant(all); assertEquals(ImageChange.ASK_WHICH, unsure.tell); assertNull(unsure.source)
        earlier = 0.9; assertEquals(ImageChange.ONE_ONLY, meant(all, listOf(flux) + other).tell)
        seen.clear(); assertEquals("where nothing can be changed nobody asks which", 5L, meant(all, listOf(flux.copy(vision = false)) + other).source!!.message); assertEquals(1, seen.size)
    }
    @Test fun whenNobodyCanBeAskedWhichTheAnswerAsks() {
        decides = 503
        assertEquals(ImageChange.ASK_WHICH, meant(chat + said(5, "add this face", face.path)).tell)
    }
    @Test fun theAnswerToTheQuestionBackIsUnderstood() {
        val all = chat + said(5, "change the face", face.path) + Message(6, "c", "assistant", "Which one?", 6) + said(7, "the bench picture")
        val a = meant(all); assertEquals("a woman with that face", a.words); assertEquals(listOf(4L, 5L), (listOf(a.source!!) + a.with).map { it.message })
        // It is asked once only.
        earlier = 0.4; assertEquals("", meant(all).tell)
    }
    @Test fun anImageFromBeforeReadsWithoutThem() { assertTrue(ImageChange.decode("""{"seed":1,"how":"edited","from":2}""")!!.with.isEmpty()) }
    @Test fun theNumberIsReadFromTheListOfTheService() {
        val p = needPicture(Json.parseToJsonElement(File("src/test/resources/servers/openrouter/pictures.json").readText()).jsonObject["pictures"].toString())!!
        assertEquals(listOf(TakesPictures(true, 8), TakesPictures(false, 1), TakesPictures(false, null), TakesPictures(false, 14)), listOf("krea/k3-edit", "krea/krea-2-large", "recraft/recraft-v2", "google/gemini-nano-banana-3").map { p[it] })
        val l = SavedList(listOf(flux)).needing(mapOf("flux" to TakesPictures(false, 4))); assertEquals(4, l.models.single().pictures); assertEquals("a new list keeps it", 4, SavedList(listOf(flux)).after(l).models.single().pictures)
    }
}
