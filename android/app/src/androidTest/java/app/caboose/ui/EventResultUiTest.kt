package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.calendar.*
import app.caboose.data.AppDb
import app.caboose.data.Message
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

/** The card of an event after it was written, in each state that it can be in. All data is invented, and no calendar is touched. */
class EventResultUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val here = ZoneId.systemDefault()
    /** The next Thursday that is at least a week away, so that no card is over when the test runs. */
    private val day = LocalDate.now().plusDays(7).let { d -> generateSequence(d) { it.plusDays(1) }.first { it.dayOfWeek == java.time.DayOfWeek.THURSDAY } }
    private fun ms(d: LocalDate, t: String) = d.atTime(LocalTime.parse(t)).atZone(here).toInstant().toEpochMilli()
    private fun seen(title: String = "Cello lesson", d: LocalDate = day, from: String = "16:15", to: String = "17:00", place: String = "Kornmark Music School, Lindenweg 4", remind: Int? = 60) = Seen(title, ms(d, from), ms(d, to), place = place, calendar = "Home", remind = remind)
    private fun written(id: Long, s: Seen) = Written(id, s.title, s.begin, "call", seen = s)
    private fun there(s: Seen, facts: EventFacts = EventFacts(), clash: String? = null) = Looked.There(s.event(), s.remind, facts, clash)
    private class Shown(val g: EventGroup, val does: EventCardDoes, val n: Int, val theme: String, val scale: Float)
    private var shown by mutableStateOf<Shown?>(null); private var count = 0L

    private fun put(made: List<Written>, old: Boolean = false, theme: String = "light", scale: Float = 1f, live: Boolean = false, after: suspend (EventDesk, EventGroup) -> Unit = { _, _ -> }, read: suspend (Written) -> Looked) {
        count++; val g = EventGroup(listOf(Message(id = 1000 + count, conversationId = "shots", role = "system", content = "Added 1 event to Home", createdAt = System.currentTimeMillis() - if (old) 3 * 86_400_000L else 0, kind = CalendarAdd.KIND, made = UndoChain.encode(made))), 1)
        val desk = EventDesk(ctx, CoroutineScope(Dispatchers.Default), { AppDb.get(ctx) }, {}, read) { _, _ -> }
        runBlocking { desk.look(g); after(desk, g) }
        page.runOnIdle { shown = Shown(g, EventCardDoes(desk, auto = true, undoes = true, written = made.associateBy { it.key }, live = live), count.toInt(), theme, scale) }; page.waitForIdle()
    }
    private fun show() = page.setContent { shown?.let { s ->
        val c = Configuration(LocalConfiguration.current).apply { fontScale = s.scale }
        CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, s.scale), LocalConfiguration provides c) {
            CabooseTheme(s.theme) { key(s.n) { Column(Modifier.fillMaxSize().background(C.bg).verticalScroll(rememberScrollState()).padding(16.dp).wrapContentHeight(Alignment.Top, true)) { EventResultCard(s.g, s.does) } } }
        }
    } }

    @Test fun eachStateSaysHowItStandsAndOffersOnlyWhatWorks() {
        show(); val w = listOf(written(1, seen()))
        put(w) { there(seen()) }
        page.onNodeWithText("In your calendar").assertExists(); page.onNodeWithText("Added, auto mode").assertExists(); page.onNodeWithText("Undo").assertHasClickAction(); page.onNodeWithText("Directions").assertHasClickAction()
        page.onNodeWithText("Home, reminder 1 hour before").performClick(); page.onNodeWithText("Private").assertExists(); page.onNodeWithText("15 min before").assertHasClickAction()
        put(w, old = true) { there(seen(from = "17:00", to = "17:45")) }
        page.onNodeWithText("Changed in your calendar since. It was 16:15.").assertExists(); page.onNodeWithText("Undo").assertDoesNotExist()
        put(w, old = true) { Looked.Gone }
        page.onNodeWithText("Not in your calendar any more").assertExists(); page.onNodeWithText("Add it again").assertHasClickAction(); page.onNodeWithText("Undo").assertDoesNotExist(); page.onNodeWithText("Directions").assertDoesNotExist()
        put(w) { Looked.Blind }
        page.onNodeWithText("Allow calendar").assertHasClickAction(); page.onNodeWithText("This is how it was added. It may be different by now.").assertExists()
        put(w) { there(seen(), EventFacts(guests = 1, host = "Mara Quist")) }
        page.onNodeWithText("Open in calendar").assertHasClickAction(); page.onNodeWithText("Mara Quist invited you. Only they can change it.").assertExists()
    }

    /** The time stands in the row as the app writes it, see CheckedTurnTest. */
    @Test fun oneTapTakesTheTimeOfTheSource() {
        show(); put(listOf(written(1, seen()).copy(says = "The mail says 16:30.", better = listOf("16:30", "17:15")))) { there(seen()) }
        page.onNodeWithText("Make it 16:30").assertHasClickAction()
    }

    /** A later answer took the event out: the card before it says so at once. */
    @Test fun anOlderCardSaysWhatALaterAnswerDid() {
        var gone = false; val w = written(1, seen()); show(); put(listOf(w)) { if (gone) Looked.Gone else there(seen()) }
        page.onNodeWithText("In your calendar").assertExists(); gone = true; val s = shown!!; val d = s.does
        page.runOnIdle { shown = Shown(s.g, EventCardDoes(d.desk, d.auto, d.undoes, mapOf(w.key to w.copy(call = "later"))), s.n, s.theme, s.scale) }
        page.waitUntil(10_000) { page.onAllNodesWithText("In your calendar").fetchSemanticsNodes().isEmpty() }
    }

    /** A later answer made it the time that the source has: the older card no longer says that the source has another one, and offers no tap for it. */
    @Test fun anOlderCardKeepsNoNoteOfATimeThatALaterAnswerSet() {
        val w = written(1, seen()).copy(says = "The mail says 16:15.", better = listOf("16:15")); show(); put(listOf(w)) { there(seen("Cello lesson", from = "16:15")) }
        page.onNodeWithText("The mail says 16:15.").assertExists(); page.onNodeWithText("Make it 16:15").assertHasClickAction(); val s = shown!!; val d = s.does
        page.runOnIdle { shown = Shown(s.g, EventCardDoes(d.desk, d.auto, d.undoes, mapOf(w.key to w.copy(says = "", better = emptyList(), call = "later"))), s.n, s.theme, s.scale) }; page.waitForIdle()
        page.onNodeWithText("The mail says 16:15.").assertDoesNotExist(); page.onNodeWithText("Make it 16:15").assertDoesNotExist()
    }

    /** While the turn runs the model can still change it, so the card is only read. */
    @Test fun aRunningCardIsOnlyRead() {
        show(); put(listOf(written(1, seen()).copy(says = "The mail says 16:30.", better = listOf("16:30")))) { there(seen()) }
        page.onNodeWithText("Undo").assertExists(); val s = shown!!; val d = s.does
        page.runOnIdle { shown = Shown(s.g, EventCardDoes(d.desk, d.auto, d.undoes, d.written, live = true), s.n, s.theme, s.scale) }; page.waitForIdle()
        page.onNodeWithText("Undo").assertDoesNotExist(); page.onNodeWithText("Make it 16:30").assertDoesNotExist(); page.onNodeWithContentDescription("16:15 to 17:00. Change the time").assertDoesNotExist(); page.onNodeWithText("16:15 to 17:00").assertExists()
    }

    /** Every target is at least 48dp high, in each state of the card. */
    @Test fun shots() {
        show(); val one = listOf(written(1, seen())); val two = EventFacts(guests = 2).also { it.people = listOf("Mara Quist", "Jonas Feld") }
        val three = listOf(written(1, seen("Rehearsal", day.plusDays(2), "10:00", "13:00")), written(2, seen("Rehearsal", day.plusDays(3), "10:00", "13:00")), written(3, seen("Winter recital", day.plusDays(8), "18:00", "19:30")))
        val ten = (0 until 10).map { written(it + 1L, seen(d = day.plusDays(7L * it), from = "15:30", to = "16:15")) }
        val past = seen(d = LocalDate.now().minusDays(3)); val calls = java.util.concurrent.atomic.AtomicInteger()
        val states: List<Triple<String, (String, Float) -> Unit, List<String>>> = listOf(
            Triple("one", { t, s -> put(one, theme = t, scale = s) { there(seen()) } }, emptyList()),
            Triple("time", { t, s -> put(one, theme = t, scale = s) { there(seen()) } }, listOf("d:16:15 to 17:00. Change the time")),
            Triple("more", { t, s -> put(one, theme = t, scale = s) { there(seen()) } }, listOf("t:Home, reminder 1 hour before")),
            Triple("place", { t, s -> put(one, theme = t, scale = s) { there(seen()) } }, listOf("t:Kornmark Music School, Lindenweg 4")),
            Triple("says", { t, s -> put(listOf(one[0].copy(says = "The mail says 16:30.", better = listOf("16:30"))), theme = t, scale = s) { there(seen(), clash = "Same time as Parents' evening (16:00 to 17:00)") } }, emptyList()),
            Triple("running", { t, s -> put(one, theme = t, scale = s, live = true) { there(seen()) } }, emptyList()),
            Triple("not-saved", { t, s -> calls.set(0); put(one, theme = t, scale = s, after = { d, g -> d.save(g, listOf(g.events[0].key), EventChange(start = LocalTime.of(16, 30))) }) { if (calls.incrementAndGet() == 2) Looked.Away else there(seen()) } }, emptyList()),
            Triple("changed", { t, s -> put(one, true, t, s) { there(seen(from = "17:00", to = "17:45")) } }, emptyList()),
            Triple("deleted", { t, s -> put(one, true, t, s) { Looked.Gone } }, emptyList()),
            Triple("over", { t, s -> put(listOf(written(1, past)), true, t, s) { there(past) } }, emptyList()),
            Triple("no-permission", { t, s -> put(one, true, t, s) { Looked.Blind } }, emptyList()),
            Triple("with-others", { t, s -> put(one, theme = t, scale = s, after = { d, g -> d.save(g, listOf(g.events[0].key), EventChange(start = LocalTime.of(16, 30))) }) { there(seen(), two) } }, emptyList()),
            Triple("not-yours", { t, s -> put(one, theme = t, scale = s) { there(seen(), EventFacts(guests = 1, host = "Mara Quist")) } }, emptyList()),
            Triple("three", { t, s -> put(three, theme = t, scale = s) { w -> there(w.seen!!) } }, emptyList()),
            Triple("three-open", { t, s -> put(three, theme = t, scale = s) { w -> there(w.seen!!) } }, listOf("t:Winter recital")),
            Triple("ten", { t, s -> put(ten, theme = t, scale = s) { w -> there(w.seen!!, clash = if (w.id == 4L) "Same time as Parents' evening (16:00 to 17:00)" else null) } }, emptyList()),
        )
        for ((name, make, taps) in states) for (theme in listOf("light", "dark")) for ((size, scale) in listOf("normal" to 1f, "largest" to 2f)) {
            make(theme, scale)
            taps.forEach { t -> (if (t.startsWith("d:")) page.onNodeWithContentDescription(t.drop(2)) else page.onNodeWithText(t.drop(2))).performScrollTo().performClick() }
            page.waitForIdle()
            val low = page.onAllNodes(hasClickAction()).fetchSemanticsNodes().filter { SemanticsActions.SetText !in it.config && it.size.height < 47 * ctx.resources.displayMetrics.density }
            assertTrue("$name $size: too low to tap: ${low.map { it.config }}", low.isEmpty())
            var n = 0
            fun shot() { val b = page.onRoot().captureToImage().asAndroidBitmap(); n++
                File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("android-event-result-$name-$theme-$size${if (n == 1) "" else "-$n"}.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) } }
            page.onNode(hasScrollAction()).performTouchInput { repeat(4) { swipeDown() } }; shot()
            if (scale > 1f || taps.isNotEmpty()) { page.onNode(hasScrollAction()).performTouchInput { repeat(4) { swipeUp() } }; page.waitForIdle(); shot() }
        }
    }
}
