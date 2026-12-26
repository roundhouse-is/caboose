package app.caboose.folders

import android.app.Application
import android.app.KeyguardManager
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.AboutDesk
import app.caboose.agent.AboutMe
import app.caboose.agent.PastChats
import app.caboose.agent.Sensor
import app.caboose.agent.ToolEnv
import app.caboose.audio.AudioStore
import app.caboose.audio.Listen
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Backup
import app.caboose.data.BackupCodec
import app.caboose.data.BackupDoc
import app.caboose.data.Conversation
import app.caboose.data.DocVersion
import app.caboose.data.Document
import app.caboose.data.Message
import app.caboose.data.Prefs
import app.caboose.mem.MemSyncStore
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDate
import java.time.ZoneOffset

/** What is private about somebody of Your people stays behind the lock. The rules are those of the iPhone app, in `people.json`. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PrivateNotesTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val db = AppDb.get(ctx); private val dao = db.folders(); private val prefs = Prefs.get(ctx); private val saved = prefs.value
    private val file = File(ctx.cacheDir, "private-notes-test.cbk"); private val people get() = PeopleWork(FolderDesk.work(ctx))
    private val all = Json.parseToJsonElement(javaClass.getResource("/people.json")!!.readText()).jsonObject["private"]!!.jsonObject
    private var home = 0L; private var noor = 0L

    @Before fun up() = runBlocking {
        shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(true)
        prefs.update { it.copy(lockOn = true, backupEncrypt = false, aboutOff = false) }; AppLock.forgetOpen(); empty()
        home = people.folder(); noor = people.save(home, add = listOf(e("person", "Noor Haddad")))!!.added.single()
        chat("open", "Garden plans", 0); chat("s", "Chemo in January", -noor); FolderChats.mark(ctx, "s", FolderTool.secretCard(dao.one(home)!!, noor)); PrivateNotes.begun(ctx, "s")
    }
    @After fun down() = runBlocking { empty(); file.delete(); AppLock.forgetOpen(); prefs.update { saved }; Unit }
    private suspend fun empty() { listOf("s", "open").forEach { FolderChats.forget(ctx, it) }; db.dao().clearMessages(); db.dao().clearConversations(); db.documents().clear(); dao.clear(); MemSyncStore.get(ctx).update { it.copy(skip = emptySet()) } }
    private fun e(kind: String, value: String = "", words: String = "", label: String = "", about: Long = 0) = FolderEntry(kind = kind, value = value, words = words, label = label, about = about, quote = "")
    private suspend fun chat(id: String, title: String, folder: Long) {
        db.dao().upsert(Conversation(id, title, 1_000, 1_000, folder = folder)); db.dao().insert(Message(conversationId = id, role = "user", content = "$title, what helps?", createdAt = 1_000))
        val doc = db.documents().insert(Document(conversationId = id, name = "$title letter", kind = "text", createdAt = 1, updatedAt = 1)); db.documents().insert(DocVersion(documentId = doc, number = 1, text = "About $title", createdAt = 1))
    }
    /** A sound that plays until it is stopped. */
    private object Endless : Listen.ListenPlayer {
        override fun open(rate: Int) = object : Listen.ListenTrack {
            override val bufferFrames = 100; override val head = 0L; override var marker = 0
            override fun onMarker(reached: () -> Unit) {}
            override fun start() {}
            override fun pause() {}
            override fun flush() {}
            override fun stop() {}
            override fun release() {}
            override fun speed(s: Float) {}
            override fun write(buf: ByteArray, offset: Int, size: Int): Int { Thread.sleep(1); return 2 }
        }
    }
    @Test fun aVoiceStopsWhenTheLockShutsOverItsChat() = runBlocking {
        val sound = File(ctx.cacheDir, "under-the-lock.wav").apply { writeBytes(AudioStore.wav(ByteArray(480_000), 24_000)) }; val was = Listen.player; val clock = AppLock.clock; var on = 0L
        val health = dao.insert(Folder(name = "Your health", state = Folder.KEPT, createdAt = 1, kind = Folder.HEALTH)); FolderChats.mark(ctx, "open", FolderTool.card(dao.one(health)!!))
        suspend fun over() = withTimeout(10_000) { Listen.now.first { it == null } }
        try {
            Listen.player = Endless; AppLock.clock = { clock() + on }
            for (chat in listOf("s", "open")) {
                on = 0; unlock(); AppLock.enterScreen(ctx); Listen.play(ctx, sound.path, "Title", chat); AppLock.leaveScreen(ctx)
                assertEquals("it goes on for the five minutes", chat, Listen.now.value?.chat)
                on = AppLock.AWAY_MS; AppLock.look(); over()
                Listen.play(ctx, sound.path, "Title", chat); over()
                on = 0; unlock(); Listen.play(ctx, sound.path, "Title", chat); Listen.pause(); on = AppLock.AWAY_MS; AppLock.look(); over()
            }
            // The last 50 ms run out by themselves.
            on = 0; unlock(); on = AppLock.AWAY_MS - 50; Listen.play(ctx, sound.path, "Title", "s"); over()
            FolderChats.forget(ctx, "open"); Listen.play(ctx, sound.path, "Title", "open"); Listen.play(ctx, sound.path, "Title", null)
            assertTrue("any other voice goes on", Listen.now.value?.playing == true)
        } finally { AppLock.clock = clock; Listen.stop(ctx); Listen.join(); Listen.player = was; sound.delete() }
    }
    private suspend fun note(words: String = "Has a chemo in January") = people.keepPrivate(home, noor, words)!!.newNotes.single()
    private suspend fun words() = dao.privateOnce(home).map { it.words }
    private fun unlock() = AppLock.unlock(ctx)

    @Test fun thePageAndTheChatOfThem() = all["cases"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.long ?: 0
        fun JsonObject.day(k: String) = this[k]?.jsonPrimitive?.content?.let { LocalDate.parse(it).atTime(12, 0).toInstant(ZoneOffset.UTC).toEpochMilli() } ?: 0
        val name = c["name"]!!.jsonPrimitive.content
        val book = People.Book(all["entries"]!!.jsonArray.map { it.jsonObject }.map { FolderEntry(id = it.long("id"), kind = "person", value = it["value"]!!.jsonPrimitive.content, label = it["label"]?.jsonPrimitive?.content.orEmpty(), quote = "") }, LocalDate.parse(all["today"]!!.jsonPrimitive.content), ZoneOffset.UTC)
        val notes = all["notes"]!!.jsonArray.map { it.jsonObject }.map { PrivateNote(it.long("id"), 1, it.long("about"), it["words"]!!.jsonPrimitive.content, it.day("at"), it.day("changed")) }
        val p = book.person(c.long("person"))!!
        assertEquals(name, c["page"]!!.jsonArray.map { it.jsonPrimitive.content }, PrivateNotes.about(p, notes).map { "${it.words} | ${book.wrote(it)}" })
        assertEquals(name, c["told"]!!.jsonArray.map { it.jsonPrimitive.content }, PrivateNotes.told(p, notes))
    }
    @Test fun theMarkOfAChat() = all["marks"]!!.jsonArray.map { it.jsonObject }.forEach { c ->
        val card = c["card"]!!.jsonPrimitive.content
        assertEquals(card, listOf(c["folder"], c["person"], c["private"]).map { it!!.jsonPrimitive.long }, listOf(FolderTool.folder(card), FolderTool.person(card), FolderTool.secret(card)))
    }

    @Test fun aNoteIsChangedTakenOutAndBroughtBack() = runBlocking {
        val w = people; val was = w.keepPrivate(home, noor, "  Has a chemo in January ")!!; val n = dao.privateOnce(home).single(); assertEquals("Has a chemo in January", n.words)
        val changed = w.keepPrivate(home, noor, "Chemo on 4 January", n)!!; assertEquals(listOf("Chemo on 4 January"), words()); w.undo(home, changed); assertEquals(listOf(n), dao.privateOnce(home))
        val out = w.dropPrivate(home, n.id)!!; assertTrue(words().isEmpty()); w.undo(home, out); assertEquals(listOf(n), dao.privateOnce(home))
        w.undo(home, was); assertTrue(words().isEmpty()); assertNull("blank", w.keepPrivate(home, noor, " ")); assertNull("nobody", w.keepPrivate(home, 9_999, "x"))
    }
    /** The word on private notes stands with a question for what was noted, and with no other. Without a decision model the chat model has to tell them apart. */
    @Test fun onlyAQuestionForNotesHearsWhereTheyAre() = runBlocking {
        val doc = all["noted"]!!.jsonObject; val w = FolderDesk.work(ctx).whole(home)!!
        assertEquals(doc["question"]!!.jsonPrimitive.content, Sensor.questions(emptyList(), noted = true)[Sensor.NOTED]!!.jsonObject["instructions"]!!.jsonPrimitive.content); assertFalse(Sensor.NOTED in Sensor.questions(emptyList()))
        for (c in doc["asked"]!!.jsonArray.map { it.jsonArray }) assertEquals(c[0].jsonPrimitive.content, c[2].jsonPrimitive.boolean, Sensor.verdict(Json.parseToJsonElement("""{"own_notes":{"noul":${c[1]}}}""").jsonObject, emptyList()).noted)
        assertNull("nobody said", Sensor.verdict(buildJsonObject {}, emptyList()).noted)
        suspend fun seen(noted: Boolean?) = listOf(FolderTail.card(w, FolderTail.Why.Person, "", 32_000, true, noted = noted).head, FolderTool.def.run(buildJsonObject { put("name", People.NAME) }, ToolEnv(ctx, db, prefs, show = {}, chat = "open", noted = noted)))
        for (s in seen(true)) assertTrue(s, doc["yes"]!!.jsonPrimitive.content in s)
        for (s in seen(null)) assertTrue(s, doc["unknown"]!!.jsonPrimitive.content in s)
        for (s in seen(false)) assertFalse(s, "rivate notes" in s)
        for ((text, yes) in listOf("When is Noor's birthday?" to true, "What is in Your people?" to true, "How is the weather?" to false)) assertEquals(text, yes, PrivateNotes.mayAsk(ctx, "open", text))
        assertTrue("on their page", PrivateNotes.mayAsk(ctx, "s", "What did I write?"))
    }

    @Test fun aPersonTakesTheirNotesAlongAndUndoBringsThemBack() = runBlocking {
        note(); val was = people.save(home, drop = setOf(noor))!!; assertTrue("nothing stays on the phone", dao.allPrivate().isEmpty())
        people.undo(home, was); assertEquals(listOf("Has a chemo in January"), words())
        people.save(home, drop = setOf(noor)); PrivateNotes.sweep(ctx)
        assertEquals("a chat that nothing leads to goes too", listOf("open"), db.dao().allConversations().map { it.id }); assertEquals("", FolderChats.of(ctx, "s"))
    }

    @Test fun noOtherPartOfTheAppHasThem() = runBlocking {
        note(); unlock(); val w = FolderDesk.work(ctx).whole(home)!!; val tools = ToolEnv(ctx, db, prefs, show = {}, chat = "open")
        val book = People.Book(w.entries, LocalDate.now()); assertTrue(book.find("chemo").isEmpty())
        assertEquals(listOf("open"), db.dao().conversations().first().map { it.id }); assertTrue("the Work of the folder", db.dao().exchanges(home).first().isEmpty())
        val seen = listOf("the card" to FolderAsk.card(w, 5_000, noor), "the page of the tool" to FolderTool.def.run(buildJsonObject { put("name", People.NAME); put("search", "Noor chemo") }, tools),
            "a search of the chats" to PastChats.def.run(buildJsonObject { put("words", "chemo") }, tools), "the copy" to Json.encodeToString(dao.copy()))
        seen.forEach { (what, s) -> assertFalse("$what: $s", s.contains("chemo", true) && !s.startsWith("No ")) }
        assertTrue(MemSyncStore.get(ctx).value.skip.contains("s"))
        assertEquals(AboutMe.PRIVATE, AboutDesk(ctx).learn("Noor has a chemo", "people", "s", "x").told)
    }
    /** It says the same of everybody, so that it tells nobody of whom something is written. */
    @Test fun anyOtherChatIsToldWhereTheyAreAndNotWhetherThereAreAny() = runBlocking {
        val tools = ToolEnv(ctx, db, prefs, show = {}, chat = "open")
        suspend fun seen() = listOf(FolderTail.card(FolderDesk.work(ctx).whole(home)!!, FolderTail.Why.Named, "", 32_000, true).let { it.head + it.body }, FolderTool.def.run(buildJsonObject { put("name", People.NAME); put("search", "Noor") }, tools))
        val none = seen(); none.forEach { assertTrue(it, PrivateNotes.ELSEWHERE in it) }
        note(); assertEquals(none, seen()); unlock(); assertEquals(none, seen())
        val own = FolderTail.card(FolderDesk.work(ctx).whole(home)!!, FolderTail.Why.Chat, "", 32_000, true, person = noor, private = PrivateNotes.forChat(ctx, "s")); assertFalse(own.head, PrivateNotes.ELSEWHERE in own.head)
    }
    @Test fun noOtherChatPutsAPaperOfTheirsIntoAFolder() = runBlocking {
        unlock(); val trip = dao.insert(Folder(name = "Trip to Oslo", state = Folder.KEPT, createdAt = 5, kind = Folder.TRIP))
        suspend fun add(paper: String) = FolderTool.def.run(buildJsonObject { put("action", "add"); put("name", "Trip to Oslo"); put("paper", paper) }, ToolEnv(ctx, db, prefs, show = {}, chat = "open"))
        assertTrue(add("Chemo in January letter").startsWith("No file")); assertTrue(dao.mailsOnce(trip).isEmpty())
        assertFalse(add("Garden plans letter").startsWith("No file"))
    }
    @Test fun aChatBegunFromThemReadsThemWhileItIsOpen() = runBlocking {
        note(); assertEquals("shut", emptyList<String>(), PrivateNotes.forChat(ctx, "s")); assertEquals(setOf("s"), HealthChats.shut(ctx, listOf("s", "open"))); assertEquals("Private notes", HealthChats.healthFolder(ctx, "s")!!.shown)
        unlock(); assertEquals(listOf("- Has a chemo in January"), PrivateNotes.forChat(ctx, "s").drop(1)); assertTrue(PrivateNotes.forChat(ctx, "open").isEmpty())
        FolderDesk.work(ctx).whole(home)!!.let { w -> assertTrue(FolderAsk.card(w, 1_200, noor, "", PrivateNotes.forChat(ctx, "s")).contains("- Has a chemo in January")) }
        val p = People.Book(dao.entriesOnce(home), LocalDate.now()).person(noor)!!; people.save(home, change = listOf(p.entry.copy(label = People.AWAY)))
        assertTrue("put away", PrivateNotes.forChat(ctx, "s").isEmpty())
        dao.setState(home, Folder.REMOVED); AppLock.forgetOpen(); assertEquals("the folder is gone, the lock is not", setOf("s"), HealthChats.shut(ctx, listOf("s", "open")))
    }

    @Test fun aCardOfAChatKeepsThemWithoutTheirWords() = runBlocking {
        val told = db.dao().insert(Message(conversationId = "open", role = "user", content = "Noor has a chemo", createdAt = 1)); val f = dao.one(home)!!
        fun card(state: String, person: Long, name: String) = PeopleCard(home, f.createdAt, state, person, name, listOf(PersonNote(PeopleNote.SECRET, "$name has a chemo")), secret = true, message = told)
        suspend fun put(c: PeopleCard) = db.dao().message(db.dao().insert(Message(conversationId = "open", role = "system", content = c.text(), createdAt = 1, kind = FolderTool.KIND)))!!
        val kept = PeopleDesk.choose(ctx, db, put(card(PeopleNote.ASK, noor, "Noor Haddad")), noor)!!
        assertEquals(listOf("Noor Haddad has a chemo"), words()); assertFalse(kept.content, kept.content.contains("chemo")); val c = PeopleCard.of(kept.content)!!
        assertEquals("Kept as a private note about Noor Haddad", PeopleCard.title(c)); assertFalse((c.tail(LocalDate.now()) + c.news(LocalDate.now())).contains("chemo")); assertTrue("not on the open page", dao.entriesOnce(home).none { it.about == noor })
        PeopleDesk.undo(ctx, db, kept); assertTrue(words().isEmpty())
        // Somebody new comes to the list for it, and goes with it. What was changed since stays.
        val new = PeopleDesk.choose(ctx, db, put(card(PeopleNote.NEW, 0, "Theresa")), 0)!!; assertEquals(setOf("Noor Haddad", "Theresa"), dao.entriesOnce(home).map { it.value }.toSet())
        PeopleDesk.undo(ctx, db, new); assertEquals(listOf("Noor Haddad"), dao.entriesOnce(home).map { it.value }); assertTrue(words().isEmpty())
        val again = PeopleDesk.choose(ctx, db, put(card(PeopleNote.ASK, noor, "Noor Haddad")), noor)!!; people.keepPrivate(home, noor, "Chemo is over", dao.privateOnce(home).single())
        val left = PeopleCard.of(PeopleDesk.undo(ctx, db, again)!!.content)!!; assertEquals(listOf("Chemo is over"), words()); assertEquals("What you changed since then stays.", left.stay)
    }

    @Test fun onlyALockedBackupHasThem() = runBlocking {
        note()
        fun doc(pass: String?) = BackupCodec.open(file, pass, File(ctx.cacheDir, "private-notes-staged")).doc
        Backup.build(ctx, null, file); assertFalse(Json.encodeToString(doc(null)).contains("chemo", true)); assertNull(doc(null).privateNotes); assertFalse("the list of chats that do not sync", "s" in doc(null).memSkip)
        Backup.build(ctx, PASS, file); val d = doc(PASS)
        assertTrue(Json.encodeToString(d.privateNotes!!).contains("Has a chemo in January")); assertFalse("what an older app reads", Json.encodeToString(d.copy(privateNotes = null)).contains("chemo", true))
        // Twice, so that nothing is there two times.
        repeat(2) { round -> if (round == 0) empty(); Backup.restore(ctx, file, PASS)
            assertEquals(listOf("Has a chemo in January"), words()); assertEquals(setOf("s"), HealthChats.shut(ctx, listOf("s", "open"))); assertEquals(1, db.dao().messagesOnce("s").size)
            assertEquals(listOf("s"), db.dao().exchanges(-noor).first().map { it.id }); assertEquals(listOf("open"), db.dao().conversations().first().map { it.id }); assertEquals(setOf("s", "open"), db.documents().allOnce().map { it.conversationId }.toSet()) }
        // An open file has no folders either, so those of the phone stay.
        Backup.build(ctx, null, file); Backup.restore(ctx, file, null); assertEquals(listOf("Has a chemo in January"), words())
    }
    private companion object { const val PASS = "a good passphrase" }
}
