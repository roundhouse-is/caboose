package app.caboose.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.AboutMe
import app.caboose.agent.TripBuild
import app.caboose.data.AppDb
import app.caboose.data.Memory
import app.caboose.folders.*
import app.caboose.place.Located
import app.caboose.weather.MetClient
import app.caboose.weather.WeatherTool
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import app.caboose.place.Spot as Point

/** The packing list of a trip: its row, the ticks, the menus with Undo, and Always pack in About me. All data is invented. */
class PackShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext; private val dao = FolderDesk.dao(ctx); private val things = AppDb.get(ctx).dao()
    private val today = LocalDate.parse("2027-04-10"); private val zone = ZoneId.systemDefault()
    private val lookup = PackSky.lookup; private val held = WeatherTool.held; private val online = PackSky.online; private val land = PackSky.land
    private var id = 0L; private var health = 0L; private var tag = ""; private var asked = 0
    private val spots = mapOf("Selvhaven" to Point(60.39, 5.32), "Kornmark" to Point(62.74, 7.16))

    @Before fun up() = runBlocking {
        clean(); TripBuild.todayOverride = today; TripBuild.timeOverride = LocalTime.of(17, 38)
        PackSky.online = { true }; PackSky.land = { "Nordmark" }; PackSky.lookup = { _, a -> listOfNotNull(spots[a]?.let { Located(it, "Europe/Oslo", "NM") }) }
        WeatherTool.held = { _, lat, _ -> asked++; val at = today.atTime(17, 38).atZone(zone).toInstant(); MetClient.Answer(forecast(at, lat < 61), at.toEpochMilli(), at.toEpochMilli() + 3_600_000) }
    }
    @After fun down() = runBlocking { clean(); PackSky.lookup = lookup; WeatherTool.held = held; PackSky.online = online; PackSky.land = land; TripBuild.todayOverride = null; TripBuild.timeOverride = null; shell("settings put system font_scale 1.0"); Unit }
    private suspend fun clean() { dao.clear(); PackSky.clear(ctx); things.memoriesOnce().forEach { things.deleteMemory(it.id) }; ctx.getSharedPreferences("leave", Context.MODE_PRIVATE).edit().clear().commit() }

    /** Eight days: cold where it rains, and from mild to warm in the other town. The last day of the trip is not in it. */
    private fun forecast(at: Instant, cold: Boolean): String = (0 until 8 * 24).joinToString(",", """{"properties":{"timeseries":[""", "]}}") { h ->
        val t = at.truncatedTo(java.time.temporal.ChronoUnit.HOURS).plusSeconds(h * 3600L); val day = t.atZone(ZoneId.of("Europe/Oslo")).toLocalDate(); val n = day.dayOfMonth
        val high = if (cold) n - 4.0 else if (n < 17) 16.0 else 24.0; val temp = if (t.atZone(ZoneId.of("Europe/Oslo")).hour in 11..17) high else high - 6; val rain = if (cold && n == 13) 80 else 10
        """{"time":"$t","data":{"instant":{"details":{"air_temperature":$temp,"wind_speed":3.0}},"next_1_hours":{"summary":{"symbol_code":"${if (rain > 50) "rain" else "cloudy"}"},"details":{"precipitation_amount":0.0,"probability_of_precipitation":$rain}}}}"""
    }

    private fun entry(words: String, value: String, leg: Leg, at: Long) = FolderEntry(folderId = id, source = FolderEntry.ADDED, sourceId = 0, kind = Leg.KIND, words = words, value = value, quote = "", at = at, plan = leg.text)
    private fun seed() = runBlocking {
        val now = System.currentTimeMillis(); val z = "Europe/Oslo"
        val data = TripData(listOf(TripStated("Selvhaven", source = TripStated.LINE), TripStated("Kornmark", source = TripStated.LINE)), from = "2027-04-12", to = "2027-04-19", seen = listOf("Selvhaven", "Kornmark"), closed = true,
            pack = PackData(out = listOf("me:3")).add("Tripod"))
        id = dao.insert(Folder(name = "Spring in Nordmark", given = "Spring in Nordmark", state = Folder.KEPT, kind = Folder.TRIP, trip = data.text, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        dao.insertEntries(listOf(
            entry("Flight NV 210", "2027-04-12T10:40", Leg(type = Leg.FLIGHT, name = "Nordvind", booking = "K7PQ4M", number = "NV 210", from = Spot("Berlin", zone = "Europe/Berlin"), to = Spot("Selvhaven", zone = z), end = "2027-04-12T12:40"), 1),
            entry("Pension Lind", "2027-04-12T15:00", Leg(type = Leg.STAY, name = "Pension Lind", from = Spot("Selvhaven", zone = z), end = "2027-04-15T10:00"), 2),
            entry("Rental car", "2027-04-15T09:30", Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Selvhaven", zone = z), to = Spot("Kornmark", zone = z), end = "2027-04-19T12:00"), 3),
            entry("Hotel Brygga", "2027-04-15T15:00", Leg(type = Leg.STAY, name = "Hotel Brygga", from = Spot("Kornmark", zone = z), end = "2027-04-19T11:00"), 4),
        ))
        health = dao.insert(Folder(name = "Your health", state = Folder.KEPT, kind = Folder.HEALTH, createdAt = now, checkedAt = now, seenAt = now))
        fun med(name: String, words: String, plan: String, at: Long) = FolderEntry(folderId = health, kind = "medicine", value = name, words = words, quote = "", source = FolderEntry.ADDED, sourceId = 0, at = at, fix = FolderEntry.MINE, plan = plan)
        dao.insertEntries(listOf(med("Ramipril", "5 mg", """{"per_day":"1","pack":"28","began":"2027-03-21"}""", 5), med("Ibuprofen", "400 mg", """{"as_needed":"true"}""", 6), med("Loratadine", "10 mg", "{}", 7)))
        listOf("Charger" to true, "Ear plugs" to true, "Swimwear" to true, "Hiking boots" to false).forEachIndexed { i, (t, on) -> things.insert(Memory(id = i + 1L, text = t, createdAt = now, topic = AboutMe.PACK, source = "you", pinned = on)) }
    }

    private fun shot(name: String) {
        page.waitForIdle(); val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.waitForIdle(500, 10_000); val b = ui.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("pack-android-$name-$tag.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun shell(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(c)).use { it.readBytes() }
    private fun wait(s: String) = try { page.waitUntil(10_000) { page.onAllNodes(hasText(s, substring = true) or hasContentDescription(s, substring = true)).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: ComposeTimeoutException) { shot("missing"); throw AssertionError("missing: $s", e) }
    private fun to(s: String) = page.onAllNodes(hasText(s) or hasContentDescription(s))[0].performScrollTo()
    private fun press(s: String) { wait(s); page.onAllNodes((hasText(s) or hasContentDescription(s)) and hasClickAction())[0].performClick() }
    private fun data() = runBlocking { TripData.of(dao.one(id)!!.trip).pack }
    private fun kept(what: String, ok: (PackData) -> Boolean) = page.waitUntil("$what, but was ${data()}", 10_000) { ok(data()) }
    private fun line(s: String) = page.onAllNodes(hasContentDescription(s, substring = true) and isToggleable())[0]

    /** A sheet is a window of its own and takes the size of the phone, so that is set and not only the one of the page. */
    private fun size(theme: String, scale: Float) {
        tag = "$theme-${if (scale > 1) "largest" else "normal"}"; shell("settings put system font_scale $scale")
        page.waitUntil(10_000) { ctx.resources.configuration.fontScale == scale }
    }

    private fun walk(theme: String, scale: Float) {
        seed(); size(theme, scale); page.setContent { CabooseTheme(theme) { FolderPage(id) {} } }
        wait("Packing list"); assertEquals("the trip asks for no forecast", 0, asked); to("Packing list"); shot("1-trip"); press("Packing list")
        wait("Rain jacket"); page.onNodeWithContentDescription("Back").performClick(); wait("12 to pack"); to("Packing list"); shot("1b-after"); press("Packing list"); wait("Rain jacket"); shot("2-list"); assertEquals("once for each place", 2, asked)
        to("More for Rain jacket"); shot("3-clothes"); to("Not on this trip"); shot("4-things"); to("More for Hiking boots"); shot("4b-maybe")
        press("More for Tripod"); wait("Pack this every time"); shot("5-menu"); press("Pack this every time")
        wait("Tripod is on every trip from now on."); shot("6-undo"); kept("moved") { it.own.isEmpty() }; press("Undo"); kept("back") { it.own.size == 1 }
        page.waitUntil("the words of Undo stay", 10_000) { page.onAllNodesWithText("Tripod is on every trip from now on.").fetchSemanticsNodes().isEmpty() }
        wait("You added this"); line("Tripod").performScrollTo().performClick(); kept("ticked") { "own:1" in it.ticks }; to("Not on this trip"); shot("7-ticked")
        press("Not on this trip"); wait("Put it back on the list"); shot("8-out"); page.onNode(hasText("Swimwear") and hasText("Put it back on the list")).performClick(); kept("it is on again") { it.out.isEmpty() }
        press("Add to the packing list"); wait("Pack every time"); shot("9-add")
        page.onNode(hasSetTextAction()).performTextInput("Adapter\nRain cover"); page.onAllNodes(hasText("Add") and hasClickAction()).onLast().performClick(); kept("two more") { it.own.size == 3 }
        press("More for the packing list"); wait("Untick everything"); shot("10-menu"); press("Take the list off this trip"); kept("off") { it.on == PackData.NO }
        wait("The list is off this trip."); press("Undo"); kept("on again") { it.on.isEmpty() && "own:1" in it.ticks }
    }
    /** Under the lock no node names a medicine. */
    private fun locked(theme: String, scale: Float) {
        shell("locksettings set-pin 1379"); app.caboose.data.Prefs.get(ctx).update { it.copy(lockOn = true) }; app.caboose.data.AppLock.forgetOpen()
        try {
            seed(); size(theme, scale); page.setContent { CabooseTheme(theme) { FolderPage(id) {} } }
            wait("Packing list"); to("Packing list"); press("Packing list"); wait("Your health is locked"); to("Your health is locked"); shot("14-locked"); page.onAllNodes(hasText("Ramipril", substring = true) or hasContentDescription("Ramipril", substring = true)).assertCountEquals(0)
        } finally { shell("locksettings clear --old 1379"); app.caboose.data.AppLock.forgetOpen() }
    }
    @Test fun lockedLight() = locked("light", 1f)
    @Test fun lockedDark() = locked("dark", 1f)
    @Test fun lockedLightLargest() = locked("light", 2f)
    @Test fun lockedDarkLargest() = locked("dark", 2f)
    @Test fun lightNormal() = walk("light", 1f)
    @Test fun darkNormal() = walk("dark", 1f)
    @Test fun lightLargest() = walk("light", 2f)
    @Test fun darkLargest() = walk("dark", 2f)

    /** Always pack stands under Travel in About me, and a lever says what it does to the list. */
    private fun always(theme: String, scale: Float) {
        seed(); size(theme, scale); page.setContent { CabooseTheme(theme) { AboutMePage(onBack = {}, onBackup = {}) } }
        wait("Always pack"); shot("11-about"); press("Always pack"); wait("These are on the packing list of your trips."); shot("12-always")
        press("Hiking boots"); wait("When is it on the list?"); shot("13-thing")
        page.onAllNodes(hasText("Always") and hasClickAction()).onLast().performClick(); page.waitUntil(10_000) { runBlocking { things.memoriesOnce().first { it.id == 4L }.pinned } }
        assertTrue(runBlocking { AboutMe.start(things.memoriesOnce(), 40, true) }.isEmpty())
    }
    @Test fun alwaysLight() = always("light", 1f)
    @Test fun alwaysDark() = always("dark", 1f)
    @Test fun alwaysLightLargest() = always("light", 2f)
    @Test fun alwaysDarkLargest() = always("dark", 2f)
}
