package app.caboose.parcel

import android.app.Application
import android.app.NotificationManager
import android.content.Context
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.TestKeyStore
import app.caboose.agent.TripBuild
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
import okhttp3.ResponseBody.Companion.toResponseBody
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
@Config(application = Application::class, instrumentedPackages = ["app.caboose.parcel", "app.caboose.shop"])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ParcelLookTest {
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val doc = Json.parseToJsonElement(javaClass.getResource("/parcel-mails.json")!!.readText()).jsonObject
    private val services = Json { ignoreUnknownKeys = true }.decodeFromJsonElement<List<ParcelService>>(Json.parseToJsonElement(javaClass.getResource("/parcels.json")!!.readText()).jsonObject["services"]!!)
    private val zone = ZoneId.systemDefault()
    private fun JsonObject.s(k: String) = (this[k] as? JsonPrimitive)?.contentOrNull.orEmpty()
    private fun raw(name: String) = doc["cases"]!!.jsonArray.map { it.jsonObject }.first { it.s("name").startsWith(name) }
    private fun ms(t: String) = LocalDateTime.parse(t).atZone(zone).toInstant().toEpochMilli()

    /**
     * The mails are of January 2027, and a parcel goes from the list some time after its last day. The clock is that of the pages, and that of
     * Robolectric for what the instrumented package reads from the system.
     */
    @Before fun day() {
        val at = LocalDateTime.parse(TODAY); TripBuild.todayOverride = at.toLocalDate(); TripBuild.timeOverride = at.toLocalTime()
        SystemClock.setCurrentTimeMillis(ms(TODAY))
    }
    @After fun ownDay() { TripBuild.todayOverride = null; TripBuild.timeOverride = null }

    @Before @After fun clean() = runBlocking {
        TestKeyStore.install(); FolderDesk.workFor = null; ParcelDesk.fetch = { _, _ -> null }; ParcelDesk.open.value = null
        AppDb.get(app).folders().clear(); AppDb.get(app).shop().clearPages()
        app.getSharedPreferences("parcel_look", Context.MODE_PRIVATE).edit().clear().commit()
        File(app.filesDir, "parcels").deleteRecursively(); ParcelDesk.forget()
    }

    private class Box(var mails: List<Full>, override val own: String) : MailBackend {
        var mark = "1"; var searches = 0; var away = false; val asked = ArrayList<String>()
        override fun list(folder: String, criteria: String, limit: Int): List<Full> { if (away) throw java.io.IOException("away"); searches++; asked += criteria; return mails.take(limit) }
        override fun get(folder: String, uid: Long) = mails.firstOrNull { it.header.uid == uid }
        override fun file(folder: String, uid: Long, to: File, alive: () -> Unit, pick: (List<MailFile>) -> MailFile) = error("no file")
        override fun saveDraft(raw: ByteArray) {}
        override fun send(to: List<String>, raw: ByteArray) {}
        override fun replies(messageId: String): List<Header> = emptyList()
        override fun mark() = if (away) throw java.io.IOException("away") else mark
    }
    private fun full(raw: String, uid: Long = 1) = MailParse.full(Fetched(uid, "", 0, raw.replace("\n", "\r\n").toByteArray()))
    private fun box(vararg mails: Full) = Box(mails.toList(), doc.s("address"))
    private fun linked(b: Box, id: String = "1", trouble: String? = null) = Linked(id, doc.s("address"), MailStore(MapKv()), trouble) { b }.also { it.provider = doc.s("provider") }
    private fun use(b: Box, ask: suspend (String) -> String) = use(listOf(linked(b))) { _, u -> ask(u) }
    private fun use(l: List<Linked>, ask: suspend (String, String) -> String) { FolderDesk.workFor = { c -> FolderWork(FolderDesk.dao(c), { l }, { FolderModel(8_000, ask) }) } }

    @Test fun `I have it on the order ends the wait for its parcel`() = runBlocking {
        val shopping = ShopDesk.start(app); val id = AppDb.get(app).folders().insert(Folder(name = "Voltwerk: lamp", state = Folder.KEPT, createdAt = 1))
        ShopDesk.dao(app).putPage(ShopPage(id, ShopPage.ORDER, parentId = shopping, number = "VW-418833"))
        fun p(n: String, order: String) = Parcel(id = n, number = n, order = order, trust = Parcel.CHECKED)
        fun states() = ParcelDesk.all(app).associate { it.id to it.state }
        ParcelDesk.change(app) { listOf(p("p1", "$id"), p("p2", "$id"), p("p3", "")) }
        // Picked up on one parcel leaves the other one of the order alone.
        ParcelDesk.say(app, "p1", Parcel.PICKED)!!()
        ParcelDesk.say(app, "p1", Parcel.PICKED); assertEquals(mapOf("p1" to Parcel.PICKED, "p2" to Parcel.WAITING, "p3" to Parcel.WAITING), states()); ParcelDesk.back(app, "p1")
        val undo = ShopDesk.markReceived(app, id)!!
        assertEquals(mapOf("p1" to Parcel.PICKED, "p2" to Parcel.PICKED, "p3" to Parcel.WAITING), states())
        undo(); assertEquals(setOf(Parcel.WAITING), states().values.toSet()); assertEquals(0L, ShopDesk.dao(app).page(id)!!.receivedAt)
    }

    @Test fun `each mail becomes what its sender and its words bear out`() = runBlocking {
        val wrong = ArrayList<String>()
        for (c in doc["cases"]!!.jsonArray.map { it.jsonObject }) {
            clean(); val asked = ArrayList<String>()
            ParcelDesk.fetch = { u, _ -> asked += u; c.s("fetch").takeIf { it.isNotEmpty() }?.let { Base64.getDecoder().decode(it) } }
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

    private val now = ms(TODAY)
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
    @Test fun `a mailbox that could not be asked was not looked at`() = runBlocking {
        val c = raw("a large code"); val here = box(); val b = box(full(c.s("raw"))).also { it.away = true }; val say: suspend (String, String) -> String = { _, _ -> c["answer"].toString() }
        use(listOf(linked(here), linked(b, "2"), linked(b, "3", trouble = MailRoute.NEEDS_SIGN_IN)), say)
        ParcelLook.look(app, now, services); assertEquals(0, ParcelDesk.all(app).size)
        // Now it answers again. Its mails are looked for as far back as a parcel is kept, and those of the other only from its last look.
        b.away = false; here.mark = "2"; here.asked.clear()
        ParcelLook.look(app, now + 60_000, services); assertEquals(1, ParcelDesk.all(app).size)
        assertTrue(b.asked.first(), "24-Dec-2026" in b.asked.first()); assertTrue(here.asked.first(), "05-Jan-2027" in here.asked.first())
    }
    @Test fun `a mailbox added later is looked at from the start`() = runBlocking {
        val c = raw("a large code"); val say: suspend (String, String) -> String = { _, _ -> c["answer"].toString() }
        use(listOf(linked(box())), say); ParcelLook.look(app, now + 5 * 86_400_000L, services)
        use(listOf(linked(box()), linked(box(full(c.s("raw"))), "2")), say); ParcelLook.look(app, now + 5 * 86_400_000L + 60_000, services)
        assertEquals(1, ParcelDesk.all(app).size)
    }
    @Test fun `a waiting parcel is closed only when two looks say so`() = runBlocking {
        val c = raw("a large code"); val waits = c["answer"].toString(); val back = """{"waits":"back","words":"Ihr Paket liegt im Paketshop bereit","carrier":"Parcelway","number":"551200987705"}"""
        suspend fun after(vararg said: String): Parcel {
            clean(); use(box(full(c.s("raw")))) { waits }; ParcelLook.look(app, now, services)
            val left = said.toMutableList(); use(listOf(linked(box(full(c.s("raw").replace("<m1@", "<m2@"), 2)).also { it.mark = "2" }))) { _, _ -> left.removeAt(0) }
            ParcelLook.look(app, now + 60_000, services); assertEquals(emptyList<String>(), left); return ParcelDesk.all(app).single()
        }
        fun now(s: String) = """{"now":"$s","words":"Ihr Paket liegt im Paketshop bereit"}"""
        assertEquals(Parcel.BACK, after(back, now("back")).state)
        // The second look finds it there, and so does the next reading.
        after(back, now("waits"), waits).let { assertEquals(Parcel.WAITING to "", it.state to it.news) }
        after(back, now("waits"), back).let { assertEquals(Parcel.WAITING to Parcel.BACK, it.state to it.news); assertEquals(2, it.mails.size) }
        after(back, now("other")).let { assertEquals(Parcel.WAITING to Parcel.BACK, it.state to it.news) }
        after(back, now("back").replace("Paketshop", "Lager")).let { assertEquals(Parcel.WAITING to Parcel.BACK, it.state to it.news) }
    }
    @Test fun `it is real makes it a parcel like any other`() = runBlocking {
        val c = raw("a name that the provider did not confirm"); use(box(full(c.s("raw")))) { c["answer"].toString() }; ParcelLook.look(app, now, services)
        val at = LocalDateTime.parse("2027-01-08T10:00"); fun rows() = ParcelRows.of(ParcelDesk.all(app), at.atZone(zone), "").single()
        val p = ParcelDesk.all(app).single(); assertEquals("Look", rows().primaryButton); assertEquals(0, ParcelPlan.notices(p, "", zone).size)
        val undoReal = ParcelDesk.real(app, p.id)!!; val r = ParcelDesk.one(app, p.id)!!
        assertEquals("Show number", rows().primaryButton); assertEquals(2, ParcelPlan.notices(r, "", zone).size); assertEquals("You said that this one is real.", ParcelPlan.sender(r))
        assertNull(ParcelDesk.real(app, p.id))
        // Undo via back exercises the guarded fallback branch, and the returned step does the same.
        ParcelDesk.back(app, p.id)
        val reverted = ParcelDesk.one(app, p.id)!!
        assertFalse(reverted.real); assertEquals("Look", rows().primaryButton); assertEquals(0, ParcelPlan.notices(reverted, "", zone).size)
        ParcelDesk.real(app, p.id)!!; undoReal()
        assertFalse(ParcelDesk.one(app, p.id)!!.real)
        // Re-mark real for the backup check.
        ParcelDesk.real(app, p.id)
        assertEquals(r, Json.decodeFromString(ParcelCopy.serializer(), Json.encodeToString(ParcelCopy.serializer(), ParcelDesk.copy(app))).parcels.single())
    }
    @Test fun `real undo ignores received parcels and clears stale say undo`() = runBlocking {
        val shopping = ShopDesk.start(app); val id = AppDb.get(app).folders().insert(Folder(name = "Voltwerk: lamp", state = Folder.KEPT, createdAt = now))
        ShopDesk.dao(app).putPage(ShopPage(id, ShopPage.ORDER, parentId = shopping, number = "VW-418833"))
        ParcelDesk.change(app) { listOf(Parcel(id = "p_real", carrier = "Parcelway", number = "551200987705", order = "$id", trust = Parcel.UNSURE, mails = listOf(ParcelMail(at = now)))) }
        val undoReal = ParcelDesk.real(app, "p_real")!!
        assertTrue(ParcelDesk.one(app, "p_real")!!.real)
        // Marking the order received moves the parcel to picked; undoReal and back must not drop real.
        ShopDesk.markReceived(app, id)!!
        assertEquals(Parcel.PICKED, ParcelDesk.one(app, "p_real")?.state)
        assertNull(ParcelDesk.real(app, "p_real"))
        undoReal()
        assertTrue(ParcelDesk.one(app, "p_real")!!.real)
        assertEquals(Parcel.PICKED, ParcelDesk.one(app, "p_real")?.state)
        ParcelDesk.back(app, "p_real")
        ParcelDesk.one(app, "p_real")!!.let {
            assertEquals(Parcel.WAITING, it.state)
            assertFalse(it.mine)
            assertTrue(it.real)
        }
        assertEquals(0L, ShopDesk.dao(app).page(id)!!.receivedAt)
        // say(PICKED) followed by notHere clears the stale say undo so back reverts real.
        ParcelDesk.say(app, "p_real", Parcel.PICKED)
        assertTrue(ShopDesk.dao(app).page(id)!!.receivedAt > 0L)
        ShopDesk.notHere(app, id)!!
        ParcelDesk.one(app, "p_real")!!.let {
            assertEquals(Parcel.WAITING, it.state)
            assertFalse(it.mine)
            assertTrue(it.real)
        }
        ParcelDesk.back(app, "p_real")
        assertFalse(ParcelDesk.one(app, "p_real")!!.real)
        // A parcel that is no longer waiting cannot be marked real.
        ParcelDesk.say(app, "p_real", Parcel.NOT_MINE)
        assertNull(ParcelDesk.real(app, "p_real"))
        ParcelDesk.back(app, "p_real")
    }
    @Test fun `a linked picture goes to another host only after a tap`() = runBlocking {
        val seen = ArrayList<String>()
        val net = okhttp3.OkHttpClient.Builder().followRedirects(false).addInterceptor { x ->
            val u = x.request().url.toString(); seen += u; val b = okhttp3.Response.Builder().request(x.request()).protocol(okhttp3.Protocol.HTTP_1_1).message("")
            when { u.endsWith("/a") -> b.code(302).header("Location", "/b"); u.endsWith("/b") -> b.code(302).header("Location", "https://count.example/c"); else -> b.code(200) }.body("code".toResponseBody()).build()
        }.build()
        assertNull(ParcelLink.load("https://img.parcelway.example/a", false, net)); assertEquals(listOf("https://img.parcelway.example/a", "https://img.parcelway.example/b"), seen)
        assertEquals("code", ParcelLink.load("https://img.parcelway.example/a", true, net)?.decodeToString()); assertNull(ParcelLink.load("http://img.parcelway.example/c", true, net))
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

    private fun multi(name: String) = doc["multi"]!!.jsonArray.map { it.jsonObject }.first { it.s("name").startsWith(name) }

    @Test fun `one mail with several parcels creates each row once`() = runBlocking {
        val wrong = ArrayList<String>()
        for (c in doc["multi"]!!.jsonArray.map { it.jsonObject }) {
            clean(); val asked = ArrayList<String>()
            ParcelDesk.fetch = { u, _ -> asked += u; c.s("fetch").takeIf { it.isNotEmpty() }?.let { Base64.getDecoder().decode(it) } }
            val orders = c["orders"]!!.jsonArray.map { it.jsonObject }.map { ParcelDesk.Order("77", it.s("number"), it.s("parcel"), it.s("shop")) }
            use(box()) { "" }; val work = FolderDesk.work(app); val l = work.accounts().single(); val f = full(c.s("raw"))
            val row = work.row(l, "all", f); val answer = c["answer"]!!.jsonObject
            ParcelLook.take(app, work, l, f, row, answer, orders, services)
            val first = ParcelDesk.all(app); val firstIds = first.map { it.id }
            val want = c["want"]!!.jsonArray.map { it.jsonObject }
            fun same(k: String, a: Any?, b: Any?) { if (a != b) wrong += "${c.s("name")}, $k: want $a, got $b" }
            same("count", want.size, first.size)
            if ("asked" in c) same("asked", c["asked"]!!.jsonArray.map { it.jsonPrimitive.content }, asked)
            if (first.size == want.size) for ((w, p) in want.zip(first)) for ((k, v) in w) when (k) {
                "number" -> same(k, v.jsonPrimitive.content, p.number)
                "shop" -> same(k, v.jsonPrimitive.content, p.shop)
                "day" -> same(k, v.jsonPrimitive.content, p.until.day)
                "order" -> same(k, if (v.jsonPrimitive.boolean) "77" else "", p.order)
                "trust" -> same(k, v.jsonPrimitive.content, p.trust)
                "code" -> same(k, v.jsonPrimitive.content, ParcelDesk.picture(app, p)?.let { ParcelCode.read(it)?.value }.orEmpty())
                "link" -> same(k, v.jsonPrimitive.boolean, p.link.isNotEmpty())
                "state" -> same(k, v.jsonPrimitive.content, p.state)
                else -> wrong += "unknown $k"
            }
            // Re-reading the same mail leaves the same rows with one mail entry each.
            ParcelLook.take(app, work, l, f, row, answer, orders, services)
            val again = ParcelDesk.all(app)
            same("reread ids", firstIds, again.map { it.id })
            same("reread mails", List(first.size) { 1 }, again.map { it.mails.size })
        }
        assertEquals(emptyList<String>(), wrong)
    }

    @Test fun `two parcels read through look stay two on reminder`() = runBlocking {
        val c = multi("two parcels in one mail"); var asks = 0; val b = box(full(c.s("raw")))
        use(b) { asks++; c["answer"].toString() }
        ParcelLook.look(app, now, services); ParcelLook.look(app, now + 60_000, services)
        assertEquals(listOf("551200987705", "551200987799"), ParcelDesk.all(app).map { it.number })
        assertEquals(1, asks)
        assertTrue(ParcelDesk.all(app)[0].picture.isNotEmpty()); assertTrue(ParcelDesk.all(app)[1].picture.isEmpty())
        val reminder = c.s("raw").replace("<multi1@", "<multi1r@").replace("10 Kalendertage", "5 Kalendertage")
        val reminderAnswer = c["answer"].toString().replace("10 Kalendertage", "5 Kalendertage").replace("\"count\":10", "\"count\":5")
        b.mark = "2"; b.mails = b.mails + full(reminder, 2)
        use(b) { asks++; reminderAnswer }
        ParcelLook.look(app, now + 120_000, services)
        val after = ParcelDesk.all(app)
        assertEquals(2, asks); assertEquals(listOf("551200987705", "551200987799"), after.map { it.number })
        assertEquals("2027-01-13", after[0].until.day); assertTrue(after[0].picture.isNotEmpty())
        assertEquals("2027-01-11", after[1].until.day); assertEquals(2, after[1].mails.size)
    }

    @Test fun `mixed waiting and back answer runs check without closing either`() = runBlocking {
        val text = "Parcel 551200987705 is ready at Corner News. Parcel 551200987799 went back to sender."
        val mixed = """{"parcels":[{"waits":"yes","words":"is ready at Corner News","number":"551200987705","place":{"name":"Corner News"}},{"waits":"back","words":"went back to sender","number":"551200987799"}]}"""
        val singleBack = """{"parcels":[{"waits":"back","words":"went back to sender","number":"551200987799"}]}"""
        val singleYes = """{"parcels":[{"waits":"yes","words":"is ready at Corner News","number":"551200987705","place":{"name":"Corner News"}}]}"""
        suspend fun run(vararg replies: String): Pair<kotlinx.serialization.json.JsonObject?, Boolean> {
            val left = replies.toMutableList()
            return ParcelLook.answer(text, "in") { _, _ -> left.removeAt(0) }.also { assertEquals(emptyList<String>(), left) }
        }
        assertFalse(run(mixed, """{"now":"back","words":"went back to sender"}""").second)
        assertFalse(run(mixed, """{"now":"other","words":"not in mail"}""").second)
        assertTrue(run(singleBack, """{"now":"back","words":"went back to sender"}""").second)
        val reopened = run(singleBack, """{"now":"waits","words":"is ready at Corner News"}""", singleYes)
        assertFalse(reopened.second); assertTrue(ParcelRead.waits(reopened.first!!))
    }

    private companion object { const val TODAY = "2027-01-07T12:00" }
}
