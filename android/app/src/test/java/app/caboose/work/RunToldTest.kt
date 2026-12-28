package app.caboose.work

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.actions.ActionTarget
import app.caboose.actions.ActionsStore
import app.caboose.agent.Fault
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Catalog
import app.caboose.agent.CutStep
import app.caboose.agent.Gates
import app.caboose.agent.KeptTurn
import app.caboose.agent.RunCheck
import app.caboose.agent.RunDraft
import app.caboose.agent.SavedList
import app.caboose.agent.SelfHelpApp
import app.caboose.agent.ToolRegistry
import app.caboose.agent.ToolStep
import app.caboose.agent.isPictures
import app.caboose.calendar.PhoneCalendars
import app.caboose.computer.ComputerAllow
import app.caboose.computer.ComputerBuild
import app.caboose.computer.ComputerCall
import app.caboose.computer.ComputerDesk
import app.caboose.computer.ComputerSortBy
import app.caboose.computer.ComputerStore
import app.caboose.computer.ComputerWhat
import app.caboose.computer.ComputerWhatSortInner
import app.caboose.computer.ComputerWorkState
import app.caboose.computer.JobNote
import app.caboose.data.AppDb
import app.caboose.data.Automation
import app.caboose.data.AutomationRun
import app.caboose.data.ChatFiles
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.McpServer
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.RunHistory
import app.caboose.data.Settings
import app.caboose.data.WorkStep
import app.caboose.data.needsYou
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.HealthWords
import app.caboose.net.Decide
import app.caboose.net.McpClient
import app.caboose.net.Scored
import app.caboose.net.parseModels
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.LocalDate
import java.util.Collections
import java.util.UUID

/** A scheduled run from its worker to what the server gets, what is recorded and what the notice says. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class RunToldTest {
    @get:Rule val bound: Timeout = Timeout.seconds(120)
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val db get() = AppDb.get(app)
    private val prefs get() = Prefs.get(app)
    private val nm = app.getSystemService(NotificationManager::class.java)
    private val server = MockWebServer()
    private lateinit var saved: Settings
    private val v = Json.parseToJsonElement(javaClass.getResource("/run-told.json")!!.readText()).jsonObject

    private val chats: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
    private val judged: MutableList<JsonObject> = Collections.synchronizedList(mutableListOf())
    private val toolCalls: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** The answer of a service tool when a test needs more than the one line of articles. */
    @Volatile private var mcpCall: String? = null
    /** The answers of the chat model, in order. */
    @Volatile private var answers: List<MockResponse> = emptyList()
    /** Called with the number of each chat request before it is answered. */
    @Volatile private var before: (Int) -> Unit = {}
    /** Answers in place of [answers]. */
    @Volatile private var reply: ((JsonObject) -> MockResponse)? = null
    /** Called when the server of articles gets a call. */
    @Volatile private var called: () -> Unit = {}
    /** The chance that an answer only asks. Null: the decision model is busy. */
    @Volatile private var chance: (String) -> Double? = { a -> if (a.startsWith("Shall I") || a.startsWith("Please confirm")) 0.95 else 0.05 }

    @Before fun up() {
        TestKeyStore.install()
        Decide.memory = Decide.InMemory()
        freshTools()
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        nm.cancelAll()
        Notif.channels(app)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val raw = request.body.readUtf8()
                val body = runCatching { Json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                return when (request.path?.substringBefore('?')) {
                    "/v1/chat/completions" -> { val n = synchronized(chats) { chats += body; chats.size - 1 }; before(n); reply?.invoke(body) ?: answers.getOrNull(n) ?: MockResponse().setResponseCode(500) }
                    "/v1/systemone" -> decide(body)
                    "/v1/images/generations" -> json("""{"data":[{"b64_json":"AQI="}]}""")
                    "/mcp/articles" -> mcp(raw, body)
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start()
        saved = prefs.value
        mcpCall = null
        serve(DECISION)
    }

    @After fun down() {
        runBlocking { db.dao().automationsOnce().forEach { db.dao().deleteAutomation(it.id) }; db.dao().deleteServer(ARTICLES) }
        prefs.update { saved }
        Catalog.forget(ModelServer.FIRST)
        server.shutdown()
        freshTools()
    }

    private fun freshTools() { ToolRegistry::class.java.getDeclaredField("inst").apply { isAccessible = true; set(null, null) } }

    private fun serve(vararg more: String) {
        val url = server.url("/").toString().trimEnd('/')
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "deepseek")), onboarded = true, restored = false, autoMode = false, memOn = false, instructions = "", toolPerm = emptyMap(), toolOn = emptyMap()) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[${(listOf(CHAT) + more).joinToString(",")}]}"""), url = url, at = System.currentTimeMillis()), keep = false)
    }

    /** Only the question about a run is answered. The other features take their own fallback. */
    private fun decide(body: JsonObject): MockResponse {
        // `DoneCheck` has a question of the same name about a message of the person.
        if (body["questions"]?.jsonObject?.containsKey(RunCheck.NAME) != true || "task" !in body["state"]!!.jsonObject) return MockResponse().setResponseCode(503)
        judged += body
        val p = chance(body["state"]!!.jsonObject.text("answer")) ?: return MockResponse().setResponseCode(503)
        return json("""{"answers":{"${RunCheck.NAME}":{"probabilities":{"asks":$p,"result":${1 - p}}}}}""")
    }

    private fun mcp(raw: String, body: JsonObject): MockResponse {
        val id = body["id"] ?: JsonPrimitive(1)
        val result = when {
            "tools/list" in raw -> """{"tools":[{"name":"list","description":"Lists saved articles.","annotations":{"readOnlyHint":true}},{"name":"save","description":"Saves an article."}]}"""
            "tools/call" in raw -> { toolCalls += body["params"]!!.jsonObject.text("name"); called(); mcpCall ?: """{"content":[{"type":"text","text":"A guide to slow trains"}]}""" }
            else -> "{}"
        }
        return MockResponse().setBody("""{"jsonrpc":"2.0","id":$id,"result":$result}""")
    }

    private suspend fun plan(prompt: String) = db.dao().insert(Automation(name = "Morning reading", prompt = prompt, kind = "daily", hour = 7, minute = 30))

    private suspend fun start(id: Long, work: UUID) = TestListenableWorkerBuilder<AutomationWorker>(app).setId(work).setInputData(workDataOf("id" to id, "now" to true)).build().doWork()
    private suspend fun run(id: Long, work: UUID = UUID.randomUUID()): AutomationRun {
        assertEquals(ListenableWorker.Result.success(), start(id, work))
        return db.runs().latestPerAutomationOnce().single { it.automationId == id }
    }

    /** The steps that are still written down. */
    private suspend fun left(work: UUID): List<String> = db.workSteps().of("run:$work").map { it.step }.filter { it.isNotEmpty() }
    private fun notice(id: Long): Notification = nm.activeNotifications.single { it.id == (id * 7 + 1).toInt() && it.tag == null }.notification
    private fun Notification.title() = extras.getCharSequence(Notification.EXTRA_TITLE).toString()
    private fun Notification.big() = extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()

    @Test fun theRequestOfARunCarriesTheLineAndALaterMessageDoesNot() = runBlocking {
        answers = listOf(words("Two articles were saved."), words("You are welcome."))
        val id = plan(EVERY_MORNING)
        val r = run(id)
        assertEquals("ok", r.status)
        val sent = chats.single().messages()
        val line = v.text("line")
        assertTrue("the line stands in the tail of the message", sent.last().text("content").let { it.startsWith(EVERY_MORNING) && it.indexOf(line) > EVERY_MORNING.length })
        assertFalse("the system prompt has nothing of it", "Scheduled run" in sent.first().text("content"))
        // The person sees the task only.
        val chat = r.conversationId!!
        assertEquals(EVERY_MORNING, db.dao().messagesOnce(chat).first { it.role == "user" }.content)

        db.dao().insert(Message(conversationId = chat, role = "user", content = "Thank you", createdAt = System.currentTimeMillis()))
        Agent(app).run(chat, db.dao().messagesOnce(chat), null, useTools = true) { if (it is AgentEvent.Gate) it.decide.complete(false) }
        val later = chats.last().messages()
        assertEquals("what was sent is sent again byte for byte", sent, later.take(sent.size))
        assertFalse("the new message has no line", line in later.last().text("content"))
        assertEquals("only the message of the run has it", 1, later.count { line in it.text("content") })
        assertEquals("a message of the person is not judged", 1, judged.size)
    }

    @Test fun anAnswerThatOnlyAsksTriesOnceMoreAndCanDoTheTask() = runBlocking {
        articles()
        answers = listOf(words(ASKS), calls(LIST), words("Saved yesterday: A guide to slow trains."))
        val id = plan(EVERY_MORNING)
        val r = run(id)
        assertEquals(listOf("ok", "Saved yesterday: A guide to slow trains."), listOf(r.status, r.text))
        assertEquals(listOf("list"), toolCalls.toList())
        val second = chats[1].messages()
        assertEquals(listOf("assistant" to ASKS, "user" to v.text("again")), second.takeLast(2).map { it.text("role") to it.text("content") })
        assertEquals("nothing of the first try is kept in the chat", listOf("user", "assistant"), db.dao().messagesOnce(r.conversationId!!).map { it.role })
        assertEquals("Morning reading", notice(id).title())
        // The question gets both texts as data.
        assertEquals(EVERY_MORNING to ASKS, judged.first()["state"]!!.jsonObject.let { it.text("task") to it.text("answer") })
    }

    @Test fun aRunThatAsksTwiceNeedsThePersonUntilTheyAnswer() = runBlocking {
        articles()
        answers = listOf(words(ASKS), calls(LIST), words("Please confirm the list first."))
        val id = plan(EVERY_MORNING)
        val r = run(id)
        assertEquals(RunHistory.ASKS, r.status)
        assertEquals("three requests: the first try, the second with its tool", 3, chats.size)
        val n = notice(id)
        assertEquals("Morning reading needs you", n.title())
        assertEquals("the notice says what is asked", "Please confirm the list first.", n.big())
        assertTrue("and can be answered", n.actions.any { it.title == RunReply.LABEL })
        assertEquals("one notice", 1, nm.activeNotifications.count { it.id == (id * 7 + 1).toInt() })
        ActionsStore.runAnswered(db, r.conversationId!!)
        assertEquals("ok", db.runs().latestPerAutomationOnce().single { it.automationId == id }.status)
        assertEquals("ok", db.dao().automation(id)!!.lastStatus)
    }

    @Test fun aRunThatChangedSomethingAndThenAsksIsNotTriedAgain() = runBlocking {
        articles(mapOf("articles__save" to "auto"))
        answers = listOf(calls(SAVE), words(ASKS))
        val r = run(plan("Save the article of the day"))
        assertEquals(listOf("save"), toolCalls.toList())
        assertEquals(2, chats.size)
        assertEquals(RunHistory.ASKS, r.status)
    }

    /** The chat may use what is under the lock, and a notice can be read on a locked phone. */
    @Test fun aRunThatReadYourHealthIsToldWithoutItsWords() = runBlocking {
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        Prefs.get(app).update { it.copy(lockOn = true) }
        val folders = FolderDesk.dao(app)
        val health = folders.insert(Folder(name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))
        folders.insertEntries(listOf(FolderEntry(folderId = health, kind = "appointment", words = "Blood test", value = "${LocalDate.now().plusDays(1)}T08:00", quote = "Blood test", at = 1, confirmed = true)))
        try {
            answers = listOf(calls("calendar_read" to """{"from":"${LocalDate.now().plusDays(1)}"}"""), words("Your blood test is at 08:00."))
            val id = plan("What is on tomorrow?"); val r = run(id)
            assertTrue("the run may use it", "Blood test" in chats.last()["messages"].toString())
            assertEquals("the run keeps its answer", "Your blood test is at 08:00.", r.text)
            assertEquals(HealthWords.RUN_READY, notice(id).big())
        } finally { folders.drop(health) }
    }

    /** More goes to the model than the card shows: an entry that does not fit the words of the search, and the list of the days to come. */
    @Test fun aRunThatGotMoreOfYourHealthThanItsCardHasIsToldWithoutItsWordsToo() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        Prefs.get(app).update { it.copy(lockOn = true) }
        val folders = FolderDesk.dao(app)
        val health = folders.insert(Folder(name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))
        folders.insertEntries(listOf(FolderEntry(folderId = health, kind = "appointment", words = "Blood test", value = "${LocalDate.now().plusDays(1)}T08:00", quote = "Blood test", at = 1, confirmed = true)))
        try {
            for (args in listOf("""{"from":"${LocalDate.now().plusDays(1)}","words":"appointment"}""", """{"from":"${LocalDate.now()}"}""")) {
                chats.clear(); answers = listOf(calls("calendar_read" to args), words("Your blood test is at 08:00."))
                val id = plan("What appointments do I have?"); run(id)
                assertTrue("the run got it with $args", "Blood test" in chats.last()["messages"].toString())
                assertEquals(args, HealthWords.RUN_READY, notice(id).big())
            }
        } finally { folders.drop(health) }
    }

    /** The server goes away in the middle of the answer. The notice can be read on a locked phone, so it says that it broke off and nothing of the answer. */
    @Test fun aRunThatBrokeOffAfterYourHealthIsToldWithoutItsWords() = runBlocking {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR)
        shadowOf(app.getSystemService(android.app.KeyguardManager::class.java)).setIsDeviceSecure(true)
        Prefs.get(app).update { it.copy(lockOn = true) }
        val folders = FolderDesk.dao(app)
        val health = folders.insert(Folder(name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = 1, checkedAt = 1, seenAt = 1, said = Folder.NONE))
        folders.insertEntries(listOf(FolderEntry(folderId = health, kind = "appointment", words = "Blood test", value = "${LocalDate.now().plusDays(1)}T08:00", quote = "Blood test", at = 1, confirmed = true)))
        val broken = MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"delta\":{\"content\":\"Your blood test is at \"}}]}\n\n")
            .setHeader("Content-Length", "9999").setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AT_END)
        try {
            answers = listOf(calls("calendar_read" to """{"from":"${LocalDate.now()}"}"""), broken, broken, broken, broken)
            val id = plan("What appointments do I have?"); val work = UUID.randomUUID(); repeat(2) { assertEquals(ListenableWorker.Result.retry(), start(id, work)) }
            val r = run(id, work)
            assertEquals("fault", r.status); assertTrue("the run keeps it: ${r.text}", "blood test" in r.text)
            assertEquals("Morning reading broke off" to HealthWords.RUN_BROKE, notice(id).title() to notice(id).big())
        } finally { folders.drop(health) }
    }

    @Test fun aRunThatWroteADocumentAndThenAsksIsDoneAndWritesNoSecondOne() = runBlocking {
        answers = listOf(calls(DOCUMENT), words(ASKS), calls(DOCUMENT), words("Written."))
        val r = run(plan("Write the list of the day"))
        assertEquals("no second try", 2, chats.size)
        assertEquals("one document", 1, db.dao().messagesOnce(r.conversationId!!).count { it.kind == "document" })
        assertEquals(listOf("ok", ASKS), listOf(r.status, r.text))
        assertTrue("a question under something to look at is an offer", judged.isEmpty())
    }

    private fun listing(vararg inputs: String) {
        val chat = """{"id":"deepseek","context_length":128000,"architecture":{"input_modalities":[${inputs.joinToString(",") { "\"$it\"" }}],"output_modalities":["text"]},"supported_parameters":["tools","max_tokens","temperature"]}"""
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[$chat,$DECISION]}"""), url = server.url("/").toString().trimEnd('/'), at = System.currentTimeMillis()), keep = false)
    }

    /** A real picture as a service sends it, 40 by 20 points. */
    private fun snap(): String {
        val b = android.graphics.Bitmap.createBitmap(40, 20, android.graphics.Bitmap.Config.RGB_565).apply { eraseColor(android.graphics.Color.RED) }
        val out = java.io.ByteArrayOutputStream().also { b.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
        return java.util.Base64.getEncoder().encodeToString(out.toByteArray())
    }
    private fun sends(data: String, mime: String = "image/jpeg") { mcpCall = """{"content":[{"type":"text","text":"snap"},{"type":"image","data":"$data","mimeType":"$mime"}]}""" }
    private suspend fun snapped(vararg inputs: String, then: MockResponse = words("Snap.")): AutomationRun {
        listing(*inputs); articles(mapOf("articles__list" to "auto"))
        answers = listOf(calls(LIST), then, words("Snap."))
        return run(plan("Show me yesterday's picture"))
    }
    private suspend fun pictures(r: AutomationRun) = db.dao().messagesOnce(r.conversationId!!).filter { it.kind == "image" }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aServicePictureIsSavedAndGivenToAModelThatSees() = runBlocking {
        sends(snap())
        val r = snapped("text", "image"); assertEquals("ok", r.status)
        val file = java.io.File(pictures(r).single().mediaPath!!)
        assertTrue("$file", file.isFile && file.name.matches(Regex("picture-[0-9a-f]{12}\\.jpg")))
        val sent = chats[1].messages(); val at = sent.indexOfLast { it.text("role") == "tool" }
        assertTrue(sent[at].text("content"), "</service_text>\n[A picture came from the service: ${file.name}.]" in sent[at].text("content"))
        assertTrue(isPictures(sent[at + 1]))
        // A later turn replays what was kept, and that has to be what was sent, byte for byte.
        val log = db.turns().of(r.conversationId!!).firstNotNullOf { KeptTurn.decode(it.rounds) }
        val again = log.rounds.single().wire(true)
        assertEquals("the message with the picture", sent[at + 1].toString(), again.last().toString())
        assertEquals("the result", sent[at].toString(), again[again.size - 2].toString())
        // The next model may not see.
        assertFalse("image_url" in log.rounds.single().wire(false).toString())
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aServicePictureForAModelThatCannotSeeWaitsForOneThatDoes() = runBlocking {
        sends(snap())
        val r = snapped("text"); assertEquals("ok", r.status)
        val name = java.io.File(pictures(r).single().mediaPath!!).name
        val tool = chats[1].messages().last()
        assertEquals("tool", tool.text("role"))
        assertTrue(tool.text("content"), "</service_text>\n[A picture came from the service: $name. This model cannot see pictures.]" in tool.text("content"))
        assertFalse("image_url" in chats[1].toString())
        val log = db.turns().of(r.conversationId!!).firstNotNullOf { KeptTurn.decode(it.rounds) }
        assertTrue("after a change of the model it is given", "image_url" in log.rounds.single().wire(true).toString())
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun aServerThatRefusesTheServicePictureStillAnswers() = runBlocking {
        sends(snap())
        val r = snapped("text", "image", then = MockResponse().setResponseCode(400).setBody("""{"error":{"message":"bad request"}}"""))
        assertEquals("ok", r.status)
        assertTrue("image_url" in chats[1].toString()); assertFalse("image_url" in chats[2].toString())
        assertTrue("it hears that there is one", "picture-" in chats[2].messages().last().text("content"))
        assertEquals("the person has it all the same", 1, pictures(r).size)
    }

    @GraphicsMode(GraphicsMode.Mode.NATIVE)
    @Test fun whatIsNoPictureLeavesNoRowAndNoFile() = runBlocking {
        val dir = java.io.File(app.filesDir, "media"); val before = dir.list().orEmpty().toSet()
        sends(java.util.Base64.getEncoder().encodeToString("<svg xmlns='http://www.w3.org/2000/svg'/>".toByteArray()), "image/svg+xml")
        val r = snapped("text", "image"); assertEquals("ok", r.status)
        assertTrue(pictures(r).isEmpty()); assertEquals(before, dir.list().orEmpty().toSet())
        assertTrue(chats[1].messages().last().text("content"), McpClient.BAD_PICTURE in chats[1].messages().last().text("content"))
        assertFalse("image_url" in chats[1].toString())
    }

    @Test fun aRunThatDrewAPictureAndThenAsksIsDone() = runBlocking {
        serve(DECISION, DRAWS)
        answers = listOf(calls("image_generate" to """{"prompt":"A slow train"}"""), words(ASKS), words("Again."))
        val r = run(plan("Draw a slow train"))
        assertTrue("the picture is there", db.dao().messagesOnce(r.conversationId!!).any { it.kind == "image" })
        assertEquals(listOf("ok", 2, 0), listOf(r.status, chats.size, judged.size))
    }

    @Test fun aRunWhoseDocumentFailedIsNotTriedAgain() = runBlocking {
        answers = listOf(calls(DOCUMENT_BAD), words(ASKS), words("Again."))
        val r = run(plan("Write the list of the day"))
        assertEquals(listOf<Any>(RunHistory.ASKS, 2), listOf(r.status, chats.size))
    }

    @Test fun aSecondTryThatFailsAtTheServerLeavesTheFirstQuestion() = runBlocking {
        articles()
        answers = listOf(words(ASKS), calls(LIST), MockResponse().setResponseCode(400).setBody("""{"error":{"message":"broken"}}"""))
        val id = plan(EVERY_MORNING)
        val r = run(id)
        assertEquals(listOf(RunHistory.ASKS, ASKS), listOf(r.status, r.text))
        assertEquals(listOf("Morning reading needs you", ASKS), notice(id).let { listOf(it.title(), it.big()) })
        assertEquals("the chat ends with the question", ASKS, db.dao().messagesOnce(r.conversationId!!).last().content)
    }

    @Test fun aSecondTryThatSaysNothingLeavesTheFirstQuestion() = runBlocking {
        articles()
        val broken = MockResponse().setResponseCode(503).setBody("""{"error":{"message":"busy"}}""")
        val cases = mapOf(
            "no words and no step" to listOf(words("")),
            "a step, and the closing request fails" to listOf(calls(LIST), words(""), broken, broken, broken),
            "a step, and the closing request says nothing" to listOf(calls(LIST), words(""), words("")),
        )
        for ((name, second) in cases) {
            chats.clear(); answers = listOf(words(ASKS)) + second
            val id = plan(EVERY_MORNING)
            val r = run(id)
            assertEquals(name, listOf(RunHistory.ASKS, ASKS), listOf(r.status, r.text))
            assertEquals(name, listOf("Morning reading needs you", ASKS), notice(id).let { listOf(it.title(), it.big()) })
            assertTrue(name, notice(id).actions.any { it.title == RunReply.LABEL })
            assertEquals("$name: the chat ends with the question", ASKS, db.dao().messagesOnce(r.conversationId!!).last().content)
        }
    }

    @Test fun yourTurnAndAppStatusSayThatItAskedAndReplyLeadsToItsChat() = runBlocking {
        answers = listOf(calls(DOCUMENT_BAD), words(ASKS))
        val id = plan(EVERY_MORNING)
        val first = run(id)
        suspend fun row() = ActionsStore.snapshot(app, db).rows.single { (it.input.target as? ActionTarget.RunStop)?.automationId == id }
        assertEquals("Morning reading needs you" to "Reply", row().let { it.title to it.button })
        assertEquals("true for a question and for an OK", "Waiting for you", row().group.title)
        val status = SelfHelpApp.report(app, "runs")!!
        assertTrue(status, "needs you. " + v.text("waits") in status)
        assertFalse(status, "your OK" in status)
        assertEquals(first.conversationId, ActionsStore.runToAnswer(db, id))
        assertEquals("opening it settles nothing", RunHistory.ASKS, db.runs().latestPerAutomationOnce().single { it.automationId == id }.status)
        // The next run asks too. An answer in the older chat settles that run only.
        chats.clear()
        val second = run(id)
        ActionsStore.runAnswered(db, first.conversationId!!)
        assertEquals(mapOf(first.id to "ok", second.id to RunHistory.ASKS), db.runs().allOnce().filter { it.automationId == id }.associate { it.id to it.status })
        // Its chat was deleted: it is made again with the question in it.
        db.dao().deleteMessages(second.conversationId!!); db.dao().deleteConversation(second.conversationId!!)
        val chat = ActionsStore.runToAnswer(db, id)!!
        assertEquals(listOf(EVERY_MORNING, ASKS), db.dao().messagesOnce(chat).map { it.content })
        ActionsStore.runAnswered(db, chat)
        assertTrue(ActionsStore.snapshot(app, db).rows.none { (it.input.target as? ActionTarget.RunStop)?.automationId == id })
    }

    private fun calendar(): PhoneCalendars {
        shadowOf(app).grantPermissions(Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR)
        val phone = org.robolectric.Robolectric.setupContentProvider(PhoneCalendars::class.java)
        org.robolectric.shadows.ShadowContentResolver.registerProviderInternal("com.android.calendar", phone)
        phone.calendar(1, "Family"); prefs.update { it.copy(toolPerm = mapOf("calendar_add" to "auto")) }
        return phone
    }
    private fun ms(s: String) = java.time.LocalDateTime.parse(s).atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Test fun aRunThatMayAddLeavesAnEventWithOtherPeopleAloneAndSaysSo() = runBlocking {
        val phone = calendar(); val id = phone.event(1, "Planning", ms("2027-01-14T11:00"), ms("2027-01-14T12:00"))
        phone.insert(android.provider.CalendarContract.Attendees.CONTENT_URI, android.content.ContentValues().apply { put("event_id", id); put("attendeeName", "Priya Nair"); put("attendeeEmail", "priya@example.test"); put("attendeeRelationship", 1); put("attendeeStatus", 1) })
        val before = phone.rows("title", "dtstart", "eventLocation"); phone.writes.clear()
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // The model claims what did not happen.
        answers = listOf(calls("calendar_add" to """{"events":[{"title":"Planning","start":"2027-01-14T11:00","location":"Room Birke"}]}"""), words("I added the room to Planning."))
        val r = run(plan("Keep my calendar complete"))
        assertEquals(before, phone.rows("title", "dtstart", "eventLocation")); assertEquals(emptyList<String>(), phone.writes)
        assertEquals("open", r.status)
        assertTrue(r.text, r.text.startsWith("Not done, it needs your OK: Change \"Planning\" in Family? Open the chat and tap Go on."))
        val kept = db.dao().messagesOnce(r.conversationId!!).last().toolJson?.let { Json.decodeFromString<List<ToolStep>>(it) }.orEmpty()
        assertEquals("Go on finds the step", listOf("denied"), kept.map { it.status })
        assertTrue(chats.last().toString().contains("nobody could be asked here") || chats.last().toString().contains("notifications are off"))
        // And then it does it, with the person's yes.
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val done = Agent(app).rerun(kept.single(), r.conversationId!!) { if (it is AgentEvent.Gate) it.decide.complete(true) }
        assertEquals("done", done.status); assertEquals(listOf("Room Birke"), phone.rows("eventLocation").single())
    }

    @Test fun aTimeZoneThatNobodyNamedIsNotWritten() = runBlocking {
        val phone = calendar(); val there = if (java.time.ZoneId.systemDefault().id == "Asia/Tokyo") "Europe/London" else "Asia/Tokyo"
        answers = listOf(calls("calendar_add" to """{"events":[{"title":"Call with Priya","start":"2027-01-14T10:00","zone":"$there"}],"calendar":"None"}"""), words("none"), words("Added."))
        run(plan("Call with Priya on 14 January at 10, put it in the calendar"))
        assertEquals(listOf("Call with Priya", "${ms("2027-01-14T10:00")}"), phone.rows("title", "dtstart").single())
    }

    @Test fun aToolThatAsksStillAsksAndAMissedOkIsNotTriedAgain() = runBlocking {
        articles()
        // Nobody can be asked without notices, so the OK is missed at once.
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        answers = listOf(calls(SAVE), words(ASKS))
        val r = run(plan("Save the article of the day"))
        assertEquals("nothing ran without an OK", emptyList<String>(), toolCalls.toList())
        assertEquals(2, chats.size)
        assertEquals("open", r.status)
        assertTrue("the run keeps the end of a missed OK", judged.isEmpty())
        val kept = db.dao().messagesOnce(r.conversationId!!).last().toolJson?.let { Json.decodeFromString<List<ToolStep>>(it) }.orEmpty()
        assertEquals("Go on finds the step", listOf("denied"), kept.map { it.status })
        ActionsStore.runAnswered(db, r.conversationId!!)
        assertEquals("words in its chat are no OK", "open", db.runs().latestPerAutomationOnce().single { it.id == r.id }.status)
        val status = SelfHelpApp.report(app, "runs")!!
        assertTrue(status, "It waited for your OK, and nobody answered in 5 minutes." in status)
    }

    /** The timetable has the same tools as a chat. Nobody is there for the question of the computer, so it stays on the card. */
    @Test fun aRunWithAQuestionAtTheComputerWaitsAndAutoModeAnswersIt() = runBlocking {
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        ComputerBuild.given(app, "pretend:jobs")
        try {
            val book = ComputerStore.get(app); val line = ComputerBuild.pretend!!.line("pretend-1")
            book.connected("pretend-1", book.meets("pretend-1", "key-1", typed = false), line.hello()!!, 1000)
            ComputerDesk.of(app, "pretend-1").refresh()
            val sorts = calls("computer_sort" to """{"folder":"Photos 2026","by":"month"}""")
            answers = listOf(sorts, words("The photos wait for your yes."))
            val r = run(plan("Sort my photos"))
            assertEquals(RunHistory.ASKS, r.status)
            fun state(rows: List<Message>) = JobNote.of(rows.single { it.kind == JobNote.KIND }.content)!!.let { n -> n to ComputerBuild.pretend!!.jobs.works.single { it.work == n.work }.state }
            val (note, state) = state(db.dao().messagesOnce(r.conversationId!!))
            assertTrue("nothing moved and nothing was refused", state is ComputerWorkState.NeedsOk)
            assertNull(note.yes)
            assertTrue("the assistant knows it", "Nothing was done yet" in chats.last().toString())
            assertEquals("one job", 1, ComputerBuild.pretend!!.jobs.works.count { !it.work.startsWith("w-") })

            chats.clear(); prefs.update { it.copy(autoMode = true) }
            answers = listOf(sorts, words("The photos are sorted."))
            val done = run(plan("Sort my photos"))
            assertEquals("ok", done.status)
            val (by, end) = state(db.dao().messagesOnce(done.conversationId!!))
            assertTrue(end is ComputerWorkState.Ended && by.byRule)

            // Android stopped a run just after the job began, and starts it again under the same id. The job is the one of before.
            chats.clear(); prefs.update { it.copy(autoMode = false) }
            answers = listOf(sorts, words("The photos wait."))
            val again = plan("Sort my photos"); val work = UUID.randomUUID(); val jobs = ComputerBuild.pretend!!.jobs.works.size
            stoppedAt(again, work, "computer_sort")
            assertEquals("the job is there", jobs + 1, ComputerBuild.pretend!!.jobs.works.size)
            val r2 = run(again, work)
            assertEquals("no second job", jobs + 1, ComputerBuild.pretend!!.jobs.works.size)
            assertEquals("one card", 1, db.dao().messagesOnce(r2.conversationId!!).count { it.kind == JobNote.KIND })
            assertEquals("the model was asked for the job once", 2, chats.size)
        } finally { ComputerStore.get(app).disconnect("pretend-1"); ComputerBuild.given(app, "") }
    }

    /** The answer was cut off or is made anew. Its job is there, so the AI hears how it ended, and what the person took back since. */
    @Test fun aJobIsToldAndNotDoneTwice() = runBlocking {
        ComputerBuild.given(app, "pretend:jobs")
        try {
            val book = ComputerStore.get(app); val line = ComputerBuild.pretend!!.line("pretend-1")
            book.connected("pretend-1", book.meets("pretend-1", "key-1", typed = false), line.hello()!!, 1000)
            val note = ComputerBuild.pretend!!.jobs.notes.single { it.work == "w-asks" }.copy(what = ComputerWhat.Sort(ComputerWhatSortInner("f-1", by = ComputerSortBy.Month)), folder = "Photos 2026")
            ComputerBuild.pretend!!.jobs.call(ComputerCall.Allow(ComputerAllow("w-asks", "o-1", yes = true, rule = false)))
            ComputerDesk.of(app, "pretend-1").refresh()
            db.dao().upsert(Conversation("c-again", "Photos", 1, 1))
            suspend fun ask(text: String, at: Long) = db.dao().insert(Message(conversationId = "c-again", role = "user", content = text, createdAt = at))
            ask("Sort my photos", 1)
            val row = db.dao().insert(Message(conversationId = "c-again", role = "system", content = note.copy(yes = true).encode(), createdAt = 2, kind = JobNote.KIND))
            val jobs = ComputerBuild.pretend!!.jobs.works.size
            answers = listOf(calls("computer_sort" to """{"folder":"Photos 2026","by":"month"}"""), words("They are sorted."), words("Yes, they are back."))
            Agent(app).run("c-again", db.dao().messagesOnce("c-again"), null, useTools = true) { fail0(it) }
            assertTrue("It was done before this call" in chats.last().toString()); assertEquals(jobs, ComputerBuild.pretend!!.jobs.works.size)
            db.dao().messagesOnce("c-again").single { it.id == row }.let { m -> db.dao().update(m.copy(content = JobNote.of(m.content)!!.copy(undone = 0, undoneAt = 5).encode())) }
            ask("Are they back?", 6)
            Agent(app).run("c-again", db.dao().messagesOnce("c-again"), null, useTools = true) { fail0(it) }
            assertTrue("took back a job at the computer" in chats.last().toString()); assertEquals("the start stays", chats.first().toString().substringBefore("Sort my photos"), chats.last().toString().substringBefore("Sort my photos"))
        } finally { ComputerStore.get(app).disconnect("pretend-1"); ComputerBuild.given(app, "") }
    }
    private fun fail0(e: AgentEvent) = assertFalse("nobody is asked", e is AgentEvent.Gate)

    /** The person types it on the card. No chat, no model and no other yes has it. */
    @Test fun aPasswordGoesFromTheCardToTheComputerAndNowhereElse() = runBlocking {
        ComputerBuild.given(app, "pretend:jobs")
        try {
            val book = ComputerStore.get(app); val line = ComputerBuild.pretend!!.line("pretend-1")
            book.connected("pretend-1", book.meets("pretend-1", "key-1", typed = false), line.hello()!!, 1000)
            ComputerDesk.of(app, "pretend-1").refresh()
            prefs.update { it.copy(autoMode = true) }
            val open = calls("computer_website" to """{"do":"open","address":"library.example/login"}""")
            val secret = calls("computer_act" to """{"do":"secret","number":2,"text":"guess"}""")
            answers = listOf(open, secret, words("You are signed in."))
            db.dao().upsert(Conversation("c-secret", "Library", 1, 1))
            db.dao().insert(Message(conversationId = "c-secret", role = "user", content = "Sign in at the library", createdAt = 1))
            val seen = mutableListOf<AgentEvent>()
            Agent(app).run("c-secret", db.dao().messagesOnce("c-secret"), null, useTools = true) {
                seen += it
                if (it is AgentEvent.Gate) {
                    val id = Gates.openFlow.value.single().id
                    assertFalse("a yes without the words does nothing", Gates.resolve(id, allow = true))
                    it.secret!!.type("Fern-4711"); assertTrue(Gates.resolve(id, allow = true))
                }
            }
            val gate = seen.filterIsInstance<AgentEvent.Gate>().single()
            assertEquals("Type the password for library.example", gate.summary.substringBefore('\n'))
            assertEquals("Fern-4711", ComputerBuild.pretend!!.jobs.secret)
            assertTrue("what stands on the page is told", "Library card\\\", has" in chats.last().toString() && "Stay signed in" in chats.last().toString())
            assertFalse(chats.toString().contains("Fern-4711")); assertFalse(seen.toString().contains("Fern-4711"))
            assertFalse(db.dao().messagesOnce("c-secret").toString().contains("Fern-4711"))
            assertEquals("", gate.secret!!.text.value)
            val steps = seen.filterIsInstance<AgentEvent.Steps>().last().steps
            assertTrue("the person said yes, not auto mode", steps.size == 2 && steps.none { it.decision == "auto" })

            // Nobody is there to type it.
            shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
            chats.clear(); answers = listOf(open, secret, words("It needs your password."))
            val r = run(plan("Look at my loans"))
            assertTrue("nobody was there" in chats.last().toString()); assertNotEquals("failed", r.status)
        } finally { ComputerStore.get(app).disconnect("pretend-1"); ComputerBuild.given(app, "") }
    }

    /** Red while a step stayed open that a later call of the run had done: "Go on" then did it twice. */
    @Test fun aMissedOkThatWasMadeGoodInTheSameRunLeavesNothingOpen() = runBlocking {
        articles()
        shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        // The person allows the tool while the run goes on.
        before = { n -> if (n == 1) prefs.update { it.copy(toolPerm = mapOf("articles__save" to "auto")) } }
        answers = listOf(calls("articles__save" to """{"title":"Trains","part":1}"""), calls("articles__save" to """{"part": 1, "title": "Trains"}"""), words("Saved."))
        val r = run(plan("Save the article of the day"))
        assertEquals(listOf("save"), toolCalls.toList())
        assertEquals("ok", r.status)
        assertNull(db.dao().messagesOnce(r.conversationId!!).last().toolJson)
        // Another article is another call.
        chats.clear(); toolCalls.clear(); prefs.update { it.copy(toolPerm = emptyMap()) }
        answers = listOf(calls("articles__save" to """{"title":"Trains"}"""), calls("articles__save" to """{"title":"Boats"}"""), words("Saved."))
        val other = run(plan("Save the article of the day"))
        assertEquals(listOf("save"), toolCalls.toList()); assertEquals("open", other.status)
    }

    @Test fun aRunStartedAgainAfterItWasKilledGetsNoOtherTry() = runBlocking {
        val id = plan(EVERY_MORNING); val work = UUID.randomUUID()
        answers = listOf(words(ASKS), words("Never read"), words(ASKS))
        stopped(id, work, 1)
        assertEquals(RunHistory.ASKS, run(id, work).status)
        assertEquals("the first took the try and was stopped in it", 3, chats.size)
        // The run of the next day is another work.
        chats.clear(); answers = listOf(words(ASKS), words("Nothing was saved yesterday."))
        assertEquals("ok", run(id).status)
        assertEquals(2, chats.size)
    }

    /** Android stops the run while [at] goes on: a request to the model by its number, or the first call of a tool of the server when null. */
    private suspend fun stopped(id: Long, work: UUID, at: Int?) = kotlinx.coroutines.coroutineScope {
        val w = TestListenableWorkerBuilder<AutomationWorker>(app).setId(work).setInputData(workDataOf("id" to id)).build()
        val job = async(kotlinx.coroutines.Dispatchers.IO, kotlinx.coroutines.CoroutineStart.LAZY) { w.doWork() }
        if (at == null) called = { job.cancel() } else before = { n -> if (n == at) job.cancel() }
        job.join(); called = {}; before = {}
        assertTrue("it was stopped", job.isCancelled)
    }

    /** A run that was stopped in the middle of [tool]: what the tool did is done, and nobody wrote it down. */
    private suspend fun stoppedAt(id: Long, work: UUID, tool: String) {
        stopped(id, work, 1)
        val row = db.workSteps().of("run:$work").single { it.step == "0.0" }
        assertTrue(row.result, tool.replaceFirst('_', '.') in row.result)
        db.workSteps().put(row.copy(state = WorkStep.REPEATS)); chats.removeAt(1)
    }

    @Test fun aReminderThatWasSetAndNotWrittenDownIsFoundAgain() = runBlocking {
        prefs.update { it.copy(toolPerm = mapOf("reminder_add" to "auto")) }
        db.reminders().allOnce().forEach { db.reminders().delete(it.id) }
        answers = listOf(calls("reminder_add" to """{"title":"Water the ferns","due":"${java.time.LocalDateTime.now().plusDays(1).withNano(0)}"}"""), words("The reminder is set."))
        val id = plan("Remind me to water the ferns"); val work = UUID.randomUUID()
        stoppedAt(id, work, "reminder_add")
        assertEquals("ok", run(id, work).status)
        assertEquals(1, db.reminders().allOnce().size)
    }

    /** The server got the call and nobody heard its answer. */
    @Test fun aStepThatMayHaveBeenDoneIsNotDoneAgainByItself() = runBlocking {
        articles(mapOf("articles__save" to "auto"))
        val save = "articles__save" to """{"title":"Trains"}"""
        answers = listOf(calls(save), calls(save), words("It may have been saved already."))
        val id = plan("Save the article of the day"); val work = UUID.randomUUID()
        stopped(id, work, null)
        val r = run(id, work)
        assertEquals("saved once, also when the model asks for the same again", listOf("save"), toolCalls.toList())
        assertEquals(RunHistory.UNSURE, r.status); assertTrue(r.needsYou)
        assertTrue("the model hears that nobody knows", CutStep.TOLD in chats[1].messages().last().text("content"))
        val m = db.dao().messagesOnce(r.conversationId!!).last(); val step = Json.decodeFromString<List<ToolStep>>(m.toolJson!!).single()
        assertEquals(CutStep.UNSURE to CutStep.LINE, step.status to step.result)
        assertEquals("Morning reading needs a look", notice(id).title())
        val row = ActionsStore.snapshot(app, db).rows.single { (it.input.target as? ActionTarget.RunStop)?.automationId == id }.input
        assertEquals("Morning reading needs a look" to "Look", row.title to row.primaryButton)
        assertTrue(CutStep.WAITS in SelfHelpApp.report(app, "runs")!!)
        assertEquals("its line in Chats", listOf(r.conversationId), db.runs().chatsThat(RunHistory.UNSURE).first())
        ActionsStore.runLooked(db, r.conversationId!!)
        assertEquals("opened, so it had its look", emptyList<String>(), db.runs().chatsThat(RunHistory.UNSURE).first())
        // Do it again is the person's word.
        val done = Agent(app).rerun(step, r.conversationId!!) { if (it is AgentEvent.Gate) Gates.resolve(Gates.openFlow.value.single().id, allow = true) }
        assertEquals("done", done.status); assertEquals(2, toolCalls.size)
    }

    @Test fun aStepThatOnlyReadsIsDoneAgainWithoutAWord() = runBlocking {
        articles()
        answers = listOf(calls(LIST), words("Saved yesterday: A guide to slow trains."))
        val id = plan(EVERY_MORNING); val work = UUID.randomUUID()
        stopped(id, work, null)
        val r = run(id, work)
        assertEquals(listOf("list", "list"), toolCalls.toList()); assertEquals("the model is not asked for it again", 2, chats.size)
        assertEquals("ok", r.status); assertEquals("Morning reading", notice(id).title())
    }

    @Test fun aRunIsGivenUpAfterThreeStartsAndSaysSo() = runBlocking {
        articles(mapOf("articles__list" to "auto", "articles__save" to "auto"))
        reply = { b -> if (b.messages().none { it.text("role") == "tool" }) calls(LIST) else words("Never read") }
        val id = plan(EVERY_MORNING); val work = UUID.randomUUID()
        for (n in 1..3) stopped(id, work, n)
        val r = run(id, work)
        assertEquals("the fourth start asks nobody", 4, chats.size); assertEquals(listOf("list"), toolCalls.toList())
        assertEquals("fault", r.status); assertEquals("Morning reading did not finish", notice(id).title())
        val rows = db.dao().messagesOnce(r.conversationId!!)
        assertEquals(listOf(EVERY_MORNING, RunSteps.GAVE_UP), rows.map { it.content })
        assertEquals("what it did is in the chat", listOf("done"), Json.decodeFromString<List<ToolStep>>(rows.last().toolJson!!).map { it.status })
        assertEquals(emptyList<String>(), left(work))
    }

    @Test fun aRunThatWasStoppedAfterItsLastWordsIsNotToldTwice() = runBlocking {
        answers = listOf(words("Two articles were saved."))
        val id = plan(EVERY_MORNING); val work = UUID.randomUUID()
        val r = run(id, work); assertEquals("ok", r.status)
        // The system never heard of the end, so it starts the run once more.
        run(id, work)
        assertEquals(1, chats.size); assertEquals(1, db.runs().allOnce().count { it.automationId == id })
        assertEquals(listOf("user", "assistant"), db.dao().messagesOnce(r.conversationId!!).map { it.role })
    }

    @Test fun aStoppedRunWhoseChatWasDeletedDoesNothingMore() = runBlocking {
        prefs.update { it.copy(toolPerm = mapOf("reminder_add" to "auto")) }
        reply = { calls("reminder_add" to """{"title":"Water the ferns","due":"${java.time.LocalDateTime.now().plusDays(1).withNano(0)}"}""") }
        val id = plan("Remind me to water the ferns"); val work = UUID.randomUUID()
        stopped(id, work, 1)
        val asked = chats.size; val chat = db.workSteps().one("run:$work", "")!!.result
        db.dao().deleteConversation(chat)
        val w = TestListenableWorkerBuilder<AutomationWorker>(app).setId(work).setInputData(workDataOf("id" to id, "now" to true)).build()
        assertEquals(ListenableWorker.Result.success(), w.doWork())
        assertEquals("nobody is asked", asked, chats.size); assertNull(db.dao().conversation(chat)); assertEquals(emptyList<String>(), left(work))
    }

    @Test fun stepsOfWorkThatIsGoneAreDroppedAfterSevenDays() = runBlocking {
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val now = System.currentTimeMillis(); val old = "run:${UUID.randomUUID()}"; val young = "run:${UUID.randomUUID()}"
        db.workSteps().begin(old, "0.0", WorkStep.BEGUN, "", now - WorkStep.KEEP_MS - 1); db.workSteps().begin(young, "0.0", WorkStep.BEGUN, "", now - WorkStep.KEEP_MS + 60_000)
        RunSteps.sweep(app)
        assertEquals(0 to 1, db.workSteps().of(old).size to db.workSteps().of(young).size)
    }

    /** The server goes away after the first step: a stop like any other. */
    @Test fun aRunWhoseServerWentAwayGoesOnWhenItIsBack() = runBlocking {
        articles(mapOf("articles__save" to "auto"))
        reply = { b -> if (b.messages().none { it.text("role") == "tool" }) calls(SAVE) else MockResponse().setResponseCode(503) }
        val id = plan("Save the article of the day"); val work = UUID.randomUUID()
        assertEquals(ListenableWorker.Result.retry(), start(id, work))
        assertTrue("nobody is told yet", nm.activeNotifications.none { it.id == (id * 7 + 1).toInt() }); assertEquals(0, db.runs().allOnce().count { it.automationId == id })
        reply = { words("It is saved.") }
        val r = run(id, work)
        assertEquals("ok" to "It is saved.", r.status to r.text); assertEquals("saved once", listOf("save"), toolCalls.toList())
        assertEquals(listOf("user", "assistant"), db.dao().messagesOnce(r.conversationId!!).map { it.role })
    }

    @Test fun aServerThatStaysAwayEndsTheRunWithItsThirdStart() = runBlocking {
        articles(mapOf("articles__save" to "auto"))
        reply = { b -> if (b.messages().none { it.text("role") == "tool" }) calls(SAVE) else MockResponse().setResponseCode(503) }
        val id = plan("Save the article of the day"); val work = UUID.randomUUID()
        repeat(2) { assertEquals(ListenableWorker.Result.retry(), start(id, work)) }
        val r = run(id, work)
        assertEquals("fault", r.status); assertEquals("Morning reading did not finish", notice(id).title()); assertEquals(listOf("save"), toolCalls.toList())
        assertEquals("its chat has what was done", listOf("done"), Json.decodeFromString<List<ToolStep>>(db.dao().messagesOnce(r.conversationId!!).last().toolJson!!).map { it.status })
        assertEquals(emptyList<String>(), left(work))
    }

    @Test fun aKeyThatIsRefusedEndsTheRunAtOnce() = runBlocking {
        articles(mapOf("articles__save" to "auto"))
        reply = { b -> if (b.messages().none { it.text("role") == "tool" }) calls(SAVE) else MockResponse().setResponseCode(401) }
        val id = plan("Save the article of the day"); val r = run(id)
        assertEquals("fault", r.status); assertEquals("Morning reading did not finish", notice(id).title())
    }

    /** Red while a stopped run began from the top in another chat: the reminder was set twice. */
    @Test fun aStoppedRunGoesOnInItsChatAndDoesNothingTwice() = runBlocking {
        prefs.update { it.copy(toolPerm = mapOf("reminder_add" to "auto")) }
        db.reminders().allOnce().forEach { db.reminders().delete(it.id) }
        val due = java.time.LocalDateTime.now().plusDays(1).withNano(0)
        val sets = calls("reminder_add" to """{"title":"Water the ferns","due":"$due"}""")
        // A model that hears nothing of the reminder sets it.
        reply = { b -> if (b.messages().none { it.text("role") == "tool" }) sets else words("The reminder is set.") }
        val id = plan("Remind me to water the ferns"); val work = UUID.randomUUID()
        stopped(id, work, 1)
        val r = run(id, work)
        assertEquals("one reminder", listOf("Water the ferns"), db.reminders().allOnce().map { it.text })
        assertEquals("one chat", 1, db.dao().allConversations().count { it.id.startsWith("auto-$id-") })
        assertEquals("the model goes on where it was", chats[1]["messages"], chats[2]["messages"])
        assertEquals(listOf("ok", "The reminder is set."), listOf(r.status, r.text))
        assertEquals("nothing is left of the steps", emptyList<String>(), left(work))
        assertEquals(listOf("user", "assistant"), db.dao().messagesOnce(r.conversationId!!).map { it.role })
    }

    private suspend fun told(chat: String) = db.turns().of(chat).single().rounds
    private fun steps(m: Message) = Json.decodeFromString<List<ToolStep>>(m.toolJson!!)

    /** Its chat goes on with what the person writes there, and the model must not take a call that may have been done for one that never ran. */
    @Test fun aRunThatIsGivenUpSaysOfItsCutStepThatNobodyKnows() = runBlocking {
        articles(mapOf("articles__save" to "auto"))
        answers = listOf(calls(SAVE))
        val id = plan("Save the article of the day"); val work = UUID.randomUUID()
        stopped(id, work, null)
        // Two more starts that were stopped before they came to anything.
        db.workSteps().put(db.workSteps().one("run:$work", "")!!.copy(tries = WorkStep.MAX_STARTS))
        val r = run(id, work)
        assertEquals(listOf("save"), toolCalls.toList()); assertEquals(RunHistory.UNSURE, r.status)
        val log = told(r.conversationId!!)
        assertTrue(log, CutStep.TOLD in log); assertFalse(log, "[Not run." in log)
    }

    /** Between two starts the person took their "Always" back. */
    @Test fun aCutStepAsksWhenItsYesWasTakenBack() = runBlocking {
        articles(); shadowOf(app).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        answers = listOf(calls(LIST), words("I could not look."))
        val id = plan(EVERY_MORNING); val work = UUID.randomUUID()
        stopped(id, work, null)
        prefs.update { it.copy(toolPerm = emptyMap()) }
        run(id, work)
        assertEquals("only the call of before", listOf("list"), toolCalls.toList())
    }

    /** The server was taken out of the settings before the next start. What was done stays told. */
    @Test fun aRunThatCannotGoOnStillShowsWhatMayHaveBeenDone() = runBlocking {
        articles(mapOf("articles__save" to "auto"))
        answers = listOf(calls(SAVE))
        val id = plan("Save the article of the day"); val work = UUID.randomUUID()
        stopped(id, work, null)
        prefs.update { it.copy(servers = emptyList(), jobs = emptyMap()) }
        val r = run(id, work)
        assertEquals(RunHistory.UNSURE, r.status); assertEquals("Morning reading did not finish", notice(id).title())
        assertEquals(listOf(CutStep.UNSURE), steps(db.dao().messagesOnce(r.conversationId!!).last()).map { it.status })
    }

    /** Run now, or the next day, took the place of a run that was stopped. */
    @Test fun aRunThatWasReplacedSaysHowFarItCame() = runBlocking {
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(app)
        articles(mapOf("articles__save" to "auto"))
        answers = listOf(calls(SAVE), words("Nothing to save."))
        val id = plan("Save the article of the day"); val work = UUID.randomUUID()
        stopped(id, work, null)
        val chat = db.workSteps().one("run:$work", "")!!.result
        RunSteps.sweep(app)
        val end = db.dao().messagesOnce(chat).last()
        assertEquals("assistant", end.role); assertEquals(listOf(CutStep.UNSURE), steps(end).map { it.status })
        assertEquals("Morning reading needs a look", nm.activeNotifications.single { it.id == (id * 7 + 2).toInt() }.notification.title()); assertEquals(emptyList<WorkStep>(), db.workSteps().of("run:$work"))
        assertEquals("ok", run(id).status)
        assertEquals("the next run does not hide it", listOf(chat), db.runs().chatsThat(RunHistory.UNSURE).first())
        ActionsStore.runLooked(db, chat); assertEquals(emptyList<String>(), db.runs().chatsThat(RunHistory.UNSURE).first())
    }

    /** After a restart of the phone or an update all alarms are planned anew. The run that waits for its next start stays. */
    @Test fun planningAnewLeavesARunThatWasStoppedAlone() = runBlocking {
        androidx.work.testing.WorkManagerTestInitHelper.initializeTestWorkManager(app)
        val wm = androidx.work.WorkManager.getInstance(app)
        articles(mapOf("articles__save" to "auto"))
        reply = { b -> if (b.messages().none { it.text("role") == "tool" }) calls(SAVE) else MockResponse().setResponseCode(503) }
        val id = plan("Save the article of the day"); Scheduler.schedule(app, db.dao().automation(id)!!)
        fun info() = wm.getWorkInfosForUniqueWork("auto-$id").get().last()
        val work = info().id
        androidx.work.testing.WorkManagerTestInitHelper.getTestDriver(app)!!.apply { setInitialDelayMet(work); setAllConstraintsMet(work) }
        kotlinx.coroutines.withTimeout(20_000) { wm.getWorkInfoByIdFlow(work).first { it != null && it.state == androidx.work.WorkInfo.State.ENQUEUED && it.runAttemptCount > 0 } }
        Scheduler.reschedule(app)
        assertEquals(work to false, info().let { it.id to it.state.isFinished })
    }

    @Test fun deletingAChatDeletesWhatItsRunHadWrittenDown() = runBlocking {
        articles(mapOf("articles__save" to "auto")); answers = listOf(calls(SAVE))
        val id = plan("Save the article of the day"); val work = UUID.randomUUID()
        stopped(id, work, null)
        ChatFiles.deleteChat(app, db, db.workSteps().one("run:$work", "")!!.result)
        assertEquals("only that it was begun", listOf(""), db.workSteps().of("run:$work").map { it.step })
    }

    /** The person pressed Stop while the call was on its way. */
    @Test fun aChatThatWasStoppedInACallDoesNotSayThatItNeverRan() = runBlocking {
        articles(mapOf("articles__save" to "auto")); answers = listOf(calls(SAVE))
        db.dao().upsert(Conversation("c-stop", "Articles", 1, 1)); db.dao().insert(Message(conversationId = "c-stop", role = "user", content = "Save it", createdAt = 1))
        var last = emptyList<ToolStep>()
        kotlinx.coroutines.coroutineScope {
            val job = async(kotlinx.coroutines.Dispatchers.IO, kotlinx.coroutines.CoroutineStart.LAZY) { Agent(app).run("c-stop", db.dao().messagesOnce("c-stop"), null, useTools = true) { if (it is AgentEvent.Steps) last = it.steps } }
            called = { job.cancel() }; job.join(); called = {}
        }
        assertEquals(listOf("running"), last.map { it.status })
        val log = told("c-stop"); assertTrue(log, CutStep.TOLD in log)
        // A model that calls for the same again when it goes on does not get it.
        var again = 0; chats.clear(); called = { again++ }; answers = listOf(calls(SAVE), words("It may have been saved."))
        db.dao().insert(Message(conversationId = "c-stop", role = "user", content = Fault.GO_ON, createdAt = 3))
        Agent(app).run("c-stop", db.dao().messagesOnce("c-stop"), null, useTools = true) {}
        called = {}; assertEquals(0, again)
    }

    @Test fun withoutASureAnswerTheRunCountsAsToday() = runBlocking {
        for ((name, set) in listOf<Pair<String, () -> Unit>>("no decision model" to { serve() }, "busy" to { serve(DECISION); chance = { null } }, "unsure" to { serve(DECISION); chance = { 0.4 } })) {
            chats.clear(); set(); answers = listOf(words(ASKS))
            val id = plan(EVERY_MORNING)
            assertEquals(name, "ok", run(id).status)
            assertEquals(name, 1, chats.size)
            assertEquals(name, "Morning reading", notice(id).title())
        }
    }

    @Test fun theWordsAndLimitsAreTheSameOnBothPhones() {
        assertEquals(v.text("line"), RunCheck.LINE); assertEquals(v.text("question"), RunCheck.QUESTION); assertEquals(v.text("again"), RunCheck.AGAIN)
        assertEquals(v["options"]!!.jsonObject.mapValues { it.value.jsonPrimitive.content }, RunCheck.OPTIONS)
        assertEquals(v.text("title"), RunCheck.title(v.text("name"))); assertEquals(v.text("waits"), RunCheck.WAITS)
        for (c in v["scores"]!!.jsonArray.map { it.jsonObject }) {
            val s = Scored.Of(buildJsonObject { putJsonObject(RunCheck.NAME) { put("probabilities", c["odds"]!!) } })
            assertEquals(c.text("name"), c["asks"]!!.jsonPrimitive.boolean, RunCheck.asks(s))
        }
        assertFalse(RunCheck.asks(Scored.Missing) || RunCheck.asks(Scored.Silent))
        for (c in v["states"]!!.jsonArray.map { it.jsonObject }) assertEquals(c["state"], RunCheck.state(c.text("task"), c.text("answer")))
        for (c in v["calls"]!!.jsonArray.map { it.jsonObject }) {
            fun on(k: String) = c[k]?.jsonPrimitive?.boolean == true
            assertEquals("$c", on("reads"), RunCheck.reads(c.text("tool"), c.text("op"), on("marked"), on("billed")))
        }
    }

    @Test fun theDraftOfARunAsksForNoWordAboutWhen() {
        val told = RunDraft.system("web_search", LocalDate.of(2026, 12, 24), "en")
        assertTrue(told, "in any language, no word about when or how often it runs" in told)
        val raw = """{"name":"Saved yesterday","prompt":"Tell me what I saved yesterday.","kind":"daily","weekday":"","hour":7,"minute":0,"date":"","tools":[],"needs_place":false}"""
        val d = RunDraft.parse(raw, "every day at 7 tell me what I saved yesterday", emptySet())!!
        assertEquals(listOf("Tell me what I saved yesterday.", "daily", 7), listOf(d.prompt, d.kind, d.hour))
    }

    /** Any tool of a connected service asks first unless the person allowed it. */
    private suspend fun articles(perm: Map<String, String> = mapOf("articles__list" to "auto")) {
        db.dao().insert(McpServer(id = ARTICLES, name = "Articles", url = server.url("/mcp/articles").toString()))
        prefs.update { it.copy(toolPerm = perm) }
    }

    private companion object {
        const val ARTICLES = 710_001L
        const val EVERY_MORNING = "Every morning list the articles I saved yesterday"
        const val ASKS = "Shall I set this up for every morning at 7:30?"
        val LIST = "articles__list" to "{}"
        val SAVE = "articles__save" to "{}"
        val DOCUMENT = "document_write" to """{"name":"List","text":"Two articles"}"""
        val DOCUMENT_BAD = "document_write" to """{"name":"List","kind":"docx","text":"Two articles"}"""
        const val CHAT = """{"id":"deepseek","owned_by":"roundhouse-alias","modality":"text","context_length":128000,"supported_parameters":["tools","max_tokens","temperature"],"roundhouse":{"kind":"alias","target":{"kind":"cloud","model":"go/deepseek"},"runs":"cloud","caps":{"vision":true,"reasoning":true}}}"""
        const val DRAWS = """{"id":"image","owned_by":"roundhouse-alias","modality":"image_generation","name":"image","roundhouse":{"kind":"alias","target":{"kind":"model","model":"small-painter"}}}"""
        const val DECISION = """{"id":"decision","owned_by":"roundhouse-alias","modality":"text","name":"decision","context_length":6000,"supported_parameters":["encoding_format"],"roundhouse":{"kind":"alias","target":{"kind":"model","model":"small-judge"},"caps":{"decision":true}}}"""

        fun JsonObject.text(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
        fun JsonObject.messages() = this["messages"]!!.jsonArray.map { it.jsonObject }
        fun json(text: String) = MockResponse().setHeader("Content-Type", "application/json").setBody(text)
        private fun stream(delta: JsonObject, finish: String): MockResponse {
            fun chunk(d: JsonObject, end: String?) = buildJsonObject {
                put("model", "stand-in")
                putJsonArray("choices") { addJsonObject { put("index", 0); put("delta", d); if (end != null) put("finish_reason", end) } }
            }
            return MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: ${chunk(delta, null)}\n\ndata: ${chunk(JsonObject(emptyMap()), finish)}\n\ndata: [DONE]\n\n")
        }
        fun words(text: String) = stream(buildJsonObject { put("content", text) }, "stop")
        fun calls(c: Pair<String, String>) = stream(buildJsonObject {
            putJsonArray("tool_calls") { addJsonObject { put("index", 0); put("id", "call_1"); put("type", "function"); putJsonObject("function") { put("name", c.first); put("arguments", c.second) } } }
        }, "tool_calls")
    }
}
