package app.caboose.parcel

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.data.AppDb
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderModel
import app.caboose.folders.FolderWork
import app.caboose.folders.TravelCodeScanner
import app.caboose.mail.*
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopPage
import app.caboose.work.Notif
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.*
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Base64

/** From a mail in the mailbox to one parcel, without a folder and without Your shopping. The mails of parcel-mails.json are those the iPhone app reads too. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelLookTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val doc = Json.parseToJsonElement(javaClass.getResource("/parcel-mails.json")!!.readText()).jsonObject
    private val services = Json { ignoreUnknownKeys = true }.decodeFromJsonElement<List<ParcelService>>(Json.parseToJsonElement(javaClass.getResource("/parcels.json")!!.readText()).jsonObject["services"]!!)
    private val zone = ZoneId.systemDefault()
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun raw(name: String) = doc["cases"]!!.jsonArray.map { it.jsonObject }.first { it.s("name").startsWith(name) }
    private fun ms(t: String) = LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()

    @Before @After fun clean() = runBlocking {
        TestKeyStore.install(); FolderDesk.workFor = null; ParcelDesk.fetch = { null }; ParcelDesk.open.value = null
        AppDb.get(app).folders().clear(); AppDb.get(app).shop().clearPages()
        app.getSharedPreferences("parcel_look", Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "parcels").deleteRecursively(); ParcelDesk.forget()
    }

    private class Box(var mails: List<Full>, override val own: String) : MailBackend {
        var mark = "1"; var searches = 0
        override fun list(folder: String, criteria: String, limit: Int): List<Full> { searches++; return mails.take(limit) }
        override fun get(folder: String, uid: Long) = mails.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = error("no file")
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) {}
        override fun replies(messageId: String): List<Header> = emptyList()
        override fun mark() = mark
    }
    private fun full(raw: String, uid: Long = 1) = MailParse.full(Fetched(uid, "", 0, raw.replace("\n", "\r\n").toByteArray()))
    private fun box(vararg mails: Full) = Box(mails.toList(), doc.s("address"))
    private fun use(b: Box, ask: suspend (String) -> String) {
        val l = Linked("1", doc.s("address"), MailStore(MapKv())) { b }.also { it.provider = doc.s("provider") }
        FolderDesk.workFor = { c -> FolderWork(FolderDesk.dao(c), { listOf(l) }, { FolderModel(8_000) { _, u -> ask(u) } }) }
    }

    @Test fun `each mail becomes what its sender and its words bear out`() = runBlocking {
        val wrong = ArrayList<String>()
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            clean(); val asked = ArrayList<String>()
            ParcelDesk.fetch = { u -> asked += u; c.s("fetch").takeIf { it.isNotEmpty() }?.let { Base64.getDecoder().decode(it) } }
            val orders = c["orders"]!!.jsonArray.map { it.jsonObject }.map { ParcelDesk.Order("77", it.s("number"), it.s("parcel"), it.s("shop")) }
            use(box()) { "" }; val work = FolderDesk.work(app); val l = work.accounts().single(); val f = full(c.s("raw"))
            ParcelLook.take(app, work, l, f, work.row(l, "all", f), c["answer"]!!.jsonObject, orders, services)
            val p = ParcelDesk.all(app).singleOrNull(); val w = c["want"] as? JsonObject
            fun same(k: String, a: Any?, b: Any?) { if (a != b) wrong += "${c.s("name")}, $k: want $a, got $b" }
            if (w == null) { same("kept", null, p?.trust); continue }
            for ((k, v) in w) when (k) {
                "code" -> same(k, v.jsonPrimitive.content, p?.let { ParcelDesk.picture(app, it) }?.let { ParcelCode.read(it)?.value }.orEmpty())
                "poor" -> { same(k, v.jsonPrimitive.boolean, p?.poor); if (p?.poor == true) assertNotNull("drawn again it reads the same", TravelCodeScanner.redraw(Base64.getDecoder().decode(p.raw), p.format)) }
                "link" -> same(k, v.jsonPrimitive.boolean, p?.link?.isNotEmpty()); "order" -> same(k, "77", p?.order); "day" -> same(k, v.jsonPrimitive.content, p?.until?.day)
                "asked" -> same(k, v.jsonArray.map { it.jsonPrimitive.content }, asked); "sender" -> same(k, v.jsonPrimitive.content, p?.let(ParcelPlan::sender))
                "trust" -> same(k, v.jsonPrimitive.content, p?.trust); "relay" -> same(k, v.jsonPrimitive.content, p?.relay); "asks" -> same(k, v.jsonPrimitive.content, p?.asks)
                else -> wrong += "unknown $k"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    private val now = ms("2027-01-07T12:00")
    @Test fun `it is found without a folder, read once and kept once`() = runBlocking {
        val first = raw("a large code"); var asks = 0; val b = box(full(first.s("raw")))
        use(b) { asks++; first["answer"].toString() }
        ParcelLook.look(app, now, services); ParcelLook.look(app, now + 60_000, services)
        assertEquals(1, ParcelDesk.all(app).size); assertEquals(1, asks)
        // Nothing new came, so the second look did not even search.
        val before = b.searches; ParcelLook.look(app, now + 120_000, services); assertEquals(before, b.searches)
        // The reminder is the same parcel with an earlier end, and the code of the first mail stays.
        b.mark = "2"; b.mails = b.mails + full(raw("the provider writes").s("raw").replace("<m1@", "<m2@").replace("7 Kalendertage", "2 Kalendertage"), 2)
        use(b) { asks++; first["answer"].toString().replace("\"count\":7,\"words\":\"7 ", "\"count\":2,\"words\":\"2 ") }
        ParcelLook.look(app, now + 180_000, services)
        val p = ParcelDesk.all(app).single(); assertEquals(2, asks); assertEquals("2027-01-13", p.until.day); assertTrue(p.picture.isNotEmpty())
    }
    @Test fun `a mail stays on the list while the server is away`() = runBlocking {
        val c = raw("a large code"); var away = true
        use(box(full(c.s("raw")))) { if (away) error("away") else c["answer"].toString() }
        ParcelLook.look(app, now, services); assertEquals(0, ParcelDesk.all(app).size)
        away = false; ParcelLook.look(app, now + 1000, services); assertEquals(1, ParcelDesk.all(app).size)
    }
    @Test fun `picked up makes the order received, and Undo takes both back`() = runBlocking {
        val shopping = ShopDesk.start(app); val id = AppDb.get(app).folders().insert(Folder(name = "Voltwerk: lamp", state = Folder.KEPT, createdAt = now))
        ShopDesk.dao(app).putPage(ShopPage(id, ShopPage.ORDER, parentId = shopping, number = "VW-418833"))
        ParcelDesk.change(app) { listOf(Parcel("p1", "Parcelway", "551200987705", order = "$id", mails = listOf(ParcelMail(at = now)))) }
        ParcelDesk.say(app, "p1", Parcel.PICKED)
        assertEquals(Parcel.PICKED, ParcelDesk.one(app, "p1")?.state); assertTrue(ShopDesk.dao(app).page(id)!!.receivedAt > 0)
        ParcelDesk.back(app, "p1")
        assertEquals(Parcel.WAITING, ParcelDesk.one(app, "p1")?.state); assertEquals(0L, ShopDesk.dao(app).page(id)!!.receivedAt)
    }
    @Test fun `a single parcel rings twice at most, and not after Picked up`() = runBlocking {
        val nm = app.getSystemService(NotificationManager::class.java)
        shadowOf(app).grantPermissions(android.Manifest.permission.POST_NOTIFICATIONS); Notif.channels(app)
        fun shown() = nm.activeNotifications.filter { it.tag == ParcelWatch.TAG }.map { it.notification.extras.getString("android.title") }
        fun at(t: String) = LocalDateTime.parse(t).atZone(zone)
        val p = Parcel("p1", "Parcelway", "551200987705", place = "Kiosk Lindenblatt", until = ParcelUntil("2027-01-13", ParcelUntil.COUNTED), hours = List(7) { "08:00-18:30" }, mails = listOf(ParcelMail(at = ms("2027-01-07T09:00"))))
        ParcelDesk.change(app, at("2027-01-07T09:01")) { listOf(p) }; assertEquals(emptyList<String>(), shown())
        ParcelWatch.run(app, at("2027-01-12T18:01")); assertEquals(listOf("Tomorrow: pick up your parcel"), shown())
        nm.cancelAll(); ParcelWatch.run(app, at("2027-01-12T18:30")); assertEquals(emptyList<String>(), shown())
        ParcelWatch.run(app, at("2027-01-13T16:31")); assertEquals(listOf("Your parcel: the shop closes at 18:30"), shown())
        assertEquals("A parcel to pick up today", nm.activeNotifications.single { it.tag == ParcelWatch.TAG }.notification.publicVersion.extras.getString("android.title"))
        ParcelDesk.change(app, at("2027-01-13T17:00")) { l -> l.map { it.copy(state = Parcel.PICKED) } }; assertEquals(emptyList<String>(), shown())
    }
    @Test fun `the backup brings the codes back`() = runBlocking {
        val c = raw("a large code"); use(box(full(c.s("raw")))) { c["answer"].toString() }; ParcelLook.look(app, now, services)
        val copy = Json.encodeToString(ParcelCopy.serializer(), ParcelDesk.copy(app)); val was = ParcelDesk.all(app)
        File(app.filesDir, "parcels").deleteRecursively(); ParcelDesk.forget(); assertEquals(0, ParcelDesk.all(app).size)
        ParcelDesk.replace(app, Json.decodeFromString(ParcelCopy.serializer(), copy))
        assertEquals(was, ParcelDesk.all(app)); assertNotNull(ParcelDesk.picture(app, ParcelDesk.all(app).single()))
    }
}
