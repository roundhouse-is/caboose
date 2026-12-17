package app.caboose.messages

import app.caboose.MockWebServer
import app.caboose.data.FakePrefs
import app.caboose.data.SecretBox
import app.caboose.data.one
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import okhttp3.mockwebserver.MockResponse
import org.junit.Assert.*
import org.junit.Test
import java.time.ZoneId
import javax.crypto.KeyGenerator

class ChatLogTest {
    private val doc = Json.parseToJsonElement(javaClass.getResource("/messages.json")!!.readText()).jsonObject
    private val now = doc.getValue("now").jsonPrimitive.long
    private val utc = ZoneId.of("UTC")
    private fun JsonObject.str(k: String) = this[k]?.jsonPrimitive?.contentOrNull.orEmpty()
    private fun JsonObject.long(k: String) = this[k]?.jsonPrimitive?.long
    private fun JsonObject.flag(k: String) = this[k]?.jsonPrimitive?.boolean ?: false
    private fun JsonObject.list(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonObject }
    private fun JsonObject.words(k: String) = this[k]?.jsonArray.orEmpty().map { it.jsonPrimitive.content }
    private fun app(s: String) = MsgApp.entries.first { it.name.equals(s, ignoreCase = true) }

    private fun lines(o: JsonObject, appName: String = "WhatsApp", conv: String = "w1"): List<KeptLine> = o.list("lines").map {
        KeptLine(app(appName), conv, it.str("sender"), it.flag("own"), it.long("at") ?: 0, it.str("text"), it.flag("photo"), it.flag("voice"))
    }
    private fun recordFrom(o: JsonObject, appName: String = o.str("app").ifBlank { "WhatsApp" }, conv: String = o.str("convId").ifBlank { "w1" }): ChatRecord =
        ChatRecord(app(appName), conv, "c1", o.long("lastReadAt") ?: 0, lines(o, appName, conv))
    private fun gaps(o: JsonObject): List<Gap> = o.list("gaps").map { g ->
        Gap(app(o.str("app")), o.str("convId").ifBlank { "w1" }, GapKind.entries.first { it.name == g.str("kind") }, g.long("from") ?: 0, g.long("to") ?: 0, g.long("at") ?: 0, g["said"]?.jsonPrimitive?.int ?: 0)
    }

    @Test fun `store cases match shared vectors`() {
        for (c in doc.list("storeCases")) {
            val id = c.str("id")
            val conv = c.str("convId")
            val contact = Contact(c.str("contactId"), if (c.str("contactId") == "fam") "Family" else "Sam", convId = conv)
            val notes = c.list("notes").map { NoteLine(it.str("sender"), it.flag("own"), it.long("at") ?: 0, it.str("text"), it.flag("photo"), it.flag("voice")) }
            var data = ChatKeep.record(ChatData(), contact, app(c.str("app")), conv, c.flag("group"), notes, c["said"]?.jsonPrimitive?.int ?: 0, now)
            data = ChatKeep.record(data, contact, app(c.str("app")), conv, c.flag("group"), notes, c["said"]?.jsonPrimitive?.int ?: 0, now)
            val rec = ChatKeep.chat(data, app(c.str("app")), conv)!!
            assertEquals("$id texts", c.words("expectTexts"), rec.lines.map { it.shown })
            assertEquals("$id senders", c.words("expectSenders"), rec.lines.map { it.sender })
            assertEquals("$id gaps", c.words("expectGaps"), rec.gaps.map { it.kind.name })
        }
    }

    @Test fun `retention is seven days fixed and old drafts expire after a day`() {
        val r = doc.getValue("retention").jsonObject
        val n = r.getValue("now").jsonPrimitive.long
        val data = ChatData(
            chats = listOf(ChatRecord(MsgApp.WhatsApp, "w1", "c1", lastReadAt = r.getValue("oldReadAt").jsonPrimitive.long, lines = listOf(
                KeptLine(MsgApp.WhatsApp, "w1", "Sam", false, r.getValue("lineAt").jsonPrimitive.long, "Old"),
                KeptLine(MsgApp.WhatsApp, "w1", "Sam", false, r.getValue("freshAt").jsonPrimitive.long, "Fresh"),
            ))),
            drafts = listOf(
                RequestedDraft("old", "c1", "Sam", MsgApp.WhatsApp, "w1", false, "Old draft", r.getValue("draftOldAt").jsonPrimitive.long),
                RequestedDraft("fresh", "c1", "Sam", MsgApp.WhatsApp, "w1", false, "Fresh draft", r.getValue("draftFreshAt").jsonPrimitive.long),
            ),
        )
        val out = ChatKeep.prune(data, n)
        val chat = out.chats.single()
        assertEquals(listOf("Fresh"), chat.lines.map { it.text })
        assertEquals(0L, chat.lastReadAt)
        assertEquals(listOf("fresh"), out.drafts.map { it.id })
    }

    @Test fun `clearing one chat keeps the rest and clearing all empties the store`() {
        val sam = Contact("c1", "Sam", convId = "w1")
        val fam = Contact("c2", "Family", convId = "g1", group = true)
        var d = ChatStoreData(now)
        d = ChatKeep.record(d, sam, MsgApp.WhatsApp, "w1", false, listOf(NoteLine("Sam", false, now - 1000, "Hi")), 0, now)
        d = ChatKeep.record(d, fam, MsgApp.WhatsApp, "g1", true, listOf(NoteLine("Leo", false, now - 500, "Cake")), 0, now)
        d = ChatKeep.addDraft(d, RequestedDraft("d1", "c1", "Sam", MsgApp.WhatsApp, "w1", false, "Hello", now), now)
        val one = ChatKeep.clearChat(d, MsgApp.WhatsApp, "w1", now)
        assertNull(ChatKeep.chat(one, MsgApp.WhatsApp, "w1")); assertNotNull(ChatKeep.chat(one, MsgApp.WhatsApp, "g1")); assertTrue(one.drafts.isEmpty())
        assertTrue(ChatKeep.clearAll(one).chats.isEmpty() && ChatKeep.clearAll(one).drafts.isEmpty())
    }
    private fun ChatStoreData(now: Long) = ChatData()

    @Test fun `gap lines match shared vectors`() {
        for (c in doc.list("gapCases")) {
            val g = gaps(c)
            val count = c.getValue("lineCount").jsonPrimitive.int
            val lines = List(count) { KeptLine(app(c.str("app")), "w1", "Sam", false, now - 1000 + it, "x") }
            assertEquals(c.str("id"), c.str("expect"), ChatKeep.gapLine(app(c.str("app")), lines, g, now, utc))
        }
    }

    @Test fun `ranges, gap line and nothing seen match shared vectors`() {
        for (c in doc.list("rangeCases")) {
            val app = MsgApp.WhatsApp
            val contact = Contact("c1", "Sam", convId = "w1")
            val rec = recordFrom(c, "WhatsApp", "w1")
            val kind = RangeKind.of(c.str("kind"))!!
            val data = ChatData(chats = listOf(rec))
            val v = ChatKeep.view(data, contact, app, kind, now, utc)
            assertEquals(c.str("id") + " lines", c.words("expectLines"), v.lines.map { ChatKeep.lineFor(it, utc) })
            assertEquals(c.str("id") + " title", c.str("title"), v.title)
            assertEquals(c.str("id") + " gap", c.str("gapLine"), v.gapLine)
            if (c.words("expectLines").isEmpty()) {
                assertEquals(c.str("id") + " empty title", c.str("emptyTitle"), v.emptyTitle)
                assertEquals(c.str("id") + " empty body", c.str("emptyBody"), v.emptyBody)
            }
        }
    }

    @Test fun `chat list counts match shared vectors`() {
        for (c in doc.list("listCases")) {
            val contact = Contact("c1", c.str("name"), convId = "w1", group = c.flag("group"))
            val rec = recordFrom(c, "WhatsApp", "w1")
            val s = ChatKeep.summary(contact, MsgApp.WhatsApp, rec, now, utc)
            assertEquals(c.str("id"), c.getValue("expectNew").jsonPrimitive.int, s.newCount)
            assertEquals(c.str("id"), c.str("expectText"), s.text)
        }
    }

    @Test fun `requested drafts wait a day and can leave`() {
        val r = doc.getValue("draftRetention").jsonObject
        val n = r.getValue("now").jsonPrimitive.long
        var d = ChatKeep.addDraft(ChatData(), RequestedDraft("old", "c1", "Sam", MsgApp.WhatsApp, "w1", false, "Old", r.getValue("oldAt").jsonPrimitive.long), n)
        d = ChatKeep.addDraft(d, RequestedDraft("fresh", "c1", "Sam", MsgApp.WhatsApp, "w1", false, "Fresh", r.getValue("freshAt").jsonPrimitive.long), n)
        d = ChatKeep.addDraft(d, RequestedDraft("blank", "c1", "Sam", MsgApp.WhatsApp, "w1", false, " ", n), n)
        assertEquals(listOf("fresh"), ChatKeep.drafts(d, n).map { it.id })
        assertTrue(ChatKeep.drafts(ChatKeep.removeDraft(d, "fresh", n), n).isEmpty())
    }

    @Test fun `sealed store round trips, keeps no plaintext and cannot open a changed byte`() {
        val key = KeyGenerator.getInstance("AES").apply { init(256) }.generateKey()
        val sealer = app.caboose.data.Sealer { key }
        val box = object : SecretBox { override fun seal(plain: String) = sealer.seal(plain); override fun open(sealed: String) = sealer.open(sealed) }
        val sp = FakePrefs()
        val vault = ChatVault(sp, box)
        val sam = Contact("c1", "Sam", convId = "w1")
        val data = ChatKeep.record(ChatData(), sam, MsgApp.WhatsApp, "w1", false, listOf(NoteLine("Sam", false, now - 1000, "Meet me at the secret place")), 0, now)
        vault.save(data)
        val raw = sp.disk.values.single() as String
        assertFalse(raw.contains("secret")); assertFalse(raw.contains("Sam"))
        assertEquals("Meet me at the secret place", vault.load(now).chats.single().lines.single().text)
        val changed = raw.dropLast(1) + (if (raw.last() == 'A') 'B' else 'A')
        val broken = ChatVault(FakePrefs(mapOf("blob" to changed)), box)
        assertTrue(broken.load(now).chats.isEmpty())
    }

    @Test fun `a summary and a chat draft use the fixed system text and a stand-in server`() = MockWebServer().use { srv ->
        fun reply(text: String) = MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive(text)}}}]}\n\ndata: [DONE]\n\n")
        srv.enqueue(reply("{\"points\":[\"Dinner is at 7.\",\"Leo brings chairs.\",\"Nobody has the cake yet.\"]}"))
        srv.enqueue(reply("{\"needs_reply\":true,\"sensitive\":false,\"reply\":\"Let's say 8 instead of 7.\"}"))
        val settings = one(srv.url("/").toString(), "k")
        val contact = Contact("c1", "Sam", convId = "w1", style = "short and warm")
        val rec = ChatRecord(MsgApp.WhatsApp, "w1", "c1", lines = listOf(
            KeptLine(MsgApp.WhatsApp, "w1", "Sam", false, now - 2000, "Friday still on? 7 at the pub?"),
            KeptLine(MsgApp.WhatsApp, "w1", "", true, now - 1000, "Yes but maybe later"),
        ))
        val view = ChatKeep.view(ChatData(chats = listOf(rec)), contact, MsgApp.WhatsApp, RangeKind.Today, now, utc)
        val sum = runBlocking { Summariser.ask(settings, "Sam", MsgApp.WhatsApp, false, view, now, utc) }
        assertTrue(sum.ok); assertEquals(3, sum.points.size)
        val draft = runBlocking { Drafter.askChat(settings, contact, MsgApp.WhatsApp, false, ChatKeep.lastLines(rec), "make it 8, not 7") }
        assertTrue(draft.ok && !draft.sensitive); assertTrue("8" in draft.draft)
        val first = srv.takeRequest().body.readUtf8(); val second = srv.takeRequest().body.readUtf8()
        assertTrue("Dinner" !in first && "Friday still on?" in first && "Today · 2 messages" in first)
        assertFalse(first.contains("Friday still on?") && Prompt.SUMMARY.contains("Friday"))
        assertTrue("Style: short and warm" in second && "What it should say: make it 8, not 7" in second && "Yes but maybe later" in second)
        assertEquals(Prompt.SYSTEM, Prompt.chatMessages("A", MsgApp.WhatsApp, false, listOf("secret")).first().jsonObject.getValue("content").jsonPrimitive.content)
        assertFalse(Prompt.SYSTEM.contains("The secret")) ; assertFalse(Prompt.SUMMARY.contains("The secret"))
    }

    @Test fun `a draft that repeats a code is thrown away`() = MockWebServer().use { srv ->
        srv.enqueue(MockResponse().setBody("data: {\"choices\":[{\"delta\":{\"content\":${JsonPrimitive("{\"needs_reply\":true,\"sensitive\":false,\"reply\":\"Got it, 482913\"}")}}}]}\n\ndata: [DONE]\n\n"))
        val settings = one(srv.url("/").toString(), "k")
        val v = runBlocking { Drafter.askChat(settings, Contact("c1", "Sam"), MsgApp.WhatsApp, false, listOf("Sam: Your code is 482913")) }
        assertTrue(v.ok && v.sensitive); assertEquals("", v.draft)
    }

    @Test fun `only a tap sends and a missing notification copies and opens`() {
        var fired = 0; var copied = 0; var opened = 0
        assertTrue(DraftSend.send("hi", true, { fired++; true }, { copied++ }, { opened++ }, Consent.UserTap))
        assertEquals(1, fired); assertEquals(0, copied)
        assertFalse(DraftSend.send("hi", false, { fired++; true }, { copied++ }, { opened++ }, Consent.UserTap))
        assertEquals(1, fired); assertEquals(1, copied); assertEquals(1, opened)
        assertEquals("Send to Family (the whole group)", DraftSend.label("Family", true))
        assertEquals("Send to Sam", DraftSend.label("Sam", false))
        assertEquals("Copy and open WhatsApp", DraftSend.goneLabel(MsgApp.WhatsApp))
        assertEquals("Copy and open SMS", DraftSend.goneLabel(MsgApp.Sms))
    }
}
