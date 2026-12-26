package app.caboose.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.agent.WorkBuild
import app.caboose.data.AppDb
import app.caboose.data.Memory
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.place.Located
import app.caboose.place.Spot as Point
import app.caboose.weather.WeatherTool
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime

/** A plan of a day from the page of a trip: asked for, used, on the day, in the rain and after a booking moved. All data is invented. */
class DayPlanShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation(); private val ctx = inst.targetContext; private val dao = FolderDesk.dao(ctx)
    private val day = LocalDate.parse("2027-04-13"); private val lookup = LeaveDesk.lookup; private val service = LeaveDesk.service; private val web = DayDesk.web; private val raw = WeatherTool.raw
    private var id = 0L; private var tag = ""; private var store: ViewModelStore? = null; private var held: kotlinx.coroutines.CompletableDeferred<Unit>? = null
    private val spots = mapOf("4 Pier Road, Olsund" to Point(62.70, 7.02), "2 Quay Street, Kornmark" to Point(62.74, 7.16), "Kornmark" to Point(62.738, 7.158), "8 Mill Lane, Kornmark" to Point(62.742, 7.17), "1 Shore Path, Kornmark" to Point(62.78, 7.05), "12 Harbour Street, Kornmark" to Point(62.739, 7.15), "3 Church Road, Kornmark" to Point(62.736, 7.165))

    private inner class Web(private val says: suspend (String) -> Unit = {}) : DayFinder.Web {
        var searches = 0
        override suspend fun search(q: String) = when { searches++ < 0 -> emptyList(); "opening hours" in q -> if ("Glass" in q) listOf(RentalBranch.Hit("https://glassmuseum-kornmark.example/visit", "Glass Museum Kornmark")) else if ("Fiskebrygga" in q) listOf(RentalBranch.Hit("https://fiskebrygga.example/", "Fiskebrygga")) else emptyList(); else -> listOf(RentalBranch.Hit("https://visit-kornmark.example/day", "A day in Kornmark")) }
        override suspend fun page(url: String) = look().let { when { "visit-korn" in url -> "A day in Kornmark. Grenna Point has a wide view over the sound. The Glass Museum shows two hundred years of glass. Fiskebrygga serves the catch of the day at the harbour. ".repeat(3)
            "glass" in url -> "Glass Museum, 3 Church Road, Kornmark. Opening hours: Tuesday to Sunday 11:00-17:00. ".repeat(4); else -> "Fiskebrygga, 12 Harbour Street, Kornmark. Open daily 11:30-21:00. ".repeat(4) } }
        override suspend fun ask(system: String, user: String) = when { "what a person wants to do" in system -> if ("later" in user) "{\"later\":60}" else "{\"search\":[\"coast walks Kornmark\"]}"
            "names places in" in system -> "{\"places\":[{\"name\":\"Grenna Point\",\"eat\":false,\"outside\":true,\"minutes\":45},{\"name\":\"Fiskebrygga\",\"eat\":true,\"outside\":false,\"minutes\":60},{\"name\":\"Glass Museum\",\"eat\":false,\"outside\":false,\"minutes\":90}]}"
            "Glass" in system -> "{\"address\":\"3 Church Road, Kornmark\",\"hours\":\"Tuesday to Sunday 11:00-17:00\"}"; else -> "{\"address\":\"12 Harbour Street, Kornmark\",\"hours\":\"Open daily 11:30-21:00\"}" }
        override suspend fun country(town: String) = "Norway"
        override suspend fun listings(q: String) = when { "Grenna" in q -> listOf(RentalBranch.Listing("Grenna Point", "1 Shore Path, Kornmark", 62.78, 7.05)); "Glass" in q -> listOf(RentalBranch.Listing("Glass Museum", "3 Church Road, Kornmark", 62.736, 7.165)); else -> listOf(RentalBranch.Listing("Fiskebrygga", "12 Harbour Street, Kornmark", 62.739, 7.15)) }
        override suspend fun coords(address: String) = spots[address]?.let { it.lat to it.lon }
        override suspend fun progress(line: String) = says(line)
        /** Holds the pages of places back until the picture of the wait is taken. */
        private suspend fun look() { held?.await() }
    }

    @Before fun up() = runBlocking {
        clean(); LeaveDesk.service = { null }; LeaveDesk.lookup = { _, a -> spots[a]?.let { Located(it, "Europe/Oslo") } }; TripBuild.todayOverride = day; TripBuild.timeOverride = LocalTime.of(8, 5); DayDesk.web = { _, _, says -> Web(says) }
        WeatherTool.raw = { _, _, _ -> "{}" }
    }
    @After fun down() {
        WorkBuild.stop(); inst.runOnMainSync { store?.clear(); store = null }
        runBlocking { clean() }; LeaveDesk.service = service; LeaveDesk.lookup = lookup; TripBuild.todayOverride = null; TripBuild.timeOverride = null; DayDesk.web = web; WeatherTool.raw = raw; shell("settings put system font_scale 1.0")
    }
    private suspend fun clean() {
        dao.clear(); FolderDesk.start.value = null; ctx.getSharedPreferences("leave", Context.MODE_PRIVATE).edit().clear().commit()
        AppDb.get(ctx).dao().let { d -> d.clearMessages(); d.clearConversations(); d.memoriesOnce().forEach { d.deleteMemory(it.id) } }; Prefs.get(ctx).update { it.copy(servers = emptyList(), theme = "", chatSeen = emptyMap()) }
    }

    private fun entry(words: String, value: String, leg: Leg, at: Long) = FolderEntry(folderId = id, source = FolderEntry.ADDED, sourceId = 0, kind = Leg.KIND, words = words, value = value, quote = "", at = at, plan = leg.text)
    private fun seed(theme: String) = runBlocking {
        WorkBuild.apply(ctx, "steps", theme); dao.clear(); AppDb.get(ctx).dao().insert(Memory(text = "Eats vegetarian food", source = "you", createdAt = 5, topic = "food", pinned = true))
        val now = System.currentTimeMillis(); val data = TripData(listOf(TripStated("Kornmark", source = TripStated.LINE)), from = "2027-04-11", to = "2027-04-16", seen = listOf("Olsund", "Kornmark"), closed = true); val z = "Europe/Oslo"
        id = dao.insert(Folder(name = "Coast trip", given = "Coast trip", state = Folder.KEPT, kind = Folder.TRIP, trip = data.text, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE))
        dao.insertEntries(listOf(
            entry("Fjord Rooms", "2027-04-11T15:00", Leg(type = Leg.STAY, name = "Fjord Rooms", from = Spot("Kornmark", address = "2 Quay Street, Kornmark", zone = z), end = "2027-04-16T11:00"), 1),
            entry("Rental car", "2027-04-11T12:00", Leg(type = Leg.CAR, name = "Nordic Wheels", number = "Compact, electric", from = Spot("Kornmark", address = "2 Quay Street, Kornmark", zone = z), to = Spot("Kornmark", address = "2 Quay Street, Kornmark", zone = z), end = "2027-04-16T12:00"), 2),
            entry("Table at Tangmoor", "2027-04-13T19:00", Leg(type = Leg.TABLE, name = "Tangmoor", from = Spot(address = "8 Mill Lane, Kornmark", zone = z)), 4)))
    }

    private fun shot(name: String) { page.waitForIdle(); val ui = inst.uiAutomation; ui.waitForIdle(500, 10_000); val b = ui.takeScreenshot(); File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("plan-android-$name-$tag.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
    private fun shell(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(inst.uiAutomation.executeShellCommand(c)).use { it.readBytes() }
    private fun has(s: String) = page.onAllNodes(hasText(s, substring = true) or hasContentDescription(s, substring = true)).fetchSemanticsNodes().isNotEmpty()
    private fun wait(s: String) = try { page.waitUntil(15_000) { has(s) } } catch (e: ComposeTimeoutException) { shot("missing"); throw AssertionError("missing: $s", e) }
    private fun to(s: String) { wait(s); page.onAllNodes(hasText(s, substring = true) or hasContentDescription(s, substring = true))[0].scrollOverTheBox(page) }
    private fun press(s: String) { wait(s); page.onAllNodes((hasText(s) or hasContentDescription(s)) and hasClickAction())[0].let { runCatching { it.scrollOverTheBox(page) }; it.performClick() } }
    private fun marks() = runBlocking { TripStops.of(dao.entriesOnce(id)).associate { it.name to it.mark } }

    private lateinit var exchange: ChatVm
    private fun open(theme: String, scale: Float) {
        tag = "$theme-${if (scale > 1) "largest" else "normal"}"; shell("settings put system font_scale $scale"); page.waitUntil(10_000) { ctx.resources.configuration.fontScale == scale }
        lateinit var appVm: AppVm; val app = ctx.applicationContext as android.app.Application
        page.runOnIdle {
            val s = ViewModelStore().also { store = it }; appVm = ViewModelProvider(s, ViewModelProvider.AndroidViewModelFactory.getInstance(app))[AppVm::class.java]
            exchange = ViewModelProvider(s, object : ViewModelProvider.Factory { @Suppress("UNCHECKED_CAST") override fun <T : ViewModel> create(c: Class<T>): T = ChatVm(app, SavedStateHandle()) as T })[ChatVm::class.java]
        }
        page.setContent { CabooseTheme(theme) { FolderPage(id, "", exchange, appVm) {} } }
    }

    private fun walk(theme: String, scale: Float) {
        seed(theme); open(theme, scale); val plan = "Plan Tuesday 13 April"
        to(plan); shot("1-day"); press(plan); wait("What would you like to do?"); wait("From About me"); shot("2-wish"); to("Add something"); shot("3-goes-by")
        press("Change Eats vegetarian food"); wait("Instead of"); to("Only for this day"); shot("3-change"); to("Cancel"); press("Cancel")
        held = kotlinx.coroutines.CompletableDeferred()
        page.onNode(hasContentDescription("What would you like to do?") and hasSetTextAction()).performScrollTo().performTextInput("the coast and lunch at the harbour"); press("Make a plan")
        wait("Searching: coast walks"); shot("3-wait"); held?.complete(Unit)
        wait("Use this plan"); to("A plan for Tuesday"); shot("4-proposal"); to("Use this plan"); shot("5-proposal-end"); assertTrue("nothing is on the day yet", marks().isEmpty())
        press("Use this plan"); wait("On the day."); to("On the day."); shot("6-used"); assertEquals(setOf("Grenna Point", "Fiskebrygga", "Glass Museum"), marks().keys)
        press("Close this question"); wait("Next, planned".uppercase()); to("Next, planned".uppercase()); shot("7-first"); to("Clear the plan of Tuesday"); shot("8-day-planned")
        press("Clear the plan of Tuesday"); page.waitUntil(10_000) { marks().isEmpty() }; press("Undo"); page.waitUntil(10_000) { marks().size == 3 }
        val grenna = marks().getValue("Grenna Point").about
        // The table moves by a mail, onto the plan.
        runBlocking { dao.updateEntries(dao.entriesOnce(id).filter { it.words == "Table at Tangmoor" }.map { it.copy(value = "2027-04-13T$grenna") }) }
        wait("The plan does not fit any more"); to("The plan does not fit any more"); shot("9-broken")
    }
    @Test fun lightNormal() = walk("light", 1f)
    @Test fun darkNormal() = walk("dark", 1f)
    @Test fun lightLargest() = walk("light", 2f)
    @Test fun darkLargest() = walk("dark", 2f)

    /** Other words change a plan in use at once. Then the card before it has nothing to take back, and the new one has. */
    @Test fun changedByTalking() {
        seed("light"); open("light", 1f); press("Plan Tuesday 13 April"); press("Make a plan"); wait("Use this plan"); press("Use this plan"); wait("On the day.")
        val first = marks().getValue("Grenna Point").about; assertEquals("10:05", first)
        page.runOnIdle { exchange.send(FolderTool.planWords(day, "start an hour later"), emptyList(), "Text", FolderTool.planRef(day)) }
        wait("Tuesday 13 April, changed"); shot("12-changed"); assertEquals("11:05", marks().getValue("Grenna Point").about)
        assertEquals(listOf(DayCard.NEWER, DayCard.USED), runBlocking { AppDb.get(ctx).dao().let { d -> d.allConversations().flatMap { d.messagesOnce(it.id) } }.mapNotNull { DayCard.of(it.content)?.state } })
        press("Undo"); page.waitUntil(10_000) { marks().getValue("Grenna Point").about == first }
    }

    /** Rain while one is outside: one tap puts the day in an order that stays dry. */
    @Test fun rain() {
        WeatherTool.raw = { _, _, _ -> "{\"properties\":{\"timeseries\":[" + (0..23).joinToString(",") { h -> "{\"time\":\"2027-04-13T${"%02d".format(h)}:00:00Z\",\"data\":{\"instant\":{\"details\":{\"air_temperature\":6}},\"next_1_hours\":{\"summary\":{\"symbol_code\":\"rain\"},\"details\":{\"precipitation_amount\":${if (h in 8..9) 1.5 else 0.0}}}}}" } + "]}}" }
        seed("light"); fun stop(name: String, address: String, about: String, stay: Int, outside: Boolean, at: Long) = TripStops.entry(id, name, address, day, about, at).let { it.copy(plan = StopMark("$day", about, made = true, stay = stay, outside = outside).text) }
        runBlocking { dao.insertEntries(listOf(stop("Grenna Point", "1 Shore Path, Kornmark", "10:00", 45, true, 10), stop("Glass Museum", "3 Church Road, Kornmark", "11:30", 60, false, 11))) }
        open("light", 1f); to("Rain from 10:00 at Grenna Point"); to("Leave it"); shot("10-rain"); press("Change the plan"); page.waitUntil(10_000) { marks().getValue("Grenna Point").about > "11:59" || marks().getValue("Glass Museum").about < "11:00" }
    }

    /** No web search: the card says what is missing and what still works. */
    @Test fun withoutTheWeb() {
        DayDesk.web = { _, _, _ -> object : DayFinder.Web by Web() { override suspend fun search(q: String): List<RentalBranch.Hit> = throw app.caboose.agent.SearchRefused() } }
        seed("light"); open("light", 1f); press("Plan Tuesday 13 April"); press("Make a plan"); wait("No plan for Tuesday 13 April"); shot("11-no-web")
    }
}
