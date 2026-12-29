package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.MockWebServer
import app.caboose.TestKeyStore
import app.caboose.agent.Action
import app.caboose.agent.Agent
import app.caboose.agent.AgentEvent
import app.caboose.agent.Catalog
import app.caboose.agent.SavedList
import app.caboose.agent.TempChat
import app.caboose.data.Conversation
import app.caboose.data.JobPick
import app.caboose.data.Message
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.data.Settings
import app.caboose.mail.Full
import app.caboose.mail.Header
import app.caboose.mail.Linked
import app.caboose.mail.MailAccount
import app.caboose.mail.MailBackend
import app.caboose.mail.MailFile
import app.caboose.mail.MailHub
import app.caboose.net.parseModels
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.util.Collections

/** Whole turns with the name of a folder in the message: who waits for the mailbox, and what stands under the answer. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class FolderLookTest {
    @get:Rule val bound: Timeout = Timeout.seconds(120)
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val prefs = Prefs.get(ctx); private val db = TempChat.memoryDb(ctx); private val server = MockWebServer(); private lateinit var saved: Settings
    private val lists = Catalog.lists.value; private val dao = FolderDesk.dao(ctx)
    private val asked: MutableList<Set<String>> = Collections.synchronizedList(mutableListOf()); private val chats: MutableList<String> = Collections.synchronizedList(mutableListOf())
    /** What the decision model gives for the two questions about a folder, null for no answer at all. */
    @Volatile private var says: Pair<Double, Double>? = null
    @Volatile private var searches = 0

    private inner class Box : MailBackend {
        override val own = "lena@mail.example"
        override fun list(folder: String, criteria: String, limit: Int): List<Full> { searches++; return emptyList() }
        override fun get(folder: String, uid: Long): Full? = null
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = error("no file")
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) {}
        override fun replies(messageId: String): List<Header> = emptyList()
    }

    @Before fun up(): Unit = runBlocking {
        TestKeyStore.install(); clean()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val text = request.body.readUtf8(); val body = runCatching { Json.parseToJsonElement(text).jsonObject }.getOrNull() ?: JsonObject(emptyMap())
                return when (request.path?.substringBefore('?')) {
                    "/v1/chat/completions" -> { chats += text; MockResponse().setHeader("Content-Type", "text/event-stream").setBody("data: {\"choices\":[{\"index\":0,\"delta\":{\"content\":\"Done.\"}}]}\n\ndata: {\"choices\":[{\"index\":0,\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n") }
                    "/v1/systemone" -> { val q = body["questions"]!!.jsonObject.keys; asked += q
                        val p = says ?: return MockResponse().setResponseCode(503)
                        MockResponse().setBody("""{"answers":{${q.joinToString(",") { k -> "\"$k\":{\"noul\":${if (k.startsWith("folder:")) p.first else if (k.startsWith("folder_news:")) p.second else 0.05}}" }}}}""") }
                    else -> MockResponse().setResponseCode(404)
                }
            }
        }
        server.start(); saved = prefs.value; val url = server.url("/").toString().trimEnd('/')
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, url, key = "stand-in")), jobs = mapOf(ModelJob.Chat to JobPick("", "talker"), ModelJob.Decisions to JobPick("", "judge")), onboarded = true, restored = false) }
        Catalog.put(ModelServer.FIRST, SavedList(parseModels("""{"data":[{"id":"talker","capabilities":["tools"],"context_length":131072},{"id":"judge","kind":"decision","type":"decision","capabilities":["decision"]}]}"""), url = url, at = System.currentTimeMillis()), keep = false)
        MailHub.accounts(ctx).save(MailAccount(address = "lena@mail.example", imapHost = "imap.mail.example", smtpHost = "smtp.mail.example", secret = "x"), "", 1L).also { c -> c.store.update { it.copy(read = true) } }
        MailHub.linkFor = { c -> Linked(c.id, "lena@mail.example", c.store, null) { Box() } }
        FolderDesk.workFor = { FolderWork(FolderDesk.dao(it), { MailHub.linkedAll(it) }, { FolderModel(8_000) { _, _ -> "{}" } }) }
        val at = System.currentTimeMillis() - 5 * 86_400_000L
        dao.insert(Folder(name = "Clara", given = "Lisbon", kind = Folder.TRIP, state = Folder.KEPT, createdAt = at, checkedAt = at, seenAt = at, said = Folder.NONE)); Unit
    }
    private suspend fun clean() { FolderDesk.idle(); FolderDesk.workFor = null; MailHub.linkFor = null; dao.clear(); MailHub.accounts(ctx).let { a -> a.all.toList().forEach { a.remove(it.id) } } }
    @After fun down(): Unit = runBlocking {
        clean(); prefs.update { saved }; lists[ModelServer.FIRST]?.let { Catalog.put(ModelServer.FIRST, it, keep = false) } ?: Catalog.forget(ModelServer.FIRST)
        server.shutdown(); db.close()
    }

    private class Turn(val lines: List<String>, val cards: Int, val sent: String)
    /** [own]: the chat was begun about the folder. [photo]: the message is a photo that an earlier try sent already. */
    private suspend fun turn(words: String, chat: String = "c", action: Action = Action.Main, own: Boolean = false, photo: Boolean = false): Turn {
        val d = db.dao(); val now = System.currentTimeMillis(); searches = 0; asked.clear(); chats.clear()
        if (d.conversation(chat) == null) d.upsert(Conversation(chat, "A vase", now, now))
        if (own) FolderChats.mark(ctx, chat, FolderTool.card(dao.allOnce().single()))
        d.insert(Message(conversationId = chat, role = "user", content = words, createdAt = now, kind = if (photo) "image" else "text")); val lines = ArrayList<String>(); var cards = 0
        Agent(ctx, db).run(chat, d.messagesOnce(chat), null, useTools = true, action = action) { e -> if (e is AgentEvent.Working) lines += e.text; if (e is AgentEvent.Offer) cards++ }
        return Turn(lines.filter { "mail" in it }, cards, chats.last())
    }
    private val vase = "Can you keep the care instructions of this 'Studio Lisbon' vase?"

    @Test fun aNoLooksForNothingAndShowsNoCard() = runBlocking {
        says = 0.05 to 0.05; val t = turn(vase)
        assertEquals(0, searches); assertEquals(emptyList<String>(), t.lines); assertEquals(0, t.cards)
        assertEquals("one request with all questions", 1, asked.count { q -> q.any { it.startsWith("folder") } }); assertTrue("needs_tools" in asked.single { q -> q.any { it.startsWith("folder:") } })
        assertFalse(t.sent, "folder of the user" in t.sent)
    }
    @Test fun withoutAnAnswerTheModelGetsTheFolderAndNothingWaits() = runBlocking {
        says = null; val t = turn(vase)
        assertEquals(0, searches); assertEquals(emptyList<String>(), t.lines); assertEquals(0, t.cards); assertTrue(t.sent, "The message may be about this folder of the user." in t.sent)
    }
    @Test fun aYesLooksInThatFolderAndShowsItsCard() = runBlocking {
        says = 0.9 to 0.9; val t = turn("When do I fly to Lisbon?")
        assertTrue("$searches", searches > 0); assertEquals(listOf("Looking for new mails in Lisbon"), t.lines); assertEquals(1, t.cards)
    }
    @Test fun whatNoMailCanChangeDoesNotWait() = runBlocking {
        says = 0.9 to 0.05; val t = turn("Remember for Lisbon that Mia eats no fish")
        assertEquals(0, searches); assertEquals(emptyList<String>(), t.lines); assertEquals(1, t.cards); assertTrue("This folder of the user" in t.sent || "about this folder of the user" in t.sent)
    }
    /** In Live the question is a request of its own, so it goes out for a name only. */
    @Test fun liveAsksAboutANameAndNotAboutTheFolderOfItsChat() = runBlocking {
        says = 0.05 to 0.05; turn(vase, "l", Action.Live)
        assertTrue("$asked", asked.any { q -> q.any { it.startsWith("folder:") } }); assertEquals(0, searches)
        turn("What is still open?", "m", Action.Live, own = true)
        assertTrue("$asked", asked.none { q -> q.any { it.startsWith("folder") } }); assertTrue("$searches", searches > 0)
    }
    /** Another model is asked about the same photo: it still came with the message. */
    @Test fun aPhotoOfAnEarlierTryCountsAsTheMessagesOwn() = runBlocking {
        says = null; turn("What does this sign say?", "p", own = true, photo = true); assertEquals(0, searches)
    }
    @Test fun theOldNameFindsNothingAndIsNotAskedAbout() = runBlocking {
        says = 0.9 to 0.9; val t = turn("Clara gave me a vase")
        assertEquals(0, searches); assertEquals(0, t.cards); assertTrue(asked.none { q -> q.any { it.startsWith("folder") } }); assertFalse("folder of the user" in t.sent)
    }
    /** The memory of the answers, as it is kept on the phone. */
    @Test fun whatWasSaidIsKeptForTheSameWords() {
        val m = app.caboose.agent.Sensor.PrefsMemo(ctx); val a = mapOf(7L to FolderMeant.Said(true, null), 12L to FolderMeant.Said(null, false))
        m.saveFolders("x", "aa", a); m.saveFolders("x", "bb", emptyMap()); assertEquals(a, m.folders("x", "aa")); assertEquals(emptyMap<Long, FolderMeant.Said>(), m.folders("x", "bb"))
        m.forget("x"); assertEquals(emptyMap<Long, FolderMeant.Said>(), m.folders("x", "aa"))
    }
}
