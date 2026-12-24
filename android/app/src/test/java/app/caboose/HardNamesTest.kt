package app.caboose

import androidx.test.core.app.ApplicationProvider
import app.caboose.agent.ToolDef
import app.caboose.agent.ruleHits
import app.caboose.data.*
import app.caboose.documents.DocKind
import app.caboose.folders.FolderCheck
import app.caboose.folders.FolderName
import app.caboose.mail.*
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
            assertEquals(typed, holding, dao.messageHits(typed).map { it.conversationId }.toSet())
            val hits = docs.find(typed, items)
            assertEquals(typed, holding, hits.map { h -> items.first { it.id == h.id }.chat }.toSet())
            assertTrue(typed, hits.all { it.near.holds(typed) })
        }
        assertEquals("the signs of a pattern are letters", emptyList<MessageHit>(), dao.messageHits("Caf?") + dao.messageHits("C*") + dao.messageHits("[C]") + dao.messageHits("a%s"))
        db.close()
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

    @Test fun aRequestWithUmlautsNamesAToolByItsWords() {
        fun hits(word: String, text: String) = ruleHits(listOf(ToolDef("notes__x", word, "", JsonObject(emptyMap()), "remote", "auto", "Notizen") { _, _ -> "" }), text).size
        assertEquals(1, hits("Grüße", "Schreib Grüße")); assertEquals(1, hits("東京案内所", "東京案内所"))
        assertEquals("the end of a word is no word", 0, hits("Füller", "Ruf Frau Müller an"))
    }
}
