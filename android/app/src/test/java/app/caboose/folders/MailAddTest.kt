package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.ToolEnv
import app.caboose.data.AppDb
import app.caboose.data.Prefs
import app.caboose.mail.Full
import app.caboose.mail.Header
import app.caboose.mail.Linked
import app.caboose.mail.MailBackend
import app.caboose.mail.MailFile
import app.caboose.mail.MailStore
import app.caboose.mail.MapKv
import app.caboose.mail.Parsed
import app.caboose.shop.OrderRead
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopFind
import app.caboose.shop.ShopLook
import app.caboose.shop.ShopOffer
import app.caboose.shop.ShopPage
import app.caboose.shop.ShopReader
import app.caboose.shop.WaitingDesk
import app.caboose.shop.WaitingItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.Instant
import java.time.ZoneId

/** Where the mails go that a person picked by hand, and what Undo takes back. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class MailAddTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val dao get() = AppDb.get(app).folders()
    private val now = Instant.parse("2026-12-22T12:00:00Z").toEpochMilli()

    /** [whole] is what a fetch of one mail gives, which can be longer than what the search gave. */
    private class Box(private val mails: List<Full>, private val whole: List<Full> = mails) : MailBackend {
        override val own = "lena@mail.example"
        override fun list(folder: String, criteria: String, limit: Int): List<Full> = mails.take(limit)
        override fun get(folder: String, uid: Long): Full? = whole.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun mark(): String = ""
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }
    private fun mail(uid: Long, from: String, name: String, subject: String, text: String) =
        Full(Header(uid, from, name, subject, now - uid * 3_600_000, messageId = "<m$uid@${from.substringAfter('@')}>"), "lena@mail.example", Parsed(emptyMap(), text, emptyList(), emptyList()))
    private val order = mail(1, "orders@voltwerk.example", "Voltwerk", "Your order VW-418833", "Thank you for your order.\nOrder number: VW-418833\nNimbus mini PC N5  229.00 EUR\nTotal 229.00 EUR")
    private val dispatch = mail(2, "orders@voltwerk.example", "Voltwerk", "Your order VW-418833 dispatched", "Your order VW-418833 has been dispatched.")
    private val chat = mail(2, "jonas@post.example", "Jonas Müller", "Which one did you take?", "Was it the small one?")

    private fun work(mails: List<Full>, answer: (String) -> String) = workAsked(mails) { _, user -> answer(user) }
    private fun workAsked(mails: List<Full>, whole: List<Full> = mails, answer: (String, String) -> String) = FolderWork(dao, { listOf(Linked("1", "lena@mail.example", MailStore(MapKv()).also { it.update { p -> p.copy(read = true) } }, null) { Box(mails, whole) }) },
        { FolderModel(8_000) { system, user -> answer(system, user) } }, isOrder = { fid -> ShopDesk.dao(app).page(fid)?.role == ShopPage.ORDER }, clock = { now }, zone = ZoneId.of("UTC"))
    private val reads: (String) -> String = { if ("VW-418833" in it) """{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order.","items":[{"name":"Nimbus mini PC N5","qty":1,"amount":"229.00 EUR"}],"paid":{"amount":"229.00 EUR"}}""" else """{"kind":"none"}""" }
    private val dispatchReads: (String) -> String = { if ("dispatched" in it) """{"kind":"dispatch","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"carrier","words":"Your order VW-418833 has been dispatched."}""" else reads(it) }

    @Before fun clean() = runBlocking { TestKeyStore.install(); AppDb.get(app).shop().clearPages(); dao.clear() }
    @After fun end() { runBlocking { FolderDesk.idle(); FolderDesk.workFor = null; AppDb.get(app).shop().clearPages(); dao.clear() } }

    @Test fun `an order added to Your shopping becomes an order and Undo takes it away`() = runBlocking {
        val w = work(listOf(order, chat), reads); FolderDesk.workFor = { w }
        val id = ShopDesk.start(app)
        val a = MailAdd.into(app, id, listOf("1" to order, "1" to chat), w)
        assertEquals("Added 1 order", a.line)
        val made = ShopDesk.dao(app).ordersOnce(id).single()
        assertEquals("VW-418833", made.number)
        assertEquals(listOf(order.header.messageId), dao.mailsOnce(made.folderId).map { it.messageId })
        assertEquals("what is no order stays under Mails", listOf(chat.header.messageId), dao.mailsOnce(id).filter { it.place == FolderMail.IN }.map { it.messageId })
        MailAdd.undo(app, a, w)
        assertTrue(ShopDesk.dao(app).ordersOnce(id).isEmpty()); assertTrue(dao.mailsOnce(id).none { it.place == FolderMail.IN })
    }
    /** Red while the order read its first mail again with the prompt that the first look had sent already. */
    @Test fun `an order mail goes to the model once and the order keeps what it found`() = runBlocking {
        var asked = 0
        val w = workAsked(listOf(order)) { system, user -> if (system == OrderRead.ASK) asked++; reads(user) }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); MailAdd.into(app, id, listOf("1" to order), w); FolderDesk.idle()
        assertEquals("the first reading, and no second one for the order", 1, asked)
        val made = dao.mailsOnce(ShopDesk.dao(app).ordersOnce(id).single().folderId).single()
        assertTrue("it is read", made.readAt > 0); assertTrue(dao.entriesOnce(made.folderId).any { it.kind == "number" && it.value == "VW-418833" })
    }
    /** Red while ShopLook.addToOrder dropped the first reading when a mail joined a kept order. */
    @Test fun `a mail joining a kept order via ShopLook is asked once`() = runBlocking {
        var asked = 0
        val w = workAsked(listOf(order, dispatch)) { system, user -> if (system == OrderRead.ASK) asked++; dispatchReads(user) }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); MailAdd.into(app, id, listOf("1" to order), w); FolderDesk.idle()
        asked = 0
        MailAdd.into(app, id, listOf("1" to dispatch), w); FolderDesk.idle()
        val orderId = ShopDesk.dao(app).ordersOnce(id).single().folderId
        assertEquals("the joined mail goes to the model once", 1, asked)
        assertEquals(2, dao.mailsOnce(orderId).size)
        assertTrue(dao.mailsOnce(orderId).all { it.readAt > 0 })
        assertTrue(dao.entriesOnce(orderId).any { it.kind == "stage" && it.value == "carrier" })
    }
    /** Red while FolderTool.addOrderMails started rest without the first reading when a mail joined a kept order. */
    @Test fun `a mail joining a kept order via FolderTool is asked once`() = runBlocking {
        var asked = 0
        val w = workAsked(listOf(order, dispatch)) { system, user -> if (system == OrderRead.ASK) asked++; dispatchReads(user) }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); MailAdd.into(app, id, listOf("1" to order), w); FolderDesk.idle()
        asked = 0
        val args = kotlinx.serialization.json.buildJsonObject {
            put("action", kotlinx.serialization.json.JsonPrimitive("add"))
            put("name", kotlinx.serialization.json.JsonPrimitive("Your shopping"))
            put("mail", kotlinx.serialization.json.JsonPrimitive("1-a2"))
        }
        FolderTool.def.run(args, ToolEnv(app, AppDb.get(app), Prefs.get(app), show = {}, chat = "shop-join"))
        FolderDesk.idle()
        val orderId = ShopDesk.dao(app).ordersOnce(id).single().folderId
        assertEquals("the joined mail goes to the model once", 1, asked)
        assertEquals(2, dao.mailsOnce(orderId).size)
        assertTrue(dao.mailsOnce(orderId).all { it.readAt > 0 })
        assertTrue(dao.entriesOnce(orderId).any { it.kind == "stage" && it.value == "carrier" })
    }
    /** Red while 16 answers were all that was kept: the 17th mail of a look lost its answer, and its order asked again. */
    @Test fun `an order mail followed by twenty others is asked once`() = runBlocking {
        val others = (10L..29L).map { mail(it, "jonas@post.example", "Jonas Müller", "Note $it", "Was it the small one? $it") }
        var forOrder = 0; var all = 0
        val w = workAsked(listOf(order) + others) { system, user -> if (system == OrderRead.ASK) { all++; if ("VW-418833" in user) forOrder++ }; reads(user) }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); MailAdd.into(app, id, (listOf(order) + others).map { "1" to it }, w); FolderDesk.idle()
        assertEquals("every mail was read once, the order too", 21, all); assertEquals(1, forOrder)
        assertTrue(dao.mailsOnce(ShopDesk.dao(app).ordersOnce(id).single().folderId).single().readAt > 0)
    }
    /** The second reading sees the whole mail. A first look that saw it cut short asked another question, so the order asks again. */
    @Test fun `an order mail that the first look saw cut short is read again whole`() = runBlocking {
        val whole = mail(1, "orders@voltwerk.example", "Voltwerk", "Your order VW-418833", order.parsed.text + "\nGift wrapping was added.")
        var forOrder = 0; val seen = ArrayList<String>()
        val w = workAsked(listOf(order), whole = listOf(whole)) { system, user -> if (system == OrderRead.ASK && "VW-418833" in user) { forOrder++; seen += user }; reads(user) }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); MailAdd.into(app, id, listOf("1" to order), w); FolderDesk.idle()
        assertEquals(2, forOrder); assertFalse("the first did not see the end", "Gift wrapping" in seen.first()); assertTrue("the second did", "Gift wrapping" in seen.last())
    }
    /** Android keeps no entries from the first read, so re-reading a >4000-char order mail whole stores each item once. */
    @Test fun `a long order mail read again whole keeps one copy of its items`() = runBlocking {
        val body = "Thank you for your order.\nOrder number: VW-418833\nNimbus mini PC N5  229.00 EUR\n" + "Terms of the shop. ".repeat(260)
        val cut = mail(1, "orders@voltwerk.example", "Voltwerk", "Your order VW-418833", body.take(4_000))
        val whole = mail(1, "orders@voltwerk.example", "Voltwerk", "Your order VW-418833", body + "\nTotal 229.00 EUR")
        var forOrder = 0
        val w = workAsked(listOf(cut), whole = listOf(whole)) { system, user -> if (system == OrderRead.ASK && "VW-418833" in user) forOrder++; reads(user) }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); MailAdd.into(app, id, listOf("1" to cut), w); FolderDesk.idle()
        val orderId = ShopDesk.dao(app).ordersOnce(id).single().folderId
        val entries = dao.entriesOnce(orderId)
        assertEquals(2, forOrder)
        assertEquals(1, entries.count { it.kind == "item" })
        assertEquals(1, entries.count { it.kind == "number" && it.value == "VW-418833" })
    }
    /** What travels with a mail is what the model answered for an order, and only that: a mail that is no order and an answer that cannot be used carry nothing. */
    @Test fun `only the answer for an order travels with its mail`() = runBlocking {
        val w = work(listOf(order, chat), reads)
        val row = w.row(w.accounts().single(), "all", order)
        val read = ShopReader.read(w, row) { _, user -> reads(user) }!!
        val sent = Instant.ofEpochMilli(row.at).atZone(ZoneId.of("UTC")).toLocalDateTime().toString().take(16)
        assertEquals(OrderRead.input(row.sender, sent, row.text, row.subject), read.first!!.input)
        assertNull("none keeps nothing", ShopReader.read(w, w.row(w.accounts().single(), "all", chat)) { _, user -> reads(user) }!!.first)
        assertNull("nothing usable", ShopReader.read(w, row) { _, _ -> "no words of an answer" })
    }
    /**
     * The gate is the transaction: it stays open until whatever was started inside it has ended. Red while the order was read from inside: that reading
     * found no folder, and the one after it asked the model again. The time is only a bound for that red run.
     */
    @Test fun `an order is read once and only after it was written`() = runBlocking {
        var asked = 0; val opened = java.util.concurrent.atomic.AtomicInteger(); var early = -1
        val w = workAsked(listOf(order)) { system, user -> if (system == OrderRead.ASK) asked++; reads(user) }; FolderDesk.workFor = { opened.incrementAndGet(); w }
        val id = ShopDesk.start(app); FolderDesk.idle()
        val read = ShopReader.read(w, w.row(w.accounts().single(), "all", order)) { s, u -> w.model().ask(s, u) }!!
        val waits = AppDb.get(app).shop().insertWaiting(WaitingItem(kind = WaitingDesk.MAIL, ref = id, key = "gate", since = now, nextAt = now))
        opened.set(0)
        ShopLook.applyReads(app, id, listOf(read), now, waitingId = waits) {
            kotlinx.coroutines.withTimeoutOrNull(5_000) { FolderDesk.idle() }; early = opened.get()
            AppDb.get(app).shop().clearWaiting()
        }
        FolderDesk.idle()
        assertEquals("no reading starts before the order is written", 0, early); assertEquals("the first reading only", 1, asked)
        assertTrue("it is read", dao.mailsOnce(ShopDesk.dao(app).ordersOnce(id).single().folderId).single().readAt > 0)
    }
    /** Red while a candidate of Find orders had no answer with it, and the kept order asked again. */
    @Test fun `an order ticked in Find orders is not asked about again`() = runBlocking {
        var asked = 0
        val w = workAsked(listOf(order)) { system, user -> if (system == OrderRead.ASK) asked++; reads(user) }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); val card = ShopFind.scan(app, folderId = id)
        val made = ShopFind.keep(app, id, card, card.orders.map { it.id }.toSet()).single(); FolderDesk.idle(); ShopFind.seen(id)
        assertEquals(1, asked); assertTrue("it is read", dao.mailsOnce(made).single().readAt > 0)
    }
    /** Red while the line under an answer had no answer with it, and the kept order asked again. */
    @Test fun `an order kept from a chat is not asked about again`() = runBlocking {
        var asked = 0; val offer = ShopOffer
        val w = workAsked(listOf(order)) { system, user -> if (system == OrderRead.ASK) asked++; reads(user) }; FolderDesk.workFor = { w }
        ShopDesk.start(app); val l = w.accounts().single(); val row = w.row(l, "all", order)
        val read = ShopReader.read(w, row) { s, u -> w.model().ask(s, u) }!!
        assertEquals("only the mail that was read has an answer", listOf(true, false), offer.firstReadings(listOf(row, w.row(l, "all", chat)), read).map { it != null })
        offer.keep(app, "chat", ShopOffer.Line(answer = 1, mail = "m", state = ShopOffer.State.OFFER, shop = read.seller, number = read.number, item = read.item,
            mails = listOf(row), firstReadings = offer.firstReadings(listOf(row), read)))
        val kept = kotlinx.coroutines.withTimeout(20_000) { offer.lines.first { it["chat"]?.state == ShopOffer.State.KEPT } }.getValue("chat"); offer.lines.value = emptyMap()
        assertEquals(1, asked); assertTrue("it is read", dao.mailsOnce(kept.orderId).single().readAt > 0)
    }
    @Test fun `a mail that is in an order is there already`() = runBlocking {
        var asked = 0
        val w = work(listOf(order)) { asked++; reads(it) }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); MailAdd.into(app, id, listOf("1" to order), w)
        // A new order is looked at twice, and only the second look is waited for. The first may still ask.
        FolderDesk.idle(); val once = asked
        val again = MailAdd.into(app, id, listOf("1" to order), w); FolderDesk.idle()
        assertEquals("Already in this folder", again.line); assertFalse(again.any); assertEquals("nothing is read for it", once, asked)
        assertTrue(dao.mailsOnce(id).isEmpty()); assertEquals(1, dao.mailsOnce(ShopDesk.dao(app).ordersOnce(id).single().folderId).size)
    }
    @Test fun `a mail that waited leaves its place when it becomes an order and Undo puts it back`() = runBlocking {
        val w = work(listOf(order), reads); FolderDesk.workFor = { w }
        val id = ShopDesk.start(app)
        dao.insertMail(w.row(w.accounts().single(), "all", order).copy(folderId = id, place = FolderMail.WAITS, why = FolderFit.UNSURE)); val was = dao.mailsOnce(id)
        val a = MailAdd.into(app, id, listOf("1" to order), w)
        assertEquals("Added 1 order", a.line); assertTrue(dao.mailsOnce(id).isEmpty())
        MailAdd.undo(app, a, w); assertEquals(was, dao.mailsOnce(id))
    }
    @Test fun `Undo leaves nothing of an order mail without a number`() = runBlocking {
        val w = work(listOf(order)) { reads(it).replace("VW-418833", "") }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app); val a = MailAdd.into(app, id, listOf("1" to order), w)
        assertEquals("Added 1 mail", a.line); assertEquals(listOf(FolderMail.IN), dao.mailsOnce(id).map { it.place })
        MailAdd.undo(app, a, w); assertTrue(dao.mailsOnce(id).isEmpty())
    }
    @Test fun `what the person stops does not go in and what is in is said`() = runBlocking {
        val w = work(listOf(order, chat), reads); FolderDesk.workFor = { w }
        val id = dao.insert(Folder(name = "Bike", state = Folder.KEPT, createdAt = 1L, checkedAt = 1L)); var n = 0
        val a = MailAdd.into(app, id, listOf("1" to order, "1" to chat), w) { n++ < 1 }
        assertEquals("Added 1 mail", a.line); assertFalse(a.nothing); assertEquals(1, dao.mailsOnce(id).size)
        assertTrue(MailAdd.into(app, id, listOf("1" to chat), w) { false }.nothing)
        val shop = ShopDesk.start(app); assertTrue(MailAdd.into(app, shop, listOf("1" to order), w) { false }.nothing); assertTrue(ShopDesk.dao(app).ordersOnce(shop).isEmpty())
    }
    @Test fun `when one fails the others are said to be in`() = runBlocking {
        val w = work(listOf(chat), reads); FolderDesk.workFor = { w }
        val id = dao.insert(Folder(name = "Bike", state = Folder.KEPT, createdAt = 1L, checkedAt = 1L))
        assertEquals("Added 1 mail. 1 mail was not added.", MailAdd.into(app, id, listOf("1" to chat, "gone" to order), w).line)
    }
    @Test fun `without the server the mail is kept and it says so`() = runBlocking {
        val w = work(listOf(order)) { throw java.io.IOException("down") }; FolderDesk.workFor = { w }
        val id = ShopDesk.start(app)
        val a = MailAdd.into(app, id, listOf("1" to order), w)
        assertEquals("Added 1 mail. ${MailAdd.NOT_READ}", a.line)
        assertEquals(1, dao.mailsOnce(id).count { it.place == FolderMail.IN })
    }
    @Test fun `a mail that is in the folder already is not added twice`() = runBlocking {
        val w = work(listOf(chat)) { """{"kind":"none"}""" }; FolderDesk.workFor = { w }
        val id = dao.insert(Folder(name = "Bike", state = Folder.KEPT, createdAt = 1L, checkedAt = 1L))
        assertEquals("Added 1 mail", MailAdd.into(app, id, listOf("1" to chat), w).line)
        val again = MailAdd.into(app, id, listOf("1" to chat), w)
        assertEquals("Already in this folder", again.line); assertFalse(again.any)
        assertEquals(1, dao.mailsOnce(id).size)
    }
}
