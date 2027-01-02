package app.caboose.ui

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.agent.Answer
import app.caboose.agent.Catalog
import app.caboose.agent.Fault
import app.caboose.agent.ImageChange
import app.caboose.agent.Made
import app.caboose.agent.SavedList
import app.caboose.agent.Source
import app.caboose.agent.ToolStep
import app.caboose.audio.Listen
import app.caboose.calendar.CalendarAdd
import app.caboose.calendar.DavServer
import app.caboose.calendar.EventResults
import app.caboose.calendar.IcalWrite
import app.caboose.calendar.RemoteCalendar
import app.caboose.calendar.Written
import app.caboose.computer.JobNote
import app.caboose.computer.SignInNote
import app.caboose.data.AppDb
import app.caboose.data.ChatFiles
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.SavedSteps
import app.caboose.folders.FolderMail
import app.caboose.mail.MailAccount
import app.caboose.mail.MailHub
import app.caboose.mail.MailPrefs
import app.caboose.mail.MailState
import app.caboose.net.Json
import app.caboose.net.RhModel
import app.caboose.shop.GiftChats
import app.caboose.shop.GiftTarget
import app.caboose.turns.Away
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** What the chat view model keeps when a new or temporary chat is left. Robolectric runs it on the main looper of the test. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class ChatVmNavTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val store = ViewModelStore()

    private fun vm(key: String = "chat"): ChatVm = ViewModelProvider(store, object : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T
    }).get(key, ChatVm::class.java)

    /** Runs the main looper until [done], with a bound that only matters on failure. Room and the turn answer on other threads. */
    private fun until(done: () -> Boolean) {
        val end = System.nanoTime() + 10_000_000_000L
        while (!done()) { check(System.nanoTime() < end) { "not reached in 10 s" }; shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
    }

    /** Takes every thread that reads in the background until [work] is done. */
    private fun whileNothingIsRead(work: () -> Unit) = runBlocking {
        val threads = maxOf(64, Runtime.getRuntime().availableProcessors()); val taken = CountDownLatch(threads); val go = CountDownLatch(1)
        repeat(threads) { launch(Dispatchers.IO) { taken.countDown(); go.await() } }
        try { assertTrue("no thread was free", taken.await(10, TimeUnit.SECONDS)); work() } finally { go.countDown() }
    }

    @Before fun clean() = runBlocking {
        TestKeyStore.install()
        // A sent message writes the journal, which CabooseApp sets up. Without it the turn fails into the next test that runs.
        Away.attach(app)
        AppDb.get(app).dao().clearMessages(); AppDb.get(app).dao().clearConversations()
        Prefs.get(app).update { it.copy(chatSeen = emptyMap(), chatUsed = emptyMap()) }
    }

    @After fun tidy() {
        store.end()
        runBlocking { AppDb.get(app).dao().clearMessages(); AppDb.get(app).dao().clearConversations() }
    }

    @Test fun anEmptyNewChatAddsNoRowAndKeepsTheDraft() {
        lateinit var chat: ChatVm
        chat = vm()
        chat.newChat(); chat.typed("A draft for later")
        runBlocking { assertEquals(0, AppDb.get(app).dao().allConversations().size) }
        // Back to the list does not touch the chat view model: still no chat and the draft stays.
        assertNull(chat.convId.value)
        assertTrue(chat.messages.value.isEmpty())
        chat.newChat()
        assertEquals("A draft for later", chat.draft.value)
        assertTrue(runBlocking { AppDb.get(app).dao().allConversations().isEmpty() })
    }

    /** Without a network the card keeps its Undo. A second tap before the first is done takes nothing out twice. */
    @Test fun undoOfAnEventWaitsForTheConnectionAndCountsOneTap() {
        val dav = DavServer(); val at = dav.calendar.href; val uid = "00000000-0000-4000-8000-000000000001@caboose"
        val core = MailHub.accounts(app).save(MailAccount(address = "alex@post.example", imapHost = "imap.post.example", smtpHost = "smtp.post.example", secret = "x"), "", 1)
        fun calendar(href: String) = core.store.update { MailPrefs(state = MailState.write(MailState.Connected), caldavCalendars = listOf(RemoteCalendar(href, "Home", href, account = "alex@post.example"))) }
        dav.set("/cal/tea.ics", IcalWrite.event(uid, "Tea", 1_799_330_400_000, 1_799_334_000_000, false, "", ""))
        fun card(home: String) = Message(id = 7, conversationId = "c", role = "assistant", content = "Added 1 event to Home", createdAt = 1, kind = CalendarAdd.KIND,
            made = Json.encodeToString(listOf(Written(0, "Tea", 1_799_330_400_000, "call", home + "tea.ics", dav.tag("/cal/tea.ics"), core.id, home, uid, added = true))))
        val dao = AppDb.get(app).dao(); val none = "http://127.0.0.1:1/cal/"
        runBlocking { dao.upsert(Conversation("c", "Tea", 1, 1)); dao.insert(card(none)) }
        val chat = vm(); val said = java.util.concurrent.CopyOnWriteArrayList<String>(); fun undo(m: Message) = chat.events.undo(EventResults.of(listOf(m)).single())
        val hears = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { chat.notice.collect { said += it } }
        try {
            chat.open("c"); until { chat.convId.value == "c" }
            calendar(none); undo(card(none)); until { said.isNotEmpty() }
            assertEquals(listOf("Nothing was taken back. The calendar of your mail account cannot be reached. Try Undo again when you are online."), said)
            assertEquals(CalendarAdd.KIND, runBlocking { dao.messagesOnce("c") }.single().kind)
            said.clear(); calendar(at); runBlocking { dao.update(card(at)) }
            until { undo(card(at)); undo(card(at)); said.isNotEmpty() }
            // The last tap waits behind the ones before it, so all are over when it is.
            val before = chat.viewModelScope.coroutineContext.job.children.toSet(); undo(card(at))
            val last = chat.viewModelScope.coroutineContext.job.children.filter { it !in before }.toList(); until { last.all { it.isCompleted } }
            assertEquals(listOf("The event is out of your calendar again."), said); assertEquals(1, dav.writes.size)
            assertEquals(CalendarAdd.OUT, runBlocking { dao.messagesOnce("c") }.single().kind)
        } finally { hears.cancel(); MailHub.accounts(app).remove(core.id); dav.web.shutdown() }
    }

    /** An image from before, edited by the model that draws, is made anew by the one that the server names for changes. */
    @Test fun anOldEditedImageIsRegeneratedByTheModelForChanges() {
        val web = MockWebServer(); val sent = java.util.concurrent.CopyOnWriteArrayList<Pair<String, String>>()
        web.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                val path = request.path.orEmpty()
                if (!path.startsWith("/v1/images/")) return okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                sent += path to request.body.readString(Charsets.ISO_8859_1)
                return okhttp3.mockwebserver.MockResponse().setBody("""{"data":[{"b64_json":"AQI="}]}""")
            }
        }
        web.start()
        val saved = Prefs.get(app).value; val dao = AppDb.get(app).dao(); val url = web.url("/").toString()
        val photo = java.io.File(app.filesDir, "invented.png").apply { writeBytes(byteArrayOf(1, 2, 3)) }
        fun edited(id: Long, from: Long) = Message(id, "c", "assistant", "a cat with a red hat", id, "image", "/none.png", model = "flux", made = ImageChange.encode(Made(42, Made.EDITED, from, words = "make the hat red", photo = true)))
        fun draws(id: String) = RhModel(id, "image_generation", id, false, vision = true)
        try {
            runBlocking {
                Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"), ModelJob.Images to JobPick("", "flux")), onboarded = true) }
                dao.upsert(Conversation("c", "Cat", 1, 1))
                dao.insert(Message(1, "c", "user", "make the hat red", 1, "image", photo.path)); dao.insert(edited(2, 1)); dao.insert(edited(3, 99))
            }
            Catalog.put(ModelServer.FIRST, SavedList(listOf(draws("flux"), draws("image-edit")), url = url, roundhouse = true), keep = false)
            val chat = vm(); chat.open("c"); until { chat.convId.value == "c" }
            fun again(m: Message): Message { val had = runBlocking { dao.messagesOnce("c") }.size; chat.drawAgain(m); until { runBlocking { dao.messagesOnce("c") }.size > had && !chat.busy }; return runBlocking { dao.messagesOnce("c") }.maxBy { it.id } }
            val new = again(edited(2, 1))
            assertEquals("image-edit" to Made.EDITED, new.model to ImageChange.decode(new.made)!!.how)
            assertTrue(sent.single().let { it.first == "/v1/images/edits" && "\r\n\r\nimage-edit\r\n" in it.second })
            // Without the photo only the words are left, and the model that was chosen draws them.
            val words = again(edited(3, 99).copy(model = "image-edit"))
            assertEquals("flux" to Made.REDRAWN, words.model to ImageChange.decode(words.made)!!.how); assertEquals("/v1/images/generations", sent.last().first)
        } finally { runBlocking { Prefs.get(app).update { saved } }; Catalog.forget(ModelServer.FIRST); GatewayLink.forget(ModelServer.FIRST); photo.delete(); web.shutdown() }
    }

    /** The picture of the chat and two photos, the second of them picked: the order holds when it is asked again and drawn again, and the reason for a refusal stays with the message. */
    @Test fun severalPicturesKeepTheirOrder() {
        val web = MockWebServer(); val sent = java.util.concurrent.CopyOnWriteArrayList<String>(); var code = 200
        web.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                if (request.path != "/v1/images/edits") return okhttp3.mockwebserver.MockResponse().setResponseCode(404)
                sent += request.body.readString(Charsets.ISO_8859_1)
                return if (code == 200) okhttp3.mockwebserver.MockResponse().setBody("""{"data":[{"b64_json":"AQI="}]}""") else okhttp3.mockwebserver.MockResponse().setResponseCode(code)
            }
        }
        web.start()
        val saved = Prefs.get(app).value; val dao = AppDb.get(app).dao(); val url = web.url("/").toString()
        val files = listOf("BENCH", "FACE", "HAT").map { n -> java.io.File(app.filesDir, "$n.jpg").apply { writeText(n) } }
        fun rows() = runBlocking { dao.messagesOnce("c") }
        fun orders() = sent.map { b -> Regex("BENCH|FACE|HAT").findAll(b).map { it.value }.toList() }
        val tag = ImageChange.ref(1, Source(1, null, files[0].path, "a bench"), true, 1)
        try {
            runBlocking {
                Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a"), ModelJob.Images to JobPick("", "flux")), onboarded = true) }
                dao.upsert(Conversation("c", "Bench", 1, 1))
                dao.insert(Message(1, "c", "assistant", "a bench", 1, "image", files[0].path, model = "flux", made = ImageChange.encode(Made(42))))
                files.drop(1).forEachIndexed { i, f -> dao.insert(Message(2L + i, "c", "user", "", 2, "image", f.path)) }
                dao.insert(Message(4, "c", "user", "swap the hats", 2, mediaPath = tag))
            }
            Catalog.put(ModelServer.FIRST, SavedList(listOf("flux", "image-edit").map { RhModel(it, "image_generation", it, false, vision = true) }, url = url, roundhouse = true), keep = false)
            val chat = vm(); chat.open("c"); until { chat.convId.value == "c" }
            fun after(tap: () -> Unit): Message { val had = rows().maxOf { it.id }; tap(); until { rows().maxOf { it.id } > had && !chat.busy }; return rows().maxBy { it.id } }
            val new = after { chat.regenerateFrom(rows().last()) }
            assertEquals("Edited from your photo, with the earlier image and another photo", ImageChange.label(ImageChange.decode(new.made)))
            val again = after { chat.drawAgain(new) }; assertEquals(ImageChange.decode(new.made)!!.with, ImageChange.decode(again.made)!!.with)
            assertEquals(List(2) { listOf("HAT", "BENCH", "FACE") }, orders())
            // Drawn again without one of them, it would be another picture.
            runBlocking { dao.update(rows().first { it.id == 2L }.copy(mediaPath = ChatFiles.DELETED)) }
            val notes = java.util.concurrent.CopyOnWriteArrayList<String>(); val hears = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { chat.notice.collect { notes += it } }
            chat.drawAgain(new); until { notes.isNotEmpty() && !chat.busy }; hears.cancel()
            assertEquals("Could not draw it again. A picture that it was made from is no longer in this chat.", notes.single()); assertEquals(2, sent.size)
            // The server turns several down: a card says so, and its button changes the picked one alone.
            runBlocking { dao.update(rows().first { it.id == 2L }.copy(mediaPath = files[1].path)); rows().filter { it.id > 4 }.forEach { dao.deleteMessage(it.id) }; dao.insert(Fault.row("c", "The connection was lost. Try again.", false)) }
            code = 400; val card = after { chat.regenerateFrom(rows().last()) }
            assertEquals(listOf("error", "The server did not take these pictures together. All are kept.", "the others"), listOf(card.kind, card.content, Fault.several(card)))
            assertEquals(listOf("image", "image", "image", "text", "error"), rows().map { it.kind })
            val twice = after { chat.regenerateFrom(card) }; assertEquals("trying again sends all", 3, orders().last().size); assertEquals("the others", Fault.several(twice))
            code = 200; val alone = after { chat.regenerateFrom(twice, alone = true) }
            assertEquals(listOf("HAT"), orders().last()); assertEquals("Edited from your photo", ImageChange.label(ImageChange.decode(alone.made))); assertTrue(rows().none { it.kind == "error" })
            after { chat.drawAgain(alone) }; assertEquals("drawn again in the same way", listOf("HAT"), orders().last())
        } finally { runBlocking { Prefs.get(app).update { saved } }; Catalog.forget(ModelServer.FIRST); GatewayLink.forget(ModelServer.FIRST); files.forEach { it.delete() }; web.shutdown() }
    }

    /** With Make a picture: which photo was picked as the one to change, and their order. */
    @Test fun thePhotoThatWasPickedIsStillPickedAfterARestart() {
        val dir = java.io.File(app.filesDir, "kept"); fun drafts() = Drafts(dir) { u -> java.io.File(u.path!!).inputStream() }
        val two = listOf("face", "hat").map { Attachment.Image(android.net.Uri.fromFile(java.io.File(app.filesDir, "$it.jpg").apply { writeText(it) }), it, turned = it == "hat") }
        runBlocking { drafts().put("a", Draft("swap", "Image", two))!!.join() }
        assertEquals(listOf("face" to false, "hat" to true), drafts().of("a").files.map { it as Attachment.Image; java.io.File(it.uri.path!!).readText() to it.turned })
        dir.deleteRecursively()
    }

    @Test fun aTemporaryChatStaysUntilAnotherChatOpens() {
        val now = System.currentTimeMillis()
        runBlocking { AppDb.get(app).dao().upsert(Conversation("saved", "Saved chat", now, now)) }
        lateinit var chat: ChatVm
        chat = vm()
        chat.newTemporaryChat(); chat.send("Secret words", emptyList(), "Text")
        // The messages are only read while someone looks at them, as the chat screen does.
        val looking = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined).launch { chat.messages.collect {} }
        until { chat.messages.value.isNotEmpty() }
        looking.cancel()
        chat.cancel()
        val tempId = chat.convId.value
        assertTrue(chat.temporary.value); assertNotNull(tempId)
        // Not in the saved database, and looking at the list does not drop it.
        assertTrue(runBlocking { AppDb.get(app).dao().allConversations().none { it.id == tempId } })
        assertTrue(chat.temporary.value); assertEquals(tempId, chat.convId.value)
        // Another chat ends it.
        chat.open("saved"); until { chat.convId.value == "saved" }
        assertFalse(chat.temporary.value)
        assertEquals("saved", chat.convId.value)
    }

    /** A run whose steps were saved as its worker saves them. The tool is of a server that is gone, so asking for a step ends it as failed and needs no server. */
    private fun ran(vararg steps: ToolStep): List<String> {
        runBlocking {
            AppDb.get(app).dao().upsert(Conversation("run", "Morning reading", 1, 1))
            AppDb.get(app).dao().insert(Message(conversationId = "run", role = "assistant", content = "It was not done.", createdAt = 1, toolJson = SavedSteps.encode(steps.toList())))
        }
        val chat = vm(); val said = java.util.concurrent.CopyOnWriteArrayList<String>()
        val hears = kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined).launch { chat.notice.collect { said += it } }
        fun now() = runBlocking { Json.decodeFromString<List<ToolStep>>(AppDb.get(app).dao().messagesOnce("run").single().toolJson!!) }.map { "${it.id} ${it.status}" }
        val was = now()
        chat.goOnRun("run"); until { said.isNotEmpty() || now() != was }; until { !chat.busy }; hears.cancel()
        return now() + said
    }
    private fun missed(id: String, args: String) = ToolStep(id, "Bank/pay", args, status = "denied", result = Answer.Late.line, decision = "skipped")

    /** Red while the server was sent "[not kept]" as the code. */
    @Test fun goOnNeverSendsACallThatLostAValue() {
        val told = "A code, password or link of this step was not kept, so it cannot be asked again."
        assertEquals(listOf("a denied", told), ran(missed("a", """{"to":"Beispiel","code":"48213377"}""")))
    }
    @Test fun goOnAsksForAStepThatIsWhole() = assertEquals(listOf("a failed", "b denied"), ran(missed("a", """{"to":"Beispiel"}"""), missed("b", """{"code":"48213377"}""")))
    /** Red while it asked for the first one, which would have been done twice. */
    @Test fun goOnSkipsAStepThatWasDoneLater() {
        val same = """{"to":"Beispiel","n":2}"""
        assertEquals(listOf("a failed", "b denied", "c done"), ran(missed("a", """{"to":"Muster"}"""), missed("b", same), ToolStep("c", "Bank/pay", """{"n":2,"to":"Beispiel"}""", status = "done", decision = "once")))
    }

    /** Red while what was made ready in the background went to the chat that was open by then. */
    @Test fun aPaperAndAGiftQuestionGoOnlyToTheChatOpenedForThem() {
        val paper = FolderMail(id = 1, account = "", box = "", uid = 0, sender = "", subject = "MRI knee", at = 0, text = "No tear is seen.")
        val gift = GiftTarget(title = "Mum's birthday")
        val starts = listOf<Pair<String, (ChatVm) -> Unit>>("The report" to { it.explainPaper(1, paper, emptyList()) }, "The question about gifts" to { it.giftIdeas(gift) })
        for ((n, one) in starts.withIndex()) {
            val chat = vm("temporary $n")
            // Else what is read can be there at once, and the question is sent before the other chat opens.
            whileNothingIsRead { one.second(chat); chat.newTemporaryChat() }
            until { chat.busy || chat.notice.replayCache.isNotEmpty() }
            assertEquals(listOf("${one.first} was not sent, because another chat was opened. Try again."), chat.notice.replayCache)
            assertTrue(chat.temporary.value && !chat.busy && chat.convId.value == null)
        }
        assertTrue(runBlocking { AppDb.get(app).dao().allConversations().isEmpty() })
    }

    /** What had to be read was there at once, so the question was on its way before the other chat opened. */
    @Test fun aGiftQuestionThatIsOnItsWayStaysInItsOwnChat() {
        val db = AppDb.get(app); val gift = GiftTarget(title = "Mum's birthday"); val chat = vm()
        chat.giftIdeas(gift); until { chat.busy }
        val own = chat.turn.value
        chat.newTemporaryChat(); until { !own.busy }
        val id = runBlocking { db.dao().allConversations().single().id }
        assertEquals(id, own.chat); assertEquals(gift, GiftChats.of(app, id))
        assertEquals(1, runBlocking { db.dao().messagesOnce(id).count { it.role == "user" } })
        assertTrue(chat.temporary.value && !chat.busy && chat.convId.value == null)
    }

    /** Its message would wait for the server, but a chat that is gone has no queue. */
    @Test fun aChatDeletedWhileItsAnswerRunsEndsItsTurnWithoutAServer() {
        val db = AppDb.get(app); val saved = Prefs.get(app).value
        // Nobody listens there any more.
        val url = MockWebServer().use { it.url("/").toString().trimEnd('/') }
        Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true) }
        // The chat goes at the moment its message is in the thread.
        db.openHelper.writableDatabase.execSQL("CREATE TEMP TRIGGER gone AFTER INSERT ON messages BEGIN DELETE FROM conversations; END")
        try {
            val chat = vm()
            chat.send("How long is the trip?", emptyList(), "Text")
            until { chat.convId.value != null && !chat.busy && chat.live.value == null }
            assertTrue("the chat is still there", runBlocking { db.dao().allConversations().isEmpty() })
            assertTrue("the server was not looked for", GatewayLink.of(ModelServer.FIRST) == Link.Down)
            assertNull("the turn did not end", chat.live.value)
            assertTrue(runBlocking { db.queue().allOnce().isEmpty() && db.dao().messagesOnce(chat.convId.value!!).isEmpty() })
        } finally {
            db.openHelper.writableDatabase.execSQL("DROP TRIGGER gone")
            Prefs.get(app).update { saved }; GatewayLink.forget(ModelServer.FIRST)
        }
    }

    /** The card is the only place for the Undo of a job, and without it the new answer would start the job again. */
    @Test fun anAnswerThatIsMadeAnewKeepsTheCardOfItsJob() {
        val db = AppDb.get(app); val saved = Prefs.get(app).value
        val url = MockWebServer().use { it.url("/").toString().trimEnd('/') }
        Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true) }
        val note = JobNote("c-1", work = "w-1", folder = "Holiday").encode()
        runBlocking {
            db.dao().upsert(Conversation("jobs", "Photos", 1, 1))
            fun row(role: String, text: String, kind: String = "text") = Message(conversationId = "jobs", role = role, content = text, createdAt = 1, kind = kind)
            listOf(row("user", "Sort my photos"), row("system", note, JobNote.KIND), row("assistant", "Cut off.", "error")).forEach { db.dao().insert(it) }
        }
        try {
            val chat = vm(); chat.open("jobs"); until { chat.convId.value == "jobs" }
            // The message waits for the server, and the card waits with it.
            chat.regenerateFrom(runBlocking { db.dao().messagesOnce("jobs").last() }); until { !chat.busy && runBlocking { db.dao().messagesOnce("jobs").none { it.kind == "error" && it.content == "Cut off." } } }
            assertEquals(listOf(note), runBlocking { db.dao().messagesOnce("jobs").filter { it.kind == JobNote.KIND }.map { it.content } })
        } finally { Prefs.get(app).update { saved }; GatewayLink.forget(ModelServer.FIRST) }
    }

    /** The card of a website goes with the answer that is made anew. Once the chat went on, nothing else of it is dropped. The server is away, so the question waits. */
    @Test fun tryAgainOnTheCardOfAWebsite() {
        val db = AppDb.get(app); val saved = Prefs.get(app).value
        val url = MockWebServer().use { it.url("/").toString().trimEnd('/') }
        Prefs.get(app).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "chat-a")), onboarded = true) }
        fun texts(id: String) = runBlocking { db.dao().messagesOnce(id).filter { it.role != "system" || it.kind == SignInNote.KIND }.map { if (it.kind == SignInNote.KIND) "card" else it.content } }
        try {
            for ((id, later, stays) in listOf(Triple("rent", emptyList(), emptyList()), Triple("rent-later", listOf("user" to "Are you sure?", "assistant" to "Yes."), listOf("Did the rent go out?", "I could not see it.", "Are you sure?", "Yes.")))) {
                runBlocking {
                    db.dao().upsert(Conversation(id, "Rent", 1, 1))
                    fun row(role: String, text: String, kind: String = "text") = Message(conversationId = id, role = role, content = text, createdAt = 1, kind = kind)
                    (listOf(row("user", "Did the rent go out?"), row("assistant", "I could not see it."), row("system", SignInNote("c-1", "Studio", "bank.example", 1).encode(), SignInNote.KIND)) + later.map { (who, said) -> row(who, said) }).forEach { db.dao().insert(it) }
                }
                val chat = vm(); chat.open(id); until { chat.convId.value == id }
                fun waiting() = chat.queue.value.filter { it.conversationId == id }
                chat.lookAgain(runBlocking { db.dao().messagesOnce(id).first { it.kind == SignInNote.KIND } }); until { !chat.busy && "card" !in texts(id) && (texts(id).size > stays.size || waiting().isNotEmpty()) }
                assertEquals(stays, texts(id).take(stays.size)); assertEquals("Did the rent go out?", texts(id).drop(stays.size).singleOrNull() ?: waiting().single().content)
            }
        } finally { Prefs.get(app).update { saved }; GatewayLink.forget(ModelServer.FIRST) }
    }

    /** The app has a model for the chat and one for the questions of a folder page. */
    @Test fun aSoundThatCannotStartIsSaidOnceAndOnlyWhereThePersonIs() {
        val chat = vm(); val exchange = vm("exchange")
        val screen = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Unconfined)
        val folder = screen.launch { exchange.hearTrouble() }
        Listen.play(app, "/gone/read_1.m4a", "Title", null)
        until { exchange.notice.replayCache.isNotEmpty() }
        // The words come first, then the playback ends.
        runBlocking { Listen.join() }
        assertEquals(listOf("The sound could not be played."), exchange.notice.replayCache)
        assertNull(Listen.now.value)
        folder.cancel()
        // No chat shows, so nobody is told, now or when one opens.
        Listen.play(app, "/gone/read_2.m4a", "Title", null)
        runBlocking { Listen.join() }
        val opened = screen.launch { chat.hearTrouble() }
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(emptyList<String>(), chat.notice.replayCache)
        opened.cancel()
    }
}
