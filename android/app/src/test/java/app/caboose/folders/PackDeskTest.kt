package app.caboose.folders

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.caboose.agent.AboutMe
import app.caboose.data.AppDb
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.place.Located
import app.caboose.weather.Met
import app.caboose.weather.MetClient
import app.caboose.weather.WeatherTool
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import app.caboose.place.Spot as Point

/** The packing list with its store: what is ticked, what the lock hides, and what is asked for. The lookup and the forecast answer from the test. Invented data. */
@RunWith(AndroidJUnit4::class)
@Config(application = Application::class)
class PackDeskTest {
    private val ctx: Application = ApplicationProvider.getApplicationContext()
    private val dao = FolderDesk.dao(ctx); private val zone = ZoneId.of("Europe/Berlin")
    private val savedZone = TimeZone.getDefault(); private val savedLocale = Locale.getDefault(); private val lookup = PackSky.lookup; private val held = WeatherTool.held; private val online = PackSky.online; private val land = PackSky.land
    private val looked = ArrayList<String>(); private val asked = ArrayList<String>(); private var fails = false
    private val towns = mapOf("Selvhaven" to Located(Point(60.39, 5.32), "Europe/Oslo", "NM"), "Kornmark" to Located(Point(62.74, 7.16), "Europe/Oslo", "NM"))

    @Before fun up() {
        TimeZone.setDefault(TimeZone.getTimeZone(zone)); Locale.setDefault(Locale.UK)
        PackSky.lookup = { _, a -> looked += a; listOfNotNull(towns[a]) }; PackSky.online = { true }; PackSky.land = { "Nordmark" }
        WeatherTool.held = { _, lat, lon -> asked += Met.query(lat, lon); if (fails) error("away"); val at = at("2027-04-10T08:00").toEpochMilli(); MetClient.Answer(forecast(), at, at + 3_600_000) }
        clean()
    }
    @After fun down() { clean(); PackSky.lookup = lookup; WeatherTool.held = held; PackSky.online = online; PackSky.land = land; TimeZone.setDefault(savedZone); Locale.setDefault(savedLocale) }
    private fun clean() { lock(false); PackSky.clear(ctx); runBlocking { dao.clear(); AppDb.get(ctx).dao().memoriesOnce().forEach { AppDb.get(ctx).dao().deleteMemory(it.id) } } }
    private fun lock(on: Boolean) { shadowOf(ctx.getSystemService(KeyguardManager::class.java)).setIsDeviceSecure(on); Prefs.get(ctx).update { it.copy(lockOn = on) } }
    private fun at(t: String): Instant = LocalDateTime.parse(t).atZone(zone).toInstant()

    /** Ten days of 8 degrees, dry, by the hour. */
    private fun forecast() = (0 until 240).joinToString(",", """{"properties":{"timeseries":[""", "]}}") { h ->
        """{"time":"${at("2027-04-10T08:00").plusSeconds(h * 3600L)}","data":{"instant":{"details":{"air_temperature":8.0,"wind_speed":2.0}},"next_1_hours":{"summary":{"symbol_code":"cloudy"},"details":{"precipitation_amount":0.0}}}}"""
    }

    private suspend fun trip(from: String = "2027-04-12", to: String = "2027-04-19"): Long =
        dao.insert(Folder(name = "Coast trip", state = Folder.KEPT, kind = Folder.TRIP, createdAt = 1, checkedAt = 1, seenAt = 1, trip = TripData(listOf(TripStated("Selvhaven", source = TripStated.LINE)), from = from, to = to).text))
    private suspend fun car(id: Long, day: String = "2027-04-15") = dao.insertEntries(listOf(FolderEntry(folderId = id, source = FolderEntry.ADDED, sourceId = 0, kind = Leg.KIND, words = "Rental car", value = "${day}T11:30", quote = "", at = 1,
        plan = Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Selvhaven", zone = "Europe/Oslo"), end = "2027-04-18T12:00").text)))
    private suspend fun health(began: String = "2027-03-21"): Pair<Long, Long> {
        val h = dao.insert(Folder(name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = 1, checkedAt = 1, seenAt = 1))
        return h to dao.insertEntries(listOf(FolderEntry(folderId = h, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = 1, fix = FolderEntry.MINE,
            plan = """{"per_day":"1","pack":"28","began":"$began"}"""))).first()
    }
    private suspend fun view(id: Long, t: String = "2027-04-09T12:00") = PackDesk.view(ctx, id, now = at(t))!!
    private fun text(v: PackDesk.View) = v.sheet.groups.flatMap { g -> g.lines.flatMap { listOf(it.key, it.title, it.note, it.spoken) } + g.title + g.foot } + v.sheet.runsOut.flatMap { listOf(it.title, it.text) } + v.sheet.out.map { it.title } + v.sheet.row + v.sheet.still

    @Test fun aTickStaysAcrossRestartNewDatesAndUndo() = runBlocking {
        val id = trip(); car(id); val line = view(id).sheet.groups.single { it.kind == Packing.Kind.PAPERS }.lines.single()
        val old = FolderDesk.pack(ctx, id) { it.tick(line) }
        assertTrue(view(id).sheet.groups.first().lines.single().ticked)
        // The page writes new dates and what it has seen, from a copy that was read before the tick.
        FolderDesk.setTrip(ctx, id, TripData(listOf(TripStated("Selvhaven", source = TripStated.LINE)), from = "2027-04-13", to = "2027-04-20"))
        assertTrue("the tick stays", view(id).sheet.groups.first().lines.single().ticked); assertEquals(LocalDate.parse("2027-04-13"), view(id).frame!!.first)
        FolderDesk.pack(ctx, id) { old!! }
        assertFalse(view(id).sheet.groups.first().lines.single().ticked)
    }

    @Test fun theLockHidesNameAndNumberAndTheTripKeepsNone() = runBlocking {
        val id = trip(); val (_, med) = health(); val open = view(id); val line = open.sheet.groups.single { it.kind == Packing.Kind.MEDICINES }.lines.single()
        assertTrue(line.title, "Ramipril" in line.title && open.sheet.runsOut.isNotEmpty())
        FolderDesk.pack(ctx, id) { it.tick(line) }
        assertTrue(dao.one(id)!!.trip.let { "Ramipril" !in it && "mg" !in it && "med:$med" in it })
        lock(true); val shut = view(id)
        assertTrue(shut.sheet.locked); assertTrue("${text(shut)}", text(shut).none { "Ramipril" in it || "5 m" in it || "10" in it })
        FolderDesk.pack(ctx, id) { it.takeOut(line.key) }; assertTrue(text(view(id)).none { "Ramipril" in it })
    }

    @Test fun aMedicineOfSomeoneElseIsNotOnTheList() = runBlocking {
        val id = trip(); val (h, _) = health()
        dao.insertEntries(listOf(FolderEntry(folderId = h, kind = "person", label = "patient", value = "Mia", words = "Mia", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = 2, fix = FolderEntry.MINE)))
        assertNull(view(id).sheet.group(Packing.Kind.MEDICINES)); assertEquals("What to take on this trip", view(id).sheet.row)
    }

    @Test fun theForecastIsAskedForOnlyByTheOpenList() = runBlocking {
        val id = trip(); val t = "2027-04-10T08:00"; val now = at(t)
        suspend fun ask(v: PackDesk.View, n: Instant) = PackSky.ask(ctx, v.near.mapNotNull { PackSky.where(PackSky.kept(ctx), it) }, n)
        val first = view(id, t); assertEquals("a view asks nobody", emptyList<String>(), looked + asked)
        assertTrue(PackSky.places(ctx, first.towns, now)); PackDesk.still(ctx, LocalDate.parse("2027-04-12"), now)
        assertEquals("the page and the notice look up the place and ask for no forecast", emptyList<String>(), asked)
        val v = view(id, t); assertEquals("Passport or ID card", v.sheet.groups.first().lines.first().title)
        assertEquals(Packing.Net.FINE, ask(v, now)); assertEquals(1, asked.size)
        assertTrue(view(id, t).sheet.group(Packing.Kind.CLOTHES)!!.lines.isNotEmpty())
        ask(v, now.plusSeconds(3000)); assertEquals("not before it runs out", 1, asked.size)
        ask(v, now.plusSeconds(3700)); assertEquals(2, asked.size)
        fails = true; assertEquals(Packing.Net.FAILED, ask(v, now.plusSeconds(9000))); assertTrue("a failure keeps the clothes", view(id, t).sheet.group(Packing.Kind.CLOTHES)!!.lines.isNotEmpty())
        PackSky.online = { false }; assertEquals(Packing.Net.OFFLINE, ask(v, now.plusSeconds(9000)))
        PackSky.places(ctx, v.towns, now.plusSeconds(100)); assertEquals("a place is looked up once", 1, looked.size)
    }

    @Test fun anOrderDayComesBeforeTheTripAndGoesBackWithIt() = runBlocking {
        val id = trip(); val (h, m) = health(); val today = LocalDate.parse("2027-03-29")
        suspend fun by() = HealthOrders.order("Ramipril", HealthOrders.parseInfo(dao.entriesOnce(h).single { it.id == m }), "GB", emptyList(), trips = PackDesk.away(dao, today, zone)).orderBy
        assertEquals(LocalDate.parse("2027-04-05"), by())
        FolderDesk.setTrip(ctx, id, TripData(listOf(TripStated("Selvhaven", source = TripStated.LINE)), from = "2027-05-12", to = "2027-05-19"))
        assertEquals("the trip moved, and so did the day", LocalDate.parse("2027-04-12"), by())
        assertEquals("nothing of it is kept", "", HealthOrders.parseInfo(dao.entriesOnce(h).single { it.id == m }).earliest)
    }

    @Test fun theListOfABackupHasItsTicks() = runBlocking {
        val id = trip(); car(id); val (_, _) = health()
        for (l in view(id).sheet.groups.flatMap { it.lines }) FolderDesk.pack(ctx, id) { it.tick(l) }
        val copy = dao.allOnce().let { l -> FolderCopy(l, l.flatMap { dao.mailsOnce(it.id) }, l.flatMap { dao.entriesOnce(it.id) }) }; dao.clear(); assertNull(dao.one(id)); dao.replace(copy)
        val back = view(id).sheet; assertTrue(back.groups.flatMap { it.lines }.let { l -> l.size == 2 && l.all { it.ticked } }); assertEquals("All packed but the clothes", back.row)
    }

    /** A medicine or a thing that is not in the file can come again under the same number as something else. */
    @Test fun aRestoreLeavesNoTickForAnotherThing() = runBlocking {
        val id = trip(); val (_, med) = health(); val mem = AppDb.get(ctx).dao(); val was = mem.insert(Memory(text = "Charger", createdAt = 1, topic = AboutMe.PACK, source = "you", pinned = true))
        FolderDesk.pack(ctx, id) { it.copy(ticks = mapOf("med:$med" to 10, "med:${med + 1}" to 10, "me:$was" to 1, "me:${was + 1}" to 1), words = mapOf("me:$was" to "Charger")) }
        FolderDesk.replace(ctx, dao.copy())
        assertEquals(setOf("med:$med", "me:$was"), TripData.of(dao.one(id)!!.trip).pack.ticks.keys)
        // A file without folders: the trips stay, and the things of About me come with other numbers.
        val before = mem.memoriesOnce(); mem.clearMemories(); mem.insert(Memory(id = was, text = "Ear plugs", createdAt = 1, topic = AboutMe.PACK, source = "you", pinned = true)); mem.insert(Memory(id = was + 5, text = "Charger", createdAt = 1, topic = AboutMe.PACK, source = "you", pinned = true))
        FolderDesk.repack(ctx, before)
        assertEquals(mapOf("Ear plugs" to false, "Charger" to true), view(id).sheet.group(Packing.Kind.THINGS)!!.lines.associate { it.title to it.ticked })
    }

    @Test fun alwaysPackIsOnTheListAndInNoFixedStart() = runBlocking {
        val id = trip(); val mem = AppDb.get(ctx).dao(); val before = AboutMe.start(mem.memoriesOnce(), 40, true)
        mem.insert(Memory(text = "Charger", createdAt = 1, topic = AboutMe.PACK, source = "you", pinned = true)); mem.insert(Memory(text = "Hiking boots", createdAt = 2, topic = AboutMe.PACK, source = "you"))
        val s = view(id).sheet
        assertEquals(listOf("Charger"), s.group(Packing.Kind.THINGS)!!.lines.map { it.title }); assertEquals(listOf("Hiking boots"), s.group(Packing.Kind.MAYBE)!!.lines.map { it.title })
        assertEquals(before.map { it.text }, AboutMe.start(mem.memoriesOnce(), 40, true).map { it.text })
        Prefs.get(ctx).update { it.copy(aboutOff = true) }; try { assertEquals(null, view(id).sheet.group(Packing.Kind.THINGS)) } finally { Prefs.get(ctx).update { it.copy(aboutOff = false) } }
    }

    @Test fun whatIsKnownOfADay() {
        fun d(h: Double, l: Double) = Packing.Day(h, l, null, 0.0, false)
        val m = PackSky.merged(mapOf("2027-04-10" to d(9.0, 2.0), "2027-04-11" to d(12.0, 5.0), "2027-04-12" to d(1.0, 0.0)), mapOf("2027-04-11" to d(10.0, 7.0), "2027-04-12" to d(8.0, 4.0)), LocalDate.parse("2027-04-11"))
        assertEquals(mapOf("2027-04-10" to d(9.0, 2.0), "2027-04-11" to d(12.0, 5.0), "2027-04-12" to d(8.0, 4.0)), m.toSortedMap().toMap())
    }

    @Test fun theNoticeOfTheEveningBeforeCountsWhatIsOpen() = runBlocking {
        val id = trip(); car(id); health(); val eve = at("2027-04-11T18:00")
        assertEquals(id to "Still to pack: 2 things", PackDesk.still(ctx, LocalDate.parse("2027-04-12"), eve))
        lock(true); assertEquals(id to "Still to pack: 2 things", PackDesk.still(ctx, LocalDate.parse("2027-04-12"), eve)); lock(false)
        FolderDesk.pack(ctx, id) { it.copy(on = PackData.NO) }; assertNull(PackDesk.still(ctx, LocalDate.parse("2027-04-12"), eve))
    }
}
