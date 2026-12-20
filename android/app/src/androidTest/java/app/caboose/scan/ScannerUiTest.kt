package app.caboose.scan

import android.app.Application
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import androidx.activity.result.IntentSenderRequest
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.unit.Density
import androidx.test.platform.app.InstrumentationRegistry
import app.caboose.data.Prefs
import app.caboose.folders.Folder
import app.caboose.folders.FolderDesk
import app.caboose.folders.FolderMail
import app.caboose.folders.FolderPapers
import app.caboose.share.PicturePdf
import app.caboose.shop.ShopDesk
import app.caboose.shop.ShopReceiptSheet
import app.caboose.ui.AddChoice
import app.caboose.ui.AddSheet
import app.caboose.ui.AppVm
import app.caboose.ui.CabooseTheme
import app.caboose.ui.FolderAddSheet
import app.caboose.ui.OutlineButton
import app.caboose.ui.PaperActs
import app.caboose.ui.PapersPart
import app.caboose.ui.ScanSheet
import app.caboose.ui.SettingsPanes
import app.caboose.ui.Win
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicInteger

private class FakeScanner(
    var ready: Boolean = true,
    var available: Boolean? = true,
    var direct: Pair<ScanOutcome, ScanResult?> = ScanOutcome.Fallback to null,
) : DocumentScanner {
    val readyCalls = AtomicInteger(0)
    val warmUpCalls = AtomicInteger(0)
    val startCalls = AtomicInteger(0)
    var lastRequest: ScanRequest? = null

    override fun playServicesReady(ctx: Context): Boolean {
        readyCalls.incrementAndGet()
        return ready
    }

    override fun moduleAvailable(): Boolean? = available

    override fun warmUp(ctx: Context) {
        warmUpCalls.incrementAndGet()
    }

    override fun start(
        ctx: Context,
        req: ScanRequest,
        launchSender: (IntentSenderRequest) -> Unit,
        onDirect: (ScanOutcome, ScanResult?) -> Unit,
    ) {
        startCalls.incrementAndGet()
        lastRequest = req
        val path = ScanPlan.choose(settingOn = true, playServicesReady = ready, moduleAvailable = available)
        if (path == ScanPath.PlainCamera) onDirect(ScanOutcome.Fallback, null)
        else onDirect(direct.first, direct.second)
    }

    override fun parse(resultCode: Int, data: Intent?): Pair<ScanOutcome, ScanResult?> = direct
}

class ScannerUiTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as Application
    private val prefs get() = Prefs.get(ctx)
    private val shots = InstrumentationRegistry.getArguments().getString("shots") != null
    private lateinit var fake: FakeScanner
    private var folderId = 0L
    private var shopId = 0L
    private lateinit var samplePdf: File
    private lateinit var sampleJpg: File

    @Before fun setUp() {
        fake = FakeScanner()
        ScannerHub.current = fake
        prefs.update {
            val base = if (it.servers.isEmpty()) it.at("http://127.0.0.1:1/", "k").copy(onboarded = true) else it.copy(onboarded = true)
            base.copy(googleScanner = true, theme = "light")
        }
        val dir = File(ctx.cacheDir, "scanner-test").apply { mkdirs() }
        sampleJpg = File(dir, "page.jpg").also { f ->
            val b = Bitmap.createBitmap(120, 160, Bitmap.Config.ARGB_8888)
            b.eraseColor(android.graphics.Color.WHITE)
            f.outputStream().use { b.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            b.recycle()
        }
        samplePdf = File(dir, "scan.pdf").also { f ->
            f.outputStream().use { PicturePdf.write(listOf(sampleJpg), it) }
        }
        runBlocking {
            val now = System.currentTimeMillis()
            val dao = FolderDesk.dao(ctx)
            folderId = dao.insert(Folder(name = "Scanner test folder", state = Folder.KEPT, createdAt = now, checkedAt = now))
            shopId = ShopDesk.start(ctx)
        }
    }

    @After fun tearDown() {
        ScannerHub.current = MlKitDocumentScanner
        prefs.update { it.copy(googleScanner = true, theme = "system") }
        runBlocking {
            val dao = FolderDesk.dao(ctx)
            if (folderId > 0) dao.purge(folderId)
            if (shopId > 0) dao.purge(shopId)
        }
        File(ctx.cacheDir, "scanner-test").deleteRecursively()
    }

    private fun capture(name: String) {
        if (!shots) return
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    @Test fun settingOffMakesZeroScannerCallsAndFallsBack() {
        prefs.update { it.copy(googleScanner = false) }
        var delivered = 0
        var fellBack = 0
        page.setContent {
            CabooseTheme("light") {
                val scan = rememberPaperScanner(onDelivered = { delivered++ }, onFallback = { fellBack++ })
                OutlineButton("Scan now") { scan(ScanPlan.requestForChat(4)) }
            }
        }
        page.onNodeWithText("Scan now").performClick()
        page.waitForIdle()
        assertEquals(0, fake.readyCalls.get())
        assertEquals(0, fake.warmUpCalls.get())
        assertEquals(0, fake.startCalls.get())
        assertEquals(0, delivered)
        assertEquals(1, fellBack)
    }

    @Test fun missingPlayServicesAndModuleFallBackWithoutCrashing() {
        fake.ready = false
        var fellBack = 0
        page.setContent {
            CabooseTheme("light") {
                val scan = rememberPaperScanner(onDelivered = {}, onFallback = { fellBack++ })
                OutlineButton("Scan now") { scan(ScanPlan.requestForPaper(FolderPapers.PER_MAIL)) }
            }
        }
        page.onNodeWithText("Scan now").performClick()
        page.waitForIdle()
        assertEquals(0, fake.warmUpCalls.get())
        assertEquals(1, fellBack)

        fake.ready = true
        fake.available = false
        page.onNodeWithText("Scan now").performClick()
        page.waitForIdle()
        assertEquals(2, fellBack)
    }

    @Test fun cancelledScanDoesNotFallBack() {
        fake.direct = ScanOutcome.Cancelled to null
        var fellBack = 0
        var delivered = 0
        page.setContent {
            CabooseTheme("light") {
                val scan = rememberPaperScanner(onDelivered = { delivered++ }, onFallback = { fellBack++ })
                OutlineButton("Scan now") { scan(ScanPlan.requestForChat(3)) }
            }
        }
        page.onNodeWithText("Scan now").performClick()
        page.waitForIdle()
        assertEquals(1, fake.startCalls.get())
        assertEquals(ScanRequest(pageLimit = 3, wantPdf = false), fake.lastRequest)
        assertEquals(0, delivered)
        assertEquals(0, fellBack)
    }

    @Test fun folderAddSheetPassesPdfStraightInFromFakeScanner() {
        fake.direct = ScanOutcome.Delivered to ScanResult(listOf(Uri.fromFile(sampleJpg)), Uri.fromFile(samplePdf))
        var addedMsg by mutableStateOf("")
        var fault by mutableStateOf("")
        page.setContent {
            CabooseTheme("light") {
                FolderAddSheet(
                    folderId = folderId,
                    folderName = "Scanner test folder",
                    initialChoice = AddChoice.Photo,
                    hasMailbox = false,
                    onClose = {},
                    onAdded = { msg, _ -> addedMsg = msg },
                    onFault = { fault = it },
                )
            }
        }
        page.onNodeWithText("Camera").performClick()
        page.waitUntil(5_000) { addedMsg.isNotEmpty() || fault.isNotEmpty() }
        assertEquals("", fault)
        assertEquals("Added paper", addedMsg)
        assertEquals(ScanRequest(pageLimit = FolderPapers.PER_MAIL, wantPdf = true), fake.lastRequest)
        val stored = runBlocking { FolderDesk.dao(ctx).mailsOnce(folderId).filter { it.isPaper } }
        assertEquals(1, stored.size)
        assertEquals(FolderMail.CAMERA, stored[0].paper)
    }

    @Test fun addPaperSendsPdfRequestAndSavesResult() {
        fake.direct = ScanOutcome.Delivered to ScanResult(listOf(Uri.fromFile(sampleJpg)), Uri.fromFile(samplePdf))
        var said by mutableStateOf("")
        page.setContent {
            CabooseTheme("light") {
                PapersPart(
                    id = folderId,
                    groups = emptyList(),
                    missing = 0,
                    acts = PaperActs(open = true, view = {}, words = {}, out = {}),
                    say = { said = it },
                )
            }
        }
        page.onNodeWithText("Add a paper").performClick()
        page.onNodeWithText("Camera").performClick()
        page.waitUntil(5_000) {
            runBlocking { FolderDesk.dao(ctx).mailsOnce(folderId).any { it.isPaper } } || said.isNotEmpty()
        }
        assertEquals("", said)
        assertEquals(ScanRequest(pageLimit = FolderPapers.PER_MAIL, wantPdf = true), fake.lastRequest)
    }

    @Test fun shopReceiptSheetRequestsPdfAndInvokesScanner() {
        fake.direct = ScanOutcome.Cancelled to null
        var fault by mutableStateOf("")
        page.setContent {
            CabooseTheme("light") {
                ShopReceiptSheet(shoppingId = shopId, onClose = {}, onAdded = {}, onFault = { fault = it })
            }
        }
        page.onNodeWithText("A receipt").performClick()
        page.onNodeWithText("Camera").performClick()
        page.waitForIdle()
        assertEquals("", fault)
        assertEquals(ScanRequest(pageLimit = FolderPapers.PER_MAIL, wantPdf = true), fake.lastRequest)
        assertEquals(1, fake.startCalls.get())
    }

    @Test fun settingsSectionTogglesAndAboutShowsNotice() {
        var theme by mutableStateOf("light")
        var scale by mutableFloatStateOf(1f)
        var start by mutableStateOf(ScanWords.SECTION)
        lateinit var vmApp: AppVm
        page.runOnIdle { vmApp = AppVm(app) }
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Box(Modifier.fillMaxSize()) {
                        key(start) {
                            SettingsPanes(Win(412, 915, scale), vmApp, start = start, onBack = {}, onServer = {}, onConnections = {})
                        }
                    }
                }
            }
        }
        page.onNodeWithText(ScanWords.TITLE).assertIsDisplayed()
        page.onNodeWithText(ScanWords.DETAIL).assertIsDisplayed()
        assertTrue(prefs.value.googleScanner)
        page.onNodeWithText(ScanWords.TITLE).performClick()
        page.waitForIdle()
        assertFalse(prefs.value.googleScanner)
        page.onNodeWithText(ScanWords.TITLE).performClick()
        page.waitForIdle()
        assertTrue(prefs.value.googleScanner)

        for (th in listOf("light", "dark")) for ((tag, sc) in listOf("normal" to 1f, "largest" to 2f)) {
            page.runOnIdle { theme = th; scale = sc }
            page.waitForIdle()
            page.onNodeWithText(ScanWords.TITLE).assertIsDisplayed()
            capture("setting-$th-$tag")
        }

        page.runOnIdle { theme = "light"; scale = 1f; start = "About" }
        page.waitForIdle()
        page.onNodeWithText(ScanWords.ABOUT_SECTION, ignoreCase = true).performScrollTo().assertIsDisplayed()
        page.onNodeWithText(ScanWords.TERMS_LABEL).performScrollTo().assertIsDisplayed()
        capture("about-notice-light-normal")

        page.runOnIdle { theme = "light"; scale = 1f; start = "More" }
        page.waitForIdle()
        page.onNodeWithText(ScanWords.SECTION).performScrollTo().assertIsDisplayed()
        page.onNodeWithText(ScanWords.TITLE).performScrollTo().assertIsDisplayed()
        capture("more-row-light-normal")

        page.runOnIdle { prefs.update { it.copy(googleScanner = false) }; theme = "light"; scale = 1f; start = ScanWords.SECTION }
        page.waitForIdle()
        page.onNodeWithText(ScanWords.TITLE).assertIsDisplayed()
        capture("setting-off-light-normal")
    }

    @Test fun fallbackEntryPointSheetsRenderCleanly() {
        var step by mutableStateOf("chat-add")
        var theme by mutableStateOf("light")
        var scale by mutableFloatStateOf(1f)
        page.setContent {
            val d = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale)) {
                CabooseTheme(theme) {
                    Box(Modifier.fillMaxSize()) {
                        when (step) {
                            "chat-add" -> AddSheet(
                                onClose = {},
                                canAttach = true,
                                photos = true,
                                onPhoto = {},
                                onCamera = {},
                                onFile = {},
                                onBill = {},
                                todo = emptyList(),
                                onPick = {},
                            )
                            "chat-bill" -> ScanSheet(
                                onClose = {},
                                onCamera = {},
                                onPhoto = {},
                                onFile = {},
                            )
                            "folder-add" -> FolderAddSheet(
                                folderId = folderId,
                                folderName = "Laptop repair",
                                initialChoice = AddChoice.Photo,
                                hasMailbox = false,
                                onClose = {},
                                onAdded = { _, _ -> },
                                onFault = {},
                            )
                            "folder-paper" -> PapersPart(
                                id = folderId,
                                groups = emptyList(),
                                missing = 0,
                                acts = PaperActs(open = true, view = {}, words = {}, out = {}),
                                say = {},
                            )
                            "shop-receipt" -> ShopReceiptSheet(
                                shoppingId = shopId,
                                onClose = {},
                                onAdded = {},
                                onFault = {},
                            )
                        }
                    }
                }
            }
        }
        capture("fallback-chat-add-light-normal")

        page.runOnIdle { step = "chat-bill" }
        page.waitForIdle()
        capture("fallback-chat-bill-light-normal")

        page.runOnIdle { step = "folder-add" }
        page.waitForIdle()
        capture("fallback-folder-add-light-normal")

        page.runOnIdle { theme = "dark"; scale = 2f }
        page.waitForIdle()
        capture("fallback-folder-add-dark-largest")

        page.runOnIdle { theme = "light"; scale = 1f; step = "folder-paper" }
        page.waitForIdle()
        page.onNodeWithText("Add a paper").performClick()
        page.waitForIdle()
        capture("fallback-folder-paper-light-normal")

        page.runOnIdle { step = "shop-receipt" }
        page.waitForIdle()
        page.onNodeWithText("A receipt").performClick()
        page.waitForIdle()
        capture("fallback-shop-receipt-light-normal")
    }
}
