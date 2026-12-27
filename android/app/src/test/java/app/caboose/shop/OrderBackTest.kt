package app.caboose.shop

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.mail.ParcelNumber
import app.caboose.parcel.Parcel
import app.caboose.parcel.ParcelDesk
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/** The way back from Received, and what an order page takes for a parcel number. `parcel-numbers.json` is read by the iPhone app too. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class OrderBackTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val doc = Json.parseToJsonElement(javaClass.getResource("/parcel-numbers.json")!!.readText()).jsonObject
    private fun cases(k: String) = doc.getValue(k).jsonObject.getValue("cases").jsonArray.map { it.jsonObject }
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun JsonObject.b(k: String) = (this[k] as? JsonPrimitive)?.booleanOrNull ?: false
    private fun ms(t: String) = LocalDateTime.parse(t).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

    @Before @After fun clean() = runBlocking {
        TestKeyStore.install(); FolderDesk.workFor = null
        AppDb.get(app).folders().clear(); AppDb.get(app).shop().clearPages()
        File(app.filesDir, "parcels").deleteRecursively(); ParcelDesk.forget()
    }

    private suspend fun order(name: String = "Kerzenhof: 12 candles, white", number: String = "KH-2001", text: String = "Your parcel is on its way.", at: String = "2026-12-20T10:00", vararg entries: FolderEntry): Long {
        val shopping = ShopDesk.start(app); val dao = AppDb.get(app).folders()
        val id = dao.insert(Folder(name = name, state = Folder.KEPT, createdAt = ms(at)))
        ShopDesk.dao(app).putPage(ShopPage(id, ShopPage.ORDER, parentId = shopping, number = number, shop = "kerzenhof.example"))
        val mail = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = 7, sender = "shop@kerzenhof.example", subject = "Sent", at = ms(at), text = text, place = FolderMail.IN))
        dao.insertEntries(entries.map { it.copy(folderId = id, sourceId = if (it.source == FolderEntry.MAIL) mail else it.sourceId, at = ms(at)) })
        return id
    }
    private fun read(v: String, who: String = "") = FolderEntry(kind = "number", label = "tracking", value = v, who = who, quote = v, source = FolderEntry.MAIL)
    private suspend fun shown(id: Long): List<FolderEntry> { val d = AppDb.get(app).folders(); return FolderPapers.counted(d.mailsOnce(id), d.entriesOnce(id)) }

    @Test fun `a read mail keeps only a parcel number that looks like one`() {
        val wrong = cases("parcels").filter { it.s("text").isNotEmpty() }.mapNotNull { c ->
            val answer = buildJsonObject { put("kind", "dispatch"); put("order", c.s("order")); put("parcel", c.s("number")) }
            val kept = OrderRead.accept(c.s("text"), "shop@kerzenhof.example", "2026-12-20T10:00", answer).entries.any { it.label == "tracking" }
            c.s("name").takeIf { kept != c.b("expect") }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun `a mail cannot say that the person has it`() {
        val answer = buildJsonObject { put("kind", "carrier"); put("step", "received"); put("words", "We received your parcel.") }
        assertFalse(OrderRead.accept("We received your parcel.", "a@parcelway.example", "2026-12-20T10:00", answer).entries.any { it.kind == "stage" })
    }

    @Test fun `a wrong number of an earlier version is neither shown nor lost`() = runBlocking {
        val id = order(text = "Shipped: 12 x candle, white", entries = arrayOf(read("12 x candle, white")))
        assertEquals(emptyList<String>(), shown(id).map { it.value })
        assertEquals("", ShopOrders.piece(app, ShopDesk.dao(app).page(id)!!).parcel)
        assertEquals(1, AppDb.get(app).folders().entriesOnce(id).size)
    }

    @Test fun `an order number that an earlier version kept as the parcel number is not shown`() = runBlocking {
        val number = FolderEntry(kind = "number", label = "order", value = "302-1234567-1234567", quote = "302-1234567-1234567", source = FolderEntry.MAIL)
        val id = order(number = "302-1234567-1234567", text = "Your parcel: 302-1234567-1234567", entries = arrayOf(number, read("302-1234567-1234567")))
        assertEquals(emptyList<String>(), OrderParcel.numbers(shown(id)).map { it.value })
        assertEquals(2, AppDb.get(app).folders().entriesOnce(id).size)
    }

    @Test fun `an order that is not here stays so after a delivered mail and a backup`() = runBlocking {
        val hex = "12ab12ab12ab12ab12ab12ab12ab12ab"; val dao = ShopDesk.dao(app); val folders = AppDb.get(app).folders()
        val id = order(number = hex, text = "Shipped: 12 x candle, white\nhttps://kerzenhof.example/o/$hex", entries = arrayOf(read("12 x candle, white"), FolderEntry(kind = "stage", value = "carrier", quote = "Shipped", source = FolderEntry.MAIL)))
        dao.setReceived(id, ms("2026-12-20T12:00"))
        ShopDesk.notHere(app, id)
        val mail = FolderMail(folderId = id, account = "1", box = "INBOX", uid = 8, sender = "shop@kerzenhof.example", subject = "Delivered", at = ms("2026-12-22T10:00"), text = "Delivered.", place = FolderMail.IN)
        val shopping = dao.shoppingOnce()!!.id
        assertEquals(id, ShopOrders.match(app, shopping, OrderGroup.Piece("", "Kerzenhof", "", "12 candles, white", "2026-12-22"))?.folderId)
        folders.insertEntries(listOf(FolderEntry(folderId = id, kind = "stage", value = "delivered", quote = "Delivered.", source = FolderEntry.MAIL, sourceId = folders.insertMail(mail), at = mail.at)))
        dao.replace(dao.copy(setOf(shopping, id)), setOf(shopping, id))
        assertEquals(0L, dao.page(id)!!.receivedAt)
        val stages = shown(id).filter { it.kind == "stage" }.map { OrderStep.Stage(it.value, "2026-12-22", "shop", it.quote) }
        assertEquals("delivered", OrderStep.of(stages, null, "Kerzenhof", "").step)
        assertTrue(OrderTrack.haveIt(0, false))
    }

    @Test fun `one parcel picked up leaves an order that waits for another`() = runBlocking {
        val id = order()
        fun p(n: String) = Parcel(id = n, number = n, order = "$id", trust = Parcel.CHECKED)
        ParcelDesk.change(app) { listOf(p("55120098770"), p("55120098771")) }
        ParcelDesk.say(app, "55120098770", Parcel.PICKED)
        assertEquals(0L, ShopDesk.dao(app).page(id)!!.receivedAt)
        ParcelDesk.say(app, "55120098771", Parcel.PICKED)
        assertTrue(ShopDesk.dao(app).page(id)!!.receivedAt > 0)
    }

    @Test fun `a new order of the same article does not join the one the person has`() = runBlocking {
        val id = order(number = ""); val shopping = ShopDesk.dao(app).shoppingOnce()!!.id
        val new = OrderGroup.Piece("", "Kerzenhof", "KH-2002", "12 candles, white", "2026-12-27")
        assertEquals(id, ShopOrders.match(app, shopping, new)?.folderId)
        ShopDesk.dao(app).setReceived(id, ms("2026-12-23T10:00"))
        assertNull(ShopOrders.match(app, shopping, new))
    }

    @Test fun `a parcel number is one by its shape and its place in the mail`() {
        for (c in cases("parcels")) assertEquals(c.s("name"), c.b("expect"), ParcelNumber.good(c.s("number"), c.s("text"), c.s("order")))
        for (c in cases("orders")) assertEquals(c.s("name"), c.b("expect"), ParcelNumber.showsOrder(c.s("number"), c.getValue("texts").jsonArray.map { it.jsonPrimitive.content }))
        for (c in cases("shop")) assertEquals(c.s("expect"), ShopOrders.shopLine(c.s("named"), c.s("domain")))
        for (c in cases("chosen")) {
            val l = c.getValue("entries").jsonArray.map { it.jsonObject }.mapIndexed { i, e -> read(e.s("value")).copy(id = i + 1L, at = i + 1L, source = if (e.b("typed")) FolderEntry.ADDED else FolderEntry.MAIL) }
            assertEquals(c.s("name"), c.getValue("expect").jsonArray.map { it.jsonPrimitive.content }, OrderParcel.numbers(l).map { it.value })
        }
    }

    @Test fun `Undo of I have it brings back the step, did not come and the parcels`() = runBlocking {
        val said = FolderEntry(kind = "event", label = "not_come", words = "You said it did not come, Sat 26 Dec", quote = "You said it did not come", source = FolderEntry.SAID, sourceId = -5, fix = FolderEntry.MINE)
        val id = order(entries = arrayOf(said)); val dao = ShopDesk.dao(app)
        dao.setArrival(id, 0, 500, 600)
        ParcelDesk.change(app) { listOf(Parcel(id = "p", number = "55120098770", order = "$id", trust = Parcel.CHECKED)) }
        val undo = ShopDesk.markReceived(app, id)!!
        assertTrue(shown(id).none(OrderReceived::didNotCome)); assertEquals(Parcel.PICKED, ParcelDesk.one(app, "p")?.state)
        undo()
        dao.page(id)!!.let { assertEquals(listOf(0L, 500L, 600L), listOf(it.receivedAt, it.missingAt, it.lateAt)) }
        assertTrue(shown(id).any(OrderReceived::didNotCome)); assertEquals(Parcel.WAITING, ParcelDesk.one(app, "p")?.state)
    }

    @Test fun `Not here yet puts the order back on its way, and Undo takes that back`() = runBlocking {
        val id = order(); val dao = ShopDesk.dao(app)
        assertNull(ShopDesk.notHere(app, id))
        ParcelDesk.change(app) { listOf(Parcel(id = "p", number = "55120098770", order = "$id", trust = Parcel.CHECKED), Parcel(id = "old", number = "55120098771", order = "$id", state = Parcel.PICKED, stateAt = 5, mine = true)) }
        fun states() = ParcelDesk.all(app).associate { it.id to it.state }
        ShopDesk.markReceived(app, id); val at = dao.page(id)!!.receivedAt
        val undo = ShopDesk.notHere(app, id)!!
        assertEquals(0L, dao.page(id)!!.receivedAt); assertEquals(mapOf("p" to Parcel.WAITING, "old" to Parcel.PICKED), states())
        undo(); assertEquals(at, dao.page(id)!!.receivedAt); assertEquals(mapOf("p" to Parcel.PICKED, "old" to Parcel.PICKED), states())
    }

    @Test fun `a number of a mail can be changed, and the typed one wins`() = runBlocking {
        val id = order(text = "Paketnummer 01234567890123", entries = arrayOf(read("01234567890123", "DPD")))
        assertEquals(listOf("01234567890123"), OrderParcel.numbers(shown(id)).map { it.value })
        OrderParcel.set(app, id, "1Z999AA10123456784", "UPS")
        assertEquals(listOf("1Z999AA10123456784"), OrderParcel.numbers(shown(id)).map { it.value })
        assertEquals("1Z999AA10123456784", ShopOrders.piece(app, ShopDesk.dao(app).page(id)!!).parcel)
        OrderParcel.remove(app, id)
        assertEquals(listOf("01234567890123"), OrderParcel.numbers(shown(id)).map { it.value })
    }

    @Test fun `the mail to the shop never names a token as the order number`() {
        val hex = "9f86d081884c7d659a2feaa0c55ad015"
        val mail = FolderMail(id = 1, account = "1", box = "INBOX", uid = 1, sender = "shop@kerzenhof.example", subject = "Sent", at = 5, text = "See it: https://kerzenhof.example/o/$hex")
        assertEquals("", ShopOrderActions.facts("Kerzenhof: 12 candles", ShopPage(1, ShopPage.ORDER, number = hex), 5, listOf(mail), emptyList()) { "2026-12-20" }.orderNumber)
    }
}
