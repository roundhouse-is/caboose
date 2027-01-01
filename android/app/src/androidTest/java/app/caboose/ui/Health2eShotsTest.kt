package app.caboose.ui

import android.content.res.Configuration
import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.unit.Density
import androidx.lifecycle.SavedStateHandle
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
import java.util.Locale

/** Pictures of round 2e booking, I booked and the doctors card in a chat, light and dark, normal and largest text. */
class Health2eShotsTest {
    @get:Rule val page = createComposeRule()
    private val inst = InstrumentationRegistry.getInstrumentation()
    private val ctx = inst.targetContext
    private val app get() = ctx.applicationContext as android.app.Application
    private val dao = FolderDesk.dao(ctx)
    private val prefs get() = Prefs.get(ctx)
    private var theme by mutableStateOf("light")
    private var scale by mutableFloatStateOf(1f)
    private var folderId by mutableStateOf<Long?>(null)
    private var at by mutableStateOf("")
    private var chatId by mutableStateOf<String?>(null)
    private var ready by mutableStateOf(false)

    @Before fun clean(): Unit = runBlocking<Unit> {
        Locale.setDefault(Locale.Builder().setLanguage("en").setRegion("DE").build())
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null
        DoctorDesk.states.value = emptyMap()
        prefs.update { it.copy(servers = listOf(ModelServer(ModelServer.FIRST, "http://127.0.0.1:1/", "Roundhouse")), jobs = mapOf(ModelJob.Chat to JobPick("", "auto")), onboarded = true, theme = "system", lockOn = false) }
        AppLock.unlock(ctx); AppLock.install(ctx)
    }

    @After fun tidy(): Unit = runBlocking<Unit> {
        dao.clear(); AppDb.get(ctx).dao().clearMessages(); AppDb.get(ctx).dao().clearConversations()
        FolderDesk.start.value = null; DoctorDesk.states.value = emptyMap()
        Locale.setDefault(Locale.US)
    }

    private fun capture(name: String) {
        page.waitForIdle()
        runCatching { inst.uiAutomation.waitForIdle(1_000, 5_000) }
        page.waitForIdle()
        val b = inst.uiAutomation.takeScreenshot()
        File(ctx.getExternalFilesDir(null), "shots").apply { mkdirs() }.resolve("$name.png").outputStream().use { b.compress(Bitmap.CompressFormat.PNG, 100, it) }
    }

    private fun setup(mode: String, region: String) {
        runBlocking {
            DoctorDesk.states.value = emptyMap()
            Locale.setDefault(Locale.Builder().setLanguage("en").setRegion(region).build())
            val open = HealthBuild.apply(ctx, mode, "light", region)
            folderId = open.folderId
            at = open.at
            chatId = open.chatId
            ready = open.folderId != null
        }
    }

    private fun shoot(
        label: String, mode: String, region: String = "DE", atText: String? = null,
        before: (() -> Unit)? = null, endAt: ((String, String) -> String?)? = null,
        also: ((String, String) -> List<Pair<String, () -> Unit>>)? = null,
    ) {
        setup(mode, region)
        if (!ready) return
        val cid = chatId
        if (cid != null) GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model")
        val vmApp0 = if (cid != null) AppVm(app).withPage() else null
        val vmChat0 = if (cid != null) ChatVm(app, SavedStateHandle()).withPage().also { it.open(cid) } else null
        page.setContent {
            val d = LocalDensity.current
            val baseConfig = LocalConfiguration.current
            val scaledConfig = Configuration(baseConfig).apply { fontScale = scale }
            CompositionLocalProvider(LocalDensity provides Density(d.density, scale), LocalConfiguration provides scaledConfig) {
                CabooseTheme(theme) {
                    if (cid != null && vmApp0 != null && vmChat0 != null) {
                        Box(Modifier.fillMaxSize().background(C.bg)) { ChatScreen(vmChat0, vmApp0, onLibrary = {}) }
                    } else {
                        folderId?.let { id -> FolderPage(id, at = atText ?: at) {} }
                    }
                }
            }
        }
        for (th in listOf("light", "dark")) for ((tag, sc) in listOf("normal" to 1f, "largest" to 2f)) {
            page.runOnIdle { theme = th; scale = sc; if (cid != null) GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model") }
            page.waitForIdle()
            before?.invoke()
            page.runOnIdle { if (cid != null) GatewayLink.set(ModelServer.FIRST, Link.Ok, "1 model") }
            page.waitForIdle()
            capture("android-$label-$th-$tag")
            val target = endAt?.invoke(th, tag)
            if (target != null) {
                bringTop(target, inSheet = label.startsWith("book-"))
                page.waitForIdle()
                capture("android-$label-$th-$tag-end")
            }
            also?.invoke(th, tag)?.forEach { (suffix, act) ->
                act()
                page.waitForIdle()
                capture("android-$label-$th-$tag$suffix")
            }
        }
    }

    private fun scrollTop() {
        val scrolls = page.onAllNodes(hasScrollAction()).fetchSemanticsNodes()
        if (scrolls.isEmpty()) return
        runCatching { page.onAllNodes(hasScrollAction())[0].performScrollToIndex(0) }
            .onFailure { page.onAllNodes(hasScrollAction())[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) } }
        page.waitForIdle()
    }

    private fun scrollBottom(inSheet: Boolean = false) {
        val scrolls = page.onAllNodes(hasScrollAction()).fetchSemanticsNodes()
        if (scrolls.isEmpty()) return
        val idx = if (inSheet && scrolls.size > 1) scrolls.lastIndex else 0
        page.onAllNodes(hasScrollAction())[idx].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, 100_000f) }
        page.waitForIdle()
    }

    private fun bringTop(text: String, inSheet: Boolean = false, exact: Boolean = false) {
        val matcher = hasText(text, substring = !exact, ignoreCase = true)
        page.waitUntil(8_000) { page.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        val scrollMatcher = hasScrollAction()
        if (!inSheet) {
            val scrolls = page.onAllNodes(scrollMatcher).fetchSemanticsNodes()
            if (scrolls.isNotEmpty()) {
                page.onAllNodes(scrollMatcher)[0].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, -100_000f) }
                page.waitForIdle()
            }
        }
        page.onAllNodes(matcher)[0].performScrollTo()
        page.waitForIdle()
        repeat(12) {
            val nodes = page.onAllNodes(matcher).fetchSemanticsNodes()
            if (nodes.isEmpty()) return
            val top = nodes[0].boundsInRoot.top
            if (top in 420f..680f) return
            val delta = top - 540f
            val curScrolls = page.onAllNodes(scrollMatcher).fetchSemanticsNodes()
            val idx = if (inSheet && curScrolls.size > 1) curScrolls.lastIndex else 0
            if (curScrolls.isNotEmpty()) {
                page.onAllNodes(scrollMatcher)[idx].performSemanticsAction(SemanticsActions.ScrollBy) { it(0f, delta) }
                page.waitForIdle()
            } else return
            val after = page.onAllNodes(matcher).fetchSemanticsNodes().firstOrNull()?.boundsInRoot?.top ?: return
            if (kotlin.math.abs(after - top) < 2f) return
        }
    }

    @Test fun bookDe() {
        shoot("book-de", "book", region = "DE", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.I_BOOKED, substring = true).fetchSemanticsNodes().isNotEmpty() }
        }, also = { _, tag ->
            if (tag == "largest") listOf(
                "-mid" to { bringTop(HealthWords.BY_PHONE, inSheet = true) },
                "-end" to { scrollBottom(inSheet = true) },
            ) else listOf("-end" to { scrollBottom(inSheet = true) })
        })
    }

    @Test fun bookGb() {
        shoot("book-gb", "book", region = "GB", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.I_BOOKED, substring = true).fetchSemanticsNodes().isNotEmpty() }
        }, also = { _, _ -> listOf("-end" to { scrollBottom(inSheet = true) }) })
    }

    private fun openHealthView(target: String) {
        val backDesc = "Back to ${HealthWords.TITLE}"
        if (page.onAllNodesWithContentDescription(backDesc).fetchSemanticsNodes().isNotEmpty()) {
            page.onNodeWithContentDescription(backDesc).performClick()
            page.waitForIdle()
        }
        page.waitUntil(8_000) { page.onAllNodesWithText(target).fetchSemanticsNodes().isNotEmpty() }
        page.onNodeWithText(target).performScrollTo().performClick()
        page.waitForIdle()
    }

    @Test fun booked() {
        shoot("booked", "booked", before = {
            if (page.onAllNodesWithText("Timeline").fetchSemanticsNodes().isEmpty()) {
                openHealthView(HealthWords.DOCUMENTS)
            }
            page.waitUntil(8_000) { page.onAllNodesWithText("Appointment with Dr Lena Beispiel", substring = true).fetchSemanticsNodes().isNotEmpty() }
            scrollTop()
        }, endAt = { _, _ ->
            if (page.onAllNodesWithText(HealthWords.SET_ROLE).fetchSemanticsNodes().isEmpty()) {
                openHealthView(HealthWords.CARE_TEAM)
            }
            HealthWords.SET_ROLE
        }, also = { _, _ ->
            listOf(
                "-timeline" to {
                    if (page.onAllNodesWithText("Timeline").fetchSemanticsNodes().isEmpty()) {
                        openHealthView(HealthWords.DOCUMENTS)
                    }
                    bringTop("Timeline", inSheet = false)
                },
                "-people" to {
                    if (page.onAllNodesWithText(HealthWords.SET_ROLE).fetchSemanticsNodes().isEmpty()) {
                        openHealthView(HealthWords.CARE_TEAM)
                    }
                    bringTop("Dr Lena Beispiel", inSheet = false, exact = true)
                },
            )
        })
    }

    @Test fun bookWhen() {
        shoot("book-when", "book-when", region = "DE", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.SAVE_APPOINTMENT, substring = true).fetchSemanticsNodes().isNotEmpty() }
        })
    }

    @Test fun bookWhenTime() {
        shoot("book-when-time", "book-when-time", region = "DE", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText("10:30", substring = true).fetchSemanticsNodes().isNotEmpty() }
        }, also = { _, tag -> if (tag == "largest") listOf("-end" to { scrollBottom(inSheet = true) }) else emptyList() })
    }

    @Test fun bookMail() {
        shoot("book-mail", "book-mail", region = "DE", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.SEND_THIS_MAIL, substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
        }, also = { _, tag -> if (tag == "largest") listOf("-end" to { scrollBottom(inSheet = true) }) else emptyList() })
    }

    @Test fun bookReason() {
        shoot("book-reason", "book-reason", region = "DE", before = {
            page.waitUntil(8_000) { page.onAllNodesWithText(HealthWords.REMOVE_REASON, substring = true).fetchSemanticsNodes().isNotEmpty() }
        }, also = { _, tag -> if (tag == "largest") listOf("-end" to { scrollBottom(inSheet = true) }) else emptyList() })
    }

    @Test fun doctorChat() {
        shoot("doctor-chat", "doctor-chat", before = {
            page.waitUntil(10_000) { page.onAllNodesWithText("found \u00B7 3", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
            repeat(4) {
                page.onAllNodes(hasScrollAction())[0].performTouchInput { swipeDown() }
                page.waitForIdle()
            }
        }, also = { _, _ ->
            listOf(
                "-cards" to { bringTop("Dr Erika Muster", inSheet = false) },
                "-end" to { scrollBottom() },
            )
        })
    }


    @Test fun doctorRunning() {
        shoot("doctor-running", "doctor-running", before = {
            page.waitUntil(10_000) { page.onAllNodesWithText("Reading hautsite.example", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
            bringTop("Reading hautsite.example")
        })
    }

    @Test fun doctorNothing() {
        shoot("doctor-nothing", "doctor-nothing", before = {
            page.waitUntil(10_000) { page.onAllNodesWithText("No dermatologists found", substring = true, ignoreCase = true).fetchSemanticsNodes().isNotEmpty() }
            bringTop("No dermatologists found")
        })
    }

    @Test fun doctorPlan() {
        shoot("doctor-plan", "doctor-plan", before = {
            page.waitUntil(10_000) { page.onAllNodesWithText(HealthWords.START_BUTTON, substring = false).fetchSemanticsNodes().isNotEmpty() }
            bringTop(HealthWords.START_BUTTON, inSheet = false)
        })
    }
}
