package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.agent.AgentEvent
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.agent.StepWords
import app.caboose.agent.ToolEnv
import app.caboose.agent.ToolStep
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.docs.DocMessage
import app.caboose.docs.DocText
import app.caboose.net.parseModels
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.OffsetDateTime

/** The folder tool's note through its real path: the conversation, the pasted message, the folder, and the model's answer. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FolderPasteNoteTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx)
    private val server = MockWebServer()
    private lateinit var url: String
    private lateinit var saved: Settings
    private val doc = Json.parseToJsonElement(javaClass.getResource("/folder-paste.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private var raw = ""
    private val made = mutableListOf<String>()

    @Before fun up() {
        app.caboose.TestKeyStore.install()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = when (request.path?.substringBefore('?')) {
                "/v1/chat/completions" -> words(raw)
                else -> MockResponse().setResponseCode(404)
            }
        }
        server.start()
        url = server.url("/").toString().trimEnd('/')
        saved = prefs.value
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "deepseek")), onboarded = true, restored = false, autoMode = false, memOn = false, instructions = "", toolPerm = emptyMap(), toolOn = emptyMap()) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[$DEEPSEEK]}"""), url = url, at = System.currentTimeMillis()), keep = false)
    }

    @After fun down() {
        prefs.update { saved }
        Catalog.forget(ModelServer.FIRST)
        server.shutdown()
        runBlocking { FolderDesk.dao(ctx).clear(); made.forEach { AppDb.get(ctx).dao().deleteConversation(it) } }
    }

    private fun words(text: String) = MockResponse().setHeader("Content-Type", "text/event-stream").setBody(
        (listOf(buildJsonObject { put("model", "stand-in"); putJsonArray("choices") { addJsonObject { put("index", 0); putJsonObject("delta") { put("content", text) }; put("finish_reason", "stop") } } }).joinToString("") { "data: $it\n\n" } + "data: [DONE]\n\n"))

    private data class Setup(val folder: Long, val chat: String, val at: Long)

    private fun setup(pasted: String? = null, ctxRoom: Int = 32_000, writeFile: Boolean = false): Setup = runBlocking {
        val db = AppDb.get(ctx); val fdao = FolderDesk.dao(ctx); val dao = db.dao()
        fdao.allOnce().forEach { f -> fdao.drop(f.id) }
        val at = OffsetDateTime.parse("2027-01-02T09:00:00+01:00").toInstant().toEpochMilli()
        val id = fdao.insert(Folder(name = doc.s("folder"), state = Folder.KEPT, createdAt = at, checkedAt = at, said = Folder.NONE))
        fdao.insertEntries(listOf(
            FolderEntry(folderId = id, source = FolderEntry.MAIL, kind = "appointment", words = "IT training", value = "2027-01-05T09:00", quote = "IT training", at = at),
            FolderEntry(folderId = id, source = FolderEntry.MAIL, kind = "appointment", words = "Onboarding", value = "2027-01-06T08:30", quote = "Onboarding", at = at),
        ))
        val chat = "chat-paste-${System.nanoTime()}"; made += chat
        dao.upsert(Conversation(chat, "New job", at, at, folder = id))
        val lines = DocText.ofLines(pasted ?: doc["session"]!!.jsonObject.s("pasted"))
        val text = DocText(lines.unit, lines.pages, lines.total, pasted = true)
        val docId = "doc-paste${System.nanoTime()}.txt"
        val content = DocMessage.compose(listOf(Triple("paste.txt", docId, text)), ctxRoom)
        if (writeFile) File(ctx.filesDir, "media").apply { mkdirs() }.resolve(docId).writeText(text.encode())
        dao.insert(Message(conversationId = chat, role = "user", content = content, createdAt = at))
        Setup(id, chat, at)
    }

    private fun note(s: Setup, words: String, name: String = doc.s("folder")): String = runBlocking {
        val events = ArrayList<AgentEvent>()
        FolderTool.def.run(buildJsonObject { put("action", "note"); put("name", name); put("words", words) }, ToolEnv(ctx, AppDb.get(ctx), prefs, show = { events += it }, chat = s.chat))
    }

    @Test fun thePastedPlanIsNotedOnItsDaysWithNoModelMonth() = runBlocking {
        val s = setup()
        val c = doc["session"]!!.jsonObject
        raw = buildJsonObject { put("entries", JsonArray(c["entries"]!!.jsonArray.map { e -> JsonObject(e.jsonObject - "fits" + ("mail" to JsonPrimitive("1"))) })) }.toString()
        val reply = note(s, "9.00 to 12.00 IT with A and B")
        assertTrue(reply, reply.startsWith("Noted in the folder New job:"))
        assertFalse("no model month was taken", runBlocking { FolderDesk.dao(ctx).entriesOnce(s.folder) }.any { it.value.startsWith("2027-02") })
        val got = runBlocking { FolderDesk.dao(ctx).entriesOnce(s.folder) }.filter { it.said }.associate { it.words to it.value }
        assertEquals(c["entries"]!!.jsonArray.associate { it.jsonObject.s("words") to it.jsonObject.s("fits") }, got)
        assertTrue("a card with Undo", reply.contains("A card with Undo"))
    }

    @Test fun aRefusalSaysWhatIsMissingAndAsksThePerson() {
        val s = setup()
        raw = """{"entries":[]}"""
        val none = note(s, "9.00 to 12.00 IT with A and B")
        assertTrue(none, none.startsWith("Nothing was noted:"))
        assertFalse(none, "copy" in none.lowercase() || "copied" in none.lowercase())
        assertTrue("asks the person", "Ask the user" in none)
        val words = note(s, "the training was moved to March")
        assertTrue(words, words.startsWith("Nothing was noted:"))
        assertFalse("does not blame the wording", "words given" in words || "holds the words" in words)
        assertFalse(words, "copy" in words.lowercase() || "copied" in words.lowercase())
        assertTrue("asks the person", "Ask the user" in words)
    }

    /** What the step list says of a call follows what the tool did with it, not that it ended well. */
    @Test fun aStepSaysThatItNotedOnlyWhenItDid() = runBlocking {
        val s = setup()
        suspend fun says(words: String): String {
            val args = buildJsonObject { put("action", "note"); put("name", doc.s("folder")); put("words", words) }
            var step = ToolStep("c1", FolderTool.NAME, args.toString(), acted = false)
            FolderTool.def.run(args, ToolEnv(ctx, AppDb.get(ctx), prefs, show = {}, step = { step = it(step) }, chat = s.chat, call = "c1"))
            return StepWords.say(step.name, step.args, done = true, acted = step.acted)
        }
        raw = """{"entries":[]}"""
        assertEquals("Asked to note \"safety talk\" in \"New job\"", says("safety talk"))
        raw = """{"entries":[{"mail":"1","kind":"event","words":"Safety talk","quote":"safety talk"}]}"""
        assertEquals("Noted \"safety talk\" in \"New job\"", says("safety talk"))
    }

    @Test fun onePastedMessageInReachIsTheSourceWhenTheCallSendsTidiedWords() = runBlocking {
        val s = setup()
        val c = doc["session"]!!.jsonObject
        raw = buildJsonObject { put("entries", JsonArray(c["entries"]!!.jsonArray.map { e -> JsonObject(e.jsonObject - "fits" + ("mail" to JsonPrimitive("1"))) })) }.toString()
        val reply = note(s, "9 to 12 IT training") // not copied from the pasted text
        assertTrue(reply, reply.startsWith("Noted in the folder New job:"))
        assertTrue(reply, "A card with Undo" in reply)
    }

    @Test fun aLongPasteIsNotedWithNoPartMarkers() = runBlocking {
        val long = "The plan starts here. " + "detail ".repeat(400) + "then 15.00 to 16.00 safety talk"
        val s = setup(pasted = long, ctxRoom = 2_000, writeFile = true)
        raw = """{"entries":[{"mail":"1","kind":"event","words":"Safety talk","quote":"safety talk"}]}"""
        val reply = note(s, "safety talk")
        assertTrue(reply, reply.startsWith("Noted in the folder New job:"))
        val entries = FolderDesk.dao(ctx).entriesOnce(s.folder).filter { it.said }
        assertEquals(listOf("Safety talk"), entries.map { it.words })
    }

    private companion object {
        const val DEEPSEEK = """{"id":"deepseek","owned_by":"roundhouse-alias","modality":"text","context_length":128000,"supported_parameters":["max_tokens","temperature","top_p","stop","seed","reasoning","include_reasoning"],"roundhouse":{"kind":"alias","target":{"kind":"cloud","model":"go/deepseek"},"runs":"cloud","caps":{"vision":true,"reasoning":true}}}"""
    }
}
