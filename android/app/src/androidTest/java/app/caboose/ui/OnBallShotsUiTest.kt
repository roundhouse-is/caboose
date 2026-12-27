package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.R
import app.caboose.actions.DayList
import app.caboose.agent.TripBuild
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.Prefs
import app.caboose.folders.FolderDesk
import app.caboose.folders.TravelCodeStore
import app.caboose.surfaces.Place
import app.caboose.surfaces.Links
import app.caboose.folders.FolderSpot
import app.caboose.folders.FolderEntry
import app.caboose.folders.FolderState
import app.caboose.folders.FolderTrip
import app.caboose.folders.Leg
import app.caboose.folders.Spot
import app.caboose.mail.MailHub
import app.caboose.widget.WidgetLogic
import app.caboose.widget.WidgetSync
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File

/** On the ball: the next booking first in a trip folder, and the folder of today first on Chats. All data is invented. */
class OnBallShotsUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val folders = FolderDesk.dao(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking {
        folders.clear(); FolderDesk.start.value = null; FolderDesk.busy.value = emptyMap(); TripBuild.todayOverride = null; TripBuild.timeOverride = null
        MailHub.accounts(ctx).all.forEach { MailHub.accounts(ctx).remove(it.id) }
        AppDb.get(app).shop().clearPages()
        Prefs.get(ctx).update { it.copy(lockOn = false) }
        AppLock.install(ctx)
        ctx.getSharedPreferences("folder_watch", android.content.Context.MODE_PRIVATE).edit().putBoolean("asked", true).commit()
    }
    @After fun tidy(): Unit = runBlocking {
        folders.clear(); FolderDesk.start.value = null; FolderDesk.busy.value = emptyMap(); TripBuild.todayOverride = null; TripBuild.timeOverride = null
        Prefs.get(ctx).update { it.copy(lockOn = false) }
        AppLock.install(ctx)
        ctx.getSharedPreferences("folder_watch", android.content.Context.MODE_PRIVATE).edit().putBoolean("asked", false).commit()
    }

    private fun shot(name: String) {
        page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    /** The whole screen, with a sheet over the page. */
    private fun whole(name: String) {
        page.waitForIdle(); val b = InstrumentationRegistry.getInstrumentation().uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun has(s: String) = page.onAllNodesWithText(s, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()
    private fun hasDesc(s: String) = page.onAllNodesWithContentDescription(s, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty()

    /** At ten in the morning of a fixed day. By the clock of the phone the pick-up is over from 11:30 on, and then nothing has the card. */
    private fun openFolder(theme: String, scale: Float) {
        TripBuild.todayOverride = java.time.LocalDate.of(2027, 3, 17)
        id = runBlocking { TripBuild.apply(ctx, TripBuild.ONBALL, theme) }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(10_000) { has("Pick up the car") && has("KC-7719") }
    }
    private fun folder(theme: String, scale: Float, tag: String) {
        openFolder(theme, scale)
        shot("android-folder-$tag")
        page.onAllNodesWithText("All terms", substring = true).onFirst().performScrollTo()
        shot("android-folder-$tag-terms")
    }
    private fun chats(theme: String, scale: Float, tag: String) {
        runBlocking { TripBuild.apply(ctx, TripBuild.ONBALL, theme) }
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) { Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) { ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) }
                    NavBar("chats", live = true) {}
                } }
            }
        }
        page.waitUntil(10_000) { has("Folders") }
        shot("android-chats-$tag")
    }

    private val appearances = listOf(
        Triple("light", 1f, "light-normal"), Triple("dark", 1f, "dark-normal"),
        Triple("light", 2f, "light-largest"), Triple("dark", 2f, "dark-largest"),
    )

    private fun extraFolder(mode: String, name: String, wait: String) {
        id = runBlocking { TripBuild.apply(ctx, mode, "light") }
        var theme by mutableStateOf("light")
        var scale by mutableFloatStateOf(1f)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(10_000) { has(wait) }
        for ((look, scaleValue, tag) in appearances) {
            page.runOnIdle { theme = look; scale = scaleValue }
            page.waitUntil(10_000) { has(wait) }
            shot("android-folder-$name-$tag")
        }
    }

    /** Picked up and its Undo on the card, and the train of the early morning that nobody closed. */
    @Test fun pickedUpAndUndo() {
        extraFolder(TripBuild.ONBALL_EARLIER, "earlier", "Earlier today")
        assertTrue("the row of what is past", hasDesc("On board: Train R 41 to Selvhaven") && has("05:10 Train R 41 to Selvhaven"))
        page.onNodeWithContentDescription("Picked up: Pick up the car").performScrollTo().performClick()
        page.waitUntil(10_000) { has("Picked up at") && !hasDesc("Picked up: Pick up the car") }
        assertFalse("the return is four days away", has("Return the car"))
        shot("android-folder-pickedup-dark-largest")
        page.onAllNodesWithText("Undo").onFirst().performClick()
        page.waitUntil(10_000) { hasDesc("Picked up: Pick up the car") }
        assertTrue("the train stands there as before", has("05:10 Train R 41 to Selvhaven"))
        shot("android-folder-undone-dark-largest")
    }
    @Test fun pickedUpLight() = closed("light", 1f, "light-normal")
    @Test fun pickedUpDark() = closed("dark", 1f, "dark-normal")
    @Test fun pickedUpLightLargest() = closed("light", 2f, "light-largest")
    /** Returned on the last day, after which nothing more is booked. */
    @Test fun returnedLight() = closed("light", 1f, "light-normal", back = true)
    @Test fun returnedDark() = closed("dark", 1f, "dark-normal", back = true)
    @Test fun returnedLightLargest() = closed("light", 2f, "light-largest", back = true)
    @Test fun returnedDarkLargest() = closed("dark", 2f, "dark-largest", back = true)
    private fun closed(theme: String, scale: Float, tag: String, back: Boolean = false) {
        id = runBlocking { TripBuild.apply(ctx, if (back) TripBuild.ONBALL_RETURN else TripBuild.ONBALL_EARLIER, theme) }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        if (back) {
            page.waitUntil(10_000) { hasDesc("Returned: Return the car") }
            page.onNodeWithContentDescription("Returned: Return the car").performScrollTo().performClick()
            page.waitUntil(10_000) { has("Nothing more is booked for this trip.") && has("Returned at") }
            shot("android-folder-returned-$tag")
            page.onAllNodesWithText("Undo").onFirst().performClick()
            page.waitUntil(10_000) { hasDesc("Returned: Return the car") }
            return
        }
        page.waitUntil(10_000) { hasDesc("Picked up: Pick up the car") }
        page.onNodeWithContentDescription("Picked up: Pick up the car").performScrollTo().performClick()
        page.waitUntil(10_000) { has("Picked up at") && !hasDesc("Picked up: Pick up the car") }
        shot("android-folder-pickedup-$tag")
        page.noMessage()
        // Two taps to the telephone: the other days, then the row.
        page.onNodeWithText("Show the other", substring = true).performScrollTo().performClick()
        page.onNodeWithText("17:00 Return the car").performScrollTo()
        shot("android-folder-return-row-$tag")
        page.onNodeWithText("17:00 Return the car").performClick()
        page.waitUntil(10_000) { hasDesc("Call +49 30 5550 7788") }
        assertTrue(has("KC-7719") && has("4 Harbour Road") && has("Bring it back with a full tank") && hasDesc("Directions to Kestrel Cars") && has("Open the mail"))
        whole("android-folder-return-open-$tag")
    }
    @Test fun pickedUpDarkLargest() = closed("dark", 2f, "dark-largest")
    @Test fun theDayBeforeTheReturn() = extraFolder(TripBuild.ONBALL_EVE, "eve", "Return the car")
    /** After Checked in no card is left for four nights, and the check-out opens from its own day. */
    @Test fun checkOutLight() = checkOut("light", 1f, "light-normal")
    @Test fun checkOutDark() = checkOut("dark", 1f, "dark-normal")
    @Test fun checkOutLightLargest() = checkOut("light", 2f, "light-largest")
    @Test fun checkOutDarkLargest() = checkOut("dark", 2f, "dark-largest")
    private fun checkOut(theme: String, scale: Float, tag: String) {
        id = runBlocking { TripBuild.apply(ctx, TripBuild.ONBALL_STAY, theme) }
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) { CabooseTheme(theme) { FolderPage(id) {} } }
        }
        page.waitUntil(10_000) { hasDesc("Checked in: Check in") }
        page.onNodeWithContentDescription("Checked in: Check in").performScrollTo().performClick()
        page.waitUntil(10_000) { has("Checked in at") && !hasDesc("Checked in: Check in") }
        assertFalse("the check-out is four days away", hasDesc("Checked out: Check out"))
        page.noMessage()
        if (has("Show the other")) page.onNodeWithText("Show the other", substring = true).performScrollTo().performClick()
        page.onNodeWithText("11:00 Check out").performScrollTo()
        shot("android-folder-checkout-row-$tag")
        page.onNodeWithText("11:00 Check out").performClick()
        page.waitUntil(10_000) { hasDesc("Call +49 30 5550 2214") }
        assertTrue(has("ST-4410") && has("1 Quay Lane, 7410 Selvhaven") && hasDesc("Directions to Casa Azulina") && has("Open the mail"))
        whole("android-folder-checkout-open-$tag")
    }

    private fun lockedHealthSearch() {
        assumeTrue("a health folder locks only on a phone with a screen lock", AppLock.hasScreenLock(ctx))
        id = runBlocking {
            Prefs.get(ctx).update { it.copy(lockOn = true) }
            AppLock.install(ctx)
            TripBuild.apply(ctx, TripBuild.ONBALL_HEALTH, "light")
        }
        lateinit var vmChat: ChatVm
        page.runOnIdle { vmChat = ChatVm(app, SavedStateHandle()).withPage() }
        var theme by mutableStateOf("light")
        var scale by mutableFloatStateOf(1f)
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) { Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) { ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}) }
                    NavBar("chats", live = true) {}
                } }
            }
        }
        page.waitUntil(10_000) { has("Folders") }
        // Chats says one thing of a locked health folder, and TalkBack reads the same.
        page.waitUntil(10_000) { hasDesc("Your health, locked. 1 thing today") }
        for ((look, scaleValue, tag) in appearances) {
            page.runOnIdle { theme = look; scale = scaleValue }
            shot("android-chats-locked-health-$tag")
        }
        page.runOnIdle { theme = "light"; scale = 1f }
        // Unlocked it says what the folder holds. When the lock closes again, the row says no more than before, without new rows.
        page.runOnIdle { AppLock.unlock(ctx) }
        page.waitUntil(10_000) { hasDesc("Your health. 2 things today") }
        page.runOnIdle { AppLock.install(ctx) }
        page.waitUntil(10_000) { hasDesc("Your health, locked") }
        page.waitForIdle()
        assertTrue("the row still says what the folder holds", hasDesc("Your health, locked. 1 thing today") && !has("2 things"))
        page.onNodeWithContentDescription("Search chats, folders, files and About me").performTextInput("Your health")
        page.waitUntil(10_000) { hasDesc("Your health, locked") && !hasDesc("1 thing today") }
        page.waitForIdle()
        assertFalse("search shows more of a locked folder than its name", has("today") || hasDesc("today") || has("Linde"))
        for ((look, scaleValue, tag) in appearances) {
            page.runOnIdle { theme = look; scale = scaleValue }
            page.waitForIdle()
            shot("android-search-locked-health-$tag")
        }
    }

    private fun top(s: String) = page.onAllNodesWithText(s, substring = true).onFirst().fetchSemanticsNode().boundsInRoot

    @Test fun theFolderHasOneNextCardWithDirectionsFirst() {
        openFolder("light", 1f)
        page.waitForIdle()
        assertEquals("one Next card", 1, page.onAllNodesWithText("Next:", substring = true, ignoreCase = true).fetchSemanticsNodes().size)
        val way = top("Directions"); val call = top("Call"); val mail = top("Open the mail")
        assertTrue("Directions stands before Call", way.top < call.top || way.top == call.top && way.left < call.left)
        assertTrue("Open the mail stands last", mail.top > call.top || mail.top == call.top && mail.left > call.left)
    }

    /** The page has a card for what is next. When nothing is, it still says why, as before. */
    @Test fun aTripWithNothingNextSaysSo() {
        val zone = java.time.ZoneId.of("Europe/Berlin"); val now = java.time.ZonedDateTime.of(2027, 2, 9, 20, 0, 0, 0, zone).toInstant()
        fun trip(off: Boolean) = FolderTrip.of(FolderState(emptyList(), listOf(FolderEntry(id = 1, folderId = 1, kind = Leg.KIND, words = "Train", value = "2027-02-09T13:14", quote = "Train", sourceId = 1, at = 1,
            plan = Leg(type = Leg.TRAIN, number = "R 41", booking = "RT-1", from = Spot("Selvhaven Hbf"), to = Spot("Tindvik"), end = "2027-02-09T18:00", cancelled = off).text)), zone), zone, least = 1)!!
        var shown by mutableStateOf(trip(false))
        val acts = TripActs(open = true, show = {}, fix = {}, file = {}, close = {})
        page.setContent { CabooseTheme("light") { TripTop(shown, now, emptyList(), acts, showNext = false) } }
        page.waitUntil(10_000) { has("Nothing more is booked for this trip.") }
        page.runOnIdle { shown = trip(true) }
        page.waitUntil(10_000) { has("All bookings of this trip are cancelled.") }
    }

    /** This page has no server to ask, so nothing on it offers a question. */
    @Test fun theTermsOfATripOfferNoQuestionWithoutAServer() {
        openFolder("light", 1f)
        page.onAllNodesWithText("All terms", substring = true).onFirst().performScrollTo()
        assertFalse("Ask about this can only fail here", has("Ask about this"))
    }

    /** The row of a folder. The card of the day names the same things, but only a folder can be renamed. */
    private fun folderRow(name: String) = hasContentDescription("$name.", substring = true) and
        SemanticsMatcher("can be renamed") { n -> n.config.getOrNull(SemanticsActions.CustomActions).orEmpty().any { it.label == "Rename" } }

    @Test fun chatsPutsTheFolderOfTodayFirst() {
        chats("light", 1f, "light-normal")
        // The card of the day stands above the folders, so they may be under the edge of the screen.
        page.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(folderRow("Bike service"))
        page.waitUntil(10_000) { hasDesc("Selvhaven in December. 1 thing today") }
        val tops = listOf("Selvhaven in December", "Bike service").map { page.onNode(folderRow(it)).fetchSemanticsNode().positionInRoot.y }
        assertTrue("today's folder stands above a missed step: $tops", tops[0] < tops[1])
    }

    @Test fun folderLightNormal() = folder("light", 1f, "light-normal")
    @Test fun folderDarkNormal() = folder("dark", 1f, "dark-normal")
    @Test fun folderLightLargest() = folder("light", 2f, "light-largest")
    @Test fun folderDarkLargest() = folder("dark", 2f, "dark-largest")
    @Test fun chatsLightNormal() = chats("light", 1f, "light-normal")
    @Test fun chatsDarkNormal() = chats("dark", 1f, "dark-normal")
    @Test fun chatsLightLargest() = chats("light", 2f, "light-largest")
    @Test fun chatsDarkLargest() = chats("dark", 2f, "dark-largest")
    @Test fun trainsOneNumber() = extraFolder(TripBuild.ONBALL_TRAINS, "trains", "Train R 41 to Kornmark")
    @Test fun afterTomorrow() = extraFolder(TripBuild.ONBALL_AFTER, "after", "After that, tomorrow")
    @Test fun returnCard() {
        extraFolder(TripBuild.ONBALL_RETURN, "return", "Return the car")
        assertTrue("a return asks for the papers of the pick-up", page.onAllNodesWithText("Bring").fetchSemanticsNodes().isEmpty())
    }
    @Test fun returnFromAMailAndItsPaper() {
        extraFolder(TripBuild.ONBALL_PAPER, "return-paper", "Return the car")
        assertTrue(has("4 Harbour Road, 7410 Selvhaven") && hasDesc("Directions to Kestrel Cars, 4 Harbour Road, 7410 Selvhaven"))
    }
    @Test fun oneWayReturn() = extraFolder(TripBuild.ONBALL_ONE_WAY, "oneway", "Oslo Airport")
    @Test fun hotelWithoutAnAddress() = extraFolder(TripBuild.ONBALL_HOTEL, "hotel", "Casa Azulina")
    @Test fun flightDay() = extraFolder(TripBuild.ONBALL_FLIGHT, "flight", "Boarding")
    @Test fun twoVisits() = extraFolder(TripBuild.ONBALL_VISITS, "visits", "After that: Fortress tour at 14:00")
    @Test fun lockedHealthInSearch() = lockedHealthSearch()

    /** The day in one list, on Chats and on the Timetable. */
    @Test fun oneListByDay() = day(TripBuild.ONBALL_DAY, "day", "Pick up the car") { show, opened ->
        show("timetable", "light", 1f)
        for (scaleValue in listOf(1f, 2f)) for (words in listOf("Sign the flat contract", "Send the meter reading", "Call about the keys")) {
            show("timetable", "light", scaleValue)
            page.waitUntil(10_000) { has(words) }
            page.onAllNodesWithText(words, substring = true).onFirst().performScrollTo()
            shot("android-day-timetable-$scaleValue-${words.substringAfterLast(' ')}")
        }
        show("chats", "light", 1f)
        page.waitUntil(10_000) { has("Pick up the car") }
        page.onAllNodesWithText("Pick up the car", substring = true).onFirst().performClick()
        page.waitUntil(10_000) { opened() != 0L }
    }
    /** The short card of a flight whose boarding pass is kept has that first. */
    @Test fun aBoardingPassOnChats() {
        TripBuild.todayOverride = java.time.LocalDate.of(2027, 2, 9); TripBuild.timeOverride = java.time.LocalTime.of(7, 0)
        day(TripBuild.FLIGHT_DAY, "boarding", "Boarding 11:00", { f -> runBlocking { TravelCodeStore.forPapers(ctx, folders.mailsOnce(f), folders.allFiles()) } }) { show, _ ->
            show("chats", "light", 1f)
            page.waitUntil(10_000) { has("Show boarding pass") }
            page.onAllNodesWithText("Show boarding pass").onFirst().performScrollTo().performClick()
            page.waitUntil(10_000) { (Links.wanted.value as? Place.Folder)?.at.orEmpty().startsWith(FolderSpot.ticket("")) }
            Links.wanted.value = null
        }
    }
    /** The evening before a flight, and what comes later when it is opened. */
    @Test fun theEveningBefore() = day(TripBuild.ONBALL_DAY_EVE, "eve", "NV 210") { show, _ ->
        page.onNodeWithText("Show all").performScrollTo().performClick()
        for ((look, scaleValue, tag) in appearances) { show("timetable", look, scaleValue); page.onAllNodesWithText("Return the car", substring = true).onLast().performScrollTo(); shot("android-later-$tag") }
    }
    @Test fun aCancelledTrainOnChats() = day(TripBuild.ONBALL_DAY_LOST, "lost", "ancelled") { _, _ -> }

    private fun day(seed: String, name: String, words: String, before: (Long) -> Unit = {}, then: (show: (String, String, Float) -> Unit, opened: () -> Long) -> Unit) {
        before(runBlocking { TripBuild.apply(ctx, seed, "light") })
        lateinit var vmChat: ChatVm; lateinit var vmApp: AppVm
        page.runOnIdle { vmChat = ChatVm(app, SavedStateHandle()); vmApp = AppVm(app) }
        var theme by mutableStateOf("light"); var scale by mutableFloatStateOf(1f); var tab by mutableStateOf("timetable"); var opened = 0L
        page.setContent {
            val d = LocalDensity.current
            val c = Configuration(LocalConfiguration.current).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides c) {
                CabooseTheme(theme) { Column(Modifier.fillMaxSize()) {
                    Box(Modifier.weight(1f)) {
                        if (tab == "chats") ChatsScreen(vmChat, markedId = null, onOpenChat = {}, onOpenTemporary = {}, onNewChat = {}, onDocument = {}, onOpenFolder = { f, _ -> opened = f })
                        else TimetableScreen(vmApp, Win(411, 900, scale), onSettings = {}, onOpenChat = {})
                    }
                    NavBar(tab, live = true) {}
                } }
            }
        }
        fun show(t: String, look: String, scaleValue: Float) = page.runOnIdle { theme = look; scale = scaleValue; tab = t }
        for (t in listOf("chats", "timetable")) for ((look, scaleValue, tag) in appearances) {
            show(t, look, scaleValue)
            page.waitUntil(10_000) { has(words) }
            shot("android-$name-$t-$tag")
        }
        then(::show) { opened }
    }

    /** The widget as the home screen draws it: the booking of tomorrow by its day, its kind and its time. */
    @Test fun theWidgetSaysKindAndTime() {
        val now = java.time.ZonedDateTime.of(2027, 3, 17, 10, 47, 0, 0, java.time.ZoneId.of("Europe/Berlin"))
        val model = WidgetLogic.build(signedIn = true, live = true, locked = false, automations = emptyList(), now = now, turnCount = 4, turnOverdue = 1,
            booked = DayList.Next("Check-out", "11:00", true, now.toInstant(), now.plusDays(1).toInstant()))
        var scale by mutableFloatStateOf(1f); var look by mutableStateOf(Configuration.UI_MODE_NIGHT_NO); var drawn: android.view.View? = null
        page.setContent { androidx.compose.runtime.key(scale, look) {
            androidx.compose.ui.viewinterop.AndroidView({ c ->
                val themed = c.createConfigurationContext(Configuration(c.resources.configuration).apply { fontScale = scale; uiMode = look })
                WidgetSync.views(themed, model, WidgetLogic.fit(180, scale)).apply(themed, android.widget.FrameLayout(themed)).also { drawn = it }
            }, Modifier.width(320.dp).height(180.dp))
        } }
        for ((theme, scaleValue, tag) in appearances) {
            page.runOnIdle { scale = scaleValue; look = if (theme == "dark") Configuration.UI_MODE_NIGHT_YES else Configuration.UI_MODE_NIGHT_NO }
            page.waitForIdle()
            assertEquals("cut at $tag", 0, drawn!!.findViewById<android.widget.TextView>(R.id.w_title).layout.getEllipsisCount(0))
            shot("android-widget-$tag")
        }
    }
}
