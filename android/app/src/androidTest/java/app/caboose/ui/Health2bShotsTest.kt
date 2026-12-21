package app.caboose.ui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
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
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.time.LocalDate
import java.util.Locale

/** Pictures of round 2b screens, light and dark, normal and largest text. */
class Health2bShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private val fontTag = InstrumentationRegistry.getArguments().getString("fontTag") ?: "both"
    private val now = System.currentTimeMillis()
    private var folderId = 0L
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

    /** Brings [text] into view. A sheet or dialog is a window of its own that takes its text size from the system, not from the LocalDensity set here, so the button scrolls with the page only when the system text is large too. */
    private fun reach(text: String) {
        if (page.onAllNodes(hasText(text) and hasAnyAncestor(hasScrollAction())).fetchSemanticsNodes().isNotEmpty()) page.onNodeWithText(text).performScrollTo()
        page.onNodeWithText(text).assertIsDisplayed()
    }

    private fun capture(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun shoot(label: String, after: ((theme: String, tag: String) -> Unit)? = null, setup: () -> Unit = {}) {
        val scales = when (fontTag) {
            "normal" -> listOf("normal" to 1f)
            "largest" -> listOf("largest" to 2f)
            else -> listOf("normal" to 1f, "largest" to 2f)
        }
        for (th in listOf("light", "dark")) for ((tag, sc) in scales) {
            page.runOnIdle { screen = ""; theme = th; scale = sc }
            page.waitForIdle()
            page.runOnIdle { screen = label }
            setup()
            capture("$label-$th-$tag")
            after?.invoke(th, tag)
        }
    }

    @Test fun slice2b1OrderWays() {
        val today = LocalDate.now()
        val med = FolderEntry(id = 10, folderId = 1, kind = "medicine", value = "Ramipril", words = "5 mg", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "1", pack = "28", began = today.minusDays(20).toString(), needs = "5", stage = "order")))
        val formPractice = FolderEntry(id = 11, folderId = 1, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodePractice(PracticeInfo(phone = "0221 5550100", page = "https://praxis-beispiel.example/aktuelles", form = "https://praxis-beispiel.example/rezept", ways = listOf("form"))))
        val mailPractice = FolderEntry(id = 12, folderId = 1, kind = "person", label = "practice", value = "Praxis Beispiel", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodePractice(PracticeInfo(phone = "0221 5550100", mail = "rezepte@praxis-beispiel.example", ways = listOf("mail"))))
        val formState = FolderState(emptyList(), listOf(med, formPractice))
        val mailState = FolderState(emptyList(), listOf(med, mailPractice))
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    when (screen) {
                        "order-form" -> OrderNowSheet(med, formState, "DE", today, hasMailbox = false, onClose = {}, onOrdered = {})
                        "order-mail" -> OrderNowSheet(med, mailState, "DE", today, hasMailbox = true, initialDraftOpen = false, onClose = {}, onOrdered = {})
                        "order-mail-draft" -> OrderNowSheet(med, mailState, "DE", today, hasMailbox = true, initialDraftOpen = true, previewSenderAddress = "sam@example.org", onClose = {}, onOrdered = {})
                    }
                }
            }
        }
        shoot("order-form", after = { th, tag ->
            if (th == "light" && tag == "largest") {
                reach(HealthWords.I_ORDERED)
                capture("order-form-light-largest-end")
            }
        }) {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.OPEN_THE_FORM).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("order-mail", after = { th, tag ->
            if (th == "light" && tag == "largest") {
                reach(HealthWords.I_ORDERED)
                capture("order-mail-light-largest-end")
            }
        }) {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.WRITE_TO_PRACTICE).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("order-mail-draft") {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.SEND_THIS_MAIL, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun slice2b2Redeem() {
        val today = LocalDate.now()
        val met = FolderEntry(id = 20, folderId = 1, kind = "medicine", value = "Metformin", words = "500 mg", quote = "",
            source = FolderEntry.ADDED, sourceId = 0, at = now, fix = FolderEntry.MINE,
            plan = HealthOrders.encodeInfo(MedicineInfo(per_day = "2", pack = "100", began = today.minusDays(45).toString(), needs = "5", stage = "collect", ordered = today.toString())))
        val state = FolderState(emptyList(), listOf(met))
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    val installed = when (screen) {
                        "redeem-app" -> setOf(HealthRedeem.GEMATIK_PKG)
                        "redeem-card" -> emptySet()
                        else -> null
                    }
                    if (installed != null) {
                        androidx.compose.foundation.layout.Box(
                            modifier = androidx.compose.ui.Modifier
                                .fillMaxSize()
                                .background(C.bg)
                                .safeDrawingPadding()
                        ) {
                            androidx.compose.foundation.layout.Column(
                                modifier = androidx.compose.ui.Modifier.padding(16.dp)
                            ) {
                                MedicinesPart(
                                    state = state,
                                    region = "DE",
                                    today = today,
                                    onAdd = {},
                                    onEdit = {},
                                    onOrderNow = {},
                                    onCollected = {},
                                    onPractice = {},
                                    onLink = {},
                                    onOpenPaper = {},
                                    previewRedeemInstalled = installed,
                                )
                            }
                        }
                    }
                }
            }
        }
        shoot("redeem-app") {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.OPEN_EREZEPT_APP).fetchSemanticsNodes().isNotEmpty() }
        }
        shoot("redeem-card") {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.TAKE_CARD_ONLY).fetchSemanticsNodes().isNotEmpty() }
        }
    }

    @Test fun slice2b3Covered() {
        val p1 = FolderMail(
            id = 30,
            folderId = 1,
            account = "",
            box = "",
            uid = 0,
            sender = "",
            subject = "Arztbrief Praxis Beispiel",
            at = now - 9L * 86_400_000L,
            text = "Ramipril 5 mg 1-0-0",
            place = FolderMail.IN,
            byPerson = true,
            readAt = now,
            paper = FolderMail.DOC,
            file = 1L,
            filesAt = now,
        )
        val p2 = FolderMail(
            id = 31,
            folderId = 1,
            account = "",
            box = "",
            uid = 0,
            sender = "",
            subject = "Laborbefund Beispiel",
            at = now - 2L * 86_400_000L,
            text = "Blutzucker 6.1 mmol/l",
            place = FolderMail.IN,
            byPerson = true,
            readAt = now,
            paper = FolderMail.DOC,
            file = 2L,
            filesAt = now,
        )
        val f1 = FolderFile(id = 1L, folderId = 1L, mailId = p1.id, name = "Arztbrief Praxis Beispiel.pdf", mime = FolderFile.PDF, size = 42_000L)
        val f2 = FolderFile(id = 2L, folderId = 1L, mailId = p2.id, name = "Laborbefund Beispiel.pdf", mime = FolderFile.PDF, size = 42_000L)
        val group = FolderPapers.groups(listOf(p1, p2), listOf(f1, f2))
        val paperActs = PaperActs(open = true, view = {}, words = {}, out = {}, explain = {}, covered = setOf(p2.id))
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    if (screen == "covered") {
                        androidx.compose.foundation.layout.Box(
                            modifier = androidx.compose.ui.Modifier
                                .fillMaxSize()
                                .background(C.bg)
                                .safeDrawingPadding()
                        ) {
                            androidx.compose.foundation.layout.Column(
                                modifier = androidx.compose.ui.Modifier
                                    .verticalScroll(rememberScrollState())
                                    .padding(16.dp)
                            ) {
                                PaperGroupsPart(group, missing = 0, acts = paperActs)
                            }
                        }
                    }
                }
            }
        }
        shoot("covered") {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.CODES_COVERED).fetchSemanticsNodes().isNotEmpty() }
        }
    }
}
