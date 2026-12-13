package app.caboose.mem

import app.caboose.data.*
import app.caboose.ui.MemSyncText
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import app.caboose.MockWebServer
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.ZoneOffset

class MemSyncTest {
    private val min = 60_000L
    private var clock = 1_000 * min
    private val store = MemSyncStore(MemSyncState(since = 900 * min))
    private val chats = LinkedHashMap<String, MutableList<Message>>()
    private var nextId = 1L

    private fun say(chat: String, role: String, text: String, at: Long = 950 * min, kind: String = "text") {
        chats.getOrPut(chat) { mutableListOf() } += Message(nextId++, chat, role, text, at, kind)
    }

    private val source = object : ChatSource {
        override suspend fun heads() = chats.map { (id, m) -> ChatHead(id, m.maxOf { it.id }, m.maxOf { it.createdAt }) }
        override suspend fun title(chat: String) = if (chat in chats) "Title of $chat" else null
        override suspend fun messages(chat: String) = chats[chat].orEmpty().toList()
    }

    /** Acts as the server does: an import adds what is missing, a suffix needs the right count, and a repeat adds nothing. */
    private inner class FakeMem {
        val threads = HashMap<String, LinkedHashMap<String, String>>()
        val pushes = mutableListOf<ThreadPush>()
        var fail: MemException.Kind? = null
        var failFor = ""
        var lost = false
        suspend fun take(p: ThreadPush): Long {
            fail?.let { if (failFor.isEmpty() || p.threadId.endsWith(failFor)) throw MemException(it, "Mem said no.", lost = lost) }
            pushes += p
            if (p.expected != null && threads[p.threadId]?.size?.toLong() != p.expected) throw MemException(MemException.Kind.Failed, "conflict")
            val t = threads.getOrPut(p.threadId) { LinkedHashMap() }
            p.lines.forEach { t.putIfAbsent(it.externalId, it.content) }
            return t.size.toLong()
        }
    }
    private val mem = FakeMem()
    private var allowed = true
    private var space = ""
    private val gone = mutableSetOf<String>()
    private fun pass(server: String = "http://mem.invalid") = runBlocking { MemSyncPass(source, store, server, mem::take, { allowed }, { clock }, { space }, { it in gone }).run() }

    @Test fun aQuietChatIsSentOnceAndThenOnlyWhatIsNew() {
        say("a", "user", "hello"); say("a", "assistant", "hi")
        assertTrue(pass()); assertEquals(1, mem.pushes.size); assertNull(mem.pushes[0].expected)
        assertTrue(pass()); assertEquals("nothing new, nothing sent", 1, mem.pushes.size)
        say("a", "user", "more", at = 985 * min)
        pass()
        assertEquals(listOf("more"), mem.pushes[1].lines.map { it.content }); assertEquals(2L, mem.pushes[1].expected)
        assertEquals(listOf("hello", "hi", "more"), mem.threads["caboose-a"]!!.values.toList())
        assertEquals(3L, store.value.cursors["a"]!!.count)
    }

    @Test fun onlyFinishedChatsSinceTheSwitchAreDue() {
        say("busy", "user", "x", at = 995 * min); say("old", "user", "x", at = 800 * min)
        say("auto-3-99", "user", "x"); say("ok", "user", "x"); say("no", "user", "x")
        store.update { it.copy(skip = setOf("no")) }
        pass()
        assertEquals(listOf("caboose-ok"), mem.pushes.map { it.threadId })
        assertEquals(5 * min, runBlocking { MemSyncPlan.nextDelay(source.heads(), store.value, clock) })
        assertTrue("never turned on", runBlocking { MemSyncPlan.due(source.heads(), MemSyncState(), clock) }.isEmpty())
    }

    @Test fun equalMessagesAreBothKept() {
        say("a", "user", "yes"); say("a", "assistant", "ok"); say("a", "user", "yes")
        pass()
        assertEquals(3, mem.threads["caboose-a"]!!.size)
    }

    @Test fun downMeansStopAndTryLaterWithTheCursorUntouched() {
        say("a", "user", "x"); say("b", "user", "y")
        mem.fail = MemException.Kind.Unreachable
        assertFalse(pass())
        assertTrue(store.value.cursors.isEmpty()); assertTrue(MemSyncText.settings(store.value, clock).startsWith("Last sync failed."))
        mem.fail = null
        assertTrue(pass()); assertEquals(2, mem.threads.size); assertEquals("", store.value.error)
    }

    @Test fun oneRefusedChatDoesNotHoldBackTheOthers() {
        say("a", "user", "x"); say("b", "user", "y")
        mem.fail = MemException.Kind.Failed; mem.failFor = "-a"
        assertTrue(pass()); assertEquals(setOf("caboose-b"), mem.threads.keys)
        mem.fail = null
        pass(); assertEquals("a waits an hour", setOf("caboose-b"), mem.threads.keys)
        clock += MemSyncPlan.RETRY_MS
        pass(); assertEquals(setOf("caboose-a", "caboose-b"), mem.threads.keys)
    }

    @Test fun aThreadChangedInMemIsImportedAgainInFullWithoutDuplicates() {
        say("a", "user", "one"); pass()
        mem.threads.clear()
        say("a", "assistant", "two"); pass()
        assertEquals(listOf("one", "two"), mem.threads["caboose-a"]!!.values.toList())
        assertNull(mem.pushes.last().expected)
    }

    @Test fun lostStateOrANewAddressAddsNothingTwice() {
        say("a", "user", "one"); say("a", "assistant", "two"); pass()
        pass("http://other.invalid")
        assertEquals(2, mem.pushes.size); assertNull(mem.pushes[1].expected)
        assertEquals(2, mem.threads["caboose-a"]!!.size)
    }

    @Test fun aChatStaysInTheSpaceItWentToFirst() {
        say("a", "user", "one"); pass()
        space = "work"
        say("a", "assistant", "two"); say("b", "user", "new"); pass()
        assertEquals(listOf("caboose-a" to "", "caboose-a" to "", "caboose-b" to "work"), mem.pushes.map { it.threadId to it.space })
        // A repair of the whole chat goes there too.
        mem.threads.clear(); space = "home"
        say("b", "assistant", "more"); pass()
        assertTrue(mem.pushes.drop(3).all { it.space == "work" })
    }

    @Test fun stateFromBeforeSpacesIsTheDefaultSpace() {
        val old = Json.decodeFromString<SyncCursor>("""{"upTo":1,"count":1,"at":5}""")
        assertEquals("", old.home); assertNull(Json.decodeFromString<SyncCursor>("""{"upTo":1,"count":0,"at":0}""").home)
    }

    @Test fun aLostAnswerDoesNotMoveAChatButAServerThatWasDownDoes() {
        say("a", "user", "x"); say("b", "user", "y")
        mem.fail = MemException.Kind.Unreachable; mem.lost = true; pass()
        mem.lost = false; store.update { it.copy(skip = setOf("a")) }; pass()
        mem.fail = null; store.update { it.copy(skip = emptySet()) }; space = "work"; pass()
        assertEquals(mapOf("caboose-a" to "", "caboose-b" to "work"), mem.pushes.associate { it.threadId to it.space })
    }

    @Test fun aChatWhoseSpaceIsGoneStartsAgainInFull() {
        space = "work"; say("a", "user", "one"); pass()
        mem.threads.clear(); gone += "work"; space = ""
        say("a", "assistant", "two"); pass()
        assertEquals("", mem.pushes.last().space); assertNull(mem.pushes.last().expected)
        assertEquals(listOf("one", "two"), mem.threads["caboose-a"]!!.values.toList()); assertEquals("", store.value.cursors["a"]!!.home)
    }

    @Test fun switchingOffStopsARun() {
        say("a", "user", "x"); allowed = false
        pass()
        assertTrue(mem.pushes.isEmpty()); assertTrue(store.value.cursors.isEmpty())
    }

    @Test fun aLongChatGoesInParts() {
        repeat(300) { say("a", "user", "m$it") }
        assertEquals(listOf(128, 128, 44), MemSyncPlan.chunks(MemSyncPlan.lines(chats["a"]!!)).map { it.size })
        pass()
        assertEquals(300, mem.threads["caboose-a"]!!.size); assertTrue(mem.pushes.all { it.expected == null })
    }

    @Test fun onlyWordsLeaveThePhone() {
        val doc = "Read this\n\n[attached: notes.txt]\n```\nprivate body\n```"
        say("a", "user", doc); say("a", "user", "", kind = "image"); say("a", "assistant", "a red train", kind = "image")
        say("a", "assistant", "boom", kind = "error"); say("a", "system", "card", kind = "ui"); say("a", "user", "spoken", kind = "audio"); say("a", "assistant", "")
        val l = MemSyncPlan.lines(chats["a"]!!).map { it.content }
        assertEquals(3, l.size)
        assertTrue(l[0].contains("notes.txt")); assertFalse(l[0].contains("private body"))
        assertEquals("[image] a red train", l[2])
        val paged = app.caboose.ui.withDocs("Read this", listOf(app.caboose.ui.Attachment.Doc("Lease.pdf", app.caboose.docs.DocText.ofPages(listOf("private body")))), 131_072)
        say("b", "user", paged)
        assertEquals("Read this\n[attached: Lease.pdf]", MemSyncPlan.lines(chats["b"]!!).single().content)
    }

    @Test fun importSendsStableIdsAndReadsTheCount() = runBlocking {
        val srv = MockWebServer().apply { start() }
        try {
            val c = MemClient(srv.url("/").toString(), "nmem_testkey")
            fun reply(row: String, ok: Boolean = true) = srv.enqueue(MockResponse().setBody("""{"success":$ok,"imported_count":1,"skipped_count":0,"failed_count":0,"results":[$row]}"""))
            reply("""{"success":true,"thread_id":"t","message_count":7,"messages_added":1,"already_existed":true}""")
            val push = ThreadPush("t", "T", listOf(ThreadLine("user", "hi", 0, "x1")), expected = 6)
            assertEquals(7L, c.importThread(push))
            val r = srv.takeRequest(); val b = Json.parseToJsonElement(r.body.readUtf8()).jsonObject
            assertEquals("/threads/import", r.path); assertEquals("exact-v1", r.getHeader("X-Nmem-Space-Protocol"))
            assertEquals(6, b["expected_message_count"]!!.jsonPrimitive.int); assertEquals(push.retryKey, b["idempotency_key"]!!.jsonPrimitive.content)
            val m = b["messages"]!!.jsonArray[0].jsonObject
            assertEquals("1970-01-01T00:00:00Z", m["timestamp"]!!.jsonPrimitive.content)
            assertEquals("x1", m["metadata"]!!.jsonObject["external_id"]!!.jsonPrimitive.content)
            assertFalse(b.containsKey("space_id"))
            // A refused thread still answers 200.
            reply("""{"success":false,"error_code":"checkpoint_conflict","thread_id":"t","message_count":0,"messages_added":0,"already_existed":true}""", ok = false)
            assertEquals(MemException.Kind.Failed, (runCatching { c.importThread(push) }.exceptionOrNull() as MemException).kind)
            // A redirect must not carry the chat to another host.
            srv.enqueue(MockResponse().setResponseCode(307).setHeader("Location", "/elsewhere"))
            assertTrue(runCatching { c.importThread(push) }.isFailure)
            val rest = generateSequence { srv.takeRequest(50, java.util.concurrent.TimeUnit.MILLISECONDS) }.map { it.requestLine }.toList()
            assertFalse("$rest", rest.any { "/elsewhere" in it }); assertEquals("$rest", 2, rest.count { it.startsWith("POST /threads/import ") })
        } finally { srv.shutdown() }
    }

    @Test fun stateWords() {
        val z = ZoneOffset.UTC; val day = 86_400_000L
        val st = MemSyncState(cursors = mapOf("a" to SyncCursor(1, 1, 14 * 3_600_000L + 2 * min), "n" to SyncCursor(1, 0, 0)), skip = setOf("s"), lastAt = 14 * 3_600_000L, lastChats = 1)
        assertEquals("Synced to Mem 14:02", MemSyncText.chat("a", st, 15 * 3_600_000L, z))
        assertEquals("Synced to Mem 1 Jan 14:02", MemSyncText.chat("a", st, day + 1, z))
        assertEquals("Not synced", MemSyncText.chat("n", st, 0, z)); assertEquals("Sync off for this chat", MemSyncText.chat("s", st, 0, z))
        assertEquals("Last sync 14:00 · 1 chat", MemSyncText.settings(st, 15 * 3_600_000L, z))
    }

    @Test fun syncIsOffByDefaultAndNeedsMem() {
        assertFalse(Settings().memSync)
        assertFalse(MemSync.on(Settings(memSync = true, memUrl = "http://mem.invalid")))
        assertTrue(MemSync.on(Settings(memSync = true, memOn = true, memUrl = "http://mem.invalid")))
    }

    @Test fun backupRulesExcludeTheStateFile() {
        for (f in listOf("backup_rules.xml" to 1, "data_extraction_rules.xml" to 2))
            assertEquals(f.first, f.second, File("src/main/res/xml/${f.first}").readText().split("path=\"${MemSyncStore.FILE}.xml\"").size - 1)
    }
}
