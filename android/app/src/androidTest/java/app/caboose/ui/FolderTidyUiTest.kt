package app.caboose.ui

import android.app.Application
import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.NavController
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.MockWebServer
import app.caboose.agent.Catalog
import app.caboose.agent.ListState
import app.caboose.agent.SavedList
import app.caboose.data.AppDb
import app.caboose.data.Conversation
import app.caboose.data.Message
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import app.caboose.net.RhModel
import app.caboose.surfaces.Links
import app.caboose.surfaces.Place
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.RecordedRequest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** Tidy up this folder: each row's change or Keep, reasons, Make changes with one Undo, and what a kept row teaches. */
class FolderTidyUiTest {
    @get:Rule val page = createComposeRule()
    private val ctx = InstrumentationRegistry.getInstrumentation().targetContext
    private val dao = FolderDesk.dao(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private var trip = 0L
    private var car = 0L
    private val server = MockWebServer()

    private fun ms(iso: String) = java.time.Instant.parse(iso).toEpochMilli()

    private fun models(decision: Boolean) {
        val l = if (decision) listOf(RhModel("decision", "decision", "Decision", alias = false, decision = true)) else listOf(RhModel("auto", "text", "Auto", alias = true, tools = true))
        Catalog.put(ModelServer.FIRST, SavedList(models = l, url = server.url("/").toString(), state = ListState.Full), keep = false)
    }

    private fun seedCore() = runBlocking<Unit> {
        dao.clear(); FolderDesk.start.value = null; TidyAllRun.reset()
        Catalog.forget(ModelServer.FIRST)
        Prefs.get(ctx).update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, server.url("/").toString(), "Mock")), jobs = emptyMap(), onboarded = true) }
        models(true)
        val now = System.currentTimeMillis()
        trip = dao.insert(Folder(name = "Trip to Lyon", state = Folder.KEPT, createdAt = 1000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        car = dao.insert(Folder(name = "Car service", state = Folder.KEPT, createdAt = 2000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        dao.insert(Folder(name = "Old taxi papers", state = Folder.CLOSED, createdAt = 500, checkedAt = now, said = Folder.NONE))
        val a = dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 1, messageId = "<garage@nordlicht.example>",
            sender = "service@garage-nordlicht.example", senderName = "Garage Nordlicht", subject = "Service due for CA-8841",
            at = ms("2026-12-10T09:00:00Z"), text = "Your car CA-8841 is due for service at the garage in Lyon.", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-10T09:01:00Z")))
        dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 2, messageId = "<taxi@taxis.example>",
            sender = "receipts@taxis-lyon.example", senderName = "Taxis Lyon", subject = "Your ride receipt",
            at = ms("2026-11-02T09:30:00Z"), text = "Thank you for riding with Taxis Lyon on 2 November 2026. Total paid: 18.40 EUR.", fits = "yes", place = FolderMail.IN, readAt = ms("2026-11-02T09:31:00Z")))
        val hotel = dao.insertMail(FolderMail(folderId = trip, account = "1", box = "all", uid = 3, messageId = "<hotel@rivage.example>",
            sender = "desk@hotel-rivage.example", senderName = "Hotel Rivage", subject = "Booking LY-20418",
            at = ms("2026-12-05T08:00:00Z"), text = "Hotel Rivage, Lyon. Check-in 12 March $spring, check-out 16 March $spring. Total paid: 410.00 EUR.", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-05T08:01:00Z"), byPerson = true))
        val c = dao.insertMail(FolderMail(folderId = car, account = "1", box = "all", uid = 4, messageId = "<car@nordlicht.example>",
            sender = "service@garage-nordlicht.example", senderName = "Garage Nordlicht", subject = "Booking CA-8841",
            at = ms("2026-12-01T09:00:00Z"), text = "We booked your car CA-8841 for service.", number = "CA-8841", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-01T09:01:00Z"), byPerson = true))
        dao.insertEntries(listOf(
            FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = hotel, kind = Leg.KIND, words = "Hotel Rivage", value = "$spring-03-12T15:00",
                quote = "Check-in 12 March $spring, check-out 16 March $spring.", at = ms("2026-12-05T08:00:00Z"),
                plan = Leg(type = Leg.STAY, name = "Hotel Rivage", from = Spot("Lyon", "LYS", zone = "Europe/Paris"), end = "$spring-03-16T11:00").text),
            FolderEntry(folderId = trip, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train home", value = "$spring-03-16T18:00",
                quote = "Train home on 16 March $spring at 18:00.", at = 1000,
                plan = Leg(type = Leg.TRAIN, number = "T1", from = Spot("Lyon", "LYS"), to = Spot("Paris", "PAR"), end = "$spring-03-16T22:00").text),
            FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = hotel, kind = "money", label = "paid", words = "Hotel Rivage",
                value = "410.00 EUR", quote = "Total paid: 410.00 EUR.", at = ms("2026-12-05T08:00:00Z"),
                plan = FolderExpenses.encodeInfo(ExpenseInfo(day = "$spring-03-12", merchant = "Hotel Rivage"))),
            FolderEntry(folderId = trip, source = FolderEntry.MAIL, sourceId = a, kind = "number", label = "booking", words = "Booking number",
                value = "CA-8841", quote = "Your car CA-8841 is due for service at the garage in Lyon.", at = ms("2026-12-10T09:00:00Z")),
            FolderEntry(folderId = trip, source = FolderEntry.SAID, sourceId = 900, kind = "event", words = "Called the garage", quote = "I called the garage today",
                at = ms("2026-12-14T10:00:00Z"), fix = FolderEntry.MINE, fixedAt = ms("2026-12-14T10:00:00Z")),
            FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = c, kind = "number", label = "booking", words = "Booking number",
                value = "CA-8841", quote = "We booked your car CA-8841 for service.", at = ms("2026-12-01T09:00:00Z")),
            FolderEntry(folderId = car, source = FolderEntry.MAIL, sourceId = c, kind = "step", who = "them", words = "Garage Nordlicht services the car",
                quote = "We booked your car CA-8841 for service.", at = ms("2026-12-01T09:00:00Z"), due = due.toString()),
        ))
    }

    /** The trip to Lyon is from 12 to 16 March in the next year in which that is ahead of the day of the run. After it, its folder is one to close. */
    private val spring get() = LocalDate.now().let { if (it < LocalDate.of(it.year, 3, 12)) it.year else it.year + 1 }
    /** Ahead of the day of the run, or the line says "was due". */
    private val due = LocalDate.now().plusDays(3)
    private fun dueWords(short: Boolean) = due.format(DateTimeFormatter.ofPattern((if (short) "EEE d MMM" else "EEEE d MMMM") + if (due.year != LocalDate.now().year) " yyyy" else "", Locale.ENGLISH))

    @Before fun seed(): Unit = runBlocking<Unit> {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(404).setBody("{}")
        }
        server.start()
        seedCore()
    }
    @After fun clean(): Unit = runBlocking<Unit> { TidyAllRun.reset(); dao.clear(); Prefs.get(ctx).update { it.copy(servers = emptyList()) }; Catalog.forget(ModelServer.FIRST); server.close() }

    private fun show(theme: String, scale: Float, id: Long = trip) = page.setContent {
        val d = LocalDensity.current
        val c = LocalConfiguration.current
        val config = Configuration(c).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides config) {
            CabooseTheme(theme) { Box(Modifier.fillMaxSize().background(C.bg)) { FolderPage(id) {} } }
        }
    }
    private fun showShelf(theme: String, scale: Float) = page.setContent {
        val d = LocalDensity.current
        val c = LocalConfiguration.current
        val config = Configuration(c).apply { fontScale = scale }
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides config) {
            CabooseTheme(theme) { Box(Modifier.fillMaxSize().background(C.bg).padding(horizontal = 16.dp)) { FolderShelf(home = true, modifier = Modifier.fillMaxSize()) } }
        }
    }
    private fun shot(name: String) {
        if (!shots) return; page.waitForIdle()
        val b = page.onRoot().captureToImage().asAndroidBitmap()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }
    private fun openTidy(tag: String? = null) {
        page.waitUntil(5_000) { page.onAllNodesWithContentDescription("More for this folder").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("More for this folder").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Tidy up this folder").fetchSemanticsNodes().isNotEmpty() }
        if (tag != null) {
            shot("tidy-$tag-0-entry")
            if (tag.endsWith("largest")) {
                page.onNodeWithText("Delete folder").performScrollTo().assertExists()
                shot("tidy-$tag-0-entry-end")
            }
        }
        page.onNodeWithText("Tidy up this folder").performScrollTo().performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 suggestions. Nothing changes until you say so.").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun openTidyExpectNothing() {
        page.onNodeWithContentDescription("More for this folder").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Tidy up this folder").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Tidy up this folder").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("This folder looks right. Nothing to change.").fetchSemanticsNodes().isNotEmpty() }
    }

    private fun tour(theme: String, scale: Float, tag: String) {
        show(theme, scale)
        openTidy(tag)
        page.onNodeWithText("Move").assertExists(); page.onNodeWithText("Take out").assertExists()
        if (scale == 1f) {
            val notNow = page.onNodeWithText("Not now").fetchSemanticsNode().boundsInRoot
            val make = page.onNodeWithText("Make 2 changes").fetchSemanticsNode().boundsInRoot
            org.junit.Assert.assertTrue("Make 2 changes (${make.left}) sits right of Not now (${notNow.right})", make.left >= notNow.right)
        }
        shot("tidy-$tag-1-list")
        if (tag.endsWith("largest")) {
            page.onNodeWithText("Take out").performScrollTo().assertExists()
            shot("tidy-$tag-1-list-end")
        }
        page.onNodeWithText("Keep in this folder").performScrollTo().performClick()
        page.onNodeWithText("Make 1, keep 1").assertExists()
        page.onNodeWithText("Keep in this folder").assertIsSelected()
        shot("tidy-$tag-1-list-keep")
        page.onNodeWithText("Take out").performScrollTo().performClick()
        page.onNodeWithText("Make 2 changes").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 changes made.").fetchSemanticsNodes().isNotEmpty() }
        shot("tidy-$tag-2-done")
        page.onNodeWithText("Undo").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 suggestions. Nothing changes until you say so.").fetchSemanticsNodes().isNotEmpty() }
        shot("tidy-$tag-4-undone")
    }
    @Test fun tidyLightNormal() = tour("light", 1f, "light-normal")
    @Test fun tidyDarkNormal() = tour("dark", 1f, "dark-normal")
    @Test fun tidyLightLargest() = tour("light", 2f, "light-largest")
    @Test fun tidyDarkLargest() = tour("dark", 2f, "dark-largest")

    private fun zeroTour(theme: String, scale: Float, tag: String) {
        show(theme, scale)
        openTidy()
        page.onNodeWithText("Keep here").performClick()
        page.onNodeWithText("Make 1, keep 1").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("1 change made.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("1 taken out, 1 kept.").assertExists()
        page.onNodeWithText("Done").performClick()
        openTidyExpectNothing()
        shot("tidy-$tag-3-zero")
    }
    @Test fun zeroLightNormal() = zeroTour("light", 1f, "light-normal")
    @Test fun zeroDarkNormal() = zeroTour("dark", 1f, "dark-normal")
    @Test fun zeroLightLargest() = zeroTour("light", 2f, "light-largest")
    @Test fun zeroDarkLargest() = zeroTour("dark", 2f, "dark-largest")

    /** Keep on every row: the main button still acts, records each keep and closes, and the next Tidy up asks nothing. */
    @Test fun keepEverythingRecordsAndCloses() {
        show("light", 1f)
        openTidy()
        page.onNodeWithText("Keep here").performClick()
        page.onNodeWithText("Keep in this folder").performClick()
        page.onNodeWithText("Keep as it is").assertIsEnabled().performClick()
        page.waitUntil(10_000) { page.onAllNodesWithContentDescription("More for this folder").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { runBlocking { dao.mailsOnce(trip).filter { it.messageId in setOf("<garage@nordlicht.example>", "<taxi@taxis.example>") }.all { it.byPerson && it.place == FolderMail.IN } } }
        openTidyExpectNothing()
    }

    /** Looking at a mail is a way out of the list: back leads to it, with the answers that were given. */
    @Test fun aLookAtAMailKeepsTheAnswers() {
        show("light", 1f)
        openTidy()
        page.onNodeWithText("Keep in this folder").performScrollTo().performClick()
        page.onNodeWithText("Make 1, keep 1").assertExists()
        page.onNodeWithText("Dated 2 November 2026; the trip is 12 to 16 March $spring").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Make 1, keep 1").fetchSemanticsNodes().isEmpty() }
        back()
        page.waitUntil(10_000) { page.onAllNodesWithText("Make 1, keep 1").fetchSemanticsNodes().isNotEmpty() }
    }

    /** The pages of the way back that these tests need. The list of folders stands where Chats is. */
    private fun app(exchange: ChatVm? = null, appVm: AppVm? = null, start: String = ChatNav.CHATS, owner: () -> ViewModelStoreOwner? = { null }, set: (@Composable () -> Unit) -> Unit = { page.setContent(it) }) = set {
        CompositionLocalProvider(LocalViewModelStoreOwner provides (owner() ?: LocalViewModelStoreOwner.current!!)) {
            val n = rememberNavController(); view = androidx.compose.ui.platform.LocalView.current
            SideEffect { nav = n }
            LaunchedEffect(Unit) { Links.wanted.collect { p -> if (p is Place.Folder) { Links.wanted.value = null; ChatNav.openFolder(n, p.id) } } }
            CabooseTheme("light") { CabooseNavHost(n, start) {
                composable(ChatNav.CHATS) { FoldersPage {} }
                composable(ChatNav.CHAT) { androidx.compose.material3.Text("A chat") }
                composable("folder/{id}?at={at}") { e -> FolderPage(e.arguments!!.getString("id")!!.toLong(), e.arguments!!.getString("at").orEmpty(), exchange, appVm) {} }
            } }
        }
    }
    private lateinit var nav: NavController
    private fun shown(text: String) = page.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
    private fun wait(text: String) = try { page.waitUntil(10_000) { shown(text) } } catch (e: ComposeTimeoutException) { throw AssertionError("no \"$text\" among " + page.onAllNodes(SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.Text)).fetchSemanticsNodes().map { it.config[androidx.compose.ui.semantics.SemanticsProperties.Text].joinToString() }, e) }
    private fun onFolder() = page.waitUntil(10_000) { page.onAllNodesWithContentDescription("More for this folder").fetchSemanticsNodes().isNotEmpty() }
    private val taxi = "Dated 2 November 2026; the trip is 12 to 16 March $spring"
    /** Tidy up of all folders, with the taxi kept, and a look at the folder of that row. */
    private fun lookAtAFolder() {
        wait("Tidy up all folders"); page.onNodeWithText("Tidy up all folders").performClick()
        wait("Make 2 changes")
        page.onNodeWithText("Keep in this folder").performScrollTo().performClick()
        page.onNodeWithText(taxi).performScrollTo().performClick()
        onFolder()
        page.onNodeWithText("Make 1, keep 1").assertDoesNotExist()
    }

    /** From the Folders page the look is the page of the folder. */
    @Test fun aLookAtAFolderKeepsTheAnswers() {
        app(); lookAtAFolder(); back(); wait("Make 1, keep 1")
    }

    /** A notice opens a chat, or a tap leads to the list of chats: the list of Tidy up does not come up later over it. */
    @Test fun goingElsewhereFromALookEndsTheList() {
        app(); lookAtAFolder()
        page.runOnIdle { ChatNav.noticeChat(nav) }; wait("A chat")
        back(); wait("Tidy up all folders"); page.waitForIdle()
        page.onNodeWithText("Make 1, keep 1").assertDoesNotExist()
        lookAtAFolder()
        page.runOnIdle { ChatNav.toChatList(nav) }; wait("Tidy up all folders"); page.waitForIdle()
        page.onNodeWithText("Make 1, keep 1").assertDoesNotExist()
    }

    /** The answers are gone once Android ended the app, so the list stays shut and reads nothing. */
    @Test fun afterTheAppWasEndedTheListIsShut() {
        val owner = mutableStateOf(store()); val restore = StateRestorationTester(page)
        app(owner = { owner.value }, set = { restore.setContent(it) })
        wait("Tidy up all folders"); page.onNodeWithText("Tidy up all folders").performClick(); wait("Make 2 changes")
        page.runOnIdle { TidyAllRun.reset(); owner.value = store() }
        restore.emulateSavedInstanceStateRestore()
        page.waitForIdle()
        page.onNodeWithText("Not now").assertDoesNotExist()
        assertEquals(TidyAllState.Idle, TidyAllRun.state)
    }
    private fun store() = object : ViewModelStoreOwner { override val viewModelStore = ViewModelStore() }

    /** A folder with nothing open and only an old mail, which Tidy up wants to close. */
    private fun quiet(): Long = runBlocking {
        dao.clear()
        val f = dao.insert(Folder(name = "Boiler repair", state = Folder.KEPT, createdAt = 1000, checkedAt = System.currentTimeMillis(), seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
        dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 9, messageId = "<boiler@heat.example>", sender = "desk@heat.example", senderName = "Heat", subject = "Thank you",
            at = ms("2026-03-10T09:00:00Z"), text = "The boiler is repaired.", fits = "yes", place = FolderMail.IN, readAt = ms("2026-03-10T09:01:00Z"), byPerson = true))
        f
    }
    private val old = "Nothing open, no mail since 10 March"

    /** A row about the folder that the list lies over: the list goes and the folder is there. */
    @Test fun aRowAboutThisFolderShowsIt() {
        val id = quiet(); app(start = "folder/$id?at=")
        onFolder(); page.onNodeWithContentDescription("More for this folder").performClick()
        wait("Tidy up this folder"); page.onNodeWithText("Tidy up this folder").performScrollTo().performClick()
        wait(old); page.onNodeWithText(old).performClick()
        page.waitUntil(5_000) { !shown(old) }
        onFolder()
    }

    /** The same from the card in the sheet of a question about that folder, where a look at another one keeps the answers. */
    @Test fun aRowOfTheCardInAQuestionShowsItsFolder() {
        val id = quiet(); val chats = AppDb.get(ctx).dao(); val now = System.currentTimeMillis(); val chat = "tidy-question"
        runBlocking {
            chats.upsert(Conversation(chat, "Is it done?", now, now, folder = id))
            chats.insert(Message(conversationId = chat, role = "user", content = "Is it done?", createdAt = now))
            chats.insert(Message(conversationId = chat, role = "assistant", content = FolderTool.tidyCard(1), createdAt = now + 1, kind = FolderTool.KIND))
        }
        // The app model reads the list of models again by itself.
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse =
                if (request.path.orEmpty().endsWith("/models")) MockResponse().setBody("""{"object":"list","data":[{"id":"auto","modality":"text"},{"id":"decision","modality":"decision"}]}""")
                else MockResponse().setResponseCode(404).setBody("{}")
        }
        val models = ViewModelStore()
        try {
            val application = ctx.applicationContext as Application; lateinit var a: AppVm; lateinit var c: ChatVm
            page.runOnIdle { a = AppVm(application); c = ChatVm(application, SavedStateHandle()); models.put("app", a); models.put("chat", c) }
            app(c, a, start = "folder/$id?at=ask:$chat")
            wait("Look at the changes"); page.onNodeWithText("Look at the changes").performClick()
            wait(old); page.onNodeWithText(old).performClick()
            page.waitUntil(5_000) { !shown(old) }
            wait("Look at the changes")
        } finally { page.runOnIdle { models.clear() }; runBlocking { chats.deleteMessages(chat); chats.deleteConversation(chat) } }
    }
    private var view: android.view.View? = null
    /** The key goes to the window in front, which is the page again only once the list over it is gone. */
    private fun back() { page.waitForIdle(); page.waitUntil(10_000) { view?.hasWindowFocus() != false }; InstrumentationRegistry.getInstrumentation().sendKeyDownUpSync(android.view.KeyEvent.KEYCODE_BACK) }

    private fun offlineTour(theme: String, scale: Float, tag: String) {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse = MockResponse().setResponseCode(500).setBody("{}")
        }
        val id = runBlocking {
            dao.clear(); TidyAllRun.reset()
            val f = dao.insert(Folder(name = "Warranty claim", state = Folder.KEPT, createdAt = 1000, checkedAt = System.currentTimeMillis(), seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
            dao.insertMail(FolderMail(folderId = f, account = "1", box = "all", uid = 1, messageId = "<warranty@shop.example>",
                sender = "help@shop.example", senderName = "Shop", subject = "Your warranty", at = ms("2026-12-10T09:00:00Z"),
                text = "Your warranty is open.", fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-10T09:01:00Z")))
            f
        }
        show(theme, scale, id)
        page.waitUntil(5_000) { page.onAllNodesWithContentDescription("More for this folder").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("More for this folder").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Tidy up this folder").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Tidy up this folder").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("Your server cannot be reached. Moving by hand works.").fetchSemanticsNodes().isNotEmpty() }
        shot("tidy-$tag-3-offline")
    }
    @Test fun offlineLightNormal() = offlineTour("light", 1f, "light-normal")
    @Test fun offlineDarkNormal() = offlineTour("dark", 1f, "dark-normal")
    @Test fun offlineLightLargest() = offlineTour("light", 2f, "light-largest")
    @Test fun offlineDarkLargest() = offlineTour("dark", 2f, "dark-largest")

    // ---- tidy up all folders, from the Folders shelf

    private fun openTidyAll() {
        page.onNodeWithContentDescription("Tidy up all folders").assertExists()
        page.onNodeWithText("Tidy up").assertExists()
        page.onNodeWithContentDescription("Tidy up all folders").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 suggestions. Nothing changes until you say so.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Move").assertExists(); page.onNodeWithText("Take out").assertExists()
        page.onNodeWithText("Its booking number CA-8841 is the one in Car service").assertExists()
        page.onNodeWithText("Dated 2 November 2026; the trip is 12 to 16 March $spring").assertExists()
    }
    @Test fun tidyAllFromTheFoldersPage() {
        page.setContent { CabooseTheme("light") { FoldersPage {} } }
        page.waitUntil(5_000) { page.onAllNodesWithText("Tidy up all folders").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Looks again at every open folder").assertExists()
        page.onNodeWithText("Tidy up all folders").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 suggestions. Nothing changes until you say so.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Not now").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("2 changes to look at").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Tidy up all folders").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 suggestions. Nothing changes until you say so.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Make 2 changes").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 changes made.").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { runBlocking { dao.mailsOnce(car).any { it.messageId == "<garage@nordlicht.example>" && it.place == FolderMail.IN } && dao.mailsOnce(trip).any { it.messageId == "<taxi@taxis.example>" && it.place == FolderMail.OUT } } }
    }
    private fun allTour(theme: String, scale: Float, tag: String) {
        showShelf(theme, scale)
        page.onNodeWithContentDescription("Tidy up all folders").assertExists()
        page.onNodeWithText("Tidy up").assertExists()
        if (scale > 1.3f) {
            page.onNodeWithText("Their turn,", useUnmergedTree = true).assertExists()
            page.onNodeWithText("by ${dueWords(short = true)}", useUnmergedTree = true).assertExists()
        } else page.onNodeWithText("Their turn, by ${dueWords(short = false)}", useUnmergedTree = true).assertExists()
        page.onNodeWithText("All folders", useUnmergedTree = true, substring = true).assertExists()
        shot("tidy-all-$tag-1-shelf")
        openTidyAll()
        shot("tidy-all-$tag-2-list")
        if (tag.endsWith("largest")) {
            page.onNodeWithText("Take out").performScrollTo().assertExists()
            shot("tidy-all-$tag-2-list-end")
        }
        page.onNodeWithText("Not now").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("2 changes to look at").fetchSemanticsNodes().isNotEmpty() }
        shot("tidy-all-$tag-3-shelf-ready")
        page.onNodeWithText("Tidy up all folders").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 suggestions. Nothing changes until you say so.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Make 2 changes").performClick()
        page.waitUntil(10_000) { page.onAllNodesWithText("2 changes made.").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Done").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Tidy up").fetchSemanticsNodes().isNotEmpty() }
        page.waitUntil(5_000) { page.onAllNodesWithText("2 changes made.").fetchSemanticsNodes().isNotEmpty() }
        shot("tidy-all-$tag-4-shelf-done")
    }
    @Test fun tidyAllLightNormal() = allTour("light", 1f, "light-normal")
    @Test fun tidyAllDarkNormal() = allTour("dark", 1f, "dark-normal")
    @Test fun tidyAllLightLargest() = allTour("light", 2f, "light-largest")
    @Test fun tidyAllDarkLargest() = allTour("dark", 2f, "dark-largest")

    private fun emptyTour(theme: String, scale: Float, tag: String) {
        runBlocking { dao.clear() }
        showShelf(theme, scale)
        page.onNodeWithText("A folder keeps one matter", substring = true).assertExists()
        shot("tidy-all-$tag-5-empty-shelf")
    }
    @Test fun emptyLightNormal() = emptyTour("light", 1f, "light-normal")
    @Test fun emptyDarkNormal() = emptyTour("dark", 1f, "dark-normal")
    @Test fun emptyLightLargest() = emptyTour("light", 2f, "light-largest")
    @Test fun emptyDarkLargest() = emptyTour("dark", 2f, "dark-largest")

    // ---- slice 4: trip receipts judged by the decision model

    private fun receiptsTour(theme: String, scale: Float, tag: String) {
        val now = System.currentTimeMillis()
        val id = runBlocking {
            dao.clear()
            val t = dao.insert(Folder(name = "Trip to Lyon", state = Folder.KEPT, createdAt = now - 10000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
            val hotel = dao.insertMail(FolderMail(folderId = t, account = "1", box = "all", uid = 1, messageId = "<hotel@rivage.example>",
                sender = "desk@hotel-rivage.example", senderName = "Hotel Rivage", subject = "Booking LY-20418",
                at = ms("2026-12-05T08:00:00Z"), text = "Hotel Rivage, Lyon. Check-in 12 December 2026, check-out 16 December 2026. Total paid: 410.00 EUR.",
                fits = "yes", place = FolderMail.IN, readAt = ms("2026-12-05T08:01:00Z"), filesAt = ms("2026-12-05T08:01:00Z"), byPerson = true))
            dao.insertEntries(listOf(
                FolderEntry(folderId = t, source = FolderEntry.MAIL, sourceId = hotel, kind = Leg.KIND, words = "Hotel Rivage",
                    value = "2026-12-12T15:00", quote = "Check-in 12 December 2026, check-out 16 December 2026.",
                    at = ms("2026-12-05T08:00:00Z"),
                    plan = Leg(type = Leg.STAY, name = "Hotel Rivage", from = Spot("Lyon", "LYS", zone = "Europe/Paris"), end = "2026-12-16T11:00").text),
                FolderEntry(folderId = t, source = FolderEntry.ADDED, kind = Leg.KIND, words = "Train home", value = "2026-12-16T18:00",
                    quote = "Train home on 16 December 2026 at 18:00.", at = ms("2026-12-10T08:00:00Z"),
                    plan = Leg(type = Leg.TRAIN, number = "T1", from = Spot("Lyon", "LYS", zone = "Europe/Paris"), to = Spot("Paris", "PAR"), end = "2026-12-16T22:00").text),
            ))
            val offer = ReceiptOffer(
                account = "1", box = "all", uid = 9, messageId = "<taxi@taxis-lyon.example>",
                subject = "Your ride receipt", sender = "receipts@taxis-lyon.example",
                senderName = "Taxis Lyon", at = ms("2026-12-14T21:15:00Z"), amount = "18.40 EUR",
            )
            dao.setTold(t, FolderTold.write(FolderTold(receipts = listOf(offer))))
            t
        }
        show(theme, scale, id)
        page.onNodeWithText("Receipt found from your trip days").performScrollTo().assertExists()
        page.onNodeWithText("Taxis Lyon, 18.40 EUR").assertExists()
        page.onNodeWithText("Not this").performScrollTo().assertExists()
        if (!tag.endsWith("largest")) {
            val notThis = page.onNodeWithText("Not this").fetchSemanticsNode().boundsInRoot
            val add = page.onAllNodesWithText("Add").fetchSemanticsNodes()
                .map { it.boundsInRoot }
                .single { it.center.y in notThis.top..notThis.bottom }
            org.junit.Assert.assertTrue("Add (${add.left}) sits right of Not this (${notThis.right})", add.left >= notThis.right)
        }
        shot("receipts-$tag-1-offered")
        page.onNodeWithText("Not this").performScrollTo().performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Receipt found from your trip days").fetchSemanticsNodes().isEmpty() }
        shot("receipts-$tag-2-none")
    }
    @Test fun receiptsMultipleAndNoMerchant() {
        val now = System.currentTimeMillis()
        val id = runBlocking {
            dao.clear()
            val t = dao.insert(Folder(name = "Trip to Lyon", state = Folder.KEPT, createdAt = now - 10000, checkedAt = now, seenAt = Long.MAX_VALUE / 2, said = Folder.NONE))
            val offers = listOf(
                ReceiptOffer(
                    account = "1", box = "all", uid = 9, messageId = "<taxi@taxis-lyon.example>",
                    subject = "Your ride receipt", sender = "receipts@taxis-lyon.example",
                    senderName = "Taxis Lyon", at = ms("2026-12-14T21:15:00Z"), amount = "18.40 EUR",
                ),
                ReceiptOffer(
                    account = "1", box = "all", uid = 10, messageId = "<news@relay.example>",
                    subject = "Your newsletter receipt", sender = "billing@relay.example",
                    senderName = "billing@relay.example [via Relay]", at = ms("2026-12-15T09:10:00Z"), amount = "8.40 EUR",
                ),
            )
            dao.setTold(t, FolderTold.write(FolderTold(receipts = offers)))
            t
        }
        show("light", 1f, id)
        page.onNodeWithText("2 receipts found from your trip days").performScrollTo().assertExists()
        page.onNodeWithText("Taxis Lyon, 18.40 EUR").assertExists()
        page.onNodeWithText("Your newsletter receipt, 8.40 EUR").assertExists()
        val notThese = page.onNodeWithText("Not these").fetchSemanticsNode().boundsInRoot
        val addBoth = page.onNodeWithText("Add both").fetchSemanticsNode().boundsInRoot
        org.junit.Assert.assertTrue("Add both (${addBoth.left}) sits right of Not these (${notThese.right})", addBoth.left >= notThese.right)
    }
    @Test fun receiptsLightNormal() = receiptsTour("light", 1f, "light-normal")
    @Test fun receiptsDarkNormal() = receiptsTour("dark", 1f, "dark-normal")
    @Test fun receiptsLightLargest() = receiptsTour("light", 2f, "light-largest")
    @Test fun receiptsDarkLargest() = receiptsTour("dark", 2f, "dark-largest")

    // ---- slice 6: in-chat cards

    private fun chatTour(theme: String, scale: Float, tag: String) {
        val now = System.currentTimeMillis()
        val tripFolder = Folder(id = trip, name = "Trip to Lyon", state = Folder.KEPT, createdAt = now, checkedAt = now, said = Folder.NONE)
        val moveR = FolderMoveReceipt(
            from = trip, to = car, fromName = "Trip to Lyon", toName = "Car service",
            oldFrom = tripFolder, oldTo = Folder(id = car, name = "Car service", state = Folder.KEPT, createdAt = now, checkedAt = now, said = Folder.NONE),
        )
        val initial = FolderReceipt(folder = trip, createdAt = now, action = "move", mailTitle = "Service due for CA-8841", move = moveR)
        val showMoveState = androidx.compose.runtime.mutableStateOf(false)
        val undoneState = androidx.compose.runtime.mutableStateOf(false)
        page.setContent {
            val d = LocalDensity.current
            val c = LocalConfiguration.current
            val config = Configuration(c).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides config) {
                CabooseTheme(theme) {
                    androidx.compose.foundation.layout.Column(
                        Modifier.fillMaxSize().background(C.bg).padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        FolderCard(FolderTool.tidyCard(2))
                        if (showMoveState.value) {
                            ReceiptPanel(tripFolder, initial.copy(undone = undoneState.value), emptyList(), onUndo = { undoneState.value = true })
                        }
                    }
                }
            }
        }
        page.onNodeWithText("Tidy up: 2 changes to look at").assertExists()
        shot("chat-$tag-1-tidy-card")
        page.runOnIdle { showMoveState.value = true }
        page.waitUntil(5_000) { page.onAllNodesWithText("Moved to Car service").fetchSemanticsNodes().isNotEmpty() }
        shot("chat-$tag-2-move-receipt")
        page.onNodeWithText("Undo").performClick()
        page.waitUntil(5_000) { page.onAllNodesWithText("Moved back").fetchSemanticsNodes().isNotEmpty() }
        shot("chat-$tag-3-move-undone")
    }
    @Test fun chatLightNormal() = chatTour("light", 1f, "light-normal")
    @Test fun chatDarkNormal() = chatTour("dark", 1f, "dark-normal")
    @Test fun chatLightLargest() = chatTour("light", 2f, "light-largest")
    @Test fun chatDarkLargest() = chatTour("dark", 2f, "dark-largest")
}
