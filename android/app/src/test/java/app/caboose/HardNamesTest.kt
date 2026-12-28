package app.caboose

import androidx.test.core.app.ApplicationProvider
import app.caboose.agent.ToolDef
import app.caboose.agent.ruleHits
import app.caboose.data.*
import app.caboose.documents.DocKind
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderName
import app.caboose.mail.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.last
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The names of `hard-names.json` through search, folders, files and addresses. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class HardNamesTest {
    private val all = Json.parseToJsonElement(javaClass.getResource("/hard-names.json")!!.readText()).jsonObject
    private fun JsonObject.s(k: String) = getValue(k).jsonPrimitive.content
    private val names = all.getValue("names").jsonArray.map { it.jsonObject }
    /** Every way a person may type it. */
    private fun JsonObject.ways() = listOf(s("name"), s("apart"), s("plain"))

    /** All that one search finds, with a new reader as when it is opened. */
    private suspend fun kotlinx.coroutines.CoroutineScope.found(dao: ChatDao, docs: DocumentDao, typed: String, items: List<DocItem> = emptyList()) = SearchTexts(dao, docs, this).find(typed, items).last()

    /** After the last reading has ended, also one that was called off: it may still be in the database. */
    private suspend fun CoroutineScope.closed(db: AppDb) { coroutineContext.job.children.toList().joinAll(); db.close() }

    @Test fun aSearchFindsThemHoweverTheyAreTyped(): Unit = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build()
        val dao = db.dao(); val docs = db.documents()
        for ((i, n) in (names.map { it.s("name") } + names.map { it.s("apart") }).withIndex()) {
            dao.upsert(Conversation("c$i", "Chat $i", 1, 1))
            dao.insert(Message(conversationId = "c$i", role = "assistant", content = "First.\nHere is $n.", createdAt = 1))
            val d = docs.insert(Document(conversationId = "c$i", name = "Paper $i", kind = DocKind.MARKDOWN, createdAt = 1, updatedAt = 1))
            docs.insert(DocVersion(documentId = d, number = 1, text = "First.\nHere is $n.", createdAt = 1))
        }
        val items = docs.allOnce().map { DocItem(it.id, it.conversationId, it.name, "", 1, 1, "") }
        for (n in names) for (typed in n.ways()) {
            val holding = names.indices.filter { names[it].s("name").startsWith(n.s("name")) }.flatMap { listOf(it, it + names.size) }.map { "c$it" }.toSet()
            assertEquals(typed, holding, found(dao, docs, typed, items).lines.keys)
            val hits = found(dao, docs, typed, items).papers
            assertEquals(typed, holding, hits.map { h -> items.first { it.id == h.id }.chat }.toSet())
            assertTrue(typed, hits.all { it.near.holds(typed) })
        }
        assertEquals("the signs of a pattern are letters", emptySet<String>(), listOf("Caf?", "C*", "[C]", "a%s").flatMap { found(dao, docs, it, items).lines.keys }.toSet())
        db.close()
    }

    /** Red while "ß" was a letter of its own. */
    @Test fun aSharpSIsFoundByTwo(): Unit = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build()
        val dao = db.dao()
        for (t in listOf("Lange Straße 3", "Lange Strasse 3", "LANGE STRAẞE 3", "Lange Strecke 3")) { dao.upsert(Conversation(t, "Chat", 1, 1)); dao.insert(Message(conversationId = t, role = "user", content = t, createdAt = 1)) }
        for (typed in listOf("strasse", "Straße", "STRASSE", "stras", "ße 3", "sse")) assertEquals(typed, 3, found(dao, db.documents(), typed).lines.size)
        assertEquals(1, found(dao, db.documents(), "strecke").lines.size)
        assertEquals(listOf(6..11), matchRanges("Lange Straße 3", "strasse"))
        db.close()
    }

    /** Red while the texts were read on the thread that asked, to the end. */
    @Test fun aSearchLeavesTheScreenAloneAndEndsWithTheNextKey(): Unit = runBlocking {
        val here = Thread.currentThread(); val threads = java.util.concurrent.CopyOnWriteArrayList<Thread>()
        assertEquals(listOf(2), sift(listOf(1, 2, 3)) { threads += Thread.currentThread(); it.takeIf { n -> n == 2 } })
        assertTrue(threads.none { it === here })
        val begun = kotlinx.coroutines.CompletableDeferred<Unit>(); val typed = java.util.concurrent.CountDownLatch(1); val read = java.util.concurrent.atomic.AtomicInteger()
        val job = launch { sift((1..500).toList()) { read.incrementAndGet(); begun.complete(Unit); typed.await(); it } }
        begun.await(); job.cancel(); typed.countDown(); job.join()
        assertEquals("the texts after the next key", 1, read.get())
    }

    /** Red while all texts were folded before the first was shown, and again with each letter. */
    @Test fun whatIsTypedAsWrittenIsThereAtOnceAndTheRestIsReadOnce(): Unit = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build()
        for ((id, t) in listOf("typed" to "At the cafe.", "accent" to "First.\nZum Café.", "plain" to "A house")) { db.dao().upsert(Conversation(id, id, 1, 1)); db.dao().insert(Message(conversationId = id, role = "user", content = t, createdAt = 1)) }
        val d = db.documents().insert(Document(conversationId = "typed", name = "List", kind = DocKind.MARKDOWN, createdAt = 1, updatedAt = 1)); db.documents().insert(DocVersion(documentId = d, number = 1, text = "Das Café.", createdAt = 1))
        val items = listOf(DocItem(d, "typed", "List", "", 1, 1, "typed"))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>(); val read = mutableListOf<String>()
        val dao = object : ChatDao by db.dao() { override suspend fun messageTexts(before: Long) = db.dao().messageTexts(before).also { l -> read += l.map { it.conversationId } } }
        val docs = object : DocumentDao by db.documents() { override suspend fun allOnce() = gate.await().let { db.documents().allOnce() } }
        val texts = SearchTexts(dao, docs, this)
        val seen = mutableListOf<TextHits>()
        try { kotlinx.coroutines.withTimeout(10_000) { texts.find("cafe", items).collect { seen += it; gate.complete(Unit) } } } finally { gate.complete(Unit) }
        assertEquals(listOf(setOf("typed"), setOf("typed", "accent")), seen.map { it.lines.keys }); assertEquals(listOf(false, true), seen.map { it.done })
        assertEquals("Zum Café.", seen.last().lines["accent"]); assertEquals(setOf("accent", "p$d"), seen.last().late); assertEquals(listOf(0, 1), seen.map { it.papers.size })
        val once = listOf("plain", "accent", "typed"); assertEquals(once, read)
        val next = texts.find("caf", items).toList()
        assertEquals("all at once, in its place", listOf(TextHits("caf", mapOf("typed" to "At the cafe.", "accent" to "Zum Café."), listOf(DocHit(d, "Das Café.")), emptySet(), true)), next); assertEquals(once, read)
        texts.changed(); texts.find("cafe", items).toList(); assertEquals("a new text is read", once + once, read)
        closed(db)
    }

    /** Red while the old reading went on beside the new one. */
    @Test fun oneReadingAtATimeAndASearchThatWaitsGoesOnWithTheNewOne(): Unit = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build()
        db.dao().upsert(Conversation("a", "Chat", 1, 1)); db.dao().insert(Message(conversationId = "a", role = "assistant", content = "Zum Café.", createdAt = 1))
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>(); val started = kotlinx.coroutines.flow.MutableStateFlow(0); val ended = kotlinx.coroutines.flow.MutableStateFlow(0)
        val docs = object : DocumentDao by db.documents() {
            override suspend fun allOnce(): List<Document> { started.update { it + 1 }; try { gate.await() } finally { ended.update { it + 1 } }; return db.documents().allOnce() }
        }
        val texts = SearchTexts(db.dao(), docs, this); var last: TextHits? = null
        val search = launch { texts.find("cafe", emptyList()).collect { last = it } }
        try {
            kotlinx.coroutines.withTimeout(10_000) {
                started.first { it == 1 }
                db.dao().insert(Message(conversationId = "a", role = "user", content = "Thanks.", createdAt = 2)); texts.changed()
                started.first { it == 2 }; ended.first { it == 1 }
                gate.complete(Unit); search.join()
            }
        } finally { gate.complete(Unit) }
        assertEquals("Zum Café.", last?.lines?.get("a")); assertEquals(true, last?.done); assertEquals(2, started.value)
        texts.open(); assertEquals("nothing is read again", 2, started.value)
        texts.changed(); texts.open(); texts.close(); closed(db)
    }

    /** Red while a chat that was found later went between the rows. */
    @Test fun whatComesLateStandsBelowWhatIsShown() {
        val early = FoundHit("a", "Trip", line = "At the cafe", at = 1); val late = FoundHit("b", "Other", line = "Zum Café", at = 9, late = true); val named = FoundHit("c", "Café", line = "Café here", at = 5, late = true)
        fun rows(h: FoundHits) = Found.groups("cafe", h).map { g -> g.key to g.all.map { it.id } }
        val memory = listOf(FoundHit("m", "cafe"))
        assertEquals(listOf("chats" to listOf("c", "a"), "memory" to listOf("m"), "more" to listOf("b", "p"), "similar" to listOf("s")),
            rows(FoundHits(chats = listOf(early, late, named), files = listOf(late.copy(id = "p")), memory = memory, similar = listOf(FoundHit("s", "x")))))
        assertEquals("its row does not grow", "", Found.groups("cafe", FoundHits(chats = listOf(named)))[0].rows[0].line)
        assertEquals("nothing stood there", listOf("chats" to listOf("b"), "files" to listOf("p")), rows(FoundHits(chats = listOf(late), files = listOf(late.copy(id = "p")))))
    }

    /** No bound on the time, which is the machine's: it is printed. */
    @Test fun fiveHundredLongChatsAreSearched(): Unit = runBlocking {
        val db = androidx.room.Room.inMemoryDatabaseBuilder(ApplicationProvider.getApplicationContext(), AppDb::class.java).allowMainThreadQueries().build()
        val dao = db.dao(); val long = "Die Küche wird größer, sagt Frau Müller, und das Fenster bleibt.\n".repeat(60)
        for (c in 0 until 500) {
            dao.upsert(Conversation("c$c", "Chat $c", 1, 1))
            for (m in 0 until 10) dao.insert(Message(conversationId = "c$c", role = "assistant", content = long + if (m == 0 && c % 100 == 0) "Zum Café." else "", createdAt = 1))
        }
        System.nanoTime().let { from -> val n = dao.searchConversationIds("cafe").size; println("search \"cafe\" in the database: $n chats, ${(System.nanoTime() - from) / 1_000_000} ms") }
        val texts = SearchTexts(dao, db.documents(), this)
        for (typed in listOf("cafe", "ku", "küche wird")) {
            val from = System.nanoTime()
            val times = mutableListOf<Long>(); var last: TextHits? = null
            texts.find(typed, emptyList()).collect { times += (System.nanoTime() - from) / 1_000_000; last = it }
            println("search \"$typed\": ${last!!.lines.size} chats, first ${times.first()} ms, all ${times.last()} ms")
            assertEquals(typed, if (typed == "cafe") 5 else 500, last!!.lines.size)
        }
        closed(db)
    }

    @Test fun titlesAndLinesAreFoundAndMarked() {
        for (n in names) for (typed in n.ways()) for (text in listOf(n.s("name"), n.s("apart"))) {
            assertEquals(typed, 100, matchScore(text, typed)); assertEquals(typed, 30, matchScore("The $text", typed))
            assertEquals(typed, listOf(4 until 4 + text.length), matchRanges("The $text here", typed))
            assertEquals(typed, "The $text here", matchingLine("First\nThe $text here", typed))
        }
        assertEquals(0, matchScore("Mull", "Müller"))
        assertEquals("a lone accent", emptyList<IntRange>(), matchRanges("Müller", "́"))
    }

    @Test fun aSentenceIsFoundWhicheverWayItsAccentsAreWritten() {
        // A quote of less than three signs is never looked for.
        for (n in names.filter { it.s("name").length > 2 }) for ((text, quote) in listOf(n.s("apart") to n.s("name"), n.s("name") to n.s("apart")))
            assertEquals(quote, 5 until 5 + text.length, FolderCheck.find("From $text today", quote))
    }

    @Test fun aFileIsFoundByItsNameWhicheverWayItIsWritten() {
        val files = names.mapIndexed { i, n -> MailFile("$i", n.s("apart") + ".pdf", "application/pdf", "base64", 9) }
        for ((i, n) in names.withIndex()) assertEquals(n.s("name"), files[i], MailFiles.pick(files, n.s("name") + ".pdf"))
    }

    @Test fun aFolderNameNeverEndsInHalfASign() {
        val long = "A".repeat(59) + "📦 papers"
        assertEquals("A".repeat(59), FolderName.normalized(long)); assertEquals("A".repeat(59), FolderName.typed(long))
        assertEquals("a letter keeps its accent or goes with it", "A".repeat(59), FolderName.normalized("A".repeat(59) + "über"))
        assertEquals("A".repeat(58) + "📦", FolderName.normalized("A".repeat(58) + "📦📦"))
        for (n in names) assertEquals(n.s("name"), FolderName.normalized(n.s("name")))
    }

    @Test fun aDomainWithUmlautsGoesOutInItsWireForm() {
        for (a in all.getValue("addresses").jsonArray.map { it.jsonObject }) {
            val typed = a.s("typed"); val wire = a.s("wire")
            assertTrue(typed, Providers.valid(typed)); assertEquals(wire, MailBuilder.wire(typed)); assertEquals("as the person wrote it", listOf(typed), MailBuilder.recipients(typed))
            assertEquals(wire, Providers.account(typed, "pw", Providers.icloud).username)
            val raw = MailBuilder.build(typed, listOf(typed), "x", "y", MailBuilder.messageId(typed, "1"), 1_796_983_200_000L)
            assertTrue(typed, String(raw, Charsets.ISO_8859_1).startsWith("From: $wire\r\nTo: $wire\r\n")); assertTrue(typed, "Message-ID: <1@${wire.substringAfter('@')}>" in String(raw, Charsets.ISO_8859_1))
            val w = ScriptedWire("220 hi\r\n250 AUTH PLAIN\r\n235 ok\r\n250 ok\r\n250 ok\r\n354 go\r\n250 queued\r\n221 bye\r\n")
            SmtpClient(w).send("localhost", "u", "p", typed, listOf(typed), raw)
            assertTrue(typed, "MAIL FROM:<$wire>\r\nRCPT TO:<$wire>\r\n" in w.text)
        }
        for (a in all.getValue("refused").jsonArray.map { it.jsonPrimitive.content }) assertFalse(a, Providers.valid(a))
    }

    /** Red while the card showed a look-alike as it was typed. */
    @Test fun aDomainOfMixedLettersIsShownInItsWireForm() {
        for (a in all.getValue("shown").jsonArray.map { it.jsonObject }) {
            val typed = a.s("typed"); val shown = a.s("shown")
            assertEquals(a.s("about"), shown, MailBuilder.shown(typed)); assertEquals("it goes to the same address", MailBuilder.recipients(typed).map(MailBuilder::wire), MailBuilder.recipients(shown).map(MailBuilder::wire))
            val call = buildJsonObject { put("account", "dana@work.example"); put("to", typed); put("subject", "x"); put("body", "y") }
            for (tool in listOf("email.send", "email.draft")) assertTrue(a.s("about"), "$shown" in MailGate.summary(tool, call))
        }
    }

    @Test fun aRequestWithUmlautsNamesAToolByItsWords() {
        fun hits(word: String, text: String) = ruleHits(listOf(ToolDef("notes__x", word, "", JsonObject(emptyMap()), "remote", "auto", "Notizen") { _, _ -> "" }), text).size
        assertEquals(1, hits("Grüße", "Schreib Grüße")); assertEquals(1, hits("東京案内所", "東京案内所"))
        assertEquals("the end of a word is no word", 0, hits("Füller", "Ruf Frau Müller an"))
    }
}
