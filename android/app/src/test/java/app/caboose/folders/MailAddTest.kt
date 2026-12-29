package app.caboose.folders

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.data.AppDb
import app.caboose.mail.Full
import app.caboose.mail.Header
import app.caboose.mail.Linked
import app.caboose.mail.MailBackend
import app.caboose.mail.MailFile
import app.caboose.mail.MailStore
import app.caboose.mail.MapKv
import app.caboose.mail.Parsed
import app.caboose.shop.ShopDesk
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

    private class Box(private val mails: List<Full>) : MailBackend {
        override val own = "lena@mail.example"
        override fun list(folder: String, criteria: String, limit: Int): List<Full> = mails.take(limit)
        override fun get(folder: String, uid: Long): Full? = mails.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = throw UnsupportedOperationException()
        override fun mark(): String = ""
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) = fail("nothing is sent")
        override fun replies(messageId: String): List<Header> = emptyList()
    }
    private fun mail(uid: Long, from: String, name: String, subject: String, text: String) =
        Full(Header(uid, from, name, subject, now - uid * 3_600_000, messageId = "<m$uid@${from.substringAfter('@')}>"), "lena@mail.example", Parsed(emptyMap(), text, emptyList(), emptyList()))
    private val order = mail(1, "orders@voltwerk.example", "Voltwerk", "Your order VW-418833", "Thank you for your order.\nOrder number: VW-418833\nNimbus mini PC N5  229.00 EUR\nTotal 229.00 EUR")
    private val chat = mail(2, "jonas@post.example", "Jonas Müller", "Which one did you take?", "Was it the small one?")

    private fun work(mails: List<Full>, answer: (String) -> String) = FolderWork(dao, { listOf(Linked("1", "lena@mail.example", MailStore(MapKv()).also { it.update { p -> p.copy(read = true) } }, null) { Box(mails) }) },
        { FolderModel(8_000) { _, user -> answer(user) } }, clock = { now }, zone = ZoneId.of("UTC"))
    private val reads: (String) -> String = { if ("VW-418833" in it) """{"kind":"order","booking":"none","order":"VW-418833","shop":"Voltwerk","step":"ordered","words":"Thank you for your order.","items":[{"name":"Nimbus mini PC N5","qty":1,"amount":"229.00 EUR"}],"paid":{"amount":"229.00 EUR"}}""" else """{"kind":"none"}""" }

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
