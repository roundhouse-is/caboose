package app.caboose.ui

import android.app.Application
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class Health2aUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private var id = 0L

    @Before fun clean(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        AppDb.get(ctx).queue().allOnce().forEach { AppDb.get(ctx).queue().delete(it.id) }
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = true) }
        AppLock.unlock(ctx)
        AppLock.install(ctx)
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        AppDb.get(ctx).queue().allOnce().forEach { AppDb.get(ctx).queue().delete(it.id) }
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        Locale.setDefault(Locale.US)
    }

    private fun show(theme: String = "light", scale: Float = 1f, what: @androidx.compose.runtime.Composable () -> Unit) = page.setContent {
        val d = LocalDensity.current
        CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) { CabooseTheme(theme) { what() } }
    }

    private fun seedHealth(): Long = runBlocking {
        val now = System.currentTimeMillis()
        id = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
        id
    }

    @Test fun collectMedicineOffersCollectedAndSaysPickUpBy() {
        Locale.setDefault(Locale.GERMANY)
        seedHealth()
        val now = System.currentTimeMillis(); val today = LocalDate.now()
        runBlocking {
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "medicine", value = "Metformin", words = "500 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = today.minusDays(5).toString(), needs = "5", stage = "collect", ordered = today.toString())))))
        }
        show(scale = 2f) { FolderPage(id) {} }
        page.waitUntil(8_000) { page.onAllNodesWithText("Pick up by", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Collected").performScrollTo().assertExists().performClick()
        page.waitUntil(10_000) { runBlocking { HealthOrders.parseInfo(dao.entriesOnce(id).single { it.kind == "medicine" }).stage == "order" } }
        page.waitForIdle()
        page.waitUntil(5_000) { page.onAllNodesWithText("Order by", substring = true).fetchSemanticsNodes().isNotEmpty() }
        assertTrue(runBlocking { dao.entriesOnce(id).single { it.kind == "medicine" }.id > 0 })
    }

    @Test fun medicineEditorTitlesTheMedicineAndSaveChanges() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = LocalDate.now().toString())))))
        }
        show(scale = 1f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("Ramipril 5 mg").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithContentDescription("Ramipril 5 milligrams", substring = true).performScrollTo().performSemanticsAction(SemanticsActions.OnClick)
        page.waitUntil(8_000) { page.onAllNodesWithText("Save changes").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("RAMIPRIL").assertExists()
        page.onNodeWithText("Save changes").assertExists()
        page.onAllNodesWithText("YOUR HEALTH").assertCountEquals(0)
    }

    @Test fun orderSheetKeepsCopyAndOrderedInFooterAndFoldsTheRequest() {
        seedHealth()
        val now = System.currentTimeMillis(); val today = LocalDate.now()
        runBlocking {
            dao.insertEntries(listOf(
                FolderEntry(folderId = id, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE, plan = HealthOrders.encodePractice(PracticeInfo(phone = "0221 5550100"))),
                FolderEntry(folderId = id, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = today.minusDays(22).toString(), needs = "5", stage = "order"))),
            ))
        }
        show(scale = 2f) { FolderPage(id) {} }
        page.waitUntil(8_000) { page.onAllNodesWithText("Order now").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Order now").performScrollTo().performClick()
        page.waitUntil(8_000) { page.onAllNodesWithText("Copy").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Copy").assertIsDisplayed()
        page.onNodeWithText("I ordered").assertIsDisplayed()
        page.onNodeWithText("More").performClick()
        page.waitForIdle()
        page.onNodeWithText("Less").assertExists()
    }

    @Test fun practicePartShowsNoticesAndReminds() {
        seedHealth()
        val now = System.currentTimeMillis(); val today = LocalDate.now()
        runBlocking {
            val p = FolderEntry(folderId = id, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                plan = HealthOrders.encodePractice(PracticeInfo(phone = "0221 5550100", page = "https://praxis-beispiel.example/aktuelles", title = "Aktuelles und Sprechzeiten", checked = now)))
            val entries = listOf(
                p,
                FolderEntry(folderId = id, kind = "notice", label = "closed", value = "Closed 24 Dec to 2 Jan", words = "q1", quote = "q1", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodeNotice(NoticeInfo("closed", "2026-12-24", "2027-01-02", "", "2026-12-14"))),
                FolderEntry(folderId = id, kind = "notice", label = "away", value = "Dr Lena Beispiel away 4 to 15 Jan", words = "q2", quote = "q2", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodeNotice(NoticeInfo("away", "2027-01-04", "2027-01-15", "Dr Lena Beispiel", "2026-12-14"))),
                FolderEntry(folderId = id, kind = "notice", label = "offer", value = "Flu jabs: ask at the desk", words = "q3", quote = "q3", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodeNotice(NoticeInfo("offer", "", "", "", "2026-12-14"))),
            )
            dao.insertEntries(entries)
        }
        show(scale = 2f) { FolderPage(id) {} }
        page.waitUntil(8_000) { page.onAllNodesWithText("THE PRACTICE").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("THE PRACTICE").performScrollTo().assertExists()
        page.onNodeWithText("Closed 24 Dec to 2 Jan").performScrollTo().assertExists()
        page.onAllNodesWithText("From its page, seen 14 Dec").fetchSemanticsNodes().let { assertTrue(it.size >= 3) }
        page.onNodeWithText("Remind me").performScrollTo().assertExists().performClick()
        page.waitUntil(8_000) { runBlocking { dao.entriesOnce(id).any { it.kind == "step" && it.words.startsWith("Ask about") } } }
        val step = runBlocking { dao.entriesOnce(id).single { it.kind == "step" } }
        assertEquals(today.plusDays(7).toString(), step.due)
    }

    @Test fun practicePartShowsAmberFailureAndRobotsRefusal() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            dao.insertEntries(listOf(FolderEntry(folderId = id, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                plan = HealthOrders.encodePractice(PracticeInfo(phone = "0221 5550100", page = "https://praxis-beispiel.example/", fault = HealthPage.ANSWERED, faultSince = java.time.LocalDate.parse("2026-12-15").atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli())))))
        }
        show(scale = 1f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("Could not read the practice page since Tue 15 Dec").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Change the page").assertExists()
    }

    @Test fun practicePartShowsRobotsRefusalAndHidesNotices() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            dao.insertEntries(listOf(
                FolderEntry(folderId = id, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodePractice(PracticeInfo(phone = "0221 5550100", page = "https://praxis-beispiel.example/", checked = now, fault = HealthPage.ROBOTS, faultSince = now))),
                FolderEntry(folderId = id, kind = "notice", label = "offer", value = "Flu jabs: ask at the desk", words = "q", quote = "q", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodeNotice(NoticeInfo("offer", "", "", "", "2026-12-14")))
            ))
        }
        val parsed = runBlocking { HealthOrders.parsePractice(dao.entriesOnce(id).first { it.kind == "person" }) }
        assertEquals("robots", parsed.fault)
        show(scale = 1f) { FolderPage(id) {} }
        page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.ROBOTS_REFUSED).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.ROBOTS_REFUSED).assertExists()
        page.onAllNodesWithText("Flu jabs: ask at the desk").assertCountEquals(0)
    }

    @Test fun medicineRowShowsTheClosureThatMovedItsOrderDay() {
        seedHealth()
        val now = System.currentTimeMillis()
        runBlocking {
            dao.insertEntries(listOf(
                FolderEntry(folderId = id, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = "2026-11-28", needs = "1", stage = "order"))),
                FolderEntry(folderId = id, kind = "notice", label = "closed", value = "Closed 24 Dec to 2 Jan", words = "q", quote = "q", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
                    plan = HealthOrders.encodeNotice(NoticeInfo("closed", "2026-12-24", "2027-01-02", "", "2026-12-14"))),
            ))
        }
        show(scale = 2f) { FolderPage(id) {} }
        page.waitUntil(5_000) { page.onAllNodesWithText("the practice is closed 24 Dec to 2 Jan", substring = true).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Order by Wed 23 Dec, the practice is closed 24 Dec to 2 Jan", substring = true).assertExists()
    }

    @Test fun practiceSheetShowsSeededSearchRowsPreviewAndUsePage() {
        var used = false
        val hits = listOf(
            HealthRead.PracticeHit("Praxis Beispiel", "Lindenweg 12, Musterstadt", "https://praxis-beispiel.example/", "Praxis Beispiel, Lindenweg 12, Musterstadt"),
            HealthRead.PracticeHit("Praxis am Beispielplatz", "Marktstraße 3, Musterstadt", "https://beispielplatz.example/", "Praxis am Beispielplatz, Marktstraße 3, Musterstadt"),
            HealthRead.PracticeHit("Hausarztpraxis Muster", "Bahnhofstraße 40, Neudorf", "https://muster.example/", "Hausarztpraxis Muster, Bahnhofstraße 40, Neudorf"),
        )
        val pv = HealthPage.Preview(hits[0], "https://praxis-beispiel.example/aktuelles", "Aktuelles und Sprechzeiten", wayQuote = "Rezepte bitten wir über unser Online-Formular oder telefonisch zwischen 10 und 12 Uhr anzufordern.", ways = listOf("form", "phone"), mail = "rezepte@praxis-beispiel.example")
        show(scale = 2f) {
            PracticeSheet(onClose = {}, current = null, folderId = id, canSearch = true, onSaved = { _, _ -> },
                seededHits = hits, previewFn = { pv }, usePage = { _, _, _, _, _ -> used = true })
        }
        page.waitUntil(8_000) { page.onAllNodesWithText("Praxis Beispiel").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Praxis am Beispielplatz").assertExists()
        page.onNodeWithText("Hausarztpraxis Muster").assertExists()
        page.onAllNodesWithText("This one")[0].performClick()
        page.waitUntil(8_000) { page.onAllNodesWithText("Use this page").fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText("Aktuelles und Sprechzeiten").assertExists()
        page.onNodeWithText("HOW IT TAKES REPEAT ORDERS").assertExists()
        page.onNodeWithText("Rezepte bitten wir über unser Online-Formular oder telefonisch zwischen 10 und 12 Uhr anzufordern.").assertExists()
        page.onNodeWithText("https://praxis-beispiel.example/aktuelles").assertExists()
        page.onNodeWithText("Use this page").performClick()
        page.waitForIdle()
        page.waitUntil(5_000) { used }
    }

    @Test fun practiceSheetWithoutWebSearchAsksForItsPage() {
        show(scale = 2f) { PracticeSheet(onClose = {}, current = null, folderId = id, canSearch = false, onSaved = { _, _ -> }) }
        page.waitUntil(5_000) { page.onAllNodesWithText(HealthWords.ITS_PAGE.uppercase()).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(HealthWords.ITS_PAGE.uppercase()).assertExists()
        page.onAllNodesWithText(HealthWords.FIND_IT).assertCountEquals(0)
    }
}
