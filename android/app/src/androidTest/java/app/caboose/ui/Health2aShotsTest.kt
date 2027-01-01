package app.caboose.ui

import android.app.Application
import android.graphics.Bitmap
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.agent.HealthBuild
import app.caboose.data.AppDb
import app.caboose.data.AppLock
import app.caboose.data.JobPick
import app.caboose.data.ModelJob
import app.caboose.data.ModelServer
import app.caboose.data.Prefs
import app.caboose.folders.*
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** Pictures of the round 2a and UX screens, light and dark, normal and largest text. */
class Health2aShotsTest {
    private val year = HealthBuild.noticeYear()
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val now = System.currentTimeMillis()
    private var folderId = 0L
    private var entries by mutableStateOf<List<FolderEntry>>(emptyList())
    private var theme by mutableStateOf("light")
    private var scale by mutableFloatStateOf(1f)
    private var screen by mutableStateOf("")

    @Before fun clean(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.US)
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = true) }
        AppLock.unlock(ctx); AppLock.install(ctx)
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        Locale.setDefault(Locale.US)
    }

    private fun seedPractice() = runBlocking {
        val fid = dao.insert(Folder(name = HealthWords.TITLE, state = Folder.KEPT, createdAt = now, checkedAt = now, seenAt = now, said = Folder.NONE, kind = Folder.HEALTH))
        folderId = fid
        val p = FolderEntry(folderId = fid, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodePractice(PracticeInfo(phone = "0221 5550100", phoneFromPage = true, page = "https://praxis-beispiel.example/aktuelles", title = "Aktuelles und Sprechzeiten", checked = now,
                way_quote = "Rezepte bitten wir über unser Online-Formular oder telefonisch zwischen 10 und 12 Uhr anzufordern.")))
        val n1 = FolderEntry(folderId = fid, kind = "notice", label = "closed", value = "Closed 24 Dec to 2 Jan", words = "q1", quote = "q1", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeNotice(NoticeInfo("closed", "${year - 1}-12-24", "$year-01-02", "", "${year - 1}-12-14")))
        val n2 = FolderEntry(folderId = fid, kind = "notice", label = "away", value = "Dr Lena Beispiel away 4 to 15 Jan", words = "q2", quote = "q2", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeNotice(NoticeInfo("away", "$year-01-04", "$year-01-15", "Dr Lena Beispiel", "${year - 1}-12-14")))
        val n3 = FolderEntry(folderId = fid, kind = "notice", label = "offer", value = "Flu jabs: ask at the desk", words = "q3", quote = "q3", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeNotice(NoticeInfo("offer", "", "", "", "${year - 1}-12-14")))
        val med = FolderEntry(folderId = fid, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = "2026-11-28", needs = "1", stage = "order")))
        val collect = FolderEntry(folderId = fid, kind = "medicine", value = "Metformin", words = "500 mg", quote = "", source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = LocalDate.now().minusDays(5).toString(), needs = "5", stage = "collect", ordered = LocalDate.now().toString())))
        val rows = dao.insertEntries(listOf(p, n1, n2, n3, med, collect))
        entries = runBlocking { dao.entriesOnce(fid) }
    }

    private fun capture(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun show() {
        val hits = listOf(
            HealthRead.PracticeHit("Praxis Beispiel", "Lindenweg 12, 50667 Musterstadt", "https://praxis-beispiel.example/", "Praxis Beispiel, Lindenweg 12, 50667 Musterstadt"),
            HealthRead.PracticeHit("Praxis am Beispielplatz", "Marktstraße 3, 50667 Musterstadt", "https://beispielplatz.example/", "Praxis am Beispielplatz, Marktstraße 3, 50667 Musterstadt"),
            HealthRead.PracticeHit("Hausarztpraxis Muster", "Bahnhofstraße 40, 50823 Neudorf", "https://muster.example/", "Hausarztpraxis Muster, Bahnhofstraße 40, 50823 Neudorf"),
        )
        val pv = HealthPage.Preview(hits[0], "https://praxis-beispiel.example/aktuelles", "Aktuelles und Sprechzeiten", wayQuote = "Rezepte bitten wir über unser Online-Formular oder telefonisch zwischen 10 und 12 Uhr anzufordern.", ways = listOf("form", "phone"), mail = "rezepte@praxis-beispiel.example")
        val state = FolderState(emptyList(), entries)
        val med = entries.firstOrNull { it.kind == "medicine" && it.value == "Ramipril" }
        val currentPractice = entries.firstOrNull { it.kind == "person" && it.label == "practice" }
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    when (screen) {
                        "practice-part" -> FolderPage(folderId, at = "care") {}
                        "medicine-row" -> FolderPage(folderId, at = "medicines") {}
                        "medicine-editor" -> if (med != null) MedicineSheet(folderId, state, med, "US", LocalDate.now(), {}, { _, _, _ -> }, {}, {}, {})
                        "order-sheet" -> if (med != null) OrderNowSheet(med, state, "DE", LocalDate.now(), onClose = {}, onOrdered = {})
                        "practice-find-results", "practice-find-page" -> PracticeSheet(onClose = {}, current = null, folderId = folderId, canSearch = true, onSaved = { _, _ -> }, seededHits = hits, previewFn = { pv }, usePage = { _, _, _, _, _ -> })
                        "practice-card" -> if (currentPractice != null) PracticeSheet(onClose = {}, current = currentPractice, folderId = folderId, canSearch = true, onSaved = { _, _ -> })
                    }
                }
            }
        }
    }

    private fun shots(label: String, setup: () -> Unit) {
        for (th in listOf("light", "dark")) for ((tag, sc) in listOf("normal" to 1f, "largest" to 2f)) {
            page.runOnIdle { screen = ""; theme = th; scale = sc }
            page.waitForIdle()
            page.runOnIdle { screen = label }
            setup()
            capture("$label-$th-$tag")
        }
    }

    @Test fun practiceAndChangedScreens() {
        seedPractice()
        show()
        shots("practice-part") {
            page.waitUntil(8_000) { page.onAllNodesWithText("THE PRACTICE").fetchSemanticsNodes().isNotEmpty() }
            runCatching { page.onNodeWithText("THE PRACTICE").performScrollTo() }
        }
        shots("medicine-row") {
            page.waitUntil(8_000) { page.onAllNodesWithText("Ramipril 5 mg").fetchSemanticsNodes().isNotEmpty() }
            runCatching { page.onNodeWithText("Metformin 500 mg").performScrollTo() }
        }
        shots("medicine-editor") {
            page.waitUntil(8_000) { page.onAllNodesWithText("Save changes").fetchSemanticsNodes().isNotEmpty() }
            runCatching { page.onNodeWithText(HealthWords.STOP_MEDICINE).performScrollTo() }
        }
        shots("order-sheet") {
            page.waitUntil(8_000) { page.onAllNodesWithText("Copy").fetchSemanticsNodes().isNotEmpty() }
        }
        shots("practice-find-results") {
            page.waitUntil(8_000) { page.onAllNodesWithText("Praxis am Beispielplatz").fetchSemanticsNodes().isNotEmpty() }
        }
        shots("practice-find-page") {
            page.waitUntil(8_000) { page.onAllNodesWithText("This one").fetchSemanticsNodes().isNotEmpty() }
            page.onAllNodesWithText("This one")[0].performClick()
            page.waitUntil(8_000) { page.onAllNodesWithText("Use this page").fetchSemanticsNodes().isNotEmpty() }
        }
        shots("practice-card") {
            page.waitUntil(8_000) { page.onAllNodesWithText("HOW IT TAKES REPEAT ORDERS").fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
