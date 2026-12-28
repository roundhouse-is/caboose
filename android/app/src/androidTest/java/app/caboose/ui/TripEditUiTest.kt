package app.caboose.ui

import android.content.Context
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.TripBuild
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate

/** A booking without its time: the word for it, the clock, Undo, a new start of the page, and Edit beside each booking. All data is invented. */
class TripEditUiTest {
    // The v2 rule: with the older one a lookup writes what it found from its own thread, and a line that the page is drawing then stays.
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext; private val dao = FolderDesk.dao(ctx)
    private var id = 0L; private var tag = ""; private var starts by mutableIntStateOf(0); private var chats by mutableStateOf(false)

    @Before fun up() = runBlocking { clean(); TripBuild.todayOverride = LocalDate.parse("2027-02-10") }
    @After fun down() = runBlocking { clean(); TripBuild.todayOverride = null; shell("settings put system font_scale 1.0"); Unit }
    private suspend fun clean() { dao.clear(); FolderDesk.start.value = null; ctx.getSharedPreferences("leave", Context.MODE_PRIVATE).edit().clear().commit() }
    private fun shell(c: String) = android.os.ParcelFileDescriptor.AutoCloseInputStream(InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand(c)).use { it.readBytes() }

    private suspend fun folder(): Long { val now = System.currentTimeMillis(); return dao.insert(Folder(name = "Lisbon", state = Folder.KEPT, kind = Folder.TRIP, createdAt = now, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE)) }
    private suspend fun book(n: Long, quote: String, value: String, leg: Leg) {
        val at = System.currentTimeMillis()
        val mail = dao.insertMail(FolderMail(folderId = id, account = "1", box = "INBOX", uid = n, sender = "tickets@nordvind.example", senderName = "Nordvind", subject = "Your booking", at = at, text = quote, place = FolderMail.IN, readAt = at, filesAt = at))
        dao.insertEntries(listOf(FolderEntry(folderId = id, source = FolderEntry.MAIL, sourceId = mail, kind = Leg.KIND, value = value, quote = quote, at = at, plan = leg.text)))
    }
    private fun flight(day: String) = Leg(type = Leg.FLIGHT, number = "XQ 418", booking = "K7QM2X", from = Spot("Munich", "MUC", zone = "Europe/Berlin"), to = Spot("Lisbon", "LIS", zone = "Europe/Lisbon"), people = listOf(Rider("Anna Müller", "14C"))) to day
    private fun seed() = runBlocking {
        id = folder(); val z = "Europe/Lisbon"
        flight("2027-02-12").let { (l, d) -> book(1, "Flight XQ 418 from Munich to Lisbon on 12 February 2027", d, l) }
        book(2, "Your table at Casa Lumi on 12 February 2027", "2027-02-12", Leg(type = Leg.TABLE, name = "Casa Lumi", from = Spot("Casa Lumi", address = "Rua do Exemplo 40, 1200-001 Lisbon", zone = z)))
        book(3, "Kestrel Cars, pick-up on 13 February 2027, return on 14 February 2027", "2027-02-13", Leg(type = Leg.CAR, name = "Kestrel Cars", from = Spot("Kestrel Cars", address = "4 Harbour Road, 1200-002 Lisbon", phone = "+351 21 555 0142", zone = z), end = "2027-02-14T18:00"))
        book(4, "Flight XQ 419 from Lisbon to Munich on 15 February 2027, boarding 11:00", "2027-02-15", Leg(type = Leg.FLIGHT, number = "XQ 419", booking = "K7QM2X", from = Spot("Lisbon", "LIS", zone = z), to = Spot("Munich", "MUC", zone = "Europe/Berlin"), boards = "11:00"))
    }

    private fun shot(name: String) {
        page.waitForIdle(); val ui = InstrumentationRegistry.getInstrumentation().uiAutomation
        ui.waitForIdle(500, 10_000); val b = ui.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("trip-edit-android-$name-$tag.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun of(s: String) = hasText(s) or hasContentDescription(s)
    private fun wait(s: String) = try { page.waitUntil(10_000) { page.onAllNodes(hasText(s, substring = true) or hasContentDescription(s, substring = true)).fetchSemanticsNodes().isNotEmpty() } }
        catch (e: ComposeTimeoutException) { shot("missing"); throw AssertionError("missing: $s in " + page.onAllNodes(hasClickAction()).fetchSemanticsNodes().map { "${it.config.getOrNull(SemanticsProperties.ContentDescription)} ${it.config.getOrNull(SemanticsProperties.Text)}" }, e) }
    private fun to(s: String, last: Boolean = false) { wait(s); page.onAllNodes(of(s)).let { if (last) it.onLast() else it.onFirst() }.performScrollTo() }
    private fun press(s: String, last: Boolean = false) { wait(s); page.onAllNodes(of(s) and hasClickAction()).let { if (last) it.onLast() else it.onFirst() }.performClick() }
    private fun value(n: Int = 0) = runBlocking { dao.entriesOnce(id).filter { it.kind == Leg.KIND }.sortedBy { it.id }[n].value }
    private fun holds(v: String, n: Int = 0) = page.waitUntil("$v, but was ${value(n)}", 10_000) { value(n) == v }
    private fun open(theme: String, scale: Float) {
        tag = "$theme-${if (scale > 1) "largest" else "normal"}"; shell("settings put system font_scale $scale")
        page.waitUntil(10_000) { ctx.resources.configuration.fontScale == scale }
        lateinit var vm: ChatVm; page.runOnIdle { vm = ChatVm(ctx.applicationContext as android.app.Application, SavedStateHandle()) }
        page.setContent { CabooseTheme(theme) { key(starts) { if (chats) Box(Modifier.fillMaxSize()) { ChatsScreen(vm, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) } else FolderPage(id) {} } } }
    }
    /** The dial turns from the hours to the minutes, and a tap in between is lost. */
    private fun clock() { pick("9 hours"); pick("50 minutes") }
    private fun pick(s: String) {
        wait(s)
        for (i in 1..5) { page.onAllNodes(of(s)).onFirst().performClick(); page.waitForIdle(); if (s.startsWith("9") || page.onAllNodes(of(s) and isSelected()).fetchSemanticsNodes().isNotEmpty()) return }
        throw AssertionError("$s is not set on the clock")
    }

    private fun walk(theme: String, scale: Float) {
        seed(); open(theme, scale); val add = "Add the time, flight XQ 418 to Lisbon"; val edit = "Edit flight XQ 418 to Lisbon"
        wait("No departure time yet"); to(add); shot("1-card"); to(add, last = true); shot("2-row"); to(edit); shot("3-words")
        press(add, last = true); wait("WHEN DOES IT LEAVE?"); wait("Friday 12 February, time in Munich"); shot("4-clock"); clock(); shot("5-set"); press("Save")
        holds("2027-02-12T09:50"); wait("Leaves at 09:50"); shot("6-undo"); press("Undo"); holds("2027-02-12"); wait(add)
        // The same from the card on top, and then the page is opened anew.
        to(add); press(add); clock(); press("Save"); holds("2027-02-12T09:50"); page.runOnIdle { starts++ }
        wait("You wrote the time"); page.onAllNodes(of(add)).assertCountEquals(0); to(edit); shot("7-after")
        press(edit); wait("WHAT IS RIGHT?"); to("Add to your calendar"); shot("8-edit"); press("Add to your calendar"); wait("Not now")
        // Android asks once for the calendar, and only on a phone that was not asked before.
        val explained = page.onAllNodes(hasText("Let Caboose add events?")).fetchSemanticsNodes().isNotEmpty(); if (explained) press("Not now")
        wait("in your calendar app?"); shot("9-calendar"); press("Not now"); wait("WHAT IS RIGHT?"); press("Cancel")
        to("Edit table at Casa Lumi"); shot("10-table"); to("Edit car from Kestrel Cars"); shot("11-car"); page.onAllNodes(of("Call +351 21 555 0142") and hasText("Call")).assertCountEquals(0)
        to("Show the other 2 days"); press("Show the other 2 days"); to("Edit flight XQ 419 to Munich"); shot("12-boarding"); wait("Boarding 11:00"); to("Add the time, flight XQ 419 to Munich")
        // The dots are those of the folder and of its lists, never of a booking.
        val dots = page.onAllNodes(hasContentDescription("More for ", substring = true)).fetchSemanticsNodes().flatMap { it.config[SemanticsProperties.ContentDescription] }
        assertTrue("$dots", dots.none { d -> listOf("Flight", "Table", "Car").any { d.startsWith("More for $it") } })
        val words = page.onAllNodes(hasClickAction() and hasContentDescription("Edit ", substring = true)).fetchSemanticsNodes(); assertTrue(words.size >= 4)
        for (w in words) assertTrue("${w.config} is ${w.size}", w.size.height >= 48 * page.density.density - 1)
    }
    @Test fun lightNormal() = walk("light", 1f)
    @Test fun darkLargest() = walk("dark", 2f)

    /** The card on Chats asks for the time too. */
    private fun chats(theme: String, scale: Float) {
        chats = true; TripBuild.todayOverride = null
        runBlocking { id = folder(); flight(LocalDate.now().toString()).let { (l, d) -> book(1, "Flight XQ 418 from Munich to Lisbon", d, l) } }
        open(theme, scale); val add = "Add the time, flight XQ 418 to Lisbon"
        wait("No departure time yet"); shot("13-chats"); to(add); press(add); clock(); press("Save"); holds("${LocalDate.now()}T09:50"); wait("Leaves at 09:50"); shot("14-chats-undo"); press("Undo"); holds("${LocalDate.now()}")
    }
    @Test fun chatsLightNormal() = chats("light", 1f)
    @Test fun chatsDarkLargest() = chats("dark", 2f)

    @Test fun onItsDayTheBranchIsOneTapAway() {
        TripBuild.todayOverride = LocalDate.parse("2027-02-13"); seed(); open("light", 1f)
        to("Edit car from Kestrel Cars"); shot("15-car-day"); val calls = page.onAllNodes(hasContentDescription("Call +351 21 555 0142") and hasClickAction()); val edit = page.onAllNodes(of("Edit car from Kestrel Cars")).onFirst().getUnclippedBoundsInRoot()
        assertTrue("Call beside Edit", calls.fetchSemanticsNodes().indices.any { i -> calls[i].getUnclippedBoundsInRoot().let { it.top < edit.bottom && edit.top < it.bottom } })
        assertEquals("2027-02-13", value(2))
    }
}
